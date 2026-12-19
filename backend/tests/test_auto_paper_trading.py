"""Automated verification suite for App Check, AI errors, and Automatic Paper Trading.

Covers all 13 required scenarios (using mocks inside tests only — zero fake production logic).
Pure-Python engine tests run without optional web dependencies; FastAPI/SQLAlchemy route tests
skip gracefully only if fastapi/sqlalchemy are not installed in the current Python runtime.
"""

from __future__ import annotations

import asyncio
from decimal import Decimal
import os
import tempfile
import unittest
from unittest.mock import AsyncMock, MagicMock, patch

from app.services.ai_provider import (
    AiResearchResult,
    AiServiceUnavailableError,
    GeminiRestAiProvider,
    build_trade_levels,
    is_auth_error_text,
    sanitize_ai_error,
)
from app.services.indicators import compute_full_snapshot
from app.services.market_data import MarketFeedResult, generate_demo_candles
from app.services.paper_engine import settle_simulated_close
from app.services.risk import RiskContext, evaluate_risk

try:
    from app.services.auto_trader import evaluate_sl_tp_hit
except ImportError:  # pragma: no cover
    evaluate_sl_tp_hit = None

try:
    from fastapi.testclient import TestClient
    from sqlalchemy import create_engine
    from sqlalchemy.orm import sessionmaker

    from app.database import Base, get_db
    import app.deps as backend_deps
    import app.main as backend_main
    from app.models import AuditLog, Order, Trade
    from app.services.auto_trader import AutoPaperTrader

    HAS_WEB_STACK = True
except ImportError:
    HAS_WEB_STACK = False


def _make_trend_candles(symbol: str = "BTC/USDT", rising: bool = True, count: int = 60):
    base = 80_000.0 if "BTC" in symbol else 1.0800
    step = (120.0 if "BTC" in symbol else 0.0005) * (1 if rising else -1)
    candles = generate_demo_candles(symbol, count=count)
    out = []
    for i, c in enumerate(candles):
        close = base + i * step
        spread = abs(step) * 0.4
        out.append(
            type(c)(
                timestamp_ms=c.timestamp_ms,
                open=close - step * 0.2,
                high=close + spread,
                low=close - spread,
                close=close,
                volume=c.volume,
            )
        )
    return out


class PureBackendAutoTradingTests(unittest.TestCase):
    def test_01_ai_auth_and_app_check_classification_and_secret_redaction(self) -> None:
        secret = "AIzaSyFakeSecretKey123456789"
        err = AiServiceUnavailableError(
            f"HTTP 403 App Check token rejected for key={secret}"
        )
        self.assertTrue(err.is_auth_error)
        self.assertNotIn(secret, str(err))
        self.assertIn("[REDACTED]", str(err))
        self.assertTrue(is_auth_error_text("HTTP 401 unauthorized"))
        self.assertFalse(is_auth_error_text("HTTP 503 overloaded"))
        self.assertEqual(sanitize_ai_error(f"Bearer tok_abc {secret}"), "[REDACTED] [REDACTED]")

    def test_02_successful_ai_request_returns_structured_fields(self) -> None:
        candles = _make_trend_candles("BTC/USDT", rising=True)
        tech = compute_full_snapshot(candles)

        async def mock_post(url: str, body: dict):
            return {
                "candidates": [
                    {
                        "content": {
                            "parts": [
                                {
                                    "text": (
                                        '{"bias":"BULLISH","confidence_score":72,'
                                        '"calibration_note":"Indicator alignment only.",'
                                        '"indicator_summary":"EMA20 > EMA50 with steady RSI.",'
                                        '"reasoning":"Momentum confirms uptrend.",'
                                        '"suggested_action":"SIMULATE_BUY"}'
                                    )
                                }
                            ]
                        }
                    }
                ]
            }

        provider = GeminiRestAiProvider(api_key="test-key", http_post=mock_post)
        res = asyncio.run(provider.analyze("BTC/USDT", "1h", tech, "Binance Spot REST"))
        self.assertEqual(res.bias, "BULLISH")
        self.assertEqual(res.suggested_action, "SIMULATE_BUY")
        self.assertEqual(res.confidence_score, 72)
        self.assertTrue(res.analysis_timestamp_utc)
        self.assertTrue(res.confidence_basis)
        self.assertGreater(res.entry_price, 0.0)
        self.assertLess(res.stop_loss, res.entry_price)
        self.assertGreater(res.take_profit, res.entry_price)

    def test_03_ai_provider_failure_raises_explicit_error(self) -> None:
        candles = _make_trend_candles("BTC/USDT", rising=True)
        tech = compute_full_snapshot(candles)

        async def failing_403(url: str, body: dict):
            raise RuntimeError("HTTP 403: Firebase App Check attestation rejected")

        provider = GeminiRestAiProvider(api_key="test-key", http_post=failing_403)
        with self.assertRaises(AiServiceUnavailableError) as ctx:
            asyncio.run(provider.analyze("BTC/USDT", "1h", tech, "Binance Spot REST"))
        self.assertTrue(ctx.exception.is_auth_error)

    def test_08_risk_engine_blocks_duplicate_and_invalid_sl_tp_direction(self) -> None:
        base_kwargs = dict(
            emergency_stop_active=False,
            strategy_enabled=True,
            data_age_seconds=5,
            existing_idempotency_keys={"idem_existing"},
            today_realized_loss_usd=0.0,
            max_daily_loss_usd=500.0,
            requested_notional_usd=250.0,
            max_position_size_usd=1000.0,
            open_positions_count=0,
            max_open_positions=5,
            current_exposure_usd=0.0,
            virtual_balance_usd=10000.0,
            max_exposure_pct=50.0,
            consecutive_losses=0,
            max_consecutive_losses=3,
            stop_loss=95.0,
            take_profit=110.0,
            idempotency_key="idem_new",
            side="BUY",
            entry_price=100.0,
        )
        self.assertTrue(evaluate_risk(RiskContext(**base_kwargs)).approved)
        self.assertFalse(evaluate_risk(RiskContext(**{**base_kwargs, "idempotency_key": "idem_existing"})).approved)
        self.assertFalse(evaluate_risk(RiskContext(**{**base_kwargs, "stop_loss": 105.0})).approved)
        self.assertFalse(evaluate_risk(RiskContext(**{**base_kwargs, "side": "SELL", "stop_loss": 95.0, "take_profit": 110.0})).approved)

    def test_09_10_11_sl_tp_and_virtual_balance_math(self) -> None:
        entry_p, buy_sl, buy_tp = build_trade_levels("SIMULATE_BUY", 100.0, compute_full_snapshot(_make_trend_candles("BTC/USDT")))
        self.assertLess(buy_sl, entry_p)
        self.assertGreater(buy_tp, entry_p)

        win = settle_simulated_close(
            side="BUY",
            quantity=Decimal("1"),
            entry_price=Decimal("1000"),
            exit_price=Decimal("1100"),
            current_virtual_balance_usd=Decimal("10000"),
            fee_bps=Decimal("10"),
            slippage_bps=Decimal("5"),
        )
        self.assertEqual(win.gross_pnl_usd, Decimal("100.0000"))
        self.assertEqual(win.fee_usd, Decimal("1.1000"))
        self.assertEqual(win.slippage_usd, Decimal("0.5500"))
        self.assertEqual(win.net_pnl_usd, Decimal("98.3500"))
        self.assertEqual(win.new_virtual_balance_usd, Decimal("10098.3500"))

        loss = settle_simulated_close(
            side="SELL",
            quantity=Decimal("2"),
            entry_price=Decimal("500"),
            exit_price=Decimal("520"),
            current_virtual_balance_usd=win.new_virtual_balance_usd,
            fee_bps=Decimal("10"),
            slippage_bps=Decimal("5"),
        )
        self.assertEqual(loss.gross_pnl_usd, Decimal("-40.0000"))
        self.assertLess(loss.new_virtual_balance_usd, win.new_virtual_balance_usd)

        if evaluate_sl_tp_hit is not None:
            self.assertEqual(evaluate_sl_tp_hit("BUY", 90.0, 95.0, 110.0), "STOP_LOSS_HIT")
            self.assertEqual(evaluate_sl_tp_hit("BUY", 112.0, 95.0, 110.0), "TAKE_PROFIT_HIT")
            self.assertEqual(evaluate_sl_tp_hit("SELL", 112.0, 110.0, 90.0), "STOP_LOSS_HIT")
            self.assertEqual(evaluate_sl_tp_hit("SELL", 88.0, 110.0, 90.0), "TAKE_PROFIT_HIT")
            self.assertIsNone(evaluate_sl_tp_hit("BUY", 100.0, 95.0, 110.0))


@unittest.skipUnless(HAS_WEB_STACK, "FastAPI/SQLAlchemy not installed in this Python environment")
class FastApiAutoPaperTradingIntegrationTests(unittest.TestCase):
    def setUp(self) -> None:
        fd, self.db_path = tempfile.mkstemp(suffix=".db")
        os.close(fd)
        self.engine = create_engine(
            f"sqlite:///{self.db_path}",
            connect_args={"check_same_thread": False},
        )
        self.SessionLocal = sessionmaker(bind=self.engine, autoflush=False, autocommit=False)
        Base.metadata.create_all(bind=self.engine)

        def override_get_db():
            db = self.SessionLocal()
            try:
                yield db
            finally:
                db.close()

        self.orig_overrides = dict(backend_main.app.dependency_overrides)
        self.orig_provider = backend_main._ai_provider
        self.orig_trader = backend_main._auto_trader
        backend_main.app.dependency_overrides[get_db] = override_get_db
        backend_main.app.dependency_overrides[backend_deps.verify_firebase_token] = lambda: "auto_uid"
        self.client = TestClient(backend_main.app)

    def tearDown(self) -> None:
        backend_main._auto_trader.stop("auto_uid")
        backend_main._ai_provider = self.orig_provider
        backend_main._auto_trader = self.orig_trader
        backend_main.app.dependency_overrides = self.orig_overrides
        self.engine.dispose()
        if os.path.exists(self.db_path):
            os.remove(self.db_path)

    def test_app_check_header_enforced_and_invalid_rejected_403(self) -> None:
        with patch("firebase_admin._apps", [object()]), \
             patch("firebase_admin.app_check.verify_token", side_effect=ValueError("bad token")):
            resp = self.client.get(
                "/api/v1/paper/orders",
                headers={"X-Firebase-AppCheck": "invalid-token"},
            )
            self.assertEqual(resp.status_code, 403)
            self.assertNotIn("invalid-token", resp.text)

        orig_settings = backend_deps.settings
        try:
            backend_deps.settings = type(orig_settings)(**{**orig_settings.__dict__, "enforce_app_check": True})
            missing = self.client.get("/api/v1/paper/orders")
            self.assertEqual(missing.status_code, 401)
        finally:
            backend_deps.settings = orig_settings

    def test_auto_trader_buy_sell_wait_duplicate_sl_tp_auth_halt_and_recovery(self) -> None:
        rising = _make_trend_candles("BTC/USDT", rising=True)
        now_ms = rising[-1].timestamp_ms
        current_feed = MarketFeedResult("BTC/USDT", "1h", rising, "Binance", True, False, now_ms)
        current_action = {"value": "SIMULATE_BUY"}
        ai_error = {"exc": None}

        class FakeAi:
            async def analyze(self, symbol, timeframe, tech, data_source, extra_context=""):
                if ai_error["exc"] is not None:
                    raise ai_error["exc"]
                return AiResearchResult(
                    symbol=symbol,
                    timeframe=timeframe,
                    bias="BULLISH" if current_action["value"] == "SIMULATE_BUY" else "BEARISH",
                    trend=tech.trend_label,
                    volatility_state=tech.volatility_label,
                    confidence_score=70,
                    calibration_note="Research only.",
                    indicator_summary="Test summary",
                    suggested_action=current_action["value"],
                    data_source=data_source,
                )

            async def chat(self, prompt, history, market_context=""):
                return "ok"

        async def fetcher(symbol, timeframe="1h", limit=160, allow_demo_fallback=False):
            return current_feed

        trader = AutoPaperTrader(
            session_factory=self.SessionLocal,
            market_fetcher=fetcher,
            ai_provider_getter=lambda: FakeAi(),
            max_consecutive_failures=2,
        )

        # 7. WAIT executes no order
        current_action["value"] = "HOLD_WAIT"
        outcome, _, cont = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertEqual(outcome, "HELD_WAIT")
        self.assertTrue(cont)
        with self.SessionLocal() as db:
            self.assertEqual(db.query(Order).count(), 0)

        # 5. BUY executes order
        current_action["value"] = "SIMULATE_BUY"
        outcome, _, cont = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertEqual(outcome, "EXECUTED_BUY")
        self.assertTrue(cont)

        # 8. Duplicate order prevented
        outcome, _, _ = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertEqual(outcome, "SKIPPED_DUPLICATE")

        # 10. Take profit triggers close & balance update
        with self.SessionLocal() as db:
            order = db.query(Order).filter(Order.status == "OPEN").first()
            tp_price = float(order.take_profit) + 10.0
        tp_candles = _make_trend_candles("BTC/USDT", rising=True)
        tp_candles[-1] = type(tp_candles[-1])(**{**tp_candles[-1].__dict__, "close": tp_price})
        current_feed = MarketFeedResult("BTC/USDT", "1h", tp_candles, "Binance", True, False, now_ms + 1000)
        current_action["value"] = "HOLD_WAIT"
        outcome, _, _ = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertEqual(outcome, "CLOSED_TAKE_PROFIT_HIT")

        # 6. SELL executes, then 9. SL closes it
        current_feed = MarketFeedResult("BTC/USDT", "1h", rising, "Binance", True, False, now_ms + 2000)
        current_action["value"] = "SIMULATE_SELL"
        outcome, _, _ = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertEqual(outcome, "EXECUTED_SELL")
        with self.SessionLocal() as db:
            sell_order = db.query(Order).filter(Order.status == "OPEN").first()
            sl_price = float(sell_order.stop_loss) + 10.0
        sl_candles = _make_trend_candles("BTC/USDT", rising=True)
        sl_candles[-1] = type(sl_candles[-1])(**{**sl_candles[-1].__dict__, "close": sl_price})
        current_feed = MarketFeedResult("BTC/USDT", "1h", sl_candles, "Binance", True, False, now_ms + 3000)
        current_action["value"] = "HOLD_WAIT"
        outcome, _, _ = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertEqual(outcome, "CLOSED_STOP_LOSS_HIT")
        with self.SessionLocal() as db:
            self.assertEqual(db.query(Trade).count(), 2)

        # 4. Market failure stops after max_consecutive_failures
        current_feed = MarketFeedResult("BTC/USDT", "1h", [], "Unavailable", False, True, 0, error="HTTP 503")
        _, _, c1 = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        _, _, c2 = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertTrue(c1)
        self.assertFalse(c2)

        # 13. Recovery resets consecutive failures, then App Check 403 halts immediately
        current_feed = MarketFeedResult("BTC/USDT", "1h", rising, "Binance", True, False, now_ms + 4000)
        outcome, _, c3 = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertEqual(outcome, "HELD_WAIT")
        self.assertTrue(c3)

        ai_error["exc"] = AiServiceUnavailableError("App Check HTTP 403 rejected", is_auth_error=True)
        outcome, _, c4 = asyncio.run(trader.run_cycle_once("auto_uid", "BTC/USDT", "1h", 250.0))
        self.assertEqual(outcome, "ERROR_AI_AUTH")
        self.assertFalse(c4)

        # 12. Start and Stop via HTTP routes
        backend_main._auto_trader = trader
        start_resp = self.client.post(
            "/api/v1/paper/auto/start",
            json={"symbol": "BTC/USDT", "timeframe": "1h", "notional_usd": 200.0, "interval_seconds": 60.0},
        )
        self.assertEqual(start_resp.status_code, 200)
        stop_resp = self.client.post("/api/v1/paper/auto/stop")
        self.assertEqual(stop_resp.status_code, 200)
        self.assertFalse(stop_resp.json()["active"])


if __name__ == "__main__":
    unittest.main()
