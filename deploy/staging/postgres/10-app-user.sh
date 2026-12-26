#!/bin/sh
# Выполняется только при первом создании чистого тома PostgreSQL.
(
set -eu
psql --no-psqlrc --set ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv app_password STAGING_DB_APP_PASSWORD
SELECT format(
    'CREATE ROLE shturman_staging LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD %L',
    :'app_password'
) \gexec
ALTER DATABASE shturman_staging OWNER TO shturman_staging;
REVOKE ALL ON DATABASE shturman_staging FROM PUBLIC;
ALTER SCHEMA public OWNER TO shturman_staging;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SQL

)
