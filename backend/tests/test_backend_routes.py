import json
import os
import tempfile
import unittest
from unittest.mock import AsyncMock, patch

from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from app.database import Base, get_db
from app.deps import _uid_email_cache, verify_firebase_token
import app.main as backend_main
from app.models import AiAnalysis, User
from app.services.ai_provider import GeminiRestAiProvider
from app.services.diagnostics import tracker as diagnostics_tracker
from app.services.market_data import MarketFeedResult, generate_demo_candles
from app.services.sports_service import SportMatchDto, SportsFeedResponse, TeamStandingFormDto


class NexusBackendRoutesTests(unittest.TestCase):
    def setUp(self) -> None:
        fd, self.db_path = tempfile.mkstemp(suffix=".db")
        os.close(fd)
        self.engine = create_engine(
            f"sqlite:///{self.db_path}",
            connect_args={"check_same_thread": False},
        )
        self.TestingSessionLocal = sessionmaker(
            bind=self.engine,
            autoflush=False,
            autocommit=False,
        )
        Base.metadata.create_all(bind=self.engine)

        def override_get_db():
            db = self.TestingSessionLocal()
            try:
                yield db
            finally:
                db.close()

        self.original_provider = backend_main._ai_provider
        self.original_overrides = dict(backend_main.app.dependency_overrides)
        self.active_uid = "standard_user_uid"
        backend_main.app.dependency_overrides[get_db] = override_get_db
        backend_main.app.dependency_overrides[verify_firebase_token] = lambda: self.active_uid
        _uid_email_cache.clear()
        self.client = TestClient(backend_main.app)

    def tearDown(self) -> None:
        backend_main._ai_provider = self.original_provider
        backend_main.app.dependency_overrides = self.original_overrides
        _uid_email_cache.clear()
        self.engine.dispose()
        if os.path.exists(self.db_path):
            os.remove(self.db_path)

    def test_missing_and_empty_bearer_token_return_401(self) -> None:
        # Temporarily remove auth override to test real verify_firebase_token guard
        backend_main.app.dependency_overrides.pop(verify_firebase_token, None)
        protected_calls = [
            ("GET", "/api/v1/paper/orders", None),
            ("GET", "/api/v1/admin/diagnostics?run_live_probes=false", None),
            ("POST", "/api/v1/ai/chat", {"prompt": "Hello"}),
            ("POST", "/api/v1/ai/analyze", {"symbol": "BTC/USDT"}),
            ("GET", "/api/v1/sports/virtual-bets", None),
        ]
        for method, path, body in protected_calls:
            resp = self.client.request(method, path, json=body)
            self.assertEqual(resp.status_code, 401, f"Expected 401 for {method} {path}")

            empty_resp = self.client.request(
                method,
                path,
                headers={"Authorization": "Bearer   "},
                json=body,
            )
            self.assertEqual(empty_resp.status_code, 401, f"Expected 401 empty bearer for {method} {path}")

    def test_admin_diagnostics_blocks_non_admin_and_allows_admin_with_redacted_secrets(self) -> None:
        self.active_uid = "non_admin_uid"
        forbidden_diag = self.client.get("/api/v1/admin/diagnostics?run_live_probes=false")
        self.assertEqual(forbidden_diag.status_code, 403)
        forbidden_health = self.client.get("/api/v1/admin/health")
        self.assertEqual(forbidden_health.status_code, 403)

        # Grant admin via verified email cache matching settings.admin_email (tarequesamrat2@gmail.com)
        self.active_uid = "admin_uid_tareque"
        _uid_email_cache[self.active_uid] = "tarequesamrat2@gmail.com"

        secret_token = "AIzaTestSecretKey1234567890"

        async def failing_secret_post(url: str, payload: dict):
            raise RuntimeError(f"Request failed for {url} with key={secret_token}")

        backend_main._ai_provider = GeminiRestAiProvider(api_key=secret_token, http_post=failing_secret_post)
        diagnostics_tracker.record_error("test_component", f"Leaked Bearer mytoken123 and {secret_token}")

        fx_candles = generate_demo_candles("EUR/USD", count=40)
        cr_candles = generate_demo_candles("BTC/USDT", count=40)

        async def fake_fetch_candles(symbol: str, timeframe: str = "1h", limit: int = 160, allow_demo_fallback: bool = False):
            if symbol == "EUR/USD":
                return MarketFeedResult("EUR/USD", timeframe, fx_candles, "Yahoo Finance FX", True, False, fx_candles[-1].timestamp_ms)
            return MarketFeedResult("BTC/USDT", timeframe, cr_candles, "Binance Spot REST", True, False, cr_candles[-1].timestamp_ms)

        fake_sports = SportsFeedResponse(
            sport_code="FOOTBALL",
            is_live_available=True,
            status_message="Loaded 2 fixtures",
            matches=[],
            standings_rows=[],
        )

        with patch("app.services.diagnostics.fetch_live_candles", side_effect=fake_fetch_candles), \
             patch("app.services.diagnostics.fetch_authorized_sports_feed", new=AsyncMock(return_value=fake_sports)):
            ok_diag = self.client.get("/api/v1/admin/diagnostics?run_live_probes=true")

        self.assertEqual(ok_diag.status_code, 200)
        body = ok_diag.json()
        raw_json = json.dumps(body)
        self.assertNotIn(secret_token, raw_json)
        self.assertNotIn("mytoken123", raw_json)
        self.assertTrue(body["secrets_redacted"])
        self.assertEqual(body["backend_status"], "ONLINE")
        self.assertEqual(body["database_status"], "CONNECTED")
        self.assertEqual(body["gemini_ai_status"], "ERROR")
        self.assertEqual(body["forex_provider"]["status"], "LIVE")
        self.assertEqual(body["crypto_provider"]["status"], "LIVE")
        self.assertEqual(body["sports_provider"]["status"], "LIVE")
        self.assertIsNotNone(body["last_successful_request_utc"])
        self.assertIsNotNone(body["latest_error_message"])

        # Also verify DB role="admin" grants access even without email cache
        _uid_email_cache.clear()
        with self.TestingSessionLocal() as db:
            db.add(User(id="db_admin_uid", email="other@example.com", display_name="DB Admin", role="admin"))
            db.commit()
        self.active_uid = "db_admin_uid"
        ok_health = self.client.get("/api/v1/admin/health")
        self.assertEqual(ok_health.status_code, 200)
        self.assertEqual(ok_health.json()["database"], "connected")

    def test_ai_analyze_chat_validation_persistence_and_outage_503(self) -> None:
        backend_main._ai_provider = GeminiRestAiProvider(api_key="")
        candles_payload = [c.__dict__ for c in generate_demo_candles("BTC/USDT", count=40)]

        # 503 when Gemini key missing
        resp_503 = self.client.post(
            "/api/v1/ai/analyze",
            json={"symbol": "BTC/USDT", "timeframe": "1h", "candles": candles_payload},
        )
        self.assertEqual(resp_503.status_code, 503)

        # 422 on invalid timeframe and blank chat prompt
        self.assertEqual(
            self.client.post("/api/v1/ai/analyze", json={"symbol": "BTC/USDT", "timeframe": "99h"}).status_code,
            422,
        )
        self.assertEqual(
            self.client.post("/api/v1/ai/chat", json={"prompt": ""}).status_code,
            422,
        )

        async def mock_gemini(url: str, body: dict):
            txt = json.dumps(body)
            if "Return ONLY valid JSON" in txt:
                reply = json.dumps({
                    "bias": "BULLISH",
                    "confidence_score": 69,
                    "calibration_note": "Technical alignment only; no profit guarantee.",
                    "indicator_summary": "EMA20 above EMA50; balanced RSI.",
                    "suggested_action": "SIMULATE_BUY",
                })
            else:
                reply = "BTC/USDT research summary grounded in live telemetry."
            return {"candidates": [{"content": {"parts": [{"text": reply}]}}]}

        backend_main._ai_provider = GeminiRestAiProvider(api_key="test-key", http_post=mock_gemini)

        analyze_ok = self.client.post(
            "/api/v1/ai/analyze",
            json={"symbol": "BTC/USDT", "timeframe": "1h", "candles": candles_payload},
        )
        self.assertEqual(analyze_ok.status_code, 200)
        self.assertEqual(analyze_ok.json()["bias"], "BULLISH")

        with self.TestingSessionLocal() as db:
            saved = db.query(AiAnalysis).filter(AiAnalysis.user_id == self.active_uid).all()
            self.assertEqual(len(saved), 1)
            self.assertEqual(saved[0].symbol, "BTC/USDT")

        chat_ok = self.client.post(
            "/api/v1/ai/chat",
            json={"prompt": "Summarize BTC setup"},
        )
        self.assertEqual(chat_ok.status_code, 200)
        self.assertIn("BTC/USDT", chat_ok.json()["reply"])

    def test_market_snapshot_503_on_live_outage(self) -> None:
        unavailable = MarketFeedResult("EUR/USD", "1h", [], "Unavailable", False, True, 0, error="Upstream HTTP 503")
        with patch("app.main.fetch_live_candles", new=AsyncMock(return_value=unavailable)):
            resp = self.client.get("/api/v1/markets/snapshot?symbol=EUR/USD&allow_demo_fallback=false")
        self.assertEqual(resp.status_code, 503)
        self.assertIn("503", resp.json()["detail"])

    def test_paper_orders_risk_guards_and_browser_https_enforcement(self) -> None:
        order_body = {
            "idempotency_key": "idem_route_test_1",
            "symbol": "ETH/USDT",
            "side": "BUY",
            "notional_usd": 500.0,
            "entry_price": 3000.0,
            "stop_loss": 2900.0,
            "take_profit": 3300.0,
            "strategy_id": "trend_1",
            "data_age_seconds": 2,
        }
        first = self.client.post("/api/v1/paper/orders", json=order_body)
        self.assertEqual(first.status_code, 200)
        order_id = first.json()["order_id"]

        # Duplicate idempotency rejected
        dup = self.client.post("/api/v1/paper/orders", json=order_body)
        self.assertEqual(dup.status_code, 400)

        # Close unknown -> 404, close real -> 200, double close -> 409
        self.assertEqual(
            self.client.post("/api/v1/paper/orders/nonexistent/close", json={"exit_price": 3100.0}).status_code,
            404,
        )
        self.assertEqual(
            self.client.post(f"/api/v1/paper/orders/{order_id}/close", json={"exit_price": 3150.0}).status_code,
            200,
        )
        self.assertEqual(
            self.client.post(f"/api/v1/paper/orders/{order_id}/close", json={"exit_price": 3150.0}).status_code,
            409,
        )

        # Enable emergency kill-switch and verify blocked
        kill = self.client.put(
            "/api/v1/risk/profile",
            json={
                "max_daily_loss_usd": 500.0,
                "max_position_size_usd": 1000.0,
                "max_open_positions": 5,
                "max_exposure_pct": 50.0,
                "max_consecutive_losses": 3,
                "emergency_stop_active": True,
            },
        )
        self.assertEqual(kill.status_code, 200)
        blocked = self.client.post(
            "/api/v1/paper/orders",
            json={**order_body, "idempotency_key": "idem_route_test_2"},
        )
        self.assertEqual(blocked.status_code, 400)

        # Browser HTTPS enforcement
        self.assertEqual(
            self.client.post("/api/v1/browser/bookmarks", json={"title": "Insecure", "url": "http://example.com"}).status_code,
            400,
        )
        bm_ok = self.client.post(
            "/api/v1/browser/bookmarks",
            json={"title": "TradingView", "url": "https://www.tradingview.com"},
        )
        self.assertEqual(bm_ok.status_code, 200)
        self.assertEqual(bm_ok.json()["title"], "TradingView")

    def test_sports_routes_matches_predict_virtual_bets_and_reports(self) -> None:
        sample_match = SportMatchDto(
            id="match_ars_eve",
            sport_code="FOOTBALL",
            league="Premier League",
            home_team="Arsenal",
            away_team="Everton",
            venue="Emirates",
            status="LIVE",
            home_score="1",
            away_score="0",
            clock_or_period="62'",
            home_metrics=TeamStandingFormDto(team_name="Arsenal", wins=15, draws=3, losses=2, recent_form="WWDWW", avg_scored=2.3, avg_conceded=0.7),
            away_metrics=TeamStandingFormDto(team_name="Everton", wins=4, draws=5, losses=11, recent_form="LDLLW", avg_scored=0.9, avg_conceded=1.8),
            live_stats={"momentum_home_minus_away": 35},
            historical={"head_to_head_summary": "Arsenal won 4 of 5"},
            odds_quotes=[],
            is_live_available=True,
        )
        mock_feed = SportsFeedResponse(
            sport_code="FOOTBALL",
            is_live_available=True,
            status_message="Loaded 1 fixture",
            matches=[sample_match],
            standings_rows=["#1 Arsenal (15-3-2)"],
        )
        with patch("app.routers.sports.fetch_authorized_sports_feed", new=AsyncMock(return_value=mock_feed)):
            matches_resp = self.client.get("/api/v1/sports/matches?sport=FOOTBALL")
        self.assertEqual(matches_resp.status_code, 200)
        self.assertEqual(len(matches_resp.json()["matches"]), 1)

        pred_resp = self.client.post(
            "/api/v1/sports/predict",
            json={"match": sample_match.model_dump(), "supports_draw": True},
        )
        self.assertEqual(pred_resp.status_code, 200)
        pred_body = pred_resp.json()
        self.assertEqual(pred_body["sufficiency"], "SUFFICIENT")
        self.assertLess(pred_body["home_prob_pct"], 90.0)

        bet_resp = self.client.post(
            "/api/v1/sports/virtual-bets",
            json={
                "idempotency_key": "vbet_route_1",
                "match_id": sample_match.id,
                "match_title": "Arsenal vs Everton",
                "sport_code": "FOOTBALL",
                "market": "1X2",
                "selected_outcome": "Arsenal Win",
                "odds_provider": "ESPN Pickcenter",
                "odds_decimal": 1.85,
                "stake_usd": 100.0,
                "predicted_prob_pct": pred_body["home_prob_pct"],
                "prediction_id": pred_body["prediction_id"],
                "sufficiency": "SUFFICIENT",
            },
        )
        self.assertEqual(bet_resp.status_code, 200)
        bet_id = bet_resp.json()["bet_id"]

        settle_resp = self.client.post(
            f"/api/v1/sports/virtual-bets/{bet_id}/settle",
            json={"outcome_status": "WON"},
        )
        self.assertEqual(settle_resp.status_code, 200)
        self.assertEqual(settle_resp.json()["settled_pnl_usd"], 85.0)

        report_resp = self.client.get("/api/v1/sports/reports")
        self.assertEqual(report_resp.status_code, 200)
        self.assertEqual(report_resp.json()["all_time_net_pnl_usd"], 85.0)

        prov_resp = self.client.get("/api/v1/sports/providers")
        self.assertEqual(prov_resp.status_code, 200)
        self.assertTrue(any(p["id"] == "ESPN_PUBLIC" for p in prov_resp.json()["supported_platforms"]))


if __name__ == "__main__":
    unittest.main()
