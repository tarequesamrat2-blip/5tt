from datetime import date, datetime, timezone
from decimal import Decimal
from sqlalchemy import (
    Boolean,
    Date,
    DateTime,
    ForeignKey,
    Integer,
    JSON,
    Numeric,
    String,
    Text,
)
from sqlalchemy.orm import Mapped, mapped_column

from app.database import Base


def utcnow() -> datetime:
    return datetime.now(timezone.utc)


class User(Base):
    __tablename__ = "users"
    id: Mapped[str] = mapped_column(String(128), primary_key=True)
    email: Mapped[str | None] = mapped_column(String(320), unique=True, nullable=True)
    display_name: Mapped[str] = mapped_column(String(160), nullable=False)
    role: Mapped[str] = mapped_column(String(32), default="user", nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class UserSetting(Base):
    __tablename__ = "user_settings"
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    language: Mapped[str] = mapped_column(String(16), default="en", nullable=False)
    theme: Mapped[str] = mapped_column(String(32), default="dark_terminal", nullable=False)
    timezone: Mapped[str] = mapped_column(String(64), default="Asia/Dhaka", nullable=False)
    https_only_browser: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class BrowserBookmark(Base):
    __tablename__ = "browser_bookmarks"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    title: Mapped[str] = mapped_column(String(200), nullable=False)
    url: Mapped[str] = mapped_column(String(2048), nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class BrowserHistoryMetadata(Base):
    __tablename__ = "browser_history_metadata"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    domain: Mapped[str] = mapped_column(String(255), nullable=False)
    title: Mapped[str] = mapped_column(String(200), nullable=False)
    url: Mapped[str] = mapped_column(String(2048), nullable=False)
    visited_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class MarketDataSource(Base):
    __tablename__ = "market_data_sources"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    name: Mapped[str] = mapped_column(String(120), nullable=False)
    asset_class: Mapped[str] = mapped_column(String(32), nullable=False)
    is_live: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    endpoint: Mapped[str] = mapped_column(String(512), nullable=False)


class MarketAsset(Base):
    __tablename__ = "market_assets"
    symbol: Mapped[str] = mapped_column(String(32), primary_key=True)
    display_name: Mapped[str] = mapped_column(String(120), nullable=False)
    asset_class: Mapped[str] = mapped_column(String(32), nullable=False)
    base_currency: Mapped[str] = mapped_column(String(16), nullable=False)
    quote_currency: Mapped[str] = mapped_column(String(16), nullable=False)
    pip_size: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)


class MarketCandle(Base):
    __tablename__ = "market_candles"
    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    symbol: Mapped[str] = mapped_column(ForeignKey("market_assets.symbol"), index=True, nullable=False)
    timeframe: Mapped[str] = mapped_column(String(16), index=True, nullable=False)
    source_id: Mapped[str] = mapped_column(ForeignKey("market_data_sources.id"), nullable=False)
    timestamp_utc: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True, nullable=False)
    open: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)
    high: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)
    low: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)
    close: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)
    volume: Mapped[Decimal] = mapped_column(Numeric(22, 8), nullable=False)


class Strategy(Base):
    __tablename__ = "strategies"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    name: Mapped[str] = mapped_column(String(120), nullable=False)
    strategy_type: Mapped[str] = mapped_column(String(64), nullable=False)
    enabled: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class StrategyVersion(Base):
    __tablename__ = "strategy_versions"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    strategy_id: Mapped[str] = mapped_column(ForeignKey("strategies.id", ondelete="CASCADE"), nullable=False)
    version_num: Mapped[int] = mapped_column(Integer, nullable=False)
    parameters_json: Mapped[dict] = mapped_column(JSON, nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class AiAnalysis(Base):
    __tablename__ = "ai_analyses"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    symbol: Mapped[str] = mapped_column(String(32), nullable=False)
    timeframe: Mapped[str] = mapped_column(String(16), nullable=False)
    bias: Mapped[str] = mapped_column(String(32), nullable=False)
    trend: Mapped[str] = mapped_column(String(64), nullable=False)
    volatility_state: Mapped[str] = mapped_column(String(32), nullable=False)
    confidence_score: Mapped[int] = mapped_column(Integer, nullable=False)
    calibration_note: Mapped[str] = mapped_column(Text, nullable=False)
    indicator_summary: Mapped[str] = mapped_column(Text, nullable=False)
    suggested_action: Mapped[str] = mapped_column(String(32), nullable=False)
    data_source: Mapped[str] = mapped_column(String(64), nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class BacktestResult(Base):
    __tablename__ = "backtest_results"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    strategy_id: Mapped[str] = mapped_column(ForeignKey("strategies.id"), nullable=False)
    symbol: Mapped[str] = mapped_column(String(32), nullable=False)
    timeframe: Mapped[str] = mapped_column(String(16), nullable=False)
    in_sample_return_pct: Mapped[Decimal] = mapped_column(Numeric(10, 4), nullable=False)
    validation_return_pct: Mapped[Decimal] = mapped_column(Numeric(10, 4), nullable=False)
    out_of_sample_return_pct: Mapped[Decimal] = mapped_column(Numeric(10, 4), nullable=False)
    win_rate_pct: Mapped[Decimal] = mapped_column(Numeric(10, 4), nullable=False)
    profit_factor: Mapped[Decimal] = mapped_column(Numeric(10, 4), nullable=False)
    max_drawdown_pct: Mapped[Decimal] = mapped_column(Numeric(10, 4), nullable=False)
    total_trades: Mapped[int] = mapped_column(Integer, nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class RiskProfile(Base):
    __tablename__ = "risk_profiles"
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    max_daily_loss_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), default=Decimal("500.0000"), nullable=False)
    max_position_size_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), default=Decimal("1000.0000"), nullable=False)
    max_open_positions: Mapped[int] = mapped_column(Integer, default=5, nullable=False)
    max_exposure_pct: Mapped[Decimal] = mapped_column(Numeric(8, 2), default=Decimal("50.00"), nullable=False)
    max_consecutive_losses: Mapped[int] = mapped_column(Integer, default=3, nullable=False)
    emergency_stop_active: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class Portfolio(Base):
    __tablename__ = "portfolios"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), unique=True, nullable=False)
    is_virtual: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    starting_balance_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), default=Decimal("10000.0000"), nullable=False)
    virtual_balance_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), default=Decimal("10000.0000"), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class Order(Base):
    __tablename__ = "orders"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    portfolio_id: Mapped[str] = mapped_column(ForeignKey("portfolios.id"), nullable=False)
    idempotency_key: Mapped[str] = mapped_column(String(128), unique=True, nullable=False)
    symbol: Mapped[str] = mapped_column(String(32), nullable=False)
    side: Mapped[str] = mapped_column(String(16), nullable=False)
    notional_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    quantity: Mapped[Decimal] = mapped_column(Numeric(22, 8), nullable=False)
    entry_price: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)
    stop_loss: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)
    take_profit: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)
    status: Mapped[str] = mapped_column(String(24), nullable=False)
    strategy_id: Mapped[str] = mapped_column(String(64), nullable=False)
    ai_analysis_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    is_simulated: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    opened_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class Trade(Base):
    __tablename__ = "trades"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    order_id: Mapped[str] = mapped_column(ForeignKey("orders.id", ondelete="CASCADE"), nullable=False)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    exit_price: Mapped[Decimal] = mapped_column(Numeric(18, 8), nullable=False)
    fee_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    slippage_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    gross_pnl_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    net_pnl_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    close_reason: Mapped[str] = mapped_column(String(64), nullable=False)
    closed_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class Transaction(Base):
    __tablename__ = "transactions"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    portfolio_id: Mapped[str] = mapped_column(ForeignKey("portfolios.id"), nullable=False)
    tx_type: Mapped[str] = mapped_column(String(32), nullable=False)
    amount_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    balance_after_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    reference_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class DailyReport(Base):
    __tablename__ = "daily_reports"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    report_date: Mapped[date] = mapped_column(Date, nullable=False)
    realized_pnl_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    trades_count: Mapped[int] = mapped_column(Integer, nullable=False)
    win_rate_pct: Mapped[Decimal] = mapped_column(Numeric(8, 2), nullable=False)
    max_drawdown_pct: Mapped[Decimal] = mapped_column(Numeric(8, 2), nullable=False)


class Notification(Base):
    __tablename__ = "notifications"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    category: Mapped[str] = mapped_column(String(32), nullable=False)
    title: Mapped[str] = mapped_column(String(160), nullable=False)
    body: Mapped[str] = mapped_column(Text, nullable=False)
    is_read: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class AuditLog(Base):
    __tablename__ = "audit_logs"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    event_type: Mapped[str] = mapped_column(String(48), nullable=False)
    severity: Mapped[str] = mapped_column(String(24), nullable=False)
    message: Mapped[str] = mapped_column(Text, nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class SportTeam(Base):
    __tablename__ = "sport_teams"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    sport_code: Mapped[str] = mapped_column(String(24), index=True, nullable=False)
    league: Mapped[str] = mapped_column(String(120), nullable=False)
    name: Mapped[str] = mapped_column(String(160), nullable=False)
    wins: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    draws: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    losses: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    home_record: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    away_record: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    recent_form: Mapped[str] = mapped_column(String(32), default="", nullable=False)
    avg_scored: Mapped[Decimal] = mapped_column(Numeric(10, 4), default=Decimal("0"), nullable=False)
    avg_conceded: Mapped[Decimal] = mapped_column(Numeric(10, 4), default=Decimal("0"), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class SportPlayer(Base):
    __tablename__ = "sport_players"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    team_id: Mapped[str] = mapped_column(ForeignKey("sport_teams.id", ondelete="CASCADE"), index=True, nullable=False)
    name: Mapped[str] = mapped_column(String(160), nullable=False)
    position: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    availability_status: Mapped[str] = mapped_column(String(48), default="ACTIVE", nullable=False)
    stats_json: Mapped[dict] = mapped_column(JSON, default=dict, nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class SportMatch(Base):
    __tablename__ = "sport_matches"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    sport_code: Mapped[str] = mapped_column(String(24), index=True, nullable=False)
    league: Mapped[str] = mapped_column(String(120), nullable=False)
    home_team_id: Mapped[str | None] = mapped_column(ForeignKey("sport_teams.id"), nullable=True)
    away_team_id: Mapped[str | None] = mapped_column(ForeignKey("sport_teams.id"), nullable=True)
    home_team_name: Mapped[str] = mapped_column(String(160), nullable=False)
    away_team_name: Mapped[str] = mapped_column(String(160), nullable=False)
    venue: Mapped[str] = mapped_column(String(160), default="", nullable=False)
    status: Mapped[str] = mapped_column(String(24), index=True, nullable=False)
    home_score: Mapped[str] = mapped_column(String(32), default="", nullable=False)
    away_score: Mapped[str] = mapped_column(String(32), default="", nullable=False)
    clock_or_period: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    start_time_utc: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    stats_json: Mapped[dict] = mapped_column(JSON, default=dict, nullable=False)
    historical_json: Mapped[dict] = mapped_column(JSON, default=dict, nullable=False)
    data_source: Mapped[str] = mapped_column(String(120), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class SportOddsQuote(Base):
    __tablename__ = "sport_odds_quotes"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    match_id: Mapped[str] = mapped_column(ForeignKey("sport_matches.id", ondelete="CASCADE"), index=True, nullable=False)
    provider_name: Mapped[str] = mapped_column(String(120), nullable=False)
    market: Mapped[str] = mapped_column(String(64), nullable=False)
    outcome_label: Mapped[str] = mapped_column(String(160), nullable=False)
    decimal_odds: Mapped[Decimal] = mapped_column(Numeric(12, 4), nullable=False)
    implied_prob_pct: Mapped[Decimal] = mapped_column(Numeric(8, 2), nullable=False)
    previous_odds: Mapped[Decimal | None] = mapped_column(Numeric(12, 4), nullable=True)
    observed_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class SportPrediction(Base):
    __tablename__ = "sport_predictions"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    match_id: Mapped[str] = mapped_column(String(64), index=True, nullable=False)
    match_title: Mapped[str] = mapped_column(String(240), nullable=False)
    sport_code: Mapped[str] = mapped_column(String(24), nullable=False)
    sufficiency: Mapped[str] = mapped_column(String(32), nullable=False)
    predicted_outcome: Mapped[str] = mapped_column(String(160), nullable=False)
    home_prob_pct: Mapped[Decimal] = mapped_column(Numeric(6, 2), nullable=False)
    draw_prob_pct: Mapped[Decimal] = mapped_column(Numeric(6, 2), nullable=False)
    away_prob_pct: Mapped[Decimal] = mapped_column(Numeric(6, 2), nullable=False)
    model_confidence_pct: Mapped[int] = mapped_column(Integer, nullable=False)
    uncertainty_pct: Mapped[Decimal] = mapped_column(Numeric(6, 2), nullable=False)
    value_summary: Mapped[str] = mapped_column(Text, nullable=False)
    reasoning_json: Mapped[list] = mapped_column(JSON, default=list, nullable=False)
    uncertainty_note: Mapped[str] = mapped_column(Text, nullable=False)
    data_source: Mapped[str] = mapped_column(String(120), nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)


class VirtualBet(Base):
    __tablename__ = "virtual_bets"
    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False)
    portfolio_id: Mapped[str] = mapped_column(ForeignKey("portfolios.id"), nullable=False)
    idempotency_key: Mapped[str] = mapped_column(String(128), unique=True, nullable=False)
    match_id: Mapped[str] = mapped_column(String(64), index=True, nullable=False)
    match_title: Mapped[str] = mapped_column(String(240), nullable=False)
    sport_code: Mapped[str] = mapped_column(String(24), nullable=False)
    market: Mapped[str] = mapped_column(String(64), nullable=False)
    selected_outcome: Mapped[str] = mapped_column(String(160), nullable=False)
    odds_provider: Mapped[str] = mapped_column(String(120), nullable=False)
    odds_decimal: Mapped[Decimal] = mapped_column(Numeric(12, 4), nullable=False)
    stake_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    potential_return_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    predicted_prob_pct: Mapped[Decimal] = mapped_column(Numeric(6, 2), default=Decimal("0"), nullable=False)
    prediction_id: Mapped[str | None] = mapped_column(String(64), nullable=True)
    status: Mapped[str] = mapped_column(String(24), default="OPEN", index=True, nullable=False)
    settled_pnl_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), default=Decimal("0"), nullable=False)
    is_simulated: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    placed_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)
    settled_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)


class SportsProviderConfig(Base):
    __tablename__ = "sports_provider_configs"
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    selected_providers_json: Mapped[list] = mapped_column(JSON, default=list, nullable=False)
    preferred_sports_json: Mapped[list] = mapped_column(JSON, default=list, nullable=False)
    max_bet_stake_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), default=Decimal("250.0000"), nullable=False)
    max_open_virtual_bets: Mapped[int] = mapped_column(Integer, default=6, nullable=False)
    max_sports_daily_loss_usd: Mapped[Decimal] = mapped_column(Numeric(18, 4), default=Decimal("500.0000"), nullable=False)
    live_auto_refresh: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)
