from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
import math
from typing import Iterable

MAX_ALLOWED_PROB_PCT = 86.0
MIN_OUTCOME_PROB_PCT = 4.0
VALUE_EDGE_THRESHOLD_PCT = 3.0


def round1(val: float) -> float:
    return round(val * 10.0) / 10.0


@dataclass(frozen=True)
class TeamMetricsInput:
    team_name: str
    wins: int = 0
    draws: int = 0
    losses: int = 0
    recent_form: str = ""
    avg_scored: float = 0.0
    avg_conceded: float = 0.0


@dataclass(frozen=True)
class OddsQuoteInput:
    provider_name: str
    market: str
    outcome_label: str
    decimal_odds: float
    implied_prob_pct: float
    previous_odds: float | None = None


@dataclass(frozen=True)
class MatchInput:
    id: str
    sport_code: str
    league: str
    home_team: str
    away_team: str
    status: str
    home_score: str = ""
    away_score: str = ""
    clock_or_period: str = ""
    home_metrics: TeamMetricsInput | None = None
    away_metrics: TeamMetricsInput | None = None
    live_stats: dict = field(default_factory=dict)
    historical: dict = field(default_factory=dict)
    odds_quotes: list[OddsQuoteInput] = field(default_factory=list)
    data_source: str = "ESPN Public Feed"
    is_live_available: bool = True
    unavailable_reason: str | None = None


@dataclass(frozen=True)
class OutcomeProbResult:
    outcome_label: str
    model_prob_pct: float
    market_implied_prob_pct: float | None
    edge_pct: float | None
    best_odds_decimal: float | None
    best_provider: str | None
    is_value_edge: bool


@dataclass(frozen=True)
class PredictionResult:
    prediction_id: str
    match_id: str
    match_title: str
    sport_code: str
    sufficiency: str
    predicted_outcome: str
    outcomes: list[OutcomeProbResult]
    home_prob_pct: float
    draw_prob_pct: float
    away_prob_pct: float
    model_confidence_pct: int
    uncertainty_pct: float
    value_summary: str
    reasoning: list[str]
    uncertainty_note: str
    data_source: str


def compute_team_strength(metrics: TeamMetricsInput | None, is_home: bool) -> float:
    if metrics is None:
        return 0.56 if is_home else 0.45
    played = max(1, metrics.wins + metrics.draws + metrics.losses)
    win_rate = (metrics.wins + 0.45 * metrics.draws) / float(played)
    if metrics.recent_form:
        pts = sum(1.0 if ch == "W" else 0.45 if ch == "D" else 0.0 for ch in metrics.recent_form.upper())
        form_score = pts / float(len(metrics.recent_form))
    else:
        form_score = win_rate
    scoring_diff = max(-0.4, min(0.4, (metrics.avg_scored - metrics.avg_conceded) * 0.12))
    home_adv = 0.14 if is_home else 0.0
    return (win_rate * 0.55 + form_score * 0.45) + scoring_diff + home_adv


def evaluate_match_prediction_core(
    match: MatchInput,
    prediction_id: str,
    supports_draw: bool | None = None,
) -> PredictionResult:
    if supports_draw is None:
        supports_draw = match.sport_code == "FOOTBALL"

    has_home = match.home_metrics is not None and (
        (match.home_metrics.wins + match.home_metrics.draws + match.home_metrics.losses) >= 3
        or len(match.home_metrics.recent_form) >= 3
    )
    has_away = match.away_metrics is not None and (
        (match.away_metrics.wins + match.away_metrics.draws + match.away_metrics.losses) >= 3
        or len(match.away_metrics.recent_form) >= 3
    )
    has_live = match.status == "LIVE" and (bool(match.live_stats) or bool(match.home_score.strip()))
    has_odds = len(match.odds_quotes) > 0

    if not match.is_live_available or (not has_home and not has_away and not has_odds and not has_live):
        return PredictionResult(
            prediction_id=prediction_id,
            match_id=match.id,
            match_title=f"{match.home_team} vs {match.away_team}",
            sport_code=match.sport_code,
            sufficiency="INSUFFICIENT_DATA",
            predicted_outcome="Insufficient Data",
            outcomes=[],
            home_prob_pct=0.0,
            draw_prob_pct=0.0,
            away_prob_pct=0.0,
            model_confidence_pct=18,
            uncertainty_pct=82.0,
            value_summary="Insufficient Data: Verified team form, stats, or authorized odds unavailable.",
            reasoning=[
                match.unavailable_reason
                or "Authorized sports feed returned incomplete form, statistics, and odds.",
                "Nexus AI will not fabricate match statistics or guarantee outcomes without verified inputs.",
            ],
            uncertainty_note="Insufficient Data — await confirmed lineups, form, or authorized market odds.",
            data_source=match.data_source,
        )

    home_strength = compute_team_strength(match.home_metrics, is_home=True)
    away_strength = compute_team_strength(match.away_metrics, is_home=False)

    live_adj = 0.0
    if match.status == "LIVE":
        try:
            h_s = float(match.home_score.split("/")[0].split("-")[0])
            a_s = float(match.away_score.split("/")[0].split("-")[0])
            momentum = float(match.live_stats.get("momentum_home_minus_away", 0))
            live_adj = (h_s - a_s) * 0.28 + momentum / 180.0
        except (ValueError, AttributeError):
            live_adj = 0.0

    diff = max(-1.75, min(1.75, home_strength - away_strength + live_adj))
    home_share = 1.0 / (1.0 + math.exp(-diff * 1.45))

    if supports_draw:
        closeness = 1.0 - min(1.0, abs(diff) / 1.8)
        draw_raw = max(0.16, min(0.34, 0.21 + closeness * 0.11))
        rem = 1.0 - draw_raw
        raw_home = rem * home_share
        raw_draw = draw_raw
        raw_away = rem * (1.0 - home_share)
    else:
        raw_home = home_share
        raw_draw = 0.0
        raw_away = 1.0 - home_share

    home_pct = max(MIN_OUTCOME_PROB_PCT, min(MAX_ALLOWED_PROB_PCT, raw_home * 100.0))
    draw_pct = max(8.0, min(38.0, raw_draw * 100.0)) if supports_draw else 0.0
    away_pct = max(MIN_OUTCOME_PROB_PCT, min(MAX_ALLOWED_PROB_PCT, raw_away * 100.0))
    total = home_pct + draw_pct + away_pct
    home_pct = round1(home_pct / total * 100.0)
    draw_pct = round1(draw_pct / total * 100.0) if supports_draw else 0.0
    away_pct = round1(100.0 - home_pct - draw_pct)

    # Strictly enforce < 90% invariant after rounding
    if home_pct >= 90.0:
        home_pct = 86.0
        away_pct = round1(100.0 - home_pct - draw_pct)
    if away_pct >= 90.0:
        away_pct = 86.0
        home_pct = round1(100.0 - away_pct - draw_pct)

    def best_quote(label: str, alt: str) -> OddsQuoteInput | None:
        matches = [
            q
            for q in match.odds_quotes
            if q.outcome_label.lower() == label.lower()
            or label.lower() in q.outcome_label.lower()
            or q.outcome_label.lower() == alt.lower()
        ]
        return max(matches, key=lambda q: q.decimal_odds) if matches else None

    def make_outcome(label: str, prob_pct: float, quote: OddsQuoteInput | None) -> OutcomeProbResult:
        implied = round1(quote.implied_prob_pct) if quote else None
        edge = round1(prob_pct - implied) if implied is not None else None
        return OutcomeProbResult(
            outcome_label=label,
            model_prob_pct=prob_pct,
            market_implied_prob_pct=implied,
            edge_pct=edge,
            best_odds_decimal=quote.decimal_odds if quote else None,
            best_provider=quote.provider_name if quote else None,
            is_value_edge=edge is not None and edge >= VALUE_EDGE_THRESHOLD_PCT,
        )

    outcomes = [make_outcome(f"{match.home_team} Win", home_pct, best_quote(match.home_team, "HOME"))]
    if supports_draw:
        outcomes.append(make_outcome("Draw", draw_pct, best_quote("Draw", "DRAW")))
    outcomes.append(make_outcome(f"{match.away_team} Win", away_pct, best_quote(match.away_team, "AWAY")))

    best_value = max((o for o in outcomes if o.is_value_edge), key=lambda o: o.edge_pct or 0.0, default=None)
    top_outcome = max(outcomes, key=lambda o: o.model_prob_pct)

    completeness = 32
    if has_home:
        completeness += 14
    if has_away:
        completeness += 14
    if has_odds:
        completeness += 12
    if match.historical.get("head_to_head_summary"):
        completeness += 6
    if match.historical.get("injuries_and_lineups"):
        completeness += 6
    if has_live:
        completeness += 4
    model_confidence = max(30, min(84, completeness))
    uncertainty_pct = round1(max(16.0, min(70.0, 100.0 - model_confidence)))

    reasoning: list[str] = []
    if match.home_metrics and match.away_metrics:
        reasoning.append(
            f"{match.home_team} ({match.home_metrics.wins}W-{match.home_metrics.draws}D-{match.home_metrics.losses}L, "
            f"form {match.home_metrics.recent_form or 'N/A'}) vs {match.away_team} "
            f"({match.away_metrics.wins}W-{match.away_metrics.draws}D-{match.away_metrics.losses}L, "
            f"form {match.away_metrics.recent_form or 'N/A'})."
        )
    if match.status == "LIVE":
        reasoning.append(f"Live score {match.home_score}-{match.away_score} ({match.clock_or_period}).")
    if best_value:
        reasoning.append(
            f"Value candidate: {best_value.outcome_label} model {best_value.model_prob_pct:.1f}% vs market implied "
            f"{best_value.market_implied_prob_pct:.1f}% @ {best_value.best_odds_decimal:.2f} ({best_value.best_provider})."
        )
    elif has_odds:
        reasoning.append("No >= +3.0% positive edge identified against authorized bookmaker odds.")
    else:
        reasoning.append("No authorized odds quotes available for implied probability comparison.")

    value_summary = (
        f"Value candidate: {best_value.outcome_label} (+{best_value.edge_pct:.1f}% edge @ "
        f"{best_value.best_odds_decimal:.2f} via {best_value.best_provider})"
        if best_value
        else ("Market odds fairly priced vs quantitative estimate." if has_odds else "Odds comparison unavailable.")
    )

    return PredictionResult(
        prediction_id=prediction_id,
        match_id=match.id,
        match_title=f"{match.home_team} vs {match.away_team}",
        sport_code=match.sport_code,
        sufficiency="SUFFICIENT",
        predicted_outcome=top_outcome.outcome_label,
        outcomes=outcomes,
        home_prob_pct=home_pct,
        draw_prob_pct=draw_pct,
        away_prob_pct=away_pct,
        model_confidence_pct=model_confidence,
        uncertainty_pct=uncertainty_pct,
        value_summary=value_summary,
        reasoning=reasoning,
        uncertainty_note=(
            f"Variance {uncertainty_pct:.1f}%: sports outcomes include upset, lineup, and referee variance. Never guaranteed."
        ),
        data_source=match.data_source,
    )


@dataclass(frozen=True)
class VirtualBetRiskContext:
    emergency_stop_active: bool
    stake_usd: float
    odds_decimal: float
    virtual_balance_usd: float
    max_bet_stake_usd: float
    open_bets_count: int
    max_open_virtual_bets: int
    today_loss_usd: float
    max_daily_loss_usd: float
    idempotency_key: str
    existing_keys: set[str]
    sufficiency: str


def validate_virtual_bet_risk(ctx: VirtualBetRiskContext) -> tuple[bool, str]:
    if ctx.emergency_stop_active:
        return False, "Emergency Kill-Switch active. Virtual betting simulation is halted."
    if ctx.stake_usd <= 0.0:
        return False, "Virtual stake must exceed $0.00."
    if ctx.odds_decimal <= 1.01 or ctx.odds_decimal > 1000.0:
        return False, "Decimal odds must be between 1.02 and 1000.00."
    if ctx.stake_usd > ctx.virtual_balance_usd:
        return False, f"Insufficient Virtual USD balance (${ctx.virtual_balance_usd:.2f})."
    if ctx.stake_usd > ctx.max_bet_stake_usd:
        return False, f"Stake ${ctx.stake_usd:.2f} exceeds bankroll cap (${ctx.max_bet_stake_usd:.2f})."
    if ctx.open_bets_count >= ctx.max_open_virtual_bets:
        return False, f"Maximum open virtual bets ({ctx.max_open_virtual_bets}) reached."
    if ctx.today_loss_usd >= ctx.max_daily_loss_usd:
        return False, f"Daily virtual sports loss limit (${ctx.max_daily_loss_usd:.2f}) reached."
    if ctx.idempotency_key in ctx.existing_keys:
        return False, "Duplicate virtual bet idempotency key."
    if ctx.sufficiency == "INSUFFICIENT_DATA":
        return False, "Blocked: Match marked Insufficient Data for risk-disciplined simulation."
    return True, "Approved"


def compute_bet_settlement(stake_usd: float, odds_decimal: float, outcome_status: str) -> tuple[float, float]:
    """Returns (credit_to_virtual_balance, net_pnl_usd)."""
    if outcome_status == "WON":
        payout = round(stake_usd * odds_decimal, 4)
        return payout, round(payout - stake_usd, 4)
    if outcome_status == "VOID":
        return round(stake_usd, 4), 0.0
    return 0.0, round(-stake_usd, 4)


@dataclass(frozen=True)
class PeriodPerfResult:
    period_label: str
    total_bets: int
    won_count: int
    lost_count: int
    void_count: int
    total_staked_usd: float
    net_pnl_usd: float
    roi_pct: float
    win_rate_pct: float


@dataclass(frozen=True)
class PerformanceSummaryResult:
    open_bets_count: int
    open_exposure_usd: float
    daily: PeriodPerfResult
    weekly: PeriodPerfResult
    monthly: PeriodPerfResult
    all_time_net_pnl_usd: float
    all_time_win_rate_pct: float


def summarize_virtual_bet_performance_core(
    bets: Iterable[dict],
    now_utc: datetime | None = None,
) -> PerformanceSummaryResult:
    now = now_utc or datetime.now(timezone.utc)
    bet_list = list(bets)
    open_bets = [b for b in bet_list if b.get("status") == "OPEN"]
    settled = [b for b in bet_list if b.get("status") in {"WON", "LOST", "VOID"}]

    def _as_utc(dt: datetime | None) -> datetime | None:
        if dt is None:
            return None
        return dt if dt.tzinfo is not None else dt.replace(tzinfo=timezone.utc)

    def bucket(label: str, since: datetime) -> PeriodPerfResult:
        rows = [
            b for b in settled
            if (settled_dt := _as_utc(b.get("settled_at"))) is not None and settled_dt >= since
        ]
        won = sum(1 for b in rows if b["status"] == "WON")
        lost = sum(1 for b in rows if b["status"] == "LOST")
        voided = sum(1 for b in rows if b["status"] == "VOID")
        staked = sum(float(b["stake_usd"]) for b in rows)
        net = sum(float(b["settled_pnl_usd"]) for b in rows)
        decided = won + lost
        return PeriodPerfResult(
            period_label=label,
            total_bets=len(rows),
            won_count=won,
            lost_count=lost,
            void_count=voided,
            total_staked_usd=round(staked, 2),
            net_pnl_usd=round(net, 2),
            roi_pct=round((net / staked) * 100.0, 2) if staked > 0 else 0.0,
            win_rate_pct=round((won / decided) * 100.0, 2) if decided > 0 else 0.0,
        )

    won_all = sum(1 for b in settled if b["status"] == "WON")
    decided_all = sum(1 for b in settled if b["status"] in {"WON", "LOST"})
    return PerformanceSummaryResult(
        open_bets_count=len(open_bets),
        open_exposure_usd=round(sum(float(b["stake_usd"]) for b in open_bets), 2),
        daily=bucket("Daily (24h)", now - timedelta(days=1)),
        weekly=bucket("Weekly (7d)", now - timedelta(days=7)),
        monthly=bucket("Monthly (30d)", now - timedelta(days=30)),
        all_time_net_pnl_usd=round(sum(float(b["settled_pnl_usd"]) for b in settled), 2),
        all_time_win_rate_pct=round((won_all / decided_all) * 100.0, 2) if decided_all > 0 else 0.0,
    )
