from dataclasses import dataclass
import math


@dataclass(frozen=True)
class Candle:
    timestamp_ms: int
    open: float
    high: float
    low: float
    close: float
    volume: float


@dataclass(frozen=True)
class TechnicalSnapshot:
    sma20: float
    ema20: float
    ema50: float
    ema200: float
    rsi14: float
    macd_line: float
    macd_signal: float
    macd_histogram: float
    bb_upper: float
    bb_middle: float
    bb_lower: float
    atr14: float
    stochastic_k: float
    stochastic_d: float
    support_level: float
    resistance_level: float
    volume_ratio: float
    trend_label: str
    volatility_label: str


def sma(values: list[float], period: int) -> list[float]:
    if not values or period <= 0:
        return []
    out: list[float] = []
    running = 0.0
    for idx, val in enumerate(values):
        running += val
        if idx >= period:
            running -= values[idx - period]
        window = min(idx + 1, period)
        out.append(running / window)
    return out


def ema(values: list[float], period: int) -> list[float]:
    if not values or period <= 0:
        return []
    k = 2.0 / (period + 1.0)
    out = [values[0]]
    for val in values[1:]:
        out.append(val * k + out[-1] * (1.0 - k))
    return out


def rsi(closes: list[float], period: int = 14) -> float:
    if len(closes) <= period:
        return 50.0
    gains: list[float] = []
    losses: list[float] = []
    for i in range(1, len(closes)):
        diff = closes[i] - closes[i - 1]
        gains.append(max(diff, 0.0))
        losses.append(max(-diff, 0.0))
    avg_gain = sum(gains[:period]) / period
    avg_loss = sum(losses[:period]) / period
    for i in range(period, len(gains)):
        avg_gain = (avg_gain * (period - 1) + gains[i]) / period
        avg_loss = (avg_loss * (period - 1) + losses[i]) / period
    if avg_loss == 0.0:
        return 100.0 if avg_gain > 0 else 50.0
    rs = avg_gain / avg_loss
    return 100.0 - (100.0 / (1.0 + rs))


def compute_full_snapshot(candles: list[Candle]) -> TechnicalSnapshot:
    if not candles:
        return TechnicalSnapshot(
            0, 0, 0, 0, 50, 0, 0, 0, 0, 0, 0, 0, 50, 50, 0, 0, 1.0, "NEUTRAL", "NORMAL"
        )
    closes = [c.close for c in candles]
    sma20_val = sma(closes, 20)[-1]
    ema20_val = ema(closes, 20)[-1]
    ema50_val = ema(closes, 50)[-1]
    ema200_val = ema(closes, 200)[-1]
    rsi_val = rsi(closes, 14)

    ema12 = ema(closes, 12)
    ema26 = ema(closes, 26)
    macd_series = [a - b for a, b in zip(ema12, ema26)]
    sig_series = ema(macd_series, 9)
    macd_line = macd_series[-1]
    macd_sig = sig_series[-1]
    macd_hist = macd_line - macd_sig

    window = closes[-min(20, len(closes)):]
    mean = sum(window) / len(window)
    variance = sum((x - mean) ** 2 for x in window) / len(window)
    std = math.sqrt(variance)
    bb_upper = mean + 2.0 * std
    bb_lower = mean - 2.0 * std

    trs: list[float] = []
    for i in range(1, len(candles)):
        prev_c = candles[i - 1].close
        c = candles[i]
        tr = max(c.high - c.low, abs(c.high - prev_c), abs(c.low - prev_c))
        trs.append(tr)
    atr_val = sum(trs[-min(14, len(trs)):]) / max(1, min(14, len(trs))) if trs else (candles[-1].high - candles[-1].low)

    stoch_window = candles[-min(14, len(candles)):]
    lo = min(c.low for c in stoch_window)
    hi = max(c.high for c in stoch_window)
    stoch_k = ((closes[-1] - lo) / (hi - lo) * 100.0) if hi > lo else 50.0

    sr_window = candles[-min(30, len(candles)):]
    support = min(c.low for c in sr_window)
    resistance = max(c.high for c in sr_window)

    vols = [c.volume for c in candles[-min(20, len(candles)):]]
    avg_vol = sum(vols) / max(1, len(vols))
    vol_ratio = (candles[-1].volume / avg_vol) if avg_vol > 0 else 1.0

    if ema20_val > ema50_val and closes[-1] > ema20_val:
        trend_label = "UPTREND"
    elif ema20_val < ema50_val and closes[-1] < ema20_val:
        trend_label = "DOWNTREND"
    else:
        trend_label = "RANGE_CONSOLIDATION"

    atr_pct = (atr_val / closes[-1] * 100.0) if closes[-1] > 0 else 0.0
    if atr_pct >= 1.8:
        vol_label = "HIGH_VOLATILITY"
    elif atr_pct <= 0.35:
        vol_label = "LOW_VOLATILITY"
    else:
        vol_label = "MODERATE_VOLATILITY"

    return TechnicalSnapshot(
        sma20=round(sma20_val, 6),
        ema20=round(ema20_val, 6),
        ema50=round(ema50_val, 6),
        ema200=round(ema200_val, 6),
        rsi14=round(rsi_val, 2),
        macd_line=round(macd_line, 6),
        macd_signal=round(macd_sig, 6),
        macd_histogram=round(macd_hist, 6),
        bb_upper=round(bb_upper, 6),
        bb_middle=round(mean, 6),
        bb_lower=round(bb_lower, 6),
        atr14=round(atr_val, 6),
        stochastic_k=round(stoch_k, 2),
        stochastic_d=round(stoch_k, 2),
        support_level=round(support, 6),
        resistance_level=round(resistance, 6),
        volume_ratio=round(vol_ratio, 2),
        trend_label=trend_label,
        volatility_label=vol_label,
    )
