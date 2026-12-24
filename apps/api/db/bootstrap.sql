-- Run once per database, before the first "migrate", by an administrator of the server
-- (the RDS master user on the platform, the container's superuser locally and in the tests).
-- Flyway cannot do this: the owner role it runs as has no right to create roles.
--
--   TIMELEDGER_DB_USER=timeledger_app TIMELEDGER_DB_PASSWORD=... \
--   TIMELEDGER_DB_OWNER_USER=timeledger_owner TIMELEDGER_DB_OWNER_PASSWORD=... \
--   psql -v ON_ERROR_STOP=1 -h <host> -U <admin> -d <database> -f db/bootstrap.sql
--
-- The names and passwords come from the environment (\getenv), never from the command line,
-- which other users of the machine could see. They are the same variables the image reads.

\set ON_ERROR_STOP on

\getenv app_role TIMELEDGER_DB_USER
\getenv app_password TIMELEDGER_DB_PASSWORD
\getenv owner_role TIMELEDGER_DB_OWNER_USER
\getenv owner_password TIMELEDGER_DB_OWNER_PASSWORD

\if :{?app_role}
\else
  DO $$ BEGIN RAISE EXCEPTION 'TIMELEDGER_DB_USER is not set'; END $$;
\endif
\if :{?app_password}
\else
  DO $$ BEGIN RAISE EXCEPTION 'TIMELEDGER_DB_PASSWORD is not set'; END $$;
\endif
\if :{?owner_role}
\else
  DO $$ BEGIN RAISE EXCEPTION 'TIMELEDGER_DB_OWNER_USER is not set'; END $$;
\endif
\if :{?owner_password}
\else
  DO $$ BEGIN RAISE EXCEPTION 'TIMELEDGER_DB_OWNER_PASSWORD is not set'; END $$;
\endif

BEGIN;

-- The owner: owns the schema and the tables, runs Flyway. Row-level security is forced on its
-- tables, so it sees no tenant's rows without app.tenant_id either.
CREATE ROLE :"owner_role" LOGIN PASSWORD :'owner_password'
  NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION;

-- The app: no ownership, only the rights the migrations grant it table by table.
CREATE ROLE :"app_role" LOGIN PASSWORD :'app_password'
  NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION;

-- Nobody but these two connects; nobody makes temporary tables.
REVOKE ALL ON DATABASE :"DBNAME" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"DBNAME" TO :"owner_role", :"app_role";

-- The public schema is closed: no one can create or use anything there.
REVOKE ALL ON SCHEMA public FROM PUBLIC;

CREATE SCHEMA timeledger AUTHORIZATION :"owner_role";
GRANT USAGE ON SCHEMA timeledger TO :"app_role";

-- Unqualified names mean timeledger's tables, for both roles.
ALTER ROLE :"owner_role" SET search_path = timeledger;
ALTER ROLE :"app_role" SET search_path = timeledger;

COMMIT;
