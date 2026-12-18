"""Sports analysis & virtual betting extension tables

Revision ID: 002_sports_extension
Revises: 001_initial_schema
Create Date: 2026-12-16 05:30:00.000000+00:00
"""

from alembic import op
import sqlalchemy as sa

revision = "002_sports_extension"
down_revision = "001_initial_schema"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "sport_teams",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("sport_code", sa.String(24), nullable=False, index=True),
        sa.Column("league", sa.String(120), nullable=False),
        sa.Column("name", sa.String(160), nullable=False),
        sa.Column("wins", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("draws", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("losses", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("home_record", sa.String(64), nullable=False, server_default=""),
        sa.Column("away_record", sa.String(64), nullable=False, server_default=""),
        sa.Column("recent_form", sa.String(32), nullable=False, server_default=""),
        sa.Column("avg_scored", sa.Numeric(10, 4), nullable=False, server_default="0"),
        sa.Column("avg_conceded", sa.Numeric(10, 4), nullable=False, server_default="0"),
        sa.Column("updated_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "sport_players",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("team_id", sa.String(64), sa.ForeignKey("sport_teams.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("name", sa.String(160), nullable=False),
        sa.Column("position", sa.String(64), nullable=False, server_default=""),
        sa.Column("availability_status", sa.String(48), nullable=False, server_default="ACTIVE"),
        sa.Column("stats_json", sa.JSON(), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "sport_matches",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("sport_code", sa.String(24), nullable=False, index=True),
        sa.Column("league", sa.String(120), nullable=False),
        sa.Column("home_team_id", sa.String(64), sa.ForeignKey("sport_teams.id"), nullable=True),
        sa.Column("away_team_id", sa.String(64), sa.ForeignKey("sport_teams.id"), nullable=True),
        sa.Column("home_team_name", sa.String(160), nullable=False),
        sa.Column("away_team_name", sa.String(160), nullable=False),
        sa.Column("venue", sa.String(160), nullable=False, server_default=""),
        sa.Column("status", sa.String(24), nullable=False, index=True),
        sa.Column("home_score", sa.String(32), nullable=False, server_default=""),
        sa.Column("away_score", sa.String(32), nullable=False, server_default=""),
        sa.Column("clock_or_period", sa.String(64), nullable=False, server_default=""),
        sa.Column("start_time_utc", sa.DateTime(timezone=True), nullable=False),
        sa.Column("stats_json", sa.JSON(), nullable=False),
        sa.Column("historical_json", sa.JSON(), nullable=False),
        sa.Column("data_source", sa.String(120), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "sport_odds_quotes",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("match_id", sa.String(64), sa.ForeignKey("sport_matches.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("provider_name", sa.String(120), nullable=False),
        sa.Column("market", sa.String(64), nullable=False),
        sa.Column("outcome_label", sa.String(160), nullable=False),
        sa.Column("decimal_odds", sa.Numeric(12, 4), nullable=False),
        sa.Column("implied_prob_pct", sa.Numeric(8, 2), nullable=False),
        sa.Column("previous_odds", sa.Numeric(12, 4), nullable=True),
        sa.Column("observed_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "sport_predictions",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("match_id", sa.String(64), nullable=False, index=True),
        sa.Column("match_title", sa.String(240), nullable=False),
        sa.Column("sport_code", sa.String(24), nullable=False),
        sa.Column("sufficiency", sa.String(32), nullable=False),
        sa.Column("predicted_outcome", sa.String(160), nullable=False),
        sa.Column("home_prob_pct", sa.Numeric(6, 2), nullable=False),
        sa.Column("draw_prob_pct", sa.Numeric(6, 2), nullable=False),
        sa.Column("away_prob_pct", sa.Numeric(6, 2), nullable=False),
        sa.Column("model_confidence_pct", sa.Integer(), nullable=False),
        sa.Column("uncertainty_pct", sa.Numeric(6, 2), nullable=False),
        sa.Column("value_summary", sa.Text(), nullable=False),
        sa.Column("reasoning_json", sa.JSON(), nullable=False),
        sa.Column("uncertainty_note", sa.Text(), nullable=False),
        sa.Column("data_source", sa.String(120), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )

    op.create_table(
        "virtual_bets",
        sa.Column("id", sa.String(64), primary_key=True),
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True),
        sa.Column("portfolio_id", sa.String(64), sa.ForeignKey("portfolios.id"), nullable=False),
        sa.Column("idempotency_key", sa.String(128), unique=True, nullable=False),
        sa.Column("match_id", sa.String(64), nullable=False, index=True),
        sa.Column("match_title", sa.String(240), nullable=False),
        sa.Column("sport_code", sa.String(24), nullable=False),
        sa.Column("market", sa.String(64), nullable=False),
        sa.Column("selected_outcome", sa.String(160), nullable=False),
        sa.Column("odds_provider", sa.String(120), nullable=False),
        sa.Column("odds_decimal", sa.Numeric(12, 4), nullable=False),
        sa.Column("stake_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("potential_return_usd", sa.Numeric(18, 4), nullable=False),
        sa.Column("predicted_prob_pct", sa.Numeric(6, 2), nullable=False, server_default="0"),
        sa.Column("prediction_id", sa.String(64), nullable=True),
        sa.Column("status", sa.String(24), nullable=False, server_default="OPEN", index=True),
        sa.Column("settled_pnl_usd", sa.Numeric(18, 4), nullable=False, server_default="0"),
        sa.Column("is_simulated", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("placed_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.Column("settled_at", sa.DateTime(timezone=True), nullable=True),
    )

    op.create_table(
        "sports_provider_configs",
        sa.Column("user_id", sa.String(128), sa.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("selected_providers_json", sa.JSON(), nullable=False),
        sa.Column("preferred_sports_json", sa.JSON(), nullable=False),
        sa.Column("max_bet_stake_usd", sa.Numeric(18, 4), nullable=False, server_default="250.0000"),
        sa.Column("max_open_virtual_bets", sa.Integer(), nullable=False, server_default="6"),
        sa.Column("max_sports_daily_loss_usd", sa.Numeric(18, 4), nullable=False, server_default="500.0000"),
        sa.Column("live_auto_refresh", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("updated_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
    )


def downgrade() -> None:
    op.drop_table("sports_provider_configs")
    op.drop_table("virtual_bets")
    op.drop_table("sport_predictions")
    op.drop_table("sport_odds_quotes")
    op.drop_table("sport_matches")
    op.drop_table("sport_players")
    op.drop_table("sport_teams")
