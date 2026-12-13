from functools import lru_cache

from pydantic import model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Configuration from PESA_* environment variables (or a local .env file)."""

    model_config = SettingsConfigDict(env_prefix="PESA_", env_file=".env", extra="ignore")

    environment: str = "development"
    # SQLite is for lightweight local development only; use PostgreSQL in production.
    database_url: str = "sqlite:///./pesa_dev.db"
    # Used to sign access tokens (Phase 5). Must be set to a strong value in production.
    secret_key: str = ""
    access_token_minutes: int = 15
    refresh_token_days: int = 30

    @model_validator(mode="after")
    def _require_strong_secret_in_production(self) -> "Settings":
        if self.environment == "production" and len(self.secret_key) < 32:
            raise ValueError("PESA_SECRET_KEY must be at least 32 characters in production")
        return self


@lru_cache
def get_settings() -> Settings:
    return Settings()
