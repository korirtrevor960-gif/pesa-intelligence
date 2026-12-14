import pytest
from pydantic import ValidationError

from app.core.config import Settings


def test_production_rejects_weak_secret() -> None:
    with pytest.raises(ValidationError):
        Settings(environment="production", secret_key="short", _env_file=None)


def test_production_accepts_strong_secret() -> None:
    settings = Settings(environment="production", secret_key="x" * 32, _env_file=None)
    assert settings.environment == "production"


def test_development_generates_a_secret_when_missing() -> None:
    a = Settings(environment="development", _env_file=None)
    b = Settings(environment="development", _env_file=None)
    assert len(a.secret_key) >= 32
    assert a.secret_key != b.secret_key
