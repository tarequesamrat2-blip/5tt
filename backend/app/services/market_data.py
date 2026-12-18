import asyncio
from dataclasses import dataclass
from datetime import datetime, timezone
import json
import math
from typing import Any, Callable, Iterable
from urllib.parse import urlencode
from urllib.request import Request as UrlRequest, urlopen

try:
    import httpx
except ImportError:
    httpx = None  # type: ignore[assignment]

from app.services.indicators import Candle

CRYPTO_SYMBOLS: dict[str, dict[str, str]] = {
    "BTC/USDT": {"binance": "BTCUSDT", "kraken": "XBTUSDT", "coingecko": "bitcoin"},
    "ETH/USDT": {"binance": "ETHUSDT", "kraken": "ETHUSDT", "coingecko": "ethereum"},
    "BNB/USDT": {"binance": "BNBUSDT", "kraken": "", "coingecko": "binancecoin"},
    "SOL/USDT": {"binance": "SOLUSDT", "kraken": "SOLUSDT", "coingecko": "solana"},
    "XRP/USDT": {"binance": "XRPUSDT", "kraken": "XRPUSDT", "coingecko": "ripple"},
}

FOREX_SYMBOLS: dict[str, dict[str, str]] = {
    "EUR/USD": {"yahoo": "EURUSD=X", "base": "EUR", "quote": "USD"},
    "GBP/USD": {"yahoo": "GBPUSD=X", "base": "GBP", "quote": "USD"},
    "USD/JPY": {"yahoo": "USDJPY=X", "base": "USD", "quote": "JPY"},
    "USD/CHF": {"yahoo": "USDCHF=X", "base": "USD", "quote": "CHF"},
    "AUD/USD": {"yahoo": "AUDUSD=X", "base": "AUD", "quote": "USD"},
    "USD/CAD": {"yahoo": "USDCAD=X", "base": "USD", "quote": "CAD"},
    "NZD/USD": {"yahoo": "NZDUSD=X", "base": "NZD", "quote": "USD"},
}

TIMEFRAME_MAP: dict[str, dict[str, str | int]] = {
    "1m": {"step_ms": 60_000, "binance": "1m", "kraken": 1, "yahoo_interval": "1m", "yahoo_range": "1d", "cg_days": "1"},
    "5m": {"step_ms": 300_000, "binance": "5m", "kraken": 5, "yahoo_interval": "5m", "yahoo_range": "5d", "cg_days": "1"},
    "15m": {"step_ms": 900_000, "binance": "15m", "kraken": 15, "yahoo_interval": "15m", "yahoo_range": "5d", "cg_days": "2"},
    "1h": {"step_ms": 3_600_000, "binance": "1h", "kraken": 60, "yahoo_interval": "60m", "yahoo_range": "1mo", "cg_days": "7"},
    "4h": {"step_ms": 14_400_000, "binance": "4h", "kraken": 240, "yahoo_interval": "60m", "yahoo_range": "3mo", "cg_days": "30"},
    "1d": {"step_ms": 86_400_000, "binance": "1d", "kraken": 1440, "yahoo_interval": "1d", "yahoo_range": "1y", "cg_days": "90"},
}


@dataclass(frozen=True)
class MarketFeedResult:
    symbol: str
    timeframe: str
    candles: list[Candle]
    data_source: str
    is_live: bool
    is_stale: bool
    updated_at_ms: int
    error: str | None = None


def normalize_symbol(raw_symbol: str) -> str:
    cleaned = raw_symbol.strip().upper().replace("-", "/")
    if cleaned in CRYPTO_SYMBOLS or cleaned in FOREX_SYMBOLS:
        return cleaned
    for canonical, meta in CRYPTO_SYMBOLS.items():
        if cleaned == meta["binance"]:
            return canonical
    no_slash = cleaned.replace("/", "")
    for canonical in FOREX_SYMBOLS:
        if canonical.replace("/", "") == no_slash:
            return canonical
    return cleaned


def timeframe_step_ms(timeframe: str) -> int:
    return int(TIMEFRAME_MAP.get(timeframe, TIMEFRAME_MAP["1h"])["step_ms"])


def generate_demo_candles(symbol: str, count: int = 120, step_ms: int = 3_600_000) -> list[Candle]:
    normalized = normalize_symbol(symbol)
    base_prices = {
        "BTC/USDT": 84_500.0,
        "ETH/USDT": 3_120.0,
        "SOL/USDT": 178.0,
        "BNB/USDT": 612.0,
        "XRP/USDT": 2.18,
        "EUR/USD": 1.0845,
        "GBP/USD": 1.2690,
        "USD/JPY": 152.40,
        "USD/CHF": 0.8815,
        "AUD/USD": 0.6540,
        "USD/CAD": 1.3890,
        "NZD/USD": 0.5980,
    }
    base = base_prices.get(normalized, 100.0)
    vol_scale = base * 0.004
    now_ms = int(datetime.now(timezone.utc).timestamp() * 1000)
    candles: list[Candle] = []
    price = base
    for i in range(count):
        ts = now_ms - (count - i) * step_ms
        wave = math.sin(i * 0.24) * vol_scale + math.cos(i * 0.09) * vol_scale * 0.6
        open_p = price
        close_p = max(0.0001, open_p + wave)
        high_p = max(open_p, close_p) + vol_scale * 0.45
        low_p = max(0.0001, min(open_p, close_p) - vol_scale * 0.45)
        candles.append(
            Candle(
                timestamp_ms=ts,
                open=round(open_p, 6),
                high=round(high_p, 6),
                low=round(low_p, 6),
                close=round(close_p, 6),
                volume=round(1000.0 + abs(math.sin(i * 0.5)) * 850.0, 2),
            )
        )
        price = close_p
    return candles


def _validate_candles(candles: Iterable[Candle], stale_threshold_ms: int) -> tuple[list[Candle], bool]:
    sorted_candles = sorted(candles, key=lambda c: c.timestamp_ms)
    if len(sorted_candles) < 25:
        return [], True
    now_ms = int(datetime.now(timezone.utc).timestamp() * 1000)
    latest_age_ms = max(0, now_ms - sorted_candles[-1].timestamp_ms)
    return sorted_candles, latest_age_ms > stale_threshold_ms


async def _http_get_json(
    url: str,
    params: dict[str, Any] | None = None,
    headers: dict[str, str] | None = None,
    client: Any = None,
    http_get: Callable[..., Any] | None = None,
) -> Any:
    if http_get is not None:
        return await http_get(url, params=params, headers=headers)
    if client is not None and httpx is not None:
        resp = await client.get(url, params=params, headers=headers)
        resp.raise_for_status()
        return resp.json()
    if httpx is not None:
        async with httpx.AsyncClient(timeout=10.0, follow_redirects=True) as local_client:
            resp = await local_client.get(url, params=params, headers=headers)
            resp.raise_for_status()
            return resp.json()

    full_url = f"{url}?{urlencode(params)}" if params else url

    def _sync_get() -> Any:
        req = UrlRequest(full_url, headers=headers or {})
        with urlopen(req, timeout=10.0) as resp:
            return json.loads(resp.read().decode("utf-8"))

    return await asyncio.to_thread(_sync_get)


def _parse_binance_candles(rows: list[Any]) -> list[Candle]:
    candles: list[Candle] = []
    for row in rows:
        open_p, high_p, low_p, close_p = float(row[1]), float(row[2]), float(row[3]), float(row[4])
        if min(open_p, high_p, low_p, close_p) <= 0 or high_p < low_p:
            continue
        candles.append(
            Candle(
                timestamp_ms=int(row[0]),
                open=open_p,
                high=high_p,
                low=low_p,
                close=close_p,
                volume=max(0.0, float(row[5])),
            )
        )
    return candles


def _parse_kraken_candles(payload: dict[str, Any]) -> list[Candle]:
    if payload.get("error"):
        raise RuntimeError(", ".join(payload["error"]))
    result = payload.get("result", {})
    rows = next((v for k, v in result.items() if k != "last" and isinstance(v, list)), [])
    candles: list[Candle] = []
    for row in rows[-180:]:
        open_p, high_p, low_p, close_p = float(row[1]), float(row[2]), float(row[3]), float(row[4])
        if min(open_p, high_p, low_p, close_p) <= 0 or high_p < low_p:
            continue
        candles.append(
            Candle(
                timestamp_ms=int(row[0]) * 1000,
                open=open_p,
                high=high_p,
                low=low_p,
                close=close_p,
                volume=max(0.0, float(row[6])),
            )
        )
    return candles


def _parse_coingecko_candles(payload: dict[str, Any]) -> list[Candle]:
    prices = payload.get("prices", [])
    volumes = payload.get("total_volumes", [])
    vol_map = {int(v[0]): float(v[1]) for v in volumes if len(v) >= 2}
    candles: list[Candle] = []
    prev_close: float | None = None
    for row in prices[-180:]:
        ts, price = int(row[0]), float(row[1])
        if price <= 0:
            continue
        op = prev_close if prev_close is not None else price
        spread = abs(price - op) * 0.25 + price * 0.0005
        candles.append(
            Candle(
                timestamp_ms=ts,
                open=op,
                high=max(op, price) + spread,
                low=max(0.0001, min(op, price) - spread),
                close=price,
                volume=max(0.0, vol_map.get(ts, 0.0)),
            )
        )
        prev_close = price
    return candles


def _parse_yahoo_forex_candles(payload: dict[str, Any]) -> list[Candle]:
    chart = payload.get("chart", {})
    if chart.get("error"):
        raise RuntimeError(str(chart["error"]))
    result = chart["result"][0]
    timestamps = result.get("timestamp", [])
    quote = result["indicators"]["quote"][0]
    opens = quote.get("open", [])
    highs = quote.get("high", [])
    lows = quote.get("low", [])
    closes = quote.get("close", [])
    volumes = quote.get("volume", [])
    candles: list[Candle] = []
    for idx, ts in enumerate(timestamps):
        o = opens[idx] if idx < len(opens) else None
        h = highs[idx] if idx < len(highs) else None
        l = lows[idx] if idx < len(lows) else None
        c = closes[idx] if idx < len(closes) else None
        if None in (o, h, l, c):
            continue
        op, hi, lo, cl = float(o), float(h), float(l), float(c)
        if min(op, hi, lo, cl) <= 0 or hi < lo:
            continue
        vol = float(volumes[idx]) if idx < len(volumes) and volumes[idx] is not None else 0.0
        candles.append(
            Candle(
                timestamp_ms=int(ts) * 1000,
                open=op,
                high=hi,
                low=lo,
                close=cl,
                volume=max(0.0, vol),
            )
        )
    return candles


def _parse_frankfurter_candles(payload: dict[str, Any], quote: str) -> list[Candle]:
    rates = payload.get("rates", {})
    candles: list[Candle] = []
    prev_close: float | None = None
    for date_str in sorted(rates.keys()):
        val = rates[date_str].get(quote)
        if val is None:
            continue
        close_p = float(val)
        if close_p <= 0:
            continue
        op = prev_close if prev_close is not None else close_p
        pad = close_p * 0.0012
        ts_ms = int(datetime.fromisoformat(f"{date_str}T16:00:00+00:00").timestamp() * 1000)
        candles.append(
            Candle(
                timestamp_ms=ts_ms,
                open=op,
                high=max(op, close_p) + pad,
                low=max(0.0001, min(op, close_p) - pad),
                close=close_p,
                volume=0.0,
            )
        )
        prev_close = close_p
    return candles


async def fetch_live_candles(
    symbol: str,
    timeframe: str = "1h",
    limit: int = 160,
    allow_demo_fallback: bool = False,
    client: Any = None,
    http_get: Callable[..., Any] | None = None,
) -> MarketFeedResult:
    canonical = normalize_symbol(symbol)
    tf = timeframe if timeframe in TIMEFRAME_MAP else "1h"
    tf_meta = TIMEFRAME_MAP[tf]
    now_ms = int(datetime.now(timezone.utc).timestamp() * 1000)
    errors: list[str] = []

    if canonical in CRYPTO_SYMBOLS:
        crypto = CRYPTO_SYMBOLS[canonical]
        stale_limit = max(int(tf_meta["step_ms"]) * 4, 2 * 3_600_000)

        try:
            raw = await _http_get_json(
                "https://api.binance.com/api/v3/klines",
                params={"symbol": crypto["binance"], "interval": str(tf_meta["binance"]), "limit": limit},
                client=client,
                http_get=http_get,
            )
            valid, is_stale = _validate_candles(_parse_binance_candles(raw), stale_limit)
            if valid:
                return MarketFeedResult(
                    symbol=canonical,
                    timeframe=tf,
                    candles=valid,
                    data_source="Binance Spot REST",
                    is_live=True,
                    is_stale=is_stale,
                    updated_at_ms=now_ms,
                )
        except Exception as exc:
            errors.append(f"Binance: {exc}")

        if crypto["kraken"]:
            try:
                raw = await _http_get_json(
                    "https://api.kraken.com/0/public/OHLC",
                    params={"pair": crypto["kraken"], "interval": int(tf_meta["kraken"])},
                    client=client,
                    http_get=http_get,
                )
                valid, is_stale = _validate_candles(_parse_kraken_candles(raw), stale_limit)
                if valid:
                    return MarketFeedResult(
                        symbol=canonical,
                        timeframe=tf,
                        candles=valid,
                        data_source="Kraken Public OHLC",
                        is_live=True,
                        is_stale=is_stale,
                        updated_at_ms=now_ms,
                    )
            except Exception as exc:
                errors.append(f"Kraken: {exc}")

        try:
            raw = await _http_get_json(
                f"https://api.coingecko.com/api/v3/coins/{crypto['coingecko']}/market_chart",
                params={"vs_currency": "usd", "days": str(tf_meta["cg_days"])},
                client=client,
                http_get=http_get,
            )
            valid, is_stale = _validate_candles(_parse_coingecko_candles(raw), stale_limit * 2)
            if valid:
                return MarketFeedResult(
                    symbol=canonical,
                    timeframe=tf,
                    candles=valid,
                    data_source="CoinGecko Market Chart",
                    is_live=True,
                    is_stale=is_stale,
                    updated_at_ms=now_ms,
                )
        except Exception as exc:
            errors.append(f"CoinGecko: {exc}")

    elif canonical in FOREX_SYMBOLS:
        fx = FOREX_SYMBOLS[canonical]
        fx_stale_limit = 72 * 3_600_000
        try:
            raw = await _http_get_json(
                f"https://query1.finance.yahoo.com/v8/finance/chart/{fx['yahoo']}",
                params={"interval": str(tf_meta["yahoo_interval"]), "range": str(tf_meta["yahoo_range"])},
                headers={"User-Agent": "NexusAI-Research/1.0"},
                client=client,
                http_get=http_get,
            )
            valid, is_stale = _validate_candles(_parse_yahoo_forex_candles(raw), fx_stale_limit)
            if valid:
                return MarketFeedResult(
                    symbol=canonical,
                    timeframe=tf,
                    candles=valid,
                    data_source="Yahoo Finance FX",
                    is_live=True,
                    is_stale=is_stale,
                    updated_at_ms=now_ms,
                )
        except Exception as exc:
            errors.append(f"YahooFX: {exc}")

        try:
            end_date = datetime.now(timezone.utc).date()
            start_date = end_date.fromordinal(end_date.toordinal() - 90)
            raw = await _http_get_json(
                f"https://api.frankfurter.dev/v1/{start_date.isoformat()}..{end_date.isoformat()}",
                params={"from": fx["base"], "to": fx["quote"]},
                client=client,
                http_get=http_get,
            )
            valid, is_stale = _validate_candles(_parse_frankfurter_candles(raw, fx["quote"]), 7 * 86_400_000)
            if valid:
                return MarketFeedResult(
                    symbol=canonical,
                    timeframe=tf,
                    candles=valid,
                    data_source="Frankfurter ECB Reference",
                    is_live=True,
                    is_stale=is_stale,
                    updated_at_ms=now_ms,
                )
        except Exception as exc:
            errors.append(f"Frankfurter: {exc}")
    else:
        errors.append(f"Unsupported symbol: {symbol}")

    if allow_demo_fallback:
        return MarketFeedResult(
            symbol=canonical,
            timeframe=tf,
            candles=generate_demo_candles(canonical, count=limit, step_ms=int(tf_meta["step_ms"])),
            data_source="HISTORICAL_DEMO_FALLBACK",
            is_live=False,
            is_stale=False,
            updated_at_ms=now_ms,
            error="; ".join(errors) if errors else "Explicit demo fallback enabled",
        )

    return MarketFeedResult(
        symbol=canonical,
        timeframe=tf,
        candles=[],
        data_source="Unavailable",
        is_live=False,
        is_stale=True,
        updated_at_ms=now_ms,
        error="; ".join(errors) if errors else "Live market feed unavailable",
    )
