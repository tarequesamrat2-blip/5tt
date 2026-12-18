from datetime import datetime, timedelta, timezone
import unittest

from app.services.sports_analytics import (
    MatchInput,
    OddsQuoteInput,
    TeamMetricsInput,
    VirtualBetRiskContext,
    compute_bet_settlement,
    evaluate_match_prediction_core,
    summarize_virtual_bet_performance_core,
    validate_virtual_bet_risk,
)


class NexusSportsExtensionTests(unittest.TestCase):
    def test_probability_calibration_caps_strictly_below_90_and_detects_value_edge(self) -> None:
        match = MatchInput(
            id="m_epl_1",
            sport_code="FOOTBALL",
            league="Premier League",
            home_team="Arsenal",
            away_team="Everton",
            status="LIVE",
            home_score="2",
            away_score="0",
            clock_or_period="70'",
            home_metrics=TeamMetricsInput("Arsenal", wins=18, draws=2, losses=1, recent_form="WWWWW", avg_scored=2.6, avg_conceded=0.6),
            away_metrics=TeamMetricsInput("Everton", wins=2, draws=4, losses=15, recent_form="LLLLD", avg_scored=0.7, avg_conceded=2.1),
            live_stats={"momentum_home_minus_away": 50},
            historical={"head_to_head_summary": "Arsenal 4W in 5"},
            odds_quotes=[
                OddsQuoteInput("Betfair Exchange", "1X2", "Arsenal", 2.40, 100.0 / 2.40, 2.30),
                OddsQuoteInput("Pinnacle", "1X2", "Draw", 3.50, 100.0 / 3.50),
                OddsQuoteInput("DraftKings", "1X2", "Everton", 3.10, 100.0 / 3.10),
            ],
            is_live_available=True,
        )
        pred = evaluate_match_prediction_core(match, prediction_id="pred_1")
        self.assertEqual(pred.sufficiency, "SUFFICIENT")
        self.assertLess(pred.home_prob_pct, 90.0)
        self.assertLess(pred.draw_prob_pct, 90.0)
        self.assertLess(pred.away_prob_pct, 90.0)
        self.assertLess(pred.model_confidence_pct, 90)
        self.assertAlmostEqual(pred.home_prob_pct + pred.draw_prob_pct + pred.away_prob_pct, 100.0, delta=0.3)
        arsenal_outcome = next(o for o in pred.outcomes if "Arsenal" in o.outcome_label)
        self.assertTrue(arsenal_outcome.is_value_edge)
        self.assertGreaterEqual(arsenal_outcome.edge_pct or 0.0, 3.0)

    def test_insufficient_data_guard_prevents_fabrication(self) -> None:
        sparse = MatchInput(
            id="m_empty",
            sport_code="CRICKET",
            league="ICC",
            home_team="Team X",
            away_team="Team Y",
            status="UPCOMING",
            is_live_available=False,
            unavailable_reason="Feed unreachable",
        )
        pred = evaluate_match_prediction_core(sparse, prediction_id="pred_2")
        self.assertEqual(pred.sufficiency, "INSUFFICIENT_DATA")
        self.assertEqual(pred.predicted_outcome, "Insufficient Data")
        self.assertEqual(pred.outcomes, [])

    def test_virtual_bet_risk_and_settlement_math(self) -> None:
        base = VirtualBetRiskContext(
            emergency_stop_active=False,
            stake_usd=50.0,
            odds_decimal=2.20,
            virtual_balance_usd=500.0,
            max_bet_stake_usd=250.0,
            open_bets_count=1,
            max_open_virtual_bets=6,
            today_loss_usd=0.0,
            max_daily_loss_usd=500.0,
            idempotency_key="vbet_fresh_1",
            existing_keys={"vbet_dup"},
            sufficiency="SUFFICIENT",
        )
        self.assertTrue(validate_virtual_bet_risk(base)[0])
        self.assertFalse(validate_virtual_bet_risk(VirtualBetRiskContext(**{**base.__dict__, "emergency_stop_active": True}))[0])
        self.assertFalse(validate_virtual_bet_risk(VirtualBetRiskContext(**{**base.__dict__, "idempotency_key": "vbet_dup"}))[0])
        self.assertFalse(validate_virtual_bet_risk(VirtualBetRiskContext(**{**base.__dict__, "sufficiency": "INSUFFICIENT_DATA"}))[0])

        payout_win, pnl_win = compute_bet_settlement(100.0, 2.35, "WON")
        self.assertEqual(payout_win, 235.0)
        self.assertEqual(pnl_win, 135.0)

        payout_void, pnl_void = compute_bet_settlement(100.0, 2.35, "VOID")
        self.assertEqual(payout_void, 100.0)
        self.assertEqual(pnl_void, 0.0)

        payout_loss, pnl_loss = compute_bet_settlement(100.0, 2.35, "LOST")
        self.assertEqual(payout_loss, 0.0)
        self.assertEqual(pnl_loss, -100.0)

    def test_daily_weekly_monthly_performance_aggregation(self) -> None:
        now = datetime(2026, 12, 16, 12, 0, tzinfo=timezone.utc)
        bets = [
            {"status": "WON", "stake_usd": 100.0, "settled_pnl_usd": 120.0, "settled_at": now - timedelta(hours=4)},
            {"status": "LOST", "stake_usd": 50.0, "settled_pnl_usd": -50.0, "settled_at": now - timedelta(days=3)},
            {"status": "WON", "stake_usd": 80.0, "settled_pnl_usd": 64.0, "settled_at": now - timedelta(days=15)},
            {"status": "OPEN", "stake_usd": 40.0, "settled_pnl_usd": 0.0, "settled_at": None},
        ]
        summary = summarize_virtual_bet_performance_core(bets, now_utc=now)
        self.assertEqual(summary.open_bets_count, 1)
        self.assertEqual(summary.open_exposure_usd, 40.0)
        self.assertEqual(summary.daily.total_bets, 1)
        self.assertEqual(summary.daily.net_pnl_usd, 120.0)
        self.assertEqual(summary.weekly.total_bets, 2)
        self.assertEqual(summary.weekly.net_pnl_usd, 70.0)
        self.assertEqual(summary.monthly.total_bets, 3)
        self.assertEqual(summary.monthly.net_pnl_usd, 134.0)


if __name__ == "__main__":
    unittest.main()
