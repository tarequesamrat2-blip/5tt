from dataclasses import dataclass


@dataclass(frozen=True)
class RiskDecision:
    approved: bool
    reason: str


@dataclass(frozen=True)
class RiskContext:
    emergency_stop_active: bool
    strategy_enabled: bool
    data_age_seconds: int
    existing_idempotency_keys: set[str]
    today_realized_loss_usd: float
    max_daily_loss_usd: float
    requested_notional_usd: float
    max_position_size_usd: float
    open_positions_count: int
    max_open_positions: int
    current_exposure_usd: float
    virtual_balance_usd: float
    max_exposure_pct: float
    consecutive_losses: int
    max_consecutive_losses: int
    stop_loss: float
    take_profit: float
    idempotency_key: str
    side: str = ""
    entry_price: float = 0.0


def evaluate_risk(ctx: RiskContext, max_data_age_seconds: int = 180) -> RiskDecision:
    if ctx.emergency_stop_active:
        return RiskDecision(False, "BLOCKED: Emergency Stop (Kill-Switch) is active.")
    if not ctx.strategy_enabled:
        return RiskDecision(False, "BLOCKED: Strategy is disabled.")
    if ctx.data_age_seconds > max_data_age_seconds:
        return RiskDecision(False, f"BLOCKED: Market data stale ({ctx.data_age_seconds}s > {max_data_age_seconds}s).")
    if ctx.idempotency_key in ctx.existing_idempotency_keys:
        return RiskDecision(False, "BLOCKED: Duplicate order idempotency key.")
    if ctx.stop_loss <= 0.0 or ctx.take_profit <= 0.0:
        return RiskDecision(False, "BLOCKED: Valid stop-loss and take-profit are required.")
    if ctx.entry_price > 0.0:
        if ctx.side == "BUY" and not (ctx.stop_loss < ctx.entry_price < ctx.take_profit):
            return RiskDecision(False, "BLOCKED: BUY orders require stop-loss < entry price < take-profit.")
        if ctx.side == "SELL" and not (ctx.take_profit < ctx.entry_price < ctx.stop_loss):
            return RiskDecision(False, "BLOCKED: SELL orders require take-profit < entry price < stop-loss.")
    if ctx.today_realized_loss_usd >= ctx.max_daily_loss_usd:
        return RiskDecision(False, "BLOCKED: Maximum daily simulated loss limit reached.")
    if ctx.requested_notional_usd > ctx.max_position_size_usd:
        return RiskDecision(False, "BLOCKED: Order size exceeds max position limit.")
    if ctx.requested_notional_usd > ctx.virtual_balance_usd:
        return RiskDecision(False, "BLOCKED: Insufficient virtual balance.")
    if ctx.open_positions_count >= ctx.max_open_positions:
        return RiskDecision(False, "BLOCKED: Maximum open positions limit reached.")
    projected_exposure_pct = (
        ((ctx.current_exposure_usd + ctx.requested_notional_usd) / ctx.virtual_balance_usd) * 100.0
        if ctx.virtual_balance_usd > 0
        else 100.0
    )
    if projected_exposure_pct > ctx.max_exposure_pct:
        return RiskDecision(False, "BLOCKED: Portfolio exposure limit exceeded.")
    if ctx.consecutive_losses >= ctx.max_consecutive_losses:
        return RiskDecision(False, "BLOCKED: Consecutive loss circuit-breaker tripped.")
    return RiskDecision(True, "APPROVED: All simulated risk checks passed.")
