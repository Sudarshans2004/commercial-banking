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


# Provision isolated databases for the combined integration
# testing environment used by both developers.
#
# banking_test        - Bank administration integration tests
# banking_shared_test - Shared application and repository tests
# d21_users_test      - Company user listing integration tests
#
# d22_users_test is created by the PostgreSQL Docker entrypoint
# through the POSTGRES_DB configuration.
for database in banking_test banking_shared_test d21_users_test
do
    psql -X -v ON_ERROR_STOP=1 \
        --username "$POSTGRES_USER" \
        --dbname postgres \
        -v database_name="$database" <<'SQL'

CREATE DATABASE :"database_name" OWNER banking_owner;

REVOKE ALL ON DATABASE :"database_name" FROM PUBLIC;

GRANT CONNECT ON DATABASE :"database_name" TO banking_app;

SQL

    psql -X -v ON_ERROR_STOP=1 \
        --username "$POSTGRES_USER" \
        --dbname "$database" <<'SQL'

REVOKE CREATE ON SCHEMA public FROM PUBLIC;

GRANT USAGE ON SCHEMA public TO banking_app;

SQL
done
