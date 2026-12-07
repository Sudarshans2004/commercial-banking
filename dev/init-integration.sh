#!/bin/sh
set -eu

psql -v ON_ERROR_STOP=1 \
    --username "$POSTGRES_USER" \
    --dbname "$POSTGRES_DB" \
    -v runtime_password="$DB_PASSWORD" \
    -v database_name="$POSTGRES_DB" <<'SQL'

CREATE ROLE banking_app LOGIN PASSWORD :'runtime_password';

REVOKE CREATE, TEMPORARY
ON DATABASE :"database_name"
FROM PUBLIC;

REVOKE CREATE ON SCHEMA public FROM PUBLIC;

GRANT USAGE ON SCHEMA public TO banking_app;

SQL