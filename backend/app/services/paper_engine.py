from dataclasses import dataclass
from decimal import Decimal, ROUND_HALF_UP


def round_money(value: Decimal) -> Decimal:
    return value.quantize(Decimal("0.0001"), rounding=ROUND_HALF_UP)


@dataclass(frozen=True)
class SimulatedSettlement:
    gross_pnl_usd: Decimal
    fee_usd: Decimal
    slippage_usd: Decimal
    net_pnl_usd: Decimal
    new_virtual_balance_usd: Decimal


def settle_simulated_close(
    *,
    side: str,
    quantity: Decimal,
    entry_price: Decimal,
    exit_price: Decimal,
    current_virtual_balance_usd: Decimal,
    fee_bps: Decimal = Decimal("10"),
    slippage_bps: Decimal = Decimal("5"),
) -> SimulatedSettlement:
    notional_exit = quantity * exit_price
    fee_usd = round_money(notional_exit * fee_bps / Decimal("10000"))
    slippage_usd = round_money(notional_exit * slippage_bps / Decimal("10000"))

    if side == "BUY":
        gross_pnl = (exit_price - entry_price) * quantity
    else:
        gross_pnl = (entry_price - exit_price) * quantity
    gross_pnl = round_money(gross_pnl)
    net_pnl = round_money(gross_pnl - fee_usd - slippage_usd)
    new_balance = round_money(current_virtual_balance_usd + net_pnl)

    return SimulatedSettlement(
        gross_pnl_usd=gross_pnl,
        fee_usd=fee_usd,
        slippage_usd=slippage_usd,
        net_pnl_usd=net_pnl,
        new_virtual_balance_usd=new_balance,
    )
