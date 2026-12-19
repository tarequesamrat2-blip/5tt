"""Controlled automatic paper-trading loop (virtual capital ONLY).

Never executes real-money orders. Prevents duplicate concurrent loops,
validates every signal against RiskEngine, skips WAIT signals, checks SL/TP
against fresh market prices, updates virtual balances atomically, and halts
safely on App Check/403 authorization failures or repeated upstream outages.
"""

from __future__ import annotations

import asyncio
from dataclasses import dataclass, field
from datetime import datetime, timezone
from decimal import Decimal
from typing import Any, Awaitable, Callable
import uuid

from app.services.ai_provider import AiProvider, AiServiceUnavailableError, build_trade_levels
from app.services.indicators import compute_full_snapshot
from app.services.market_data import MarketFeedResult, normalize_symbol
from app.services.paper_engine import settle_simulated_close
from app.services.risk import RiskContext, evaluate_risk


def evaluate_sl_tp_hit(side: str, current_price: float, stop_loss: float, take_profit: float) -> str | None:
    if current_price <= 0.0:
        return None
    if side == "BUY":
        if stop_loss > 0.0 and current_price <= stop_loss:
            return "STOP_LOSS_HIT"
        if take_profit > 0.0 and current_price >= take_profit:
            return "TAKE_PROFIT_HIT"
    elif side == "SELL":
        if stop_loss > 0.0 and current_price >= stop_loss:
            return "STOP_LOSS_HIT"
        if take_profit > 0.0 and current_price <= take_profit:
            return "TAKE_PROFIT_HIT"
    return None


def compute_trade_risk_stats(db: Any, user_id: str) -> tuple[float, int]:
    """Compute real today's realized loss USD and consecutive loss count from closed trades."""
    from app.models import Trade

    today_start = datetime.now(timezone.utc).replace(hour=0, minute=0, second=0, microsecond=0)
    trades = (
        db.query(Trade)
        .filter(Trade.user_id == user_id)
        .order_by(Trade.closed_at.desc())
        .all()
    )
    today_loss = 0.0
    for trade in trades:
        closed_at = trade.closed_at
        if closed_at is not None and closed_at.tzinfo is None:
            closed_at = closed_at.replace(tzinfo=timezone.utc)
        net = float(trade.net_pnl_usd)
        if closed_at is not None and closed_at >= today_start and net < 0.0:
            today_loss += abs(net)

    consecutive_losses = 0
    for trade in trades:
        if float(trade.net_pnl_usd) <= 0.0:
            consecutive_losses += 1
        else:
            break

    return today_loss, consecutive_losses


@dataclass
class AutoTraderSession:
    user_id: str
    symbol: str
    timeframe: str
    notional_usd: float
    interval_seconds: float
    active: bool = False
    cycles_completed: int = 0
    consecutive_failures: int = 0
    last_outcome: str = "IDLE"
    last_message: str = ""
    last_run_utc: str | None = None
    task: asyncio.Task[None] | None = field(default=None, repr=False)

    def to_status_dict(self) -> dict[str, Any]:
        return {
            "active": self.active,
            "symbol": self.symbol,
            "timeframe": self.timeframe,
            "notional_usd": self.notional_usd,
            "cycles_completed": self.cycles_completed,
            "consecutive_failures": self.consecutive_failures,
            "last_outcome": self.last_outcome,
            "last_message": self.last_message,
            "last_run_utc": self.last_run_utc,
            "simulation_only": True,
        }


class AutoPaperTrader:
    def __init__(
        self,
        session_factory: Callable[[], Any],
        market_fetcher: Callable[..., Awaitable[MarketFeedResult]],
        ai_provider_getter: Callable[[], AiProvider],
        max_consecutive_failures: int = 3,
        allow_demo_fallback: bool = False,
    ) -> None:
        self._session_factory = session_factory
        self._market_fetcher = market_fetcher
        self._ai_provider_getter = ai_provider_getter
        self._max_consecutive_failures = max_consecutive_failures
        self._allow_demo_fallback = allow_demo_fallback
        self._sessions: dict[str, AutoTraderSession] = {}

    def status(self, user_id: str) -> dict[str, Any]:
        session = self._sessions.get(user_id)
        if session is None:
            return {
                "active": False,
                "symbol": None,
                "timeframe": None,
                "notional_usd": 0.0,
                "cycles_completed": 0,
                "consecutive_failures": 0,
                "last_outcome": "IDLE",
                "last_message": "Automatic paper trading is stopped.",
                "last_run_utc": None,
                "simulation_only": True,
            }
        return session.to_status_dict()

    def stop(self, user_id: str, reason: str = "Stopped by user.") -> dict[str, Any]:
        session = self._sessions.get(user_id)
        if session is None:
            return self.status(user_id)
        session.active = False
        session.last_outcome = "STOPPED"
        session.last_message = reason
        if session.task is not None and not session.task.done():
            session.task.cancel()
        session.task = None
        return session.to_status_dict()

    async def start(
        self,
        user_id: str,
        symbol: str,
        timeframe: str = "1h",
        notional_usd: float = 250.0,
        interval_seconds: float = 22.0,
    ) -> dict[str, Any]:
        # Prevent duplicate concurrent loops for the same user.
        existing = self._sessions.get(user_id)
        if existing is not None and existing.active and existing.task is not None and not existing.task.done():
            existing.task.cancel()
            try:
                await existing.task
            except asyncio.CancelledError:
                pass

        norm_symbol = normalize_symbol(symbol)
        session = AutoTraderSession(
            user_id=user_id,
            symbol=norm_symbol,
            timeframe=timeframe,
            notional_usd=float(notional_usd),
            interval_seconds=float(interval_seconds),
            active=True,
            cycles_completed=0,
            consecutive_failures=0,
            last_outcome="STARTED",
            last_message=f"Automatic paper trading started on {norm_symbol} ({timeframe}).",
        )
        self._sessions[user_id] = session

        async def _loop() -> None:
            try:
                while session.active:
                    outcome, message, should_continue = await self.run_cycle_once(
                        user_id=user_id,
                        symbol=session.symbol,
                        timeframe=session.timeframe,
                        notional_usd=session.notional_usd,
                    )
                    session.cycles_completed += 1
                    session.last_outcome = outcome
                    session.last_message = message
                    session.last_run_utc = datetime.now(timezone.utc).isoformat()
                    if not should_continue:
                        session.active = False
                        break
                    await asyncio.sleep(session.interval_seconds)
            except asyncio.CancelledError:
                session.active = False
                if session.last_outcome != "STOPPED":
                    session.last_outcome = "STOPPED"
                raise

        session.task = asyncio.create_task(_loop())
        return session.to_status_dict()

    async def run_cycle_once(
        self,
        user_id: str,
        symbol: str,
        timeframe: str = "1h",
        notional_usd: float = 250.0,
    ) -> tuple[str, str, bool]:
        """Execute one controlled paper-trading cycle. Returns (outcome, message, should_continue)."""
        from app.deps import ensure_user_workspace
        from app.models import AiAnalysis, AuditLog, Order, Trade, Transaction

        norm_symbol = normalize_symbol(symbol)
        session = self._sessions.get(user_id)
        if session is None:
            session = AutoTraderSession(
                user_id=user_id,
                symbol=norm_symbol,
                timeframe=timeframe,
                notional_usd=float(notional_usd),
                interval_seconds=22.0,
                active=False,
            )
            self._sessions[user_id] = session

        def _handle_transient_failure(outcome: str, message: str) -> tuple[str, str, bool]:
            session.consecutive_failures += 1
            if session.consecutive_failures >= self._max_consecutive_failures:
                session.active = False
                return outcome, f"Halted safely after {session.consecutive_failures} consecutive failures: {message}", False
            return outcome, f"{message} (retry {session.consecutive_failures}/{self._max_consecutive_failures})", True

        # 1. Fetch fresh live market candles
        try:
            feed = await self._market_fetcher(
                symbol=norm_symbol,
                timeframe=timeframe,
                limit=160,
                allow_demo_fallback=self._allow_demo_fallback,
            )
        except Exception as exc:
            return _handle_transient_failure("ERROR_MARKET", f"Market data fetch failed: {exc}")

        if not feed.candles or len(feed.candles) < 10:
            return _handle_transient_failure("ERROR_MARKET", feed.error or f"Live market data unavailable for {norm_symbol}.")
        if feed.is_stale and not self._allow_demo_fallback:
            return _handle_transient_failure("ERROR_MARKET_STALE", f"Market data for {norm_symbol} is stale.")

        latest_candle = feed.candles[-1]
        current_price = float(latest_candle.close)
        if current_price <= 0.0:
            return _handle_transient_failure("ERROR_MARKET", f"Invalid latest price for {norm_symbol}.")

        # 2. Check open positions SL/TP against fresh live price
        closed_events: list[str] = []
        db = self._session_factory()
        try:
            _, portfolio, risk = ensure_user_workspace(db, user_id)
            if risk.emergency_stop_active:
                session.active = False
                return "EMERGENCY_STOP", "Halted by Emergency Stop kill-switch.", False

            open_orders = (
                db.query(Order)
                .filter(Order.user_id == user_id, Order.status == "OPEN", Order.symbol == norm_symbol)
                .all()
            )
            for order in open_orders:
                hit_reason = evaluate_sl_tp_hit(
                    side=order.side,
                    current_price=current_price,
                    stop_loss=float(order.stop_loss),
                    take_profit=float(order.take_profit),
                )
                if hit_reason is not None:
                    settlement = settle_simulated_close(
                        side=order.side,
                        quantity=order.quantity,
                        entry_price=order.entry_price,
                        exit_price=Decimal(str(current_price)),
                        current_virtual_balance_usd=portfolio.virtual_balance_usd,
                    )
                    order.status = "CLOSED"
                    portfolio.virtual_balance_usd = settlement.new_virtual_balance_usd
                    db.add(
                        Trade(
                            id=str(uuid.uuid4()),
                            order_id=order.id,
                            user_id=user_id,
                            exit_price=Decimal(str(current_price)),
                            fee_usd=settlement.fee_usd,
                            slippage_usd=settlement.slippage_usd,
                            gross_pnl_usd=settlement.gross_pnl_usd,
                            net_pnl_usd=settlement.net_pnl_usd,
                            close_reason=hit_reason,
                        )
                    )
                    db.add(
                        Transaction(
                            id=str(uuid.uuid4()),
                            user_id=user_id,
                            portfolio_id=portfolio.id,
                            tx_type="ORDER_CLOSE",
                            amount_usd=settlement.net_pnl_usd,
                            balance_after_usd=settlement.new_virtual_balance_usd,
                            reference_id=order.id,
                        )
                    )
                    db.add(
                        AuditLog(
                            id=str(uuid.uuid4()),
                            user_id=user_id,
                            event_type="PAPER_AUTO_CLOSE",
                            severity="INFO",
                            message=f"Auto closed {order.side} {norm_symbol} ({hit_reason}) net PnL=${settlement.net_pnl_usd:.2f}",
                        )
                    )
                    closed_events.append(hit_reason)
            if closed_events:
                db.commit()
        finally:
            db.close()

        # 3. Compute technical indicators & run AI analysis
        tech = compute_full_snapshot(feed.candles)
        ai_provider = self._ai_provider_getter()
        try:
            ai_res = await ai_provider.analyze(
                symbol=norm_symbol,
                timeframe=timeframe,
                tech=tech,
                data_source=feed.data_source,
            )
        except AiServiceUnavailableError as exc:
            if exc.is_auth_error:
                session.active = False
                return "ERROR_AI_AUTH", f"Halted safely due to AI authorization error: {exc}", False
            return _handle_transient_failure("ERROR_AI", f"AI provider error: {exc}")
        except Exception as exc:
            return _handle_transient_failure("ERROR_AI", f"AI analysis error: {exc}")

        session.consecutive_failures = 0

        # Persist analysis record & validate signal
        db = self._session_factory()
        try:
            _, portfolio, risk = ensure_user_workspace(db, user_id)
            analysis_id = str(uuid.uuid4())
            db.add(
                AiAnalysis(
                    id=analysis_id,
                    user_id=user_id,
                    symbol=ai_res.symbol,
                    timeframe=ai_res.timeframe,
                    bias=ai_res.bias,
                    trend=ai_res.trend,
                    volatility_state=ai_res.volatility_state,
                    confidence_score=ai_res.confidence_score,
                    calibration_note=ai_res.calibration_note,
                    indicator_summary=ai_res.indicator_summary,
                    suggested_action=ai_res.suggested_action,
                    data_source=ai_res.data_source,
                )
            )
            db.commit()

            if ai_res.suggested_action == "HOLD_WAIT":
                suffix = f" (closed {', '.join(closed_events)})" if closed_events else ""
                return (
                    "CLOSED_" + closed_events[0] if closed_events else "HELD_WAIT",
                    f"WAIT signal on {norm_symbol}; no order executed.{suffix}",
                    True,
                )

            side = "BUY" if ai_res.suggested_action == "SIMULATE_BUY" else "SELL"
            open_orders_all = db.query(Order).filter(Order.user_id == user_id, Order.status == "OPEN").all()
            if any(o.symbol == norm_symbol for o in open_orders_all):
                suffix = f" (closed {', '.join(closed_events)})" if closed_events else ""
                return (
                    "CLOSED_" + closed_events[0] if closed_events else "SKIPPED_DUPLICATE",
                    f"Open virtual position already exists on {norm_symbol}; skipping duplicate.{suffix}",
                    True,
                )

            entry_p, sl, tp = build_trade_levels(ai_res.suggested_action, current_price, tech)
            existing_keys = {
                row[0] for row in db.query(Order.idempotency_key).filter(Order.user_id == user_id).all()
            }
            today_loss, consec_losses = compute_trade_risk_stats(db, user_id)
            idempotency_key = f"auto_{user_id[:8]}_{norm_symbol}_{latest_candle.timestamp_ms}_{side}"
            age_seconds = max(0, int((datetime.now(timezone.utc).timestamp() * 1000 - feed.updated_at_ms) / 1000))

            decision = evaluate_risk(
                RiskContext(
                    emergency_stop_active=risk.emergency_stop_active,
                    strategy_enabled=True,
                    data_age_seconds=age_seconds,
                    existing_idempotency_keys=existing_keys,
                    today_realized_loss_usd=today_loss,
                    max_daily_loss_usd=float(risk.max_daily_loss_usd),
                    requested_notional_usd=float(notional_usd),
                    max_position_size_usd=float(risk.max_position_size_usd),
                    open_positions_count=len(open_orders_all),
                    max_open_positions=risk.max_open_positions,
                    current_exposure_usd=sum(float(o.notional_usd) for o in open_orders_all),
                    virtual_balance_usd=float(portfolio.virtual_balance_usd),
                    max_exposure_pct=float(risk.max_exposure_pct),
                    consecutive_losses=consec_losses,
                    max_consecutive_losses=risk.max_consecutive_losses,
                    stop_loss=sl,
                    take_profit=tp,
                    idempotency_key=idempotency_key,
                    side=side,
                    entry_price=entry_p,
                )
            )
            if not decision.approved:
                db.add(
                    AuditLog(
                        id=str(uuid.uuid4()),
                        user_id=user_id,
                        event_type="PAPER_AUTO_RISK_BLOCKED",
                        severity="WARNING",
                        message=decision.reason,
                    )
                )
                db.commit()
                return "BLOCKED_RISK", decision.reason, True

            qty = Decimal(str(notional_usd / entry_p))
            order = Order(
                id=str(uuid.uuid4()),
                user_id=user_id,
                portfolio_id=portfolio.id,
                idempotency_key=idempotency_key,
                symbol=norm_symbol,
                side=side,
                notional_usd=Decimal(str(notional_usd)),
                quantity=qty,
                entry_price=Decimal(str(entry_p)),
                stop_loss=Decimal(str(sl)),
                take_profit=Decimal(str(tp)),
                status="OPEN",
                strategy_id="auto_ai_strategy",
                ai_analysis_id=analysis_id,
                is_simulated=True,
            )
            db.add(order)
            db.add(
                AuditLog(
                    id=str(uuid.uuid4()),
                    user_id=user_id,
                    event_type="PAPER_AUTO_ORDER_OPENED",
                    severity="INFO",
                    message=f"Auto simulated {side} {norm_symbol} @ {entry_p:.5f} (${notional_usd:.2f} virtual, SL={sl:.5f}, TP={tp:.5f})",
                )
            )
            db.commit()
            return f"EXECUTED_{side}", f"Executed virtual {side} {norm_symbol} @ {entry_p:.5f} (SL {sl:.5f}, TP {tp:.5f}).", True
        finally:
            db.close()
