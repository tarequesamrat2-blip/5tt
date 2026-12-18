from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
import re
from threading import Lock
import time

from sqlalchemy import text
from sqlalchemy.orm import Session

from app.config import Settings
from app.services.ai_provider import AiProvider
from app.services.market_data import fetch_live_candles
from app.services.sports_service import fetch_authorized_sports_feed

_SECRET_PATTERN = re.compile(r"(AIza[0-9A-Za-z\-_]{10,}|apiKey=[^&\s]+|key=[^&\s]+|Bearer\s+[A-Za-z0-9\-_\.]+)", re.IGNORECASE)


def sanitize_diagnostic_text(raw: str | None, known_secrets: tuple[str, ...] = ()) -> str:
    if not raw:
        return ""
    cleaned = _SECRET_PATTERN.sub("[REDACTED]", raw)
    for sec in known_secrets:
        s = sec.strip()
        if s and len(s) >= 4:
            cleaned = cleaned.replace(s, "[REDACTED]")
    return cleaned[:360]


@dataclass
class DiagnosticsTracker:
    _lock: Lock = Lock()
    last_successful_request_utc: str | None = None
    last_successful_component: str | None = None
    latest_error_message: str | None = None
    latest_error_utc: str | None = None
    latest_error_component: str | None = None

    def record_success(self, component: str) -> None:
        now_iso = datetime.now(timezone.utc).isoformat()
        with self._lock:
            self.last_successful_request_utc = now_iso
            self.last_successful_component = component

    def record_error(self, component: str, message: str) -> None:
        now_iso = datetime.now(timezone.utc).isoformat()
        cleaned = sanitize_diagnostic_text(message)
        with self._lock:
            self.latest_error_utc = now_iso
            self.latest_error_component = component
            self.latest_error_message = cleaned

    def snapshot(self) -> dict:
        with self._lock:
            return {
                "last_successful_request_utc": self.last_successful_request_utc,
                "last_successful_component": self.last_successful_component,
                "latest_error_message": self.latest_error_message,
                "latest_error_utc": self.latest_error_utc,
                "latest_error_component": self.latest_error_component,
            }


tracker = DiagnosticsTracker()


async def build_admin_diagnostics(
    *,
    db: Session,
    settings: Settings,
    ai_provider: AiProvider,
    run_live_probes: bool = True,
) -> dict:
    provider_key = str(getattr(ai_provider, "api_key", "") or "").strip()
    known_secrets = (
        settings.gemini_api_key,
        settings.the_odds_api_key,
        settings.api_sports_key,
        provider_key,
    )

    db_status = "UNREACHABLE"
    db_detail = ""
    try:
        db.execute(text("SELECT 1"))
        dialect = db.bind.dialect.name if db.bind is not None else "unknown"
        db_status = "CONNECTED"
        db_detail = f"SQLAlchemy ({dialect})"
        tracker.record_success("database")
    except Exception as exc:
        db_detail = sanitize_diagnostic_text(str(exc), known_secrets)
        tracker.record_error("database", db_detail)

    # Gemini AI status (never exposes key value)
    has_gemini_key = bool(provider_key or settings.gemini_api_key.strip())
    if not has_gemini_key:
        ai_status = "NOT_CONFIGURED"
        ai_detail = "GEMINI_API_KEY not set in backend environment (Android uses Firebase AI Logic)."
    elif run_live_probes:
        try:
            reply = await ai_provider.chat("Reply OK only.", [], "")
            if reply.strip():
                ai_status = "LIVE_VERIFIED"
                ai_detail = "Gemini REST responded to live probe."
                tracker.record_success("gemini_ai")
            else:
                ai_status = "ERROR"
                ai_detail = "Gemini REST returned empty probe response."
                tracker.record_error("gemini_ai", ai_detail)
        except Exception as exc:
            ai_status = "ERROR"
            ai_detail = sanitize_diagnostic_text(str(exc), known_secrets)
            tracker.record_error("gemini_ai", ai_detail)
    else:
        ai_status = "CONFIGURED_UNPROBED"
        ai_detail = f"Provider={settings.ai_provider}; API key present (redacted)."

    # Forex, Crypto, Sports live provider checks
    forex_info = {"status": "SKIPPED", "provider": "Yahoo Finance FX / Frankfurter", "latency_ms": 0, "detail": "Live probes skipped"}
    crypto_info = {"status": "SKIPPED", "provider": "Binance Spot REST / Kraken / CoinGecko", "latency_ms": 0, "detail": "Live probes skipped"}
    sports_info = {
        "status": "SKIPPED",
        "provider": "ESPN Public + Optional Odds Feeds",
        "latency_ms": 0,
        "detail": "Live probes skipped",
        "odds_api_configured": bool(settings.the_odds_api_key.strip()),
        "api_sports_configured": bool(settings.api_sports_key.strip()),
    }

    if run_live_probes:
        t0 = time.monotonic()
        fx = await fetch_live_candles("EUR/USD", "1h", limit=30, allow_demo_fallback=False)
        fx_ms = int((time.monotonic() - t0) * 1000)
        if fx.is_live and fx.candles:
            latest_fx = fx.candles[-1]
            forex_info = {
                "status": "STALE" if fx.is_stale else "LIVE",
                "provider": fx.data_source,
                "latency_ms": fx_ms,
                "detail": f"EUR/USD={latest_fx.close} ({len(fx.candles)} candles)",
                "timestamp_utc": datetime.fromtimestamp(fx.updated_at_ms / 1000, tz=timezone.utc).isoformat(),
            }
            tracker.record_success("forex_provider")
        else:
            fx_err = sanitize_diagnostic_text(fx.error or "Unavailable")
            forex_info = {"status": "ERROR", "provider": fx.data_source, "latency_ms": fx_ms, "detail": fx_err}
            tracker.record_error("forex_provider", fx_err)

        t1 = time.monotonic()
        cr = await fetch_live_candles("BTC/USDT", "1h", limit=30, allow_demo_fallback=False)
        cr_ms = int((time.monotonic() - t1) * 1000)
        if cr.is_live and cr.candles:
            latest_cr = cr.candles[-1]
            crypto_info = {
                "status": "STALE" if cr.is_stale else "LIVE",
                "provider": cr.data_source,
                "latency_ms": cr_ms,
                "detail": f"BTC/USDT={latest_cr.close} ({len(cr.candles)} candles)",
                "timestamp_utc": datetime.fromtimestamp(cr.updated_at_ms / 1000, tz=timezone.utc).isoformat(),
            }
            tracker.record_success("crypto_provider")
        else:
            cr_err = sanitize_diagnostic_text(cr.error or "Unavailable")
            crypto_info = {"status": "ERROR", "provider": cr.data_source, "latency_ms": cr_ms, "detail": cr_err}
            tracker.record_error("crypto_provider", cr_err)

        t2 = time.monotonic()
        sp = await fetch_authorized_sports_feed("FOOTBALL", {"ESPN_PUBLIC"})
        sp_ms = int((time.monotonic() - t2) * 1000)
        if sp.is_live_available or "no live or upcoming" in sp.status_message.lower():
            sports_info = {
                "status": "LIVE" if sp.is_live_available else "EMPTY_OK",
                "provider": "ESPN Public Feed",
                "latency_ms": sp_ms,
                "detail": sanitize_diagnostic_text(sp.status_message),
                "odds_api_configured": bool(settings.the_odds_api_key.strip()),
                "api_sports_configured": bool(settings.api_sports_key.strip()),
            }
            tracker.record_success("sports_provider")
        else:
            sp_err = sanitize_diagnostic_text(sp.status_message)
            sports_info = {
                "status": "ERROR",
                "provider": "ESPN Public Feed",
                "latency_ms": sp_ms,
                "detail": sp_err,
                "odds_api_configured": bool(settings.the_odds_api_key.strip()),
                "api_sports_configured": bool(settings.api_sports_key.strip()),
            }
            tracker.record_error("sports_provider", sp_err)

    telemetry = tracker.snapshot()
    return {
        "backend_status": "ONLINE" if db_status == "CONNECTED" else "DEGRADED",
        "database_status": db_status,
        "database_detail": db_detail,
        "gemini_ai_status": ai_status,
        "gemini_ai_detail": ai_detail,
        "forex_provider": forex_info,
        "crypto_provider": crypto_info,
        "sports_provider": sports_info,
        "last_successful_request_utc": telemetry["last_successful_request_utc"],
        "last_successful_component": telemetry["last_successful_component"],
        "latest_error_message": telemetry["latest_error_message"],
        "latest_error_utc": telemetry["latest_error_utc"],
        "latest_error_component": telemetry["latest_error_component"],
        "secrets_redacted": True,
        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
    }
