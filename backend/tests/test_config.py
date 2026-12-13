import pytest
from pydantic import ValidationError

from app.core.config import Settings


def test_production_rejects_weak_secret() -> None:
    with pytest.raises(ValidationError):
        Settings(environment="production", secret_key="short", _env_file=None)


def test_production_accepts_strong_secret() -> None:
    settings = Settings(environment="production", secret_key="x" * 32, _env_file=None)
    assert settings.environment == "production"


def test_development_does_not_require_secret() -> None:
    settings = Settings(environment="development", _env_file=None)
    assert settings.secret_key == ""
