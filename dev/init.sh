#!/bin/sh
set -eu
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -v runtime_password="$DB_PASSWORD" <<'SQL'
CREATE ROLE banking_app LOGIN PASSWORD :'runtime_password';
REVOKE CREATE, TEMPORARY ON DATABASE banking_dev FROM PUBLIC;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO banking_app;
SQL
