"""Initial Nexus AI 19-table schema

Revision ID: 001_initial_schema
Revises:
Create Date: 2026-12-16 00:00:00.000000+00:00
"""

from alembic import op
import sqlalchemy as sa

revision = "001_initial_schema"
down_revision = None
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "users",
        sa.Column("id", sa.String(128), primary_key=True),
        sa.Column("email", sa.String(320), unique=True, nullable=True),
        sa.Column("display_name", sa.String(160), nullable=False),
        sa.Column("role", sa.String(32), nullable=False, server_default="user"),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "user_settings",
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("language", sa.String(16), nullable=False, server_default="en"),
        sa.Column("theme", sa.String(32), nullable=False, server_default="dark_terminal"),
        sa.Column("timezone", sa.String(64), nullable=False, server_default="Asia/Dhaka"),
        sa.Column("https_only_browser", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("updated_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "browser_bookmarks",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("title", sa.String(200), nullable=False),
        sa.Column("url", sa.String(2048), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "browser_history_metadata",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("domain", sa.String(255), nullable=False),
        sa.Column("title", sa.String(200), nullable=False),
        sa.Column("url", sa.String(2048), nullable=False),
        sa.Column("visited_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "market_data_sources",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("name", sa.String(120), nullable=False),
        sa.Column("asset_class", sa.String(32), nullable=False),
        sa.Column("is_live", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("endpoint", sa.String(512), nullable=False),
    )

    op.create_table(
        "market_assets",
        sa.Column("symbol", sa.String(32), primary_key=True),
        sa.Column("display_name", sa.String(120), nullable=False),
        sa.Column("asset_class", sa.String(32), nullable=False),
        sa.Column("base_currency", sa.String(16), nullable=False),
        sa.Column("quote_currency", sa.String(16), nullable=False),
        sa.Column("pip_size", sa.Numeric(18, 8), nullable=False),
    )

    op.create_table(
        "market_candles",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column("symbol", sa.String(32), sa.ForeignKey("market_assets.symbol"), nullable=False, index=True),
        sa.Column("timeframe", sa.String(16), nullable=False, index=True),
        sa.Column("source_id", sa.String(64), sa.ForeignKey("market_data_sources.id"), nullable=False),
        sa.Column("timestamp_utc", sa.DateTime(timezone=True), nullable=False, index=True),
        sa.Column("open", sa.Numeric(18, 8), nullable=False),
        sa.Column("high", sa.Numeric(18, 8), nullable=False),
        sa.Column("low", sa.Numeric(18, 8), nullable=False),
        sa.Column("close", sa.Numeric(18, 8), nullable=False),
        sa.Column("volume", sa.Numeric(22, 8), nullable=False),
    )

    op.create_table(
        "strategies",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("name", sa.String(120), nullable=False),
        sa.Column("strategy_type", sa.String(64), nullable=False),
        sa.Column("enabled", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "strategy_versions",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("strategy_id", sa.String(64), sa.ForeignKey("strategies.id", ondelete="CASCADE"), nullable=False),
        sa.Column("version_num", sa.Integer(), nullable=False),
        sa.Column("parameters_json", sa.JSON(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "ai_analyses",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("symbol", sa.String(32), nullable=False),
        sa.Column("timeframe", sa.String(16), nullable=False),
        sa.Column("bias", sa.String(32), nullable=False),
        sa.Column("trend", sa.String(64), nullable=False),
        sa.Column("volatility_state", sa.String(32), nullable=False),
        sa.Column("confidence_score", sa.Integer(), nullable=False),
        sa.Column("calibration_note", sa.Text(), nullable=False),
        sa.Column("indicator_summary", sa.Text(), nullable=False),
        sa.Column("suggested_action", sa.String(32), nullable=False),
        sa.Column("data_source", sa.String(64), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "backtest_results",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("strategy_id", sa.String(64), sa.ForeignKey("strategies.id"), nullable=False),
        sa.Column("symbol", sa.String(32), nullable=False),
        sa.Column("timeframe", sa.String(16), nullable=False),
        sa.Column("in_sample_return_pct", sa.Numeric(10, 4), nullable=False),
        sa.Column("validation_return_pct", sa.Numeric(10, 4), nullable=False),
        sa.Column("out_of_sample_return_pct", sa.Numeric(10, 4), nullable=False),
        sa.Column("win_rate_pct", sa.Numeric(10, 4), nullable=False),
        sa.Column("profit_factor", sa.Numeric(10, 4), nullable=False),
        sa.Column("max_drawdown_pct", sa.Numeric(10, 4), nullable=False),
        sa.Column("total_trades", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "risk_profiles",
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("max_daily_loss_usd", sa.Numeric(18, 4), nullable=False, server_default="500.0"),
        sa.Column("max_position_size_usd", sa.Numeric(18, 4), nullable=False, server_default="1000.0"),
        sa.Column("max_open_positions", sa.Integer(), nullable=False, server_default="5"),
        sa.Column("max_exposure_pct", sa.Numeric(8, 2), nullable=False, server_default="50.0"),
        sa.Column("max_consecutive_losses", sa.Integer(), nullable=False, server_default="3"),
        sa.Column("emergency_stop_active", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("updated_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "portfolios",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), unique=True, nullable=False),
        sa.Column("is_virtual", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("starting_balance_usd", sa.Numeric(18, 4), nullable=False, server_default="10000.0"),
        sa.Column("virtual_balance_usd", sa.Numeric(18, 4), nullable=False, server_default="10000.0"),
        sa.Column("updated_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "orders",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("portfolio_id", sa.String(64), sa.ForeignKey("portfolios.id"), nullable=False),
        sa.Column("idempotency_key", sa.String(128), unique=True, nullable=False),
        sa.Column("symbol", sa.String(32), nullable=False),
        sa.Column("side", sa.String(16), nullable=False),
        sa.Column("notional_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("quantity", sa.Numeric(22, 8), nullable=False),
        sa.Column("entry_price", sa.Numeric(18, 8), nullable=False),
        sa.Column("stop_loss", sa.Numeric(18, 8), nullable=False),
        sa.Column("take_profit", sa.Numeric(18, 8), nullable=False),
        sa.Column("status", sa.String(24), nullable=False),
        sa.Column("strategy_id", sa.String(64), nullable=False),
        sa.Column("ai_analysis_id", sa.String(64), nullable=True),
        sa.Column("is_simulated", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("opened_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "trades",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("order_id", sa.String(64), sa.ForeignKey("orders.id", ondelete="CASCADE"), nullable=False),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("exit_price", sa.Numeric(18, 8), nullable=False),
        sa.Column("fee_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("slippage_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("gross_pnl_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("net_pnl_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("close_reason", sa.String(64), nullable=False),
        sa.Column("closed_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "transactions",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("portfolio_id", sa.String(64), sa.ForeignKey("portfolios.id"), nullable=False),
        sa.Column("tx_type", sa.String(32), nullable=False),
        sa.Column("amount_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("balance_after_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("reference_id", sa.String(64), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "daily_reports",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("report_date", sa.Date(), nullable=False),
        sa.Column("realized_pnl_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("trades_count", sa.Integer(), nullable=False),
        sa.Column("win_rate_pct", sa.Numeric(8, 2), nullable=False),
        sa.Column("max_drawdown_pct", sa.Numeric(8, 2), nullable=False),
    )

    op.create_table(
        "notifications",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("category", sa.String(32), nullable=False),
        sa.Column("title", sa.String(160), nullable=False),
        sa.Column("body", sa.Text(), nullable=False),
        sa.Column("is_read", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "audit_logs",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("event_type", sa.String(48), nullable=False),
        sa.Column("severity", sa.String(24), nullable=False),
        sa.Column("message", sa.Text(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )


def downgrade() -> None:
    for table in [
        "audit_logs",
        "notifications",
        "daily_reports",
        "transactions",
        "trades",
        "orders",
        "portfolios",
        "risk_profiles",
        "backtest_results",
        "ai_analyses",
        "strategy_versions",
        "strategies",
        "market_candles",
        "market_assets",
        "market_data_sources",
        "browser_history_metadata",
        "browser_bookmarks",
        "user_settings",
        "users",
    ]:
        op.drop_table(table)
