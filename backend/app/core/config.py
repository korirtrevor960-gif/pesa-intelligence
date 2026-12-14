import secrets
from functools import lru_cache

from pydantic import model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Configuration from PESA_* environment variables (or a local .env file)."""

    model_config = SettingsConfigDict(env_prefix="PESA_", env_file=".env", extra="ignore")

    environment: str = "development"
    # SQLite is for lightweight local development only; use PostgreSQL in production.
    database_url: str = "sqlite:///./pesa_dev.db"
    # Signs access tokens. Required (32+ chars) in production; generated per-process otherwise.
    secret_key: str = ""
    jwt_issuer: str = "pesa-intelligence"
    access_token_minutes: int = 15
    refresh_token_days: int = 30
    # Turn off after creating your account on a self-hosted server.
    allow_registration: bool = True
    auth_rate_limit_per_minute: int = 10
    api_rate_limit_per_minute: int = 300
    # Only enable behind a reverse proxy you control: trusts X-Forwarded-For for rate limiting.
    trust_proxy: bool = False
    max_backup_bytes: int = 20 * 1024 * 1024

    @model_validator(mode="after")
    def _secret_rules(self) -> "Settings":
        if self.environment == "production":
            if len(self.secret_key) < 32:
                raise ValueError("PESA_SECRET_KEY must be at least 32 characters in production")
        elif not self.secret_key:
            # Development/test only: tokens stop working when the process restarts.
            self.secret_key = secrets.token_urlsafe(48)
        return self


@lru_cache
def get_settings() -> Settings:
    return Settings()
