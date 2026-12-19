from functools import lru_cache
import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    app_env: str
    app_name: str
    default_timezone: str
    database_url: str
    redis_url: str
    firebase_project_id: str
    ai_provider: str
    gemini_api_key: str
    crypto_rest_base: str
    forex_rest_base: str
    sports_feed_base: str
    the_odds_api_key: str
    api_sports_key: str
    admin_email: str
    allow_demo_fallback: bool
    enforce_app_check: bool
    cors_origins: tuple[str, ...]


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    origins_raw = os.getenv("CORS_ORIGINS", "http://localhost:3000,http://localhost:8080")
    return Settings(
        app_env=os.getenv("APP_ENV", "development"),
        app_name=os.getenv("APP_NAME", "Nexus AI Research Backend"),
        default_timezone=os.getenv("DEFAULT_TIMEZONE", "Asia/Dhaka"),
        database_url=os.getenv(
            "DATABASE_URL",
            "postgresql+psycopg://nexus:nexus_dev_password@localhost:5432/nexus_ai",
        ),
        redis_url=os.getenv("REDIS_URL", "redis://localhost:6379/0"),
        firebase_project_id=os.getenv("FIREBASE_PROJECT_ID", "gen-lang-client-0037385509"),
        ai_provider=os.getenv("AI_PROVIDER", "gemini"),
        gemini_api_key=os.getenv("GEMINI_API_KEY", ""),
        crypto_rest_base=os.getenv("CRYPTO_REST_BASE", "https://api.binance.com"),
        forex_rest_base=os.getenv("FOREX_REST_BASE", "https://api.frankfurter.dev/v1"),
        sports_feed_base=os.getenv("SPORTS_FEED_BASE", "https://site.api.espn.com/apis/site/v2/sports"),
        the_odds_api_key=os.getenv("THE_ODDS_API_KEY", ""),
        api_sports_key=os.getenv("API_SPORTS_KEY", ""),
        admin_email=os.getenv("ADMIN_EMAIL", "tarequesamrat2@gmail.com"),
        allow_demo_fallback=os.getenv("ALLOW_DEMO_FALLBACK", "false").lower() == "true",
        enforce_app_check=os.getenv("ENFORCE_APP_CHECK", "false").lower() == "true",
        cors_origins=tuple(o.strip() for o in origins_raw.split(",") if o.strip()),
    )
