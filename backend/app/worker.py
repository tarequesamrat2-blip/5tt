import asyncio
from datetime import datetime, timezone
import logging

import httpx

from app.config import get_settings
from app.services.indicators import compute_full_snapshot
from app.services.market_data import fetch_live_candles

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")
logger = logging.getLogger("nexus.worker")

WATCHED_SYMBOLS = (
    "BTC/USDT",
    "ETH/USDT",
    "BNB/USDT",
    "SOL/USDT",
    "XRP/USDT",
    "EUR/USD",
    "GBP/USD",
    "USD/JPY",
    "USD/CHF",
    "AUD/USD",
    "USD/CAD",
    "NZD/USD",
)


async def poll_watchlist_once(client: httpx.AsyncClient, allow_demo_fallback: bool = False) -> None:
    for symbol in WATCHED_SYMBOLS:
        feed = await fetch_live_candles(
            symbol=symbol,
            timeframe="1h",
            limit=80,
            allow_demo_fallback=allow_demo_fallback,
            client=client,
        )
        if not feed.candles:
            logger.warning("Feed unavailable %s: %s", symbol, feed.error)
            continue

        snap = compute_full_snapshot(feed.candles)
        latest = feed.candles[-1]
        prev = feed.candles[-2] if len(feed.candles) > 1 else latest
        move_pct = ((latest.close - prev.close) / prev.close * 100.0) if prev.close > 0 else 0.0
        logger.info(
            "Heartbeat %s (%s) @ %s | price=%.5f trend=%s rsi=%.2f move=%.2f%%",
            feed.symbol,
            feed.data_source,
            datetime.now(timezone.utc).isoformat(),
            latest.close,
            snap.trend_label,
            snap.rsi14,
            move_pct,
        )
        if snap.rsi14 >= 70.0 or snap.rsi14 <= 30.0 or abs(move_pct) >= 2.5:
            logger.warning(
                "CONDITION ALERT %s: RSI=%.2f, move=%.2f%% (source=%s)",
                feed.symbol,
                snap.rsi14,
                move_pct,
                feed.data_source,
            )


async def run_worker_loop() -> None:
    settings = get_settings()
    logger.info(
        "Starting Nexus AI background market worker (env=%s, live_only=%s)",
        settings.app_env,
        not settings.allow_demo_fallback,
    )
    async with httpx.AsyncClient(timeout=10.0) as client:
        while True:
            await poll_watchlist_once(client, allow_demo_fallback=settings.allow_demo_fallback)
            await asyncio.sleep(30)


if __name__ == "__main__":
    asyncio.run(run_worker_loop())
