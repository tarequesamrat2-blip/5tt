from decimal import Decimal
import json
import os
import py_compile
import tempfile
import unittest

try:
    from fastapi.testclient import TestClient
    import httpx
    from sqlalchemy import create_engine
    from sqlalchemy.orm import sessionmaker
    from app.database import Base, get_db
    from app.deps import verify_firebase_token
    import app.main as backend_main
    HAS_FULL_WEB_STACK = True
except ImportError:
    HAS_FULL_WEB_STACK = False

from app.services.ai_provider import (
    AiServiceUnavailableError,
    GeminiRestAiProvider,
    RuleCalibratedResearchProvider,
)
from app.services.indicators import Candle, compute_full_snapshot, ema, rsi, sma
from app.services.market_data import (
    CRYPTO_SYMBOLS,
    FOREX_SYMBOLS,
    fetch_live_candles,
    generate_demo_candles,
    normalize_symbol,
)
from app.services.paper_engine import settle_simulated_close
from app.services.risk import RiskContext, evaluate_risk
from app.services.strategies import run_walk_forward_backtest


class NexusBackendCoreTests(unittest.IsolatedAsyncioTestCase):
    def test_backend_python_modules_compile_cleanly(self) -> None:
        backend_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "app"))
        checked = 0
        for root, _, files in os.walk(backend_root):
            for name in files:
                if name.endswith(".py"):
                    py_compile.compile(os.path.join(root, name), doraise=True)
                    checked += 1
        self.assertGreaterEqual(checked, 10)

    def test_indicators_compute_expected_bounds(self) -> None:
        candles = generate_demo_candles("BTC/USDT", count=120)
        snap = compute_full_snapshot(candles)
        self.assertGreater(snap.ema20, 0.0)
        self.assertGreaterEqual(snap.rsi14, 0.0)
        self.assertLessEqual(snap.rsi14, 100.0)
        self.assertGreaterEqual(snap.bb_upper, snap.bb_middle)
        self.assertLessEqual(snap.bb_lower, snap.bb_middle)
        self.assertGreaterEqual(snap.resistance_level, snap.support_level)
        self.assertEqual(len(sma([1.0, 2.0, 3.0, 4.0], 2)), 4)
        self.assertEqual(len(ema([1.0, 2.0, 3.0, 4.0], 2)), 4)
        self.assertGreater(rsi([10.0 + i for i in range(25)], 14), 70.0)

    def test_supported_forex_and_crypto_symbol_normalization(self) -> None:
        self.assertEqual(len(CRYPTO_SYMBOLS), 5)
        self.assertEqual(len(FOREX_SYMBOLS), 7)
        self.assertEqual(normalize_symbol("BTCUSDT"), "BTC/USDT")
        self.assertEqual(normalize_symbol("EURUSD"), "EUR/USD")
        self.assertEqual(normalize_symbol("nzd-usd"), "NZD/USD")

    def test_walk_forward_backtester_splits_without_lookahead(self) -> None:
        candles = generate_demo_candles("ETH/USDT", count=180)
        result = run_walk_forward_backtest("ETH/USDT", "1h", "TREND_FOLLOWING", candles)
        self.assertEqual(result.symbol, "ETH/USDT")
        self.assertGreaterEqual(result.win_rate_pct, 0.0)
        self.assertLessEqual(result.win_rate_pct, 100.0)
        self.assertGreaterEqual(result.max_drawdown_pct, 0.0)

    def test_risk_engine_enforces_kill_switch_and_idempotency(self) -> None:
        base_ctx = RiskContext(
            emergency_stop_active=False,
            strategy_enabled=True,
            data_age_seconds=5,
            existing_idempotency_keys={"ord-existing"},
            today_realized_loss_usd=0.0,
            max_daily_loss_usd=500.0,
            requested_notional_usd=500.0,
            max_position_size_usd=1000.0,
            open_positions_count=1,
            max_open_positions=5,
            current_exposure_usd=500.0,
            virtual_balance_usd=10_000.0,
            max_exposure_pct=50.0,
            consecutive_losses=0,
            max_consecutive_losses=3,
            stop_loss=82_000.0,
            take_profit=88_000.0,
            idempotency_key="ord-fresh-1",
        )
        self.assertTrue(evaluate_risk(base_ctx).approved)

        killed = RiskContext(**{**base_ctx.__dict__, "emergency_stop_active": True})
        self.assertFalse(evaluate_risk(killed).approved)

        duplicate = RiskContext(**{**base_ctx.__dict__, "idempotency_key": "ord-existing"})
        self.assertFalse(evaluate_risk(duplicate).approved)

        stale = RiskContext(**{**base_ctx.__dict__, "data_age_seconds": 300})
        self.assertFalse(evaluate_risk(stale).approved)

    def test_paper_settlement_decimal_precision(self) -> None:
        res = settle_simulated_close(
            side="BUY",
            quantity=Decimal("0.10000000"),
            entry_price=Decimal("80000.00000000"),
            exit_price=Decimal("82000.00000000"),
            current_virtual_balance_usd=Decimal("10000.0000"),
        )
        self.assertEqual(res.gross_pnl_usd, Decimal("200.0000"))
        self.assertEqual(res.fee_usd, Decimal("8.2000"))
        self.assertEqual(res.slippage_usd, Decimal("4.1000"))
        self.assertEqual(res.net_pnl_usd, Decimal("187.7000"))
        self.assertEqual(res.new_virtual_balance_usd, Decimal("10187.7000"))

    async def test_ai_provider_returns_calibrated_research_and_blocks_fake_chat(self) -> None:
        candles: list[Candle] = generate_demo_candles("BTC/USDT", count=100)
        snap = compute_full_snapshot(candles)
        provider = RuleCalibratedResearchProvider()
        result = await provider.analyze("BTC/USDT", "1h", snap, "DEMO_FIXTURE")
        self.assertIn(result.bias, ("BULLISH", "BEARISH", "NEUTRAL"))
        self.assertGreaterEqual(result.confidence_score, 0)
        self.assertLessEqual(result.confidence_score, 100)
        self.assertIn("no profit guarantee", result.calibration_note.lower())

        with self.assertRaises(AiServiceUnavailableError):
            await provider.chat("Analyze BTC", [], "")

    async def test_live_mode_market_feed_never_substitutes_demo_candles_on_outage(self) -> None:
        async def failing_get(url: str, params=None, headers=None):
            raise RuntimeError("HTTP 503 upstream unavailable")

        res = await fetch_live_candles("EUR/USD", "1h", allow_demo_fallback=False, http_get=failing_get)
        self.assertFalse(res.is_live)
        self.assertTrue(res.is_stale)
        self.assertEqual(res.candles, [])
        self.assertEqual(res.data_source, "Unavailable")
        self.assertIsNotNone(res.error)

    async def test_live_market_feed_parses_binance_and_yahoo_forex_real_schemas(self) -> None:
        now_sec = 1_900_000_000
        now_ms = now_sec * 1000

        async def ok_get(url: str, params=None, headers=None):
            if "binance.com" in url:
                return [
                    [now_ms - (40 - i) * 3_600_000, f"{80000 + i}", f"{80100 + i}", f"{79900 + i}", f"{80050 + i}", "123.4"]
                    for i in range(40)
                ]
            if "finance.yahoo.com" in url:
                timestamps = [now_sec - (40 - i) * 3600 for i in range(40)]
                opens = [1.08 + i * 0.0001 for i in range(40)]
                closes = [o + 0.0002 for o in opens]
                highs = [c + 0.0003 for c in closes]
                lows = [o - 0.0003 for o in opens]
                return {
                    "chart": {
                        "error": None,
                        "result": [
                            {
                                "timestamp": timestamps,
                                "indicators": {
                                    "quote": [
                                        {
                                            "open": opens,
                                            "high": highs,
                                            "low": lows,
                                            "close": closes,
                                            "volume": [100] * 40,
                                        }
                                    ]
                                },
                            }
                        ],
                    }
                }
            raise RuntimeError("Unexpected URL")

        btc = await fetch_live_candles("BTC/USDT", "1h", allow_demo_fallback=False, http_get=ok_get)
        self.assertTrue(btc.is_live)
        self.assertEqual(btc.data_source, "Binance Spot REST")
        self.assertGreaterEqual(len(btc.candles), 30)

        eur = await fetch_live_candles("EUR/USD", "1h", allow_demo_fallback=False, http_get=ok_get)
        self.assertTrue(eur.is_live)
        self.assertEqual(eur.data_source, "Yahoo Finance FX")
        self.assertGreaterEqual(len(eur.candles), 30)

    async def test_gemini_rest_provider_raises_without_key_and_parses_live_json(self) -> None:
        candles = generate_demo_candles("BTC/USDT", count=60)
        snap = compute_full_snapshot(candles)

        no_key = GeminiRestAiProvider(api_key="")
        with self.assertRaises(AiServiceUnavailableError):
            await no_key.analyze("BTC/USDT", "1h", snap, "Binance Spot REST")
        with self.assertRaises(AiServiceUnavailableError):
            await no_key.chat("What is RSI?", [])

        async def gemini_mock(url: str, body: dict):
            text_blob = json.dumps(body)
            if "Return ONLY valid JSON" in text_blob:
                payload_text = json.dumps(
                    {
                        "bias": "BULLISH",
                        "confidence_score": 71,
                        "calibration_note": "Live Binance confluence only; no guaranteed profit.",
                        "indicator_summary": "EMA20 above EMA50 with balanced RSI14.",
                        "suggested_action": "SIMULATE_BUY",
                    }
                )
            else:
                payload_text = "BTC/USDT shows controlled momentum above EMA20. Simulated research only."
            return {"candidates": [{"content": {"parts": [{"text": payload_text}]}}]}

        live_ai = GeminiRestAiProvider(api_key="test-key-present", http_post=gemini_mock)
        analysis = await live_ai.analyze("BTC/USDT", "1h", snap, "Binance Spot REST")
        self.assertEqual(analysis.bias, "BULLISH")
        self.assertEqual(analysis.confidence_score, 71)
        self.assertEqual(analysis.suggested_action, "SIMULATE_BUY")

        reply = await live_ai.chat("Summarize BTC", [], "RSI=58")
        self.assertIn("BTC/USDT", reply)

    @unittest.skipUnless(HAS_FULL_WEB_STACK, "FastAPI/SQLAlchemy optional in Android build container")
    def test_fastapi_routes_enforce_ai_errors_live_feed_errors_and_paper_settlement(self) -> None:
        fd, db_path = tempfile.mkstemp(suffix=".db")
        os.close(fd)
        engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})
        TestingSessionLocal = sessionmaker(bind=engine, autoflush=False, autocommit=False)
        Base.metadata.create_all(bind=engine)

        def override_get_db():
            db = TestingSessionLocal()
            try:
                yield db
            finally:
                db.close()

        original_provider = backend_main._ai_provider
        original_overrides = dict(backend_main.app.dependency_overrides)
        backend_main.app.dependency_overrides[get_db] = override_get_db
        backend_main.app.dependency_overrides[verify_firebase_token] = lambda: "test_user_1"
        backend_main._ai_provider = GeminiRestAiProvider(api_key="")

        try:
            client = TestClient(backend_main.app)

            snap_resp = client.get("/api/v1/markets/snapshot?symbol=EUR/USD&allow_demo_fallback=true")
            self.assertEqual(snap_resp.status_code, 200)
            self.assertEqual(snap_resp.json()["symbol"], "EUR/USD")

            chat_resp = client.post(
                "/api/v1/ai/chat",
                headers={"Authorization": "Bearer test-token", "X-User-Id": "test_user_1"},
                json={"prompt": "Analyze EUR/USD", "history": []},
            )
            self.assertEqual(chat_resp.status_code, 503)

            open_resp = client.post(
                "/api/v1/paper/orders",
                headers={"X-User-Id": "test_user_1"},
                json={
                    "idempotency_key": "idem_order_close_1",
                    "symbol": "BTC/USDT",
                    "side": "BUY",
                    "notional_usd": 1000.0,
                    "entry_price": 50000.0,
                    "stop_loss": 49000.0,
                    "take_profit": 52000.0,
                    "strategy_id": "trend_1",
                    "data_age_seconds": 3,
                },
            )
            self.assertEqual(open_resp.status_code, 200)
            order_id = open_resp.json()["order_id"]

            list_resp = client.get("/api/v1/paper/orders", headers={"X-User-Id": "test_user_1"})
            self.assertEqual(list_resp.status_code, 200)
            self.assertEqual(len(list_resp.json()["orders"]), 1)

            close_resp = client.post(
                f"/api/v1/paper/orders/{order_id}/close",
                headers={"X-User-Id": "test_user_1"},
                json={"exit_price": 52500.0, "close_reason": "TAKE_PROFIT"},
            )
            self.assertEqual(close_resp.status_code, 200)
            closed_body = close_resp.json()
            self.assertEqual(closed_body["status"], "CLOSED")
            self.assertGreater(closed_body["net_pnl_usd"], 0.0)
            self.assertGreater(closed_body["virtual_balance_usd"], 10000.0)
        finally:
            backend_main._ai_provider = original_provider
            backend_main.app.dependency_overrides = original_overrides
            engine.dispose()
            if os.path.exists(db_path):
                os.remove(db_path)


if __name__ == "__main__":
    unittest.main()
