#!/bin/sh
set -e
# Migrations use the owner role; the API itself runs with the restricted role.
PESA_DATABASE_URL="${PESA_MIGRATION_DATABASE_URL:-$PESA_DATABASE_URL}" alembic upgrade head
exec uvicorn app.main:app --host 0.0.0.0 --port 8000 --proxy-headers
