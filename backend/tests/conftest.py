from collections.abc import Callable, Iterator

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker
from sqlalchemy.pool import StaticPool

import app.models  # noqa: F401  (registers tables)
from app.core.config import Settings
from app.db.base import Base
from app.db.session import get_db
from app.main import create_app


def make_client(**overrides) -> TestClient:
    """An app wired to an isolated in-memory SQLite database."""
    engine = create_engine("sqlite+pysqlite://", poolclass=StaticPool, connect_args={"check_same_thread": False})
    Base.metadata.create_all(engine)
    factory = sessionmaker(bind=engine)
    options = {"environment": "test", "auth_rate_limit_per_minute": 1000, "api_rate_limit_per_minute": 100000}
    options.update(overrides)
    app = create_app(Settings(_env_file=None, **options))

    def override_get_db():
        db = factory()
        try:
            yield db
        finally:
            db.close()

    app.dependency_overrides[get_db] = override_get_db
    return TestClient(app)


@pytest.fixture()
def client() -> Iterator[TestClient]:
    with make_client() as c:
        yield c


@pytest.fixture()
def client_factory() -> Iterator[Callable[..., TestClient]]:
    opened: list[TestClient] = []

    def factory(**overrides) -> TestClient:
        c = make_client(**overrides)
        c.__enter__()
        opened.append(c)
        return c

    yield factory
    for c in opened:
        c.__exit__(None, None, None)
