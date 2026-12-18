from __future__ import annotations

from datetime import datetime
import logging
from typing import Iterable

import httpx

from app.config import get_settings
from app.schemas import (
    OutcomeProbabilityDto,
    PeriodPerformanceDto,
    SportMatchDto,
    SportOddsQuoteDto,
    SportPredictResponse,
    SportsFeedResponse,
    SportsPerformanceReportResponse,
    TeamStandingFormDto,
)
from app.services.sports_analytics import (
    MatchInput,
    OddsQuoteInput,
    TeamMetricsInput,
    VirtualBetRiskContext,
    compute_bet_settlement,
    evaluate_match_prediction_core,
    round1,
    summarize_virtual_bet_performance_core,
    validate_virtual_bet_risk,
)

logger = logging.getLogger(__name__)

_previous_odds_cache: dict[str, float] = {}

_ESPN_SPORT_PATHS: dict[str, list[tuple[str, str]]] = {
    "FOOTBALL": [
        ("English Premier League", "soccer/eng.1"),
        ("UEFA Champions League", "soccer/uefa.champions"),
        ("La Liga", "soccer/esp.1"),
    ],
    "CRICKET": [
        ("International Cricket", "cricket/8676"),
        ("IPL / T20 Cricket", "cricket/8048"),
    ],
    "TENNIS": [
        ("ATP Tour", "tennis/atp"),
        ("WTA Tour", "tennis/wta"),
    ],
    "BASKETBALL": [
        ("NBA", "basketball/nba"),
        ("WNBA", "basketball/wnba"),
    ],
    "OTHER": [
        ("NHL", "hockey/nhl"),
        ("MLB", "baseball/mlb"),
        ("UFC", "mma/ufc"),
    ],
}

_ODDS_API_SPORT_KEYS: dict[str, list[str]] = {
    "FOOTBALL": ["soccer_epl", "soccer_uefa_champs_league"],
    "CRICKET": ["cricket_odi", "cricket_international_t20"],
    "TENNIS": ["tennis_atp_french_open"],
    "BASKETBALL": ["basketball_nba"],
    "OTHER": ["icehockey_nhl", "baseball_mlb"],
}


def _american_to_decimal(american: float) -> float | None:
    if american >= 100:
        return 1.0 + american / 100.0
    if american <= -100:
        return 1.0 + 100.0 / abs(american)
    return None


def evaluate_match_prediction(
    match: SportMatchDto,
    prediction_id: str,
    supports_draw: bool | None = None,
) -> SportPredictResponse:
    core_match = MatchInput(
        id=match.id,
        sport_code=match.sport_code,
        league=match.league,
        home_team=match.home_team,
        away_team=match.away_team,
        status=match.status,
        home_score=match.home_score,
        away_score=match.away_score,
        clock_or_period=match.clock_or_period,
        home_metrics=(
            TeamMetricsInput(
                team_name=match.home_metrics.team_name,
                wins=match.home_metrics.wins,
                draws=match.home_metrics.draws,
                losses=match.home_metrics.losses,
                recent_form=match.home_metrics.recent_form,
                avg_scored=match.home_metrics.avg_scored,
                avg_conceded=match.home_metrics.avg_conceded,
            )
            if match.home_metrics
            else None
        ),
        away_metrics=(
            TeamMetricsInput(
                team_name=match.away_metrics.team_name,
                wins=match.away_metrics.wins,
                draws=match.away_metrics.draws,
                losses=match.away_metrics.losses,
                recent_form=match.away_metrics.recent_form,
                avg_scored=match.away_metrics.avg_scored,
                avg_conceded=match.away_metrics.avg_conceded,
            )
            if match.away_metrics
            else None
        ),
        live_stats=match.live_stats,
        historical=match.historical,
        odds_quotes=[
            OddsQuoteInput(
                provider_name=q.provider_name,
                market=q.market,
                outcome_label=q.outcome_label,
                decimal_odds=q.decimal_odds,
                implied_prob_pct=q.implied_prob_pct,
                previous_odds=q.previous_odds,
            )
            for q in match.odds_quotes
        ],
        data_source=match.data_source,
        is_live_available=match.is_live_available,
        unavailable_reason=match.unavailable_reason,
    )
    res = evaluate_match_prediction_core(core_match, prediction_id=prediction_id, supports_draw=supports_draw)
    return SportPredictResponse(
        prediction_id=res.prediction_id,
        match_id=res.match_id,
        match_title=res.match_title,
        sport_code=res.sport_code,
        sufficiency=res.sufficiency,  # type: ignore[arg-type]
        predicted_outcome=res.predicted_outcome,
        outcomes=[OutcomeProbabilityDto(**o.__dict__) for o in res.outcomes],
        home_prob_pct=res.home_prob_pct,
        draw_prob_pct=res.draw_prob_pct,
        away_prob_pct=res.away_prob_pct,
        model_confidence_pct=res.model_confidence_pct,
        uncertainty_pct=res.uncertainty_pct,
        value_summary=res.value_summary,
        reasoning=res.reasoning,
        uncertainty_note=res.uncertainty_note,
        data_source=res.data_source,
    )


def summarize_virtual_bet_performance(
    bets: Iterable[dict],
    now_utc: datetime | None = None,
) -> SportsPerformanceReportResponse:
    res = summarize_virtual_bet_performance_core(bets, now_utc=now_utc)
    return SportsPerformanceReportResponse(
        open_bets_count=res.open_bets_count,
        open_exposure_usd=res.open_exposure_usd,
        daily=PeriodPerformanceDto(**res.daily.__dict__),
        weekly=PeriodPerformanceDto(**res.weekly.__dict__),
        monthly=PeriodPerformanceDto(**res.monthly.__dict__),
        all_time_net_pnl_usd=res.all_time_net_pnl_usd,
        all_time_win_rate_pct=res.all_time_win_rate_pct,
        simulation_disclaimer="Simulated virtual betting performance only. Zero real-money wagering.",
    )


async def fetch_authorized_sports_feed(sport_code: str, providers: set[str] | None = None) -> SportsFeedResponse:
    settings = get_settings()
    active_providers = providers or {"ESPN_PUBLIC", "THE_ODDS_API"}
    paths = _ESPN_SPORT_PATHS.get(sport_code.upper(), _ESPN_SPORT_PATHS["FOOTBALL"])
    matches: list[SportMatchDto] = []
    standings_rows: list[str] = []
    any_http_ok = False
    last_err: str | None = None

    odds_by_title: dict[str, list[SportOddsQuoteDto]] = {}
    if "THE_ODDS_API" in active_providers and settings.the_odds_api_key.strip():
        odds_by_title = await _fetch_the_odds_api(sport_code.upper(), settings.the_odds_api_key.strip())

    async with httpx.AsyncClient(timeout=10.0) as client:
        for league_name, path in paths:
            try:
                resp = await client.get(f"{settings.sports_feed_base}/{path}/scoreboard")
                if resp.status_code != 200:
                    last_err = f"HTTP {resp.status_code}"
                    continue
                any_http_ok = True
                data = resp.json()
                for ev in data.get("events", [])[:12]:
                    parsed = _parse_espn_event(ev, sport_code.upper(), league_name, odds_by_title)
                    if parsed is not None:
                        matches.append(parsed)
                if not standings_rows and matches:
                    standings_rows = _extract_standings_from_matches(matches)
            except Exception as exc:  # noqa: BLE001
                logger.warning("Sports feed request failed for %s: %s", path, exc)
                last_err = str(exc)

    if not matches:
        return SportsFeedResponse(
            sport_code=sport_code.upper(),
            is_live_available=False,
            status_message=(
                f"Live data unavailable ({last_err or 'no active fixtures returned'}). Zero synthetic matches fabricated."
                if not any_http_ok
                else f"No live or upcoming {sport_code} events currently scheduled on authorized feeds."
            ),
            matches=[],
            standings_rows=[],
        )

    return SportsFeedResponse(
        sport_code=sport_code.upper(),
        is_live_available=True,
        status_message=f"Authorized live feed active ({len(matches)} fixtures).",
        matches=matches,
        standings_rows=standings_rows,
    )


async def _fetch_the_odds_api(sport_code: str, api_key: str) -> dict[str, list[SportOddsQuoteDto]]:
    out: dict[str, list[SportOddsQuoteDto]] = {}
    keys = _ODDS_API_SPORT_KEYS.get(sport_code, [])
    async with httpx.AsyncClient(timeout=10.0) as client:
        for sk in keys:
            try:
                url = (
                    f"https://api.the-odds-api.com/v4/sports/{sk}/odds/"
                    f"?apiKey={api_key}&regions=uk,eu,us&markets=h2h&oddsFormat=decimal"
                )
                resp = await client.get(url)
                if resp.status_code != 200:
                    continue
                for ev in resp.json():
                    title_key = f"{ev.get('home_team', '')} vs {ev.get('away_team', '')}".lower()
                    quotes: list[SportOddsQuoteDto] = []
                    for bm in ev.get("bookmakers", []):
                        bm_title = bm.get("title", "Bookmaker")
                        for mkt in bm.get("markets", []):
                            if mkt.get("key") != "h2h":
                                continue
                            for oc in mkt.get("outcomes", []):
                                dec = float(oc.get("price", 0.0))
                                if dec <= 1.01:
                                    continue
                                label = oc.get("name", "")
                                cache_key = f"{title_key}|{bm_title}|{label}"
                                prev = _previous_odds_cache.get(cache_key)
                                _previous_odds_cache[cache_key] = dec
                                delta = round(dec - prev, 3) if prev and prev > 1.0 else 0.0
                                quotes.append(
                                    SportOddsQuoteDto(
                                        provider_name=bm_title,
                                        market="1X2 / Moneyline",
                                        outcome_label=label,
                                        decimal_odds=dec,
                                        implied_prob_pct=round1(100.0 / dec),
                                        previous_odds=prev,
                                        movement_delta=delta,
                                    )
                                )
                    if quotes:
                        out[title_key] = quotes
            except Exception as exc:  # noqa: BLE001
                logger.warning("The Odds API fetch failed for %s: %s", sk, exc)
    return out


def _parse_espn_event(
    ev: dict,
    sport_code: str,
    league_name: str,
    odds_by_title: dict[str, list[SportOddsQuoteDto]],
) -> SportMatchDto | None:
    comps = ev.get("competitions") or []
    if not comps:
        return None
    comp = comps[0] or {}
    competitors = comp.get("competitors") or []
    if len(competitors) < 2:
        return None
    home = next((c for c in competitors if (c or {}).get("homeAway") == "home"), competitors[0]) or {}
    away = next((c for c in competitors if (c or {}).get("homeAway") == "away"), competitors[1]) or {}
    home_name = ((home.get("team") or {}).get("displayName")) or ((home.get("athlete") or {}).get("displayName")) or "Home"
    away_name = ((away.get("team") or {}).get("displayName")) or ((away.get("athlete") or {}).get("displayName")) or "Away"

    status_type = ((ev.get("status") or {}).get("type")) or {}
    state = status_type.get("state") or "pre"
    status_enum = "LIVE" if state == "in" else ("FINISHED" if state == "post" else "UPCOMING")
    clock = status_type.get("shortDetail") or ""

    def parse_record(c: dict, name: str) -> TeamStandingFormDto:
        recs = c.get("records") or []
        summary = (recs[0] or {}).get("summary", "") if recs else ""
        parts = summary.split("-") if summary else []
        w = int(parts[0]) if len(parts) >= 2 and parts[0].isdigit() else 0
        l = int(parts[1]) if len(parts) >= 2 and parts[1].isdigit() else 0
        d = int(parts[2]) if len(parts) >= 3 and parts[2].isdigit() else 0
        return TeamStandingFormDto(
            team_name=name,
            wins=w,
            draws=d,
            losses=l,
            recent_form=c.get("form") or "",
        )

    quotes: list[SportOddsQuoteDto] = []
    for o in (comp.get("odds") or []):
        o = o or {}
        provider = (o.get("provider") or {}).get("name") or "ESPN Pickcenter"
        ml = o.get("moneyline") or {}
        for side_key, label in [("home", home_name), ("away", away_name), ("draw", "Draw")]:
            side_obj = ml.get(side_key) or {}
            am_str = (
                ((side_obj.get("close") or {}).get("odds"))
                or ((side_obj.get("open") or {}).get("odds"))
            )
            if am_str:
                try:
                    dec = _american_to_decimal(float(str(am_str).replace("+", "")))
                    if dec and dec > 1.01:
                        quotes.append(
                            SportOddsQuoteDto(
                                provider_name=provider,
                                market="1X2 / Moneyline",
                                outcome_label=label,
                                decimal_odds=round(dec, 2),
                                implied_prob_pct=round1(100.0 / dec),
                            )
                        )
                except ValueError:
                    pass

    title_key = f"{home_name} vs {away_name}".lower()
    if title_key in odds_by_title:
        quotes.extend(odds_by_title[title_key])

    return SportMatchDto(
        id=str(ev.get("id") or ""),
        sport_code=sport_code if sport_code in {"FOOTBALL", "CRICKET", "TENNIS", "BASKETBALL", "OTHER"} else "OTHER",  # type: ignore[arg-type]
        league=league_name,
        home_team=home_name,
        away_team=away_name,
        venue=((comp.get("venue") or {}).get("fullName")) or "",
        status=status_enum,  # type: ignore[arg-type]
        home_score=str(home.get("score") or ""),
        away_score=str(away.get("score") or ""),
        clock_or_period=clock,
        start_time_utc=str(ev.get("date") or ""),
        home_metrics=parse_record(home, home_name),
        away_metrics=parse_record(away, away_name),
        odds_quotes=quotes,
        data_source="ESPN + The Odds API" if title_key in odds_by_title else "ESPN Public Feed",
        is_live_available=True,
    )


def _extract_standings_from_matches(matches: list[SportMatchDto]) -> list[str]:
    seen: dict[str, TeamStandingFormDto] = {}
    for m in matches:
        if m.home_metrics and (m.home_metrics.wins + m.home_metrics.losses + m.home_metrics.draws) > 0:
            seen[m.home_metrics.team_name] = m.home_metrics
        if m.away_metrics and (m.away_metrics.wins + m.away_metrics.losses + m.away_metrics.draws) > 0:
            seen[m.away_metrics.team_name] = m.away_metrics
    sorted_teams = sorted(seen.values(), key=lambda t: (t.wins * 3 + t.draws), reverse=True)
    return [
        f"{t.team_name}: {t.wins}W-{t.draws}D-{t.losses}L ({t.recent_form or 'N/A'})"
        for t in sorted_teams[:10]
    ]


__all__ = [
    "VirtualBetRiskContext",
    "compute_bet_settlement",
    "evaluate_match_prediction",
    "fetch_authorized_sports_feed",
    "summarize_virtual_bet_performance",
    "validate_virtual_bet_risk",
]
