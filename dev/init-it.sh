#!/bin/sh

# Stop immediately if a command fails
# or a required variable is missing.
set -eu

# Connect as the database owner and initialize
# the restricted application runtime role.
psql -v ON_ERROR_STOP=1 \
    --username "$POSTGRES_USER" \
    --dbname "$POSTGRES_DB" \
    -v runtime_password="$DB_PASSWORD" <<'SQL'

-- Create the restricted runtime database user.
CREATE ROLE banking_app LOGIN PASSWORD :'runtime_password';

-- Prevent unrestricted access to the test database.
REVOKE ALL ON DATABASE d22_users_test FROM PUBLIC;

-- Allow the application user to connect.
GRANT CONNECT ON DATABASE d22_users_test TO banking_app;

-- Prevent unauthorized schema modifications.
REVOKE CREATE ON SCHEMA public FROM PUBLIC;

-- Allow the runtime user to access the public schema.
GRANT USAGE ON SCHEMA public TO banking_app;

SQL