from pathlib import Path

from alembic import command
from alembic.config import Config
from sqlalchemy import create_engine, inspect

from app.core.config import get_settings

BACKEND = Path(__file__).resolve().parents[1]


def test_alembic_upgrade_creates_the_schema_and_downgrade_removes_it(tmp_path, monkeypatch) -> None:
    db = tmp_path / "migrate.db"
    monkeypatch.setenv("PESA_DATABASE_URL", f"sqlite:///{db}")
    get_settings.cache_clear()
    try:
        cfg = Config(str(BACKEND / "alembic.ini"))
        cfg.set_main_option("script_location", str(BACKEND / "alembic"))
        command.upgrade(cfg, "head")
        tables = set(inspect(create_engine(f"sqlite:///{db}")).get_table_names())
        for t in ("users", "devices", "refresh_tokens", "transactions", "budgets", "savings_goals", "category_rules",
                  "webhook_endpoints", "webhook_deliveries", "backups", "audit_log", "alembic_version"):
            assert t in tables, t
        command.downgrade(cfg, "base")
        assert "transactions" not in set(inspect(create_engine(f"sqlite:///{db}")).get_table_names())
    finally:
        get_settings.cache_clear()
