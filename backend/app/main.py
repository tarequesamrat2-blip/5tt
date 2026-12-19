from contextlib import asynccontextmanager
from datetime import datetime, timezone
from decimal import Decimal
import asyncio
import uuid

from fastapi import Depends, FastAPI, HTTPException, Query, Request, WebSocket, WebSocketDisconnect
from fastapi.middleware.cors import CORSMiddleware
from sqlalchemy import text
from sqlalchemy.orm import Session

from app.config import get_settings
from app.database import SessionLocal, get_db, init_db
from app.deps import ensure_user_workspace, rate_limit_guard, require_admin_user
from app.services.auto_trader import AutoPaperTrader, compute_trade_risk_stats
from app.services.diagnostics import build_admin_diagnostics, tracker as diagnostics_tracker
from app.models import (
    AiAnalysis,
    AuditLog,
    BacktestResult,
    BrowserBookmark,
    BrowserHistoryMetadata,
    Order,
    Strategy,
    Trade,
    Transaction,
    User,
)
from app.routers.sports import router as sports_router, sports_realtime_websocket
from app.schemas import (
    AiAnalysisResponse,
    AiAnalyzeRequest,
    AiChatRequest,
    AiChatResponse,
    AutoPaperStartRequest,
    AutoPaperStatusResponse,
    BacktestRequest,
    BacktestResponse,
    BookmarkCreate,
    HistoryMetadataCreate,
    PaperOrderCloseRequest,
    PaperOrderRequest,
    RiskProfileUpdate,
)
from app.services.ai_provider import AiServiceUnavailableError, build_trade_levels, get_ai_provider
from app.services.indicators import Candle, compute_full_snapshot
from app.services.market_data import fetch_live_candles, normalize_symbol
from app.services.paper_engine import settle_simulated_close
from app.services.risk import RiskContext, evaluate_risk
from app.services.strategies import run_walk_forward_backtest

settings = get_settings()


@asynccontextmanager
async def lifespan(_app: FastAPI):
    init_db()
    yield


app = FastAPI(
    title=settings.app_name,
    version="1.1.0",
    description="Nexus AI Market Research, Walk-Forward Backtesting, and Simulated Paper Trading API.",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=list(settings.cors_origins),
    allow_credentials=True,
    allow_methods=["GET", "POST", "PUT", "DELETE"],
    allow_headers=["Authorization", "Content-Type", "X-User-Id", "X-Firebase-AppCheck"],
)

_ai_provider = get_ai_provider(settings)
_auto_trader = AutoPaperTrader(
    session_factory=SessionLocal,
    market_fetcher=fetch_live_candles,
    ai_provider_getter=lambda: _ai_provider,
    allow_demo_fallback=settings.allow_demo_fallback,
)
app.include_router(sports_router)


@app.middleware("http")
async def diagnostics_telemetry_middleware(request: Request, call_next):
    path = request.url.path
    track = path.startswith("/api/v1/") and not path.startswith("/api/v1/admin/diagnostics")
    try:
        response = await call_next(request)
    except Exception as exc:
        if track:
            diagnostics_tracker.record_error(f"http:{path}", str(exc))
        raise
    if track:
        if response.status_code < 400:
            diagnostics_tracker.record_success(f"http:{path}")
        else:
            diagnostics_tracker.record_error(f"http:{path}", f"HTTP {response.status_code} on {path}")
    return response


@app.get("/health")
def health_check(db: Session = Depends(get_db)) -> dict:
    db_state = "connected"
    try:
        db.execute(text("SELECT 1"))
    except Exception:
        db_state = "unreachable"
    return {
        "service": settings.app_name,
        "status": "ok" if db_state == "connected" else "degraded",
        "database": db_state,
        "redis": "configured",
        "ai_provider": settings.ai_provider,
        "ai_configured": bool(settings.gemini_api_key.strip()),
        "simulation_only": True,
        "real_money_execution_enabled": False,
        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
    }


@app.get("/api/v1/admin/health")
def admin_health(_admin_id: str = Depends(require_admin_user), db: Session = Depends(get_db)) -> dict:
    return health_check(db=db)


@app.get("/api/v1/admin/diagnostics")
async def admin_live_diagnostics(
    run_live_probes: bool = Query(default=True),
    _admin_id: str = Depends(require_admin_user),
    db: Session = Depends(get_db),
) -> dict:
    return await build_admin_diagnostics(
        db=db,
        settings=settings,
        ai_provider=_ai_provider,
        run_live_probes=run_live_probes,
    )


@app.get("/api/v1/markets/snapshot")
async def market_snapshot_query(
    symbol: str = Query(..., description="Trading pair e.g. EUR/USD or BTC/USDT"),
    timeframe: str = "1h",
    allow_demo_fallback: bool = Query(default=False),
) -> dict:
    return await market_snapshot(symbol=symbol, timeframe=timeframe, allow_demo_fallback=allow_demo_fallback)


@app.get("/api/v1/markets/{symbol}/snapshot")
async def market_snapshot(
    symbol: str,
    timeframe: str = "1h",
    allow_demo_fallback: bool = Query(default=False),
) -> dict:
    effective_demo = allow_demo_fallback or settings.allow_demo_fallback
    feed = await fetch_live_candles(
        symbol=symbol,
        timeframe=timeframe,
        limit=160,
        allow_demo_fallback=effective_demo,
    )
    if not feed.candles:
        err_msg = feed.error or f"Live market feed unavailable for {normalize_symbol(symbol)}"
        diagnostics_tracker.record_error("market_data", err_msg)
        raise HTTPException(
            status_code=503,
            detail=err_msg,
        )
    diagnostics_tracker.record_success(f"market_data:{feed.data_source}")
    tech = compute_full_snapshot(feed.candles)
    return {
        "symbol": feed.symbol,
        "timeframe": feed.timeframe,
        "data_source": feed.data_source,
        "is_live": feed.is_live,
        "is_stale": feed.is_stale,
        "updated_at_ms": feed.updated_at_ms,
        "timestamp_utc": datetime.fromtimestamp(feed.updated_at_ms / 1000, tz=timezone.utc).isoformat(),
        "technical": tech.__dict__,
        "latest_candle": feed.candles[-1].__dict__,
    }


@app.post("/api/v1/ai/analyze", response_model=AiAnalysisResponse)
async def analyze_market(
    payload: AiAnalyzeRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> AiAnalysisResponse:
    ensure_user_workspace(db, user_id)

    if payload.candles:
        candles = [Candle(**c.model_dump()) for c in payload.candles]
        resolved_source = payload.data_source
    else:
        effective_demo = payload.allow_demo_fallback or settings.allow_demo_fallback
        feed = await fetch_live_candles(
            symbol=payload.symbol,
            timeframe=payload.timeframe,
            limit=160,
            allow_demo_fallback=effective_demo,
        )
        if not feed.candles:
            err_msg = f"Cannot run AI analysis: live market feed unavailable ({feed.error})."
            diagnostics_tracker.record_error("market_data", err_msg)
            raise HTTPException(
                status_code=503,
                detail=err_msg,
            )
        if feed.is_stale and not effective_demo:
            err_msg = f"Live market data for {feed.symbol} is stale; analysis blocked for safety."
            diagnostics_tracker.record_error("market_data", err_msg)
            raise HTTPException(
                status_code=503,
                detail=err_msg,
            )
        candles = feed.candles
        resolved_source = feed.data_source

    tech = compute_full_snapshot(candles)
    try:
        res = await _ai_provider.analyze(
            symbol=normalize_symbol(payload.symbol),
            timeframe=payload.timeframe,
            tech=tech,
            data_source=resolved_source,
            extra_context=payload.extra_context,
        )
    except AiServiceUnavailableError as exc:
        diagnostics_tracker.record_error("gemini_ai", str(exc))
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    diagnostics_tracker.record_success("gemini_ai:analyze")

    record = AiAnalysis(
        id=str(uuid.uuid4()),
        user_id=user_id,
        symbol=res.symbol,
        timeframe=res.timeframe,
        bias=res.bias,
        trend=res.trend,
        volatility_state=res.volatility_state,
        confidence_score=res.confidence_score,
        calibration_note=res.calibration_note,
        indicator_summary=res.indicator_summary,
        suggested_action=res.suggested_action,
        data_source=res.data_source,
    )
    db.add(record)
    db.commit()

    latest_price = float(candles[-1].close)
    entry_p, sl, tp = build_trade_levels(res.suggested_action, latest_price, tech)
    payload_dict = dict(res.__dict__)
    payload_dict["market_price"] = latest_price
    payload_dict["entry_price"] = entry_p
    payload_dict["stop_loss"] = sl
    payload_dict["take_profit"] = tp
    if not payload_dict.get("analysis_timestamp_utc"):
        payload_dict["analysis_timestamp_utc"] = datetime.now(timezone.utc).isoformat()
    return AiAnalysisResponse(
        **payload_dict,
        simulation_disclaimer="Research and simulated paper trading only. Not financial advice.",
    )


@app.post("/api/v1/ai/chat", response_model=AiChatResponse)
async def ai_assistant_chat(
    payload: AiChatRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> AiChatResponse:
    ensure_user_workspace(db, user_id)

    resolved_symbol: str | None = normalize_symbol(payload.symbol) if payload.symbol else None
    resolved_source: str | None = None
    context_parts: list[str] = []
    if payload.market_context.strip():
        context_parts.append(payload.market_context.strip())

    if resolved_symbol:
        feed = await fetch_live_candles(
            symbol=resolved_symbol,
            timeframe=payload.timeframe,
            limit=120,
            allow_demo_fallback=settings.allow_demo_fallback,
        )
        if feed.candles:
            tech = compute_full_snapshot(feed.candles)
            latest = feed.candles[-1]
            resolved_source = feed.data_source
            context_parts.append(
                f"Live {feed.symbol} ({feed.timeframe}) via {feed.data_source} "
                f"(updated={datetime.fromtimestamp(feed.updated_at_ms / 1000, tz=timezone.utc).isoformat()}): "
                f"price={latest.close}, RSI14={tech.rsi14}, EMA20={tech.ema20}, EMA50={tech.ema50}, "
                f"MACD hist={tech.macd_histogram}, ATR14={tech.atr14}, trend={tech.trend_label}, "
                f"volatility={tech.volatility_label}, support={tech.support_level}, resistance={tech.resistance_level}."
            )
        else:
            context_parts.append(f"Live feed unavailable for {resolved_symbol}: {feed.error}")

    try:
        reply = await _ai_provider.chat(
            prompt=payload.prompt,
            history=[item.model_dump() for item in payload.history],
            market_context="\n".join(context_parts),
        )
    except AiServiceUnavailableError as exc:
        diagnostics_tracker.record_error("gemini_ai", str(exc))
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    diagnostics_tracker.record_success("gemini_ai:chat")

    return AiChatResponse(
        reply=reply,
        symbol=resolved_symbol,
        data_source=resolved_source,
        timestamp_utc=datetime.now(timezone.utc),
    )


@app.post("/api/v1/strategies/backtest", response_model=BacktestResponse)
async def run_backtest(
    payload: BacktestRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> BacktestResponse:
    ensure_user_workspace(db, user_id)
    if payload.candles:
        candles = [Candle(**c.model_dump()) for c in payload.candles]
    else:
        effective_demo = payload.allow_demo_fallback or settings.allow_demo_fallback
        feed = await fetch_live_candles(
            symbol=payload.symbol,
            timeframe=payload.timeframe,
            limit=200,
            allow_demo_fallback=effective_demo,
        )
        if not feed.candles:
            raise HTTPException(
                status_code=503,
                detail=f"Cannot run backtest without market candles: {feed.error}",
            )
        candles = feed.candles

    summary = run_walk_forward_backtest(
        symbol=normalize_symbol(payload.symbol),
        timeframe=payload.timeframe,
        strategy_type=payload.strategy_type,
        candles=candles,
        starting_capital_usd=payload.starting_capital_usd,
        fee_bps=payload.fee_bps,
        slippage_bps=payload.slippage_bps,
    )

    strat = db.query(Strategy).filter(
        Strategy.user_id == user_id, Strategy.strategy_type == payload.strategy_type
    ).first()
    if strat is None:
        strat = Strategy(
            id=f"strat_{uuid.uuid4().hex[:12]}",
            user_id=user_id,
            name=payload.strategy_type.replace("_", " ").title(),
            strategy_type=payload.strategy_type,
            enabled=True,
        )
        db.add(strat)
        db.flush()

    db.add(
        BacktestResult(
            id=str(uuid.uuid4()),
            user_id=user_id,
            strategy_id=strat.id,
            symbol=summary.symbol,
            timeframe=summary.timeframe,
            in_sample_return_pct=Decimal(str(summary.in_sample_return_pct)),
            validation_return_pct=Decimal(str(summary.validation_return_pct)),
            out_of_sample_return_pct=Decimal(str(summary.out_of_sample_return_pct)),
            win_rate_pct=Decimal(str(summary.win_rate_pct)),
            profit_factor=Decimal(str(summary.profit_factor)),
            max_drawdown_pct=Decimal(str(summary.max_drawdown_pct)),
            total_trades=summary.total_trades,
        )
    )
    db.commit()
    return BacktestResponse(**summary.__dict__)


@app.put("/api/v1/risk/profile")
def update_risk_profile(
    payload: RiskProfileUpdate,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    _, _, risk = ensure_user_workspace(db, user_id)
    risk.max_daily_loss_usd = Decimal(str(payload.max_daily_loss_usd))
    risk.max_position_size_usd = Decimal(str(payload.max_position_size_usd))
    risk.max_open_positions = payload.max_open_positions
    risk.max_exposure_pct = Decimal(str(payload.max_exposure_pct))
    risk.max_consecutive_losses = payload.max_consecutive_losses
    risk.emergency_stop_active = payload.emergency_stop_active
    db.commit()
    return {"status": "updated", "emergency_stop_active": risk.emergency_stop_active}


@app.get("/api/v1/paper/orders")
def list_paper_orders(
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    _, portfolio, _ = ensure_user_workspace(db, user_id)
    orders = (
        db.query(Order)
        .filter(Order.user_id == user_id)
        .order_by(Order.opened_at.desc())
        .all()
    )
    return {
        "virtual_balance_usd": float(portfolio.virtual_balance_usd),
        "is_virtual": True,
        "orders": [
            {
                "id": o.id,
                "symbol": o.symbol,
                "side": o.side,
                "notional_usd": float(o.notional_usd),
                "quantity": float(o.quantity),
                "entry_price": float(o.entry_price),
                "stop_loss": float(o.stop_loss),
                "take_profit": float(o.take_profit),
                "status": o.status,
                "strategy_id": o.strategy_id,
                "is_simulated": o.is_simulated,
                "opened_at": o.opened_at.isoformat(),
            }
            for o in orders
        ],
    }


@app.post("/api/v1/paper/orders")
def place_simulated_order(
    payload: PaperOrderRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    _, portfolio, risk = ensure_user_workspace(db, user_id)
    open_orders = db.query(Order).filter(Order.user_id == user_id, Order.status == "OPEN").all()
    existing_keys = {
        row[0] for row in db.query(Order.idempotency_key).filter(Order.user_id == user_id).all()
    }
    strat = db.get(Strategy, payload.strategy_id)
    strategy_enabled = strat.enabled if strat is not None else True

    today_loss_usd, consecutive_losses = compute_trade_risk_stats(db, user_id)

    decision = evaluate_risk(
        RiskContext(
            emergency_stop_active=risk.emergency_stop_active,
            strategy_enabled=strategy_enabled,
            data_age_seconds=payload.data_age_seconds,
            existing_idempotency_keys=existing_keys,
            today_realized_loss_usd=today_loss_usd,
            max_daily_loss_usd=float(risk.max_daily_loss_usd),
            requested_notional_usd=payload.notional_usd,
            max_position_size_usd=float(risk.max_position_size_usd),
            open_positions_count=len(open_orders),
            max_open_positions=risk.max_open_positions,
            current_exposure_usd=sum(float(o.notional_usd) for o in open_orders),
            virtual_balance_usd=float(portfolio.virtual_balance_usd),
            max_exposure_pct=float(risk.max_exposure_pct),
            consecutive_losses=consecutive_losses,
            max_consecutive_losses=risk.max_consecutive_losses,
            stop_loss=payload.stop_loss,
            take_profit=payload.take_profit,
            idempotency_key=payload.idempotency_key,
            side=payload.side,
            entry_price=payload.entry_price,
        )
    )
    if not decision.approved:
        db.add(
            AuditLog(
                id=str(uuid.uuid4()),
                user_id=user_id,
                event_type="RISK_BLOCKED",
                severity="WARNING",
                message=decision.reason,
            )
        )
        db.commit()
        raise HTTPException(status_code=400, detail=decision.reason)

    qty = Decimal(str(payload.notional_usd / payload.entry_price))
    order = Order(
        id=str(uuid.uuid4()),
        user_id=user_id,
        portfolio_id=portfolio.id,
        idempotency_key=payload.idempotency_key,
        symbol=normalize_symbol(payload.symbol),
        side=payload.side,
        notional_usd=Decimal(str(payload.notional_usd)),
        quantity=qty,
        entry_price=Decimal(str(payload.entry_price)),
        stop_loss=Decimal(str(payload.stop_loss)),
        take_profit=Decimal(str(payload.take_profit)),
        status="OPEN",
        strategy_id=payload.strategy_id,
        ai_analysis_id=payload.ai_analysis_id,
        is_simulated=True,
    )
    db.add(order)
    db.add(
        AuditLog(
            id=str(uuid.uuid4()),
            user_id=user_id,
            event_type="PAPER_ORDER_OPENED",
            severity="INFO",
            message=f"Simulated {payload.side} {order.symbol} (${payload.notional_usd:.2f} virtual)",
        )
    )
    db.commit()
    return {"order_id": order.id, "status": "OPEN", "is_simulated": True}


@app.post("/api/v1/paper/orders/{order_id}/close")
def close_simulated_order(
    order_id: str,
    payload: PaperOrderCloseRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    _, portfolio, _ = ensure_user_workspace(db, user_id)
    order = db.query(Order).filter(Order.id == order_id, Order.user_id == user_id).first()
    if order is None:
        raise HTTPException(status_code=404, detail="Simulated order not found")
    if order.status != "OPEN":
        raise HTTPException(status_code=409, detail=f"Order already settled ({order.status})")

    settlement = settle_simulated_close(
        side=order.side,
        quantity=order.quantity,
        entry_price=order.entry_price,
        exit_price=Decimal(str(payload.exit_price)),
        current_virtual_balance_usd=portfolio.virtual_balance_usd,
    )
    order.status = "CLOSED"
    portfolio.virtual_balance_usd = settlement.new_virtual_balance_usd

    trade = Trade(
        id=str(uuid.uuid4()),
        order_id=order.id,
        user_id=user_id,
        exit_price=Decimal(str(payload.exit_price)),
        fee_usd=settlement.fee_usd,
        slippage_usd=settlement.slippage_usd,
        gross_pnl_usd=settlement.gross_pnl_usd,
        net_pnl_usd=settlement.net_pnl_usd,
        close_reason=payload.close_reason,
    )
    tx = Transaction(
        id=str(uuid.uuid4()),
        user_id=user_id,
        portfolio_id=portfolio.id,
        tx_type="ORDER_CLOSE",
        amount_usd=settlement.net_pnl_usd,
        balance_after_usd=settlement.new_virtual_balance_usd,
        reference_id=order.id,
    )
    audit = AuditLog(
        id=str(uuid.uuid4()),
        user_id=user_id,
        event_type="PAPER_ORDER_CLOSED",
        severity="INFO",
        message=f"Closed simulated {order.symbol} ({payload.close_reason}) net PnL=${settlement.net_pnl_usd:.2f}",
    )
    db.add_all([trade, tx, audit])
    db.commit()
    return {
        "order_id": order.id,
        "status": "CLOSED",
        "net_pnl_usd": float(settlement.net_pnl_usd),
        "virtual_balance_usd": float(settlement.new_virtual_balance_usd),
        "is_simulated": True,
    }


@app.post("/api/v1/paper/auto/start", response_model=AutoPaperStatusResponse)
async def start_auto_paper_trading(
    payload: AutoPaperStartRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> AutoPaperStatusResponse:
    _, _, risk = ensure_user_workspace(db, user_id)
    if risk.emergency_stop_active:
        raise HTTPException(
            status_code=400,
            detail="Cannot start automatic paper trading while Emergency Stop is active.",
        )
    state = await _auto_trader.start(
        user_id=user_id,
        symbol=payload.symbol,
        timeframe=payload.timeframe,
        notional_usd=payload.notional_usd,
        interval_seconds=payload.interval_seconds,
    )
    return AutoPaperStatusResponse(**state)


@app.post("/api/v1/paper/auto/stop", response_model=AutoPaperStatusResponse)
def stop_auto_paper_trading(
    user_id: str = Depends(rate_limit_guard),
) -> AutoPaperStatusResponse:
    return AutoPaperStatusResponse(**_auto_trader.stop(user_id))


@app.get("/api/v1/paper/auto/status", response_model=AutoPaperStatusResponse)
def get_auto_paper_trading_status(
    user_id: str = Depends(rate_limit_guard),
) -> AutoPaperStatusResponse:
    return AutoPaperStatusResponse(**_auto_trader.status(user_id))


@app.post("/api/v1/browser/bookmarks")
def add_bookmark(
    payload: BookmarkCreate,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    if not payload.url.startswith("https://"):
        raise HTTPException(status_code=400, detail="Only HTTPS bookmarks are permitted")
    ensure_user_workspace(db, user_id)
    bookmark = BrowserBookmark(
        id=str(uuid.uuid4()),
        user_id=user_id,
        title=payload.title,
        url=payload.url,
    )
    db.add(bookmark)
    db.commit()
    return {"id": bookmark.id, "title": bookmark.title, "url": bookmark.url}


@app.post("/api/v1/browser/history-metadata")
def add_history_metadata(
    payload: HistoryMetadataCreate,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    ensure_user_workspace(db, user_id)
    entry = BrowserHistoryMetadata(
        id=str(uuid.uuid4()),
        user_id=user_id,
        domain=payload.domain,
        title=payload.title,
        url=payload.url,
    )
    db.add(entry)
    db.commit()
    return {"id": entry.id}


@app.websocket("/ws/realtime")
async def realtime_stream(websocket: WebSocket, symbol: str = "BTCUSDT", timeframe: str = "1m") -> None:
    await websocket.accept()
    try:
        while True:
            try:
                feed = await fetch_live_candles(
                    symbol=symbol,
                    timeframe=timeframe,
                    limit=60,
                    allow_demo_fallback=settings.allow_demo_fallback,
                )
            except Exception as exc:
                await websocket.send_json(
                    {
                        "type": "market_error",
                        "symbol": normalize_symbol(symbol),
                        "detail": f"Upstream feed error: {exc}",
                        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
                    }
                )
                await asyncio.sleep(3.0)
                continue
            if feed.candles:
                latest = feed.candles[-1]
                await websocket.send_json(
                    {
                        "type": "market_tick",
                        "symbol": feed.symbol,
                        "timeframe": feed.timeframe,
                        "price": latest.close,
                        "data_source": feed.data_source,
                        "is_live": feed.is_live,
                        "is_stale": feed.is_stale,
                        "updated_at_ms": feed.updated_at_ms,
                        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
                    }
                )
            else:
                await websocket.send_json(
                    {
                        "type": "market_error",
                        "symbol": normalize_symbol(symbol),
                        "detail": feed.error or "Live feed unavailable",
                        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
                    }
                )
            await asyncio.sleep(3.0)
    except WebSocketDisconnect:
        return


@app.websocket("/ws/sports")
async def sports_stream(websocket: WebSocket, sport: str = "FOOTBALL") -> None:
    await sports_realtime_websocket(websocket, sport=sport)
