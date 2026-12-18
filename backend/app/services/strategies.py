from dataclasses import dataclass

from app.services.indicators import Candle, ema, rsi


@dataclass(frozen=True)
class BacktestSummary:
    symbol: str
    timeframe: str
    strategy_type: str
    in_sample_return_pct: float
    validation_return_pct: float
    out_of_sample_return_pct: float
    win_rate_pct: float
    profit_factor: float
    max_drawdown_pct: float
    total_trades: int


def _generate_signal(strategy_type: str, history: list[Candle]) -> str:
    if len(history) < 26:
        return "HOLD"
    closes = [c.close for c in history]
    ema20_val = ema(closes, 20)[-1]
    ema50_val = ema(closes, 50)[-1]
    rsi_val = rsi(closes, 14)

    if strategy_type == "TREND_FOLLOWING":
        if ema20_val > ema50_val and 48.0 <= rsi_val <= 70.0:
            return "BUY"
        if ema20_val < ema50_val and 30.0 <= rsi_val <= 52.0:
            return "SELL"
        return "HOLD"

    if strategy_type == "MEAN_REVERSION":
        window = closes[-20:]
        mean = sum(window) / len(window)
        std = (sum((x - mean) ** 2 for x in window) / len(window)) ** 0.5
        if closes[-1] < mean - 1.8 * std and rsi_val < 36.0:
            return "BUY"
        if closes[-1] > mean + 1.8 * std and rsi_val > 64.0:
            return "SELL"
        return "HOLD"

    # BREAKOUT_DETECTION
    lookback = history[-21:-1]
    if not lookback:
        return "HOLD"
    hi = max(c.high for c in lookback)
    lo = min(c.low for c in lookback)
    if closes[-1] > hi:
        return "BUY"
    if closes[-1] < lo:
        return "SELL"
    return "HOLD"


def _run_segment(
    candles: list[Candle],
    strategy_type: str,
    starting_capital: float,
    fee_bps: float,
    slippage_bps: float,
) -> tuple[float, int, int, float, float, float]:
    if len(candles) < 35:
        return 0.0, 0, 0, 0.0, 0.0, 0.0

    equity = starting_capital
    peak = starting_capital
    max_dd = 0.0
    wins = 0
    losses = 0
    gross_profit = 0.0
    gross_loss = 0.0
    position_side: str | None = None
    entry_price = 0.0
    cost_rate = (fee_bps + slippage_bps) / 10_000.0

    for i in range(30, len(candles) - 1):
        # Zero look-ahead: only slice up to bar i, execute on bar i+1 open
        history = candles[: i + 1]
        next_open = candles[i + 1].open
        sig = _generate_signal(strategy_type, history)

        if position_side is None and sig in ("BUY", "SELL"):
            position_side = sig
            entry_price = next_open * (1 + cost_rate if sig == "BUY" else 1 - cost_rate)
        elif position_side is not None and (sig != position_side or i == len(candles) - 2):
            exit_price = next_open * (1 - cost_rate if position_side == "BUY" else 1 + cost_rate)
            notional = equity * 0.10
            qty = notional / entry_price if entry_price > 0 else 0.0
            raw_pnl = (exit_price - entry_price) * qty if position_side == "BUY" else (entry_price - exit_price) * qty
            equity += raw_pnl
            if raw_pnl >= 0:
                wins += 1
                gross_profit += raw_pnl
            else:
                losses += 1
                gross_loss += abs(raw_pnl)
            position_side = None
            peak = max(peak, equity)
            dd = ((peak - equity) / peak * 100.0) if peak > 0 else 0.0
            max_dd = max(max_dd, dd)

    ret_pct = ((equity - starting_capital) / starting_capital) * 100.0
    return ret_pct, wins, losses, gross_profit, gross_loss, max_dd


def run_walk_forward_backtest(
    symbol: str,
    timeframe: str,
    strategy_type: str,
    candles: list[Candle],
    starting_capital_usd: float = 10_000.0,
    fee_bps: float = 10.0,
    slippage_bps: float = 5.0,
) -> BacktestSummary:
    n = len(candles)
    split1 = int(n * 0.60)
    split2 = int(n * 0.80)
    in_sample = candles[:split1]
    validation = candles[max(0, split1 - 30) : split2]
    out_sample = candles[max(0, split2 - 30) :]

    is_ret, w1, l1, gp1, gl1, dd1 = _run_segment(in_sample, strategy_type, starting_capital_usd, fee_bps, slippage_bps)
    val_ret, w2, l2, gp2, gl2, dd2 = _run_segment(validation, strategy_type, starting_capital_usd, fee_bps, slippage_bps)
    oos_ret, w3, l3, gp3, gl3, dd3 = _run_segment(out_sample, strategy_type, starting_capital_usd, fee_bps, slippage_bps)

    total_wins = w1 + w2 + w3
    total_trades = total_wins + l1 + l2 + l3
    total_gp = gp1 + gp2 + gp3
    total_gl = gl1 + gl2 + gl3
    win_rate = (total_wins / total_trades * 100.0) if total_trades > 0 else 0.0
    profit_factor = (total_gp / total_gl) if total_gl > 0 else (total_gp if total_gp > 0 else 0.0)
    max_dd = max(dd1, dd2, dd3)

    return BacktestSummary(
        symbol=symbol,
        timeframe=timeframe,
        strategy_type=strategy_type,
        in_sample_return_pct=round(is_ret, 2),
        validation_return_pct=round(val_ret, 2),
        out_of_sample_return_pct=round(oos_ret, 2),
        win_rate_pct=round(win_rate, 2),
        profit_factor=round(profit_factor, 2),
        max_drawdown_pct=round(max_dd, 2),
        total_trades=total_trades,
    )
