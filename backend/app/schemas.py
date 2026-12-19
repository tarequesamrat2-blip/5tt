from datetime import datetime
from typing import Literal
from pydantic import BaseModel, Field


class CandleDto(BaseModel):
    timestamp_ms: int
    open: float
    high: float
    low: float
    close: float
    volume: float


class TechnicalSnapshotDto(BaseModel):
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


class AiAnalyzeRequest(BaseModel):
    symbol: str = Field(..., min_length=3, max_length=32)
    timeframe: Literal["1m", "5m", "15m", "1h", "4h", "1d"] = "1h"
    candles: list[CandleDto] | None = None
    data_source: str = "LIVE_PUBLIC_API"
    allow_demo_fallback: bool = False
    extra_context: str = ""


class AiAnalysisResponse(BaseModel):
    symbol: str
    timeframe: str
    bias: Literal["BULLISH", "BEARISH", "NEUTRAL"]
    trend: str
    volatility_state: str
    confidence_score: int = Field(..., ge=0, le=100)
    calibration_note: str
    indicator_summary: str
    suggested_action: Literal["SIMULATE_BUY", "SIMULATE_SELL", "HOLD_WAIT"]
    data_source: str
    simulation_disclaimer: str
    market_price: float = 0.0
    analysis_timestamp_utc: str = ""
    reasoning: str = ""
    confidence_basis: str = ""
    entry_price: float = 0.0
    stop_loss: float = 0.0
    take_profit: float = 0.0


class AiChatHistoryItem(BaseModel):
    role: Literal["user", "assistant", "model"]
    text: str = Field(..., min_length=1, max_length=4000)


class AiChatRequest(BaseModel):
    prompt: str = Field(..., min_length=1, max_length=4000)
    symbol: str | None = Field(default=None, max_length=32)
    timeframe: Literal["1m", "5m", "15m", "1h", "4h", "1d"] = "1h"
    history: list[AiChatHistoryItem] = Field(default_factory=list)
    market_context: str = ""


class AiChatResponse(BaseModel):
    reply: str
    symbol: str | None = None
    data_source: str | None = None
    timestamp_utc: datetime


class BacktestRequest(BaseModel):
    symbol: str
    timeframe: Literal["1m", "5m", "15m", "1h", "4h", "1d"] = "1h"
    strategy_type: Literal["TREND_FOLLOWING", "MEAN_REVERSION", "BREAKOUT_DETECTION"] = "TREND_FOLLOWING"
    starting_capital_usd: float = Field(default=10000.0, gt=0)
    fee_bps: float = Field(default=10.0, ge=0)
    slippage_bps: float = Field(default=5.0, ge=0)
    candles: list[CandleDto] | None = None
    allow_demo_fallback: bool = False


class BacktestResponse(BaseModel):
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


class RiskProfileUpdate(BaseModel):
    max_daily_loss_usd: float = Field(..., gt=0)
    max_position_size_usd: float = Field(..., gt=0)
    max_open_positions: int = Field(..., ge=1, le=50)
    max_exposure_pct: float = Field(..., gt=0, le=100)
    max_consecutive_losses: int = Field(..., ge=1, le=20)
    emergency_stop_active: bool = False


class PaperOrderRequest(BaseModel):
    idempotency_key: str = Field(..., min_length=6, max_length=128)
    symbol: str
    side: Literal["BUY", "SELL"]
    notional_usd: float = Field(..., gt=0)
    entry_price: float = Field(..., gt=0)
    stop_loss: float = Field(..., gt=0)
    take_profit: float = Field(..., gt=0)
    strategy_id: str
    ai_analysis_id: str | None = None
    data_age_seconds: int = Field(default=0, ge=0)


class PaperOrderCloseRequest(BaseModel):
    exit_price: float = Field(..., gt=0)
    close_reason: str = Field(default="MANUAL_CLOSE", min_length=1, max_length=64)


class AutoPaperStartRequest(BaseModel):
    symbol: str = Field(..., min_length=3, max_length=32)
    timeframe: Literal["1m", "5m", "15m", "1h", "4h", "1d"] = "1h"
    notional_usd: float = Field(default=250.0, gt=0)
    interval_seconds: float = Field(default=22.0, ge=1.0, le=3600.0)


class AutoPaperStatusResponse(BaseModel):
    active: bool
    symbol: str | None = None
    timeframe: str | None = None
    notional_usd: float = 0.0
    cycles_completed: int = 0
    consecutive_failures: int = 0
    last_outcome: str = "IDLE"
    last_message: str = ""
    last_run_utc: str | None = None
    simulation_only: bool = True


class BookmarkCreate(BaseModel):
    title: str = Field(..., min_length=1, max_length=200)
    url: str = Field(..., min_length=8, max_length=2048)


class HistoryMetadataCreate(BaseModel):
    title: str = Field(..., min_length=1, max_length=200)
    url: str = Field(..., min_length=8, max_length=2048)
    domain: str = Field(..., min_length=1, max_length=255)


class HealthStatusResponse(BaseModel):
    service: str
    status: str
    simulation_only: bool
    real_money_execution_enabled: bool
    timestamp_utc: datetime


class SportOddsQuoteDto(BaseModel):
    provider_name: str
    market: str
    outcome_label: str
    decimal_odds: float = Field(..., gt=1.0)
    implied_prob_pct: float = Field(..., gt=0.0, lt=100.0)
    previous_odds: float | None = None
    movement_delta: float = 0.0


class TeamStandingFormDto(BaseModel):
    team_name: str
    wins: int = 0
    draws: int = 0
    losses: int = 0
    recent_form: str = ""
    home_record: str = ""
    away_record: str = ""
    avg_scored: float = 0.0
    avg_conceded: float = 0.0


class SportMatchDto(BaseModel):
    id: str
    sport_code: Literal["FOOTBALL", "CRICKET", "TENNIS", "BASKETBALL", "OTHER"]
    league: str
    home_team: str
    away_team: str
    venue: str = ""
    status: Literal["LIVE", "UPCOMING", "FINISHED"]
    home_score: str = ""
    away_score: str = ""
    clock_or_period: str = ""
    start_time_utc: str = ""
    home_metrics: TeamStandingFormDto | None = None
    away_metrics: TeamStandingFormDto | None = None
    live_stats: dict = Field(default_factory=dict)
    historical: dict = Field(default_factory=dict)
    odds_quotes: list[SportOddsQuoteDto] = Field(default_factory=list)
    data_source: str = "ESPN Public Feed"
    is_live_available: bool = True
    unavailable_reason: str | None = None


class SportsFeedResponse(BaseModel):
    sport_code: str
    is_live_available: bool
    status_message: str
    matches: list[SportMatchDto]
    standings_rows: list[str] = Field(default_factory=list)


class SportPredictRequest(BaseModel):
    match: SportMatchDto
    supports_draw: bool = True


class OutcomeProbabilityDto(BaseModel):
    outcome_label: str
    model_prob_pct: float = Field(..., ge=0.0, lt=90.0)
    market_implied_prob_pct: float | None = None
    edge_pct: float | None = None
    best_odds_decimal: float | None = None
    best_provider: str | None = None
    is_value_edge: bool = False


class SportPredictResponse(BaseModel):
    prediction_id: str
    match_id: str
    match_title: str
    sport_code: str
    sufficiency: Literal["SUFFICIENT", "INSUFFICIENT_DATA"]
    predicted_outcome: str
    outcomes: list[OutcomeProbabilityDto]
    home_prob_pct: float = Field(..., ge=0.0, lt=90.0)
    draw_prob_pct: float = Field(..., ge=0.0, lt=90.0)
    away_prob_pct: float = Field(..., ge=0.0, lt=90.0)
    model_confidence_pct: int = Field(..., ge=0, lt=90)
    uncertainty_pct: float = Field(..., ge=0.0, le=100.0)
    value_summary: str
    reasoning: list[str]
    uncertainty_note: str
    data_source: str


class VirtualBetPlaceRequest(BaseModel):
    idempotency_key: str = Field(..., min_length=6, max_length=128)
    match_id: str = Field(..., min_length=1, max_length=64)
    match_title: str = Field(..., min_length=1, max_length=240)
    sport_code: Literal["FOOTBALL", "CRICKET", "TENNIS", "BASKETBALL", "OTHER"]
    market: str = Field(..., min_length=1, max_length=64)
    selected_outcome: str = Field(..., min_length=1, max_length=160)
    odds_provider: str = Field(..., min_length=1, max_length=120)
    odds_decimal: float = Field(..., gt=1.01, le=1000.0)
    stake_usd: float = Field(..., gt=0.0)
    predicted_prob_pct: float = Field(default=0.0, ge=0.0, lt=90.0)
    prediction_id: str | None = None
    sufficiency: Literal["SUFFICIENT", "INSUFFICIENT_DATA"] = "SUFFICIENT"


class VirtualBetSettleRequest(BaseModel):
    outcome_status: Literal["WON", "LOST", "VOID"]


class SportsProviderConfigUpdate(BaseModel):
    selected_providers: list[str] = Field(..., min_length=1)
    preferred_sports: list[str] = Field(default_factory=lambda: ["FOOTBALL", "CRICKET", "TENNIS", "BASKETBALL", "OTHER"])
    max_bet_stake_usd: float = Field(default=250.0, gt=0.0)
    max_open_virtual_bets: int = Field(default=6, ge=1, le=30)
    max_sports_daily_loss_usd: float = Field(default=500.0, gt=0.0)
    live_auto_refresh: bool = True


class PeriodPerformanceDto(BaseModel):
    period_label: str
    total_bets: int
    won_count: int
    lost_count: int
    void_count: int
    total_staked_usd: float
    net_pnl_usd: float
    roi_pct: float
    win_rate_pct: float


class SportsPerformanceReportResponse(BaseModel):
    open_bets_count: int
    open_exposure_usd: float
    daily: PeriodPerformanceDto
    weekly: PeriodPerformanceDto
    monthly: PeriodPerformanceDto
    all_time_net_pnl_usd: float
    all_time_win_rate_pct: float
    simulation_disclaimer: str

