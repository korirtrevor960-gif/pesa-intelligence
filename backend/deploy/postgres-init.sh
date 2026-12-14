#!/bin/bash
# Runs once when the database volume is first created (as the owner role).
# Creates a least-privilege role for the running API: it can read and write rows but cannot
# create, alter or drop tables. Migrations run as the owner role instead.
set -euo pipefail
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<SQL
CREATE ROLE pesa_app LOGIN PASSWORD '${PESA_APP_PASSWORD}';
GRANT CONNECT ON DATABASE ${POSTGRES_DB} TO pesa_app;
GRANT USAGE ON SCHEMA public TO pesa_app;
ALTER DEFAULT PRIVILEGES FOR ROLE ${POSTGRES_USER} IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO pesa_app;
ALTER DEFAULT PRIVILEGES FOR ROLE ${POSTGRES_USER} IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO pesa_app;
SQL
