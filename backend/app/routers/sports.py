import asyncio
from datetime import datetime, timezone
from decimal import Decimal
import uuid

from fastapi import APIRouter, Depends, HTTPException, WebSocket, WebSocketDisconnect
from sqlalchemy.orm import Session

from app.database import get_db
from app.deps import ensure_user_workspace, rate_limit_guard
from app.models import (
    AuditLog,
    SportMatch,
    SportOddsQuote,
    SportPrediction,
    SportsProviderConfig,
    Transaction,
    VirtualBet,
)
from app.schemas import (
    SportPredictRequest,
    SportPredictResponse,
    SportsFeedResponse,
    SportsPerformanceReportResponse,
    SportsProviderConfigUpdate,
    VirtualBetPlaceRequest,
    VirtualBetSettleRequest,
)
from app.services.sports_service import (
    VirtualBetRiskContext,
    compute_bet_settlement,
    evaluate_match_prediction,
    fetch_authorized_sports_feed,
    summarize_virtual_bet_performance,
    validate_virtual_bet_risk,
)

router = APIRouter(prefix="/api/v1/sports", tags=["sports"])


@router.get("/matches", response_model=SportsFeedResponse)
async def list_sports_matches(
    sport: str = "FOOTBALL",
    providers: str = "ESPN_PUBLIC,THE_ODDS_API",
    _user_id: str = Depends(rate_limit_guard),
) -> SportsFeedResponse:
    provider_set = {p.strip() for p in providers.split(",") if p.strip()}
    return await fetch_authorized_sports_feed(sport.upper(), provider_set)


@router.get("/matches/{match_id}")
async def get_match_detail(
    match_id: str,
    sport: str = "FOOTBALL",
    _user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    feed = await fetch_authorized_sports_feed(sport.upper())
    live_match = next((m for m in feed.matches if m.id == match_id), None)
    if live_match is not None:
        return {"match": live_match.model_dump(), "source": "live_authorized_feed"}

    stored = db.get(SportMatch, match_id)
    if stored is None:
        raise HTTPException(status_code=404, detail="Match not found in live feed or archive")
    return {
        "match": {
            "id": stored.id,
            "sport_code": stored.sport_code,
            "league": stored.league,
            "home_team": stored.home_team_name,
            "away_team": stored.away_team_name,
            "status": stored.status,
            "home_score": stored.home_score,
            "away_score": stored.away_score,
            "clock_or_period": stored.clock_or_period,
            "live_stats": stored.stats_json,
            "historical": stored.historical_json,
            "data_source": stored.data_source,
        },
        "source": "database_cache",
    }


@router.get("/odds/{match_id}")
async def get_match_odds_comparison(
    match_id: str,
    sport: str = "FOOTBALL",
    _user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    feed = await fetch_authorized_sports_feed(sport.upper())
    live_match = next((m for m in feed.matches if m.id == match_id), None)
    if live_match is not None:
        return {
            "match_id": match_id,
            "quotes": [q.model_dump() for q in live_match.odds_quotes],
            "is_live_available": True,
        }
    rows = db.query(SportOddsQuote).filter(SportOddsQuote.match_id == match_id).all()
    return {
        "match_id": match_id,
        "quotes": [
            {
                "provider_name": r.provider_name,
                "market": r.market,
                "outcome_label": r.outcome_label,
                "decimal_odds": float(r.decimal_odds),
                "implied_prob_pct": float(r.implied_prob_pct),
                "previous_odds": float(r.previous_odds) if r.previous_odds else None,
            }
            for r in rows
        ],
        "is_live_available": False,
    }


@router.post("/predict", response_model=SportPredictResponse)
def predict_match_outcome(
    payload: SportPredictRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> SportPredictResponse:
    ensure_user_workspace(db, user_id)
    pred_id = str(uuid.uuid4())
    report = evaluate_match_prediction(
        match=payload.match,
        prediction_id=pred_id,
        supports_draw=payload.supports_draw,
    )

    db.add(
        SportPrediction(
            id=pred_id,
            user_id=user_id,
            match_id=report.match_id,
            match_title=report.match_title,
            sport_code=report.sport_code,
            sufficiency=report.sufficiency,
            predicted_outcome=report.predicted_outcome,
            home_prob_pct=Decimal(str(report.home_prob_pct)),
            draw_prob_pct=Decimal(str(report.draw_prob_pct)),
            away_prob_pct=Decimal(str(report.away_prob_pct)),
            model_confidence_pct=report.model_confidence_pct,
            uncertainty_pct=Decimal(str(report.uncertainty_pct)),
            value_summary=report.value_summary,
            reasoning_json=report.reasoning,
            uncertainty_note=report.uncertainty_note,
            data_source=report.data_source,
        )
    )
    db.commit()
    return report


@router.get("/virtual-bets")
def list_virtual_bets(
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> list[dict]:
    bets = (
        db.query(VirtualBet)
        .filter(VirtualBet.user_id == user_id)
        .order_by(VirtualBet.placed_at.desc())
        .limit(100)
        .all()
    )
    return [
        {
            "id": b.id,
            "match_id": b.match_id,
            "match_title": b.match_title,
            "sport_code": b.sport_code,
            "market": b.market,
            "selected_outcome": b.selected_outcome,
            "odds_provider": b.odds_provider,
            "odds_decimal": float(b.odds_decimal),
            "stake_usd": float(b.stake_usd),
            "potential_return_usd": float(b.potential_return_usd),
            "status": b.status,
            "settled_pnl_usd": float(b.settled_pnl_usd),
            "is_simulated": b.is_simulated,
            "placed_at": b.placed_at.isoformat(),
        }
        for b in bets
    ]


@router.post("/virtual-bets")
def place_virtual_bet(
    payload: VirtualBetPlaceRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    _, portfolio, risk = ensure_user_workspace(db, user_id)
    cfg = db.get(SportsProviderConfig, user_id)
    all_bets = db.query(VirtualBet).filter(VirtualBet.user_id == user_id).all()
    today_start = datetime.now(timezone.utc).replace(hour=0, minute=0, second=0, microsecond=0)
    today_loss = sum(
        abs(float(b.settled_pnl_usd))
        for b in all_bets
        if b.status == "LOST"
        and b.settled_at is not None
        and (b.settled_at if b.settled_at.tzinfo is not None else b.settled_at.replace(tzinfo=timezone.utc)) >= today_start
    )

    approved, reason = validate_virtual_bet_risk(
        VirtualBetRiskContext(
            emergency_stop_active=risk.emergency_stop_active,
            stake_usd=payload.stake_usd,
            odds_decimal=payload.odds_decimal,
            virtual_balance_usd=float(portfolio.virtual_balance_usd),
            max_bet_stake_usd=float(cfg.max_bet_stake_usd) if cfg else 250.0,
            open_bets_count=sum(1 for b in all_bets if b.status == "OPEN"),
            max_open_virtual_bets=cfg.max_open_virtual_bets if cfg else 6,
            today_loss_usd=today_loss,
            max_daily_loss_usd=float(cfg.max_sports_daily_loss_usd) if cfg else 500.0,
            idempotency_key=payload.idempotency_key,
            existing_keys={b.idempotency_key for b in all_bets},
            sufficiency=payload.sufficiency,
        )
    )
    if not approved:
        db.add(
            AuditLog(
                id=str(uuid.uuid4()),
                user_id=user_id,
                event_type="SPORTS_RISK_BLOCKED",
                severity="WARNING",
                message=reason,
            )
        )
        db.commit()
        raise HTTPException(status_code=400, detail=reason)

    bet_id = str(uuid.uuid4())
    stake_dec = Decimal(str(round(payload.stake_usd, 4)))
    potential_return = Decimal(str(round(payload.stake_usd * payload.odds_decimal, 4)))
    new_balance = portfolio.virtual_balance_usd - stake_dec
    portfolio.virtual_balance_usd = new_balance

    bet = VirtualBet(
        id=bet_id,
        user_id=user_id,
        portfolio_id=portfolio.id,
        idempotency_key=payload.idempotency_key,
        match_id=payload.match_id,
        match_title=payload.match_title,
        sport_code=payload.sport_code,
        market=payload.market,
        selected_outcome=payload.selected_outcome,
        odds_provider=payload.odds_provider,
        odds_decimal=Decimal(str(payload.odds_decimal)),
        stake_usd=stake_dec,
        potential_return_usd=potential_return,
        predicted_prob_pct=Decimal(str(payload.predicted_prob_pct)),
        prediction_id=payload.prediction_id,
        status="OPEN",
        is_simulated=True,
    )
    db.add(bet)
    db.add(
        Transaction(
            id=str(uuid.uuid4()),
            user_id=user_id,
            portfolio_id=portfolio.id,
            tx_type="SPORTS_BET_OPEN",
            amount_usd=-stake_dec,
            balance_after_usd=new_balance,
            reference_id=bet_id,
        )
    )
    db.commit()
    return {
        "bet_id": bet_id,
        "status": "OPEN",
        "virtual_balance_usd": float(new_balance),
        "is_simulated": True,
    }


@router.post("/virtual-bets/{bet_id}/settle")
def settle_virtual_bet(
    bet_id: str,
    payload: VirtualBetSettleRequest,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    _, portfolio, _ = ensure_user_workspace(db, user_id)
    bet = db.query(VirtualBet).filter(VirtualBet.id == bet_id, VirtualBet.user_id == user_id).first()
    if bet is None:
        raise HTTPException(status_code=404, detail="Virtual bet not found")
    if bet.status != "OPEN":
        raise HTTPException(status_code=400, detail=f"Virtual bet already settled as {bet.status}")

    credit, net_pnl = compute_bet_settlement(
        stake_usd=float(bet.stake_usd),
        odds_decimal=float(bet.odds_decimal),
        outcome_status=payload.outcome_status,
    )
    credit_dec = Decimal(str(credit))
    new_balance = portfolio.virtual_balance_usd + credit_dec
    portfolio.virtual_balance_usd = new_balance

    bet.status = payload.outcome_status
    bet.settled_pnl_usd = Decimal(str(net_pnl))
    bet.settled_at = datetime.now(timezone.utc)

    tx_type = {
        "WON": "SPORTS_BET_WIN",
        "VOID": "SPORTS_BET_VOID",
        "LOST": "SPORTS_BET_LOSS",
    }[payload.outcome_status]
    db.add(
        Transaction(
            id=str(uuid.uuid4()),
            user_id=user_id,
            portfolio_id=portfolio.id,
            tx_type=tx_type,
            amount_usd=credit_dec,
            balance_after_usd=new_balance,
            reference_id=bet.id,
        )
    )
    db.commit()
    return {
        "bet_id": bet.id,
        "status": bet.status,
        "settled_pnl_usd": net_pnl,
        "virtual_balance_usd": float(new_balance),
    }


@router.get("/reports", response_model=SportsPerformanceReportResponse)
def get_virtual_betting_reports(
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> SportsPerformanceReportResponse:
    bets = db.query(VirtualBet).filter(VirtualBet.user_id == user_id).all()
    rows = [
        {
            "status": b.status,
            "stake_usd": float(b.stake_usd),
            "settled_pnl_usd": float(b.settled_pnl_usd),
            "settled_at": b.settled_at,
        }
        for b in bets
    ]
    return summarize_virtual_bet_performance(rows)


@router.get("/providers")
def get_sports_provider_config(
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    ensure_user_workspace(db, user_id)
    cfg = db.get(SportsProviderConfig, user_id)
    return {
        "supported_platforms": [
            {"id": "ESPN_PUBLIC", "name": "ESPN Public Scoreboard & Pickcenter", "requires_key": False},
            {"id": "THE_ODDS_API", "name": "The Odds API (Multi-Bookmaker)", "requires_key": True},
            {"id": "API_SPORTS", "name": "API-Sports", "requires_key": True},
        ],
        "selected_providers": cfg.selected_providers_json if cfg else ["ESPN_PUBLIC", "THE_ODDS_API"],
        "preferred_sports": cfg.preferred_sports_json if cfg else ["FOOTBALL", "CRICKET", "TENNIS", "BASKETBALL", "OTHER"],
        "max_bet_stake_usd": float(cfg.max_bet_stake_usd) if cfg else 250.0,
        "max_open_virtual_bets": cfg.max_open_virtual_bets if cfg else 6,
        "max_sports_daily_loss_usd": float(cfg.max_sports_daily_loss_usd) if cfg else 500.0,
        "live_auto_refresh": cfg.live_auto_refresh if cfg else True,
    }


@router.put("/providers")
def update_sports_provider_config(
    payload: SportsProviderConfigUpdate,
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> dict:
    ensure_user_workspace(db, user_id)
    cfg = db.get(SportsProviderConfig, user_id)
    if cfg is None:
        cfg = SportsProviderConfig(user_id=user_id)
        db.add(cfg)
    cfg.selected_providers_json = payload.selected_providers
    cfg.preferred_sports_json = payload.preferred_sports
    cfg.max_bet_stake_usd = Decimal(str(payload.max_bet_stake_usd))
    cfg.max_open_virtual_bets = payload.max_open_virtual_bets
    cfg.max_sports_daily_loss_usd = Decimal(str(payload.max_sports_daily_loss_usd))
    cfg.live_auto_refresh = payload.live_auto_refresh
    db.commit()
    return {"status": "updated", "selected_providers": cfg.selected_providers_json}


async def sports_realtime_websocket(websocket: WebSocket, sport: str = "FOOTBALL") -> None:
    await websocket.accept()
    try:
        while True:
            feed = await fetch_authorized_sports_feed(sport.upper())
            await websocket.send_json(
                {
                    "type": "sports_feed_update",
                    "sport_code": feed.sport_code,
                    "is_live_available": feed.is_live_available,
                    "status_message": feed.status_message,
                    "matches_count": len(feed.matches),
                    "matches": [m.model_dump() for m in feed.matches[:10]],
                    "timestamp_utc": datetime.now(timezone.utc).isoformat(),
                }
            )
            await asyncio.sleep(20.0)
    except WebSocketDisconnect:
        return
