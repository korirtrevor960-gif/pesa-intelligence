"""Baseline schema.

Creates every table from the current models. Later schema changes must be written as explicit
migrations (alembic revision --autogenerate, then review) so existing data is preserved.

Revision ID: 0001
Revises:
"""
from alembic import op

import app.models  # noqa: F401
from app.db.base import Base

revision = "0001"
down_revision = None
branch_labels = None
depends_on = None


def upgrade() -> None:
    Base.metadata.create_all(bind=op.get_bind())


def downgrade() -> None:
    Base.metadata.drop_all(bind=op.get_bind())
