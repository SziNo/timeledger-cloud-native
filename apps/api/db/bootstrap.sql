-- Run by an administrator of the server, before "migrate": the RDS master user on the platform
-- (a Kubernetes Job before every sync), the container's superuser locally and in the tests.
-- Flyway cannot do this: the owner role it runs as has no right to create roles.
--
-- Safe to run again (the platform runs it before every sync): a role that exists gets the
-- password from the environment again (a rotated secret takes effect), nothing else changes.
--
-- Works without superuser rights: the RDS master user only has CREATEROLE. PostgreSQL 16+
-- lets such a user create a schema for another role only as a member of it, so the
-- administrator joins the owner role for the CREATE SCHEMA and leaves it right after.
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
-- The app: no ownership, only the rights the migrations grant it table by table.
-- Created when missing (\gexec runs the generated statement; no row = nothing to run).
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION',
              :'owner_role')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'owner_role') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION',
              :'app_role')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'app_role') \gexec

-- Every run: the password from the environment (a rotation takes effect) and the attributes a
-- non-superuser may set. SUPERUSER, BYPASSRLS and REPLICATION are left out on purpose: only a
-- superuser may even name them in ALTER ROLE, and a non-superuser cannot grant them either.
ALTER ROLE :"owner_role" WITH LOGIN PASSWORD :'owner_password' NOCREATEROLE NOCREATEDB NOINHERIT;
ALTER ROLE :"app_role" WITH LOGIN PASSWORD :'app_password' NOCREATEROLE NOCREATEDB NOINHERIT;

-- Nobody but these two connects; nobody makes temporary tables.
REVOKE ALL ON DATABASE :"DBNAME" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"DBNAME" TO :"owner_role", :"app_role";

-- The public schema is closed: no one can create or use anything there.
REVOKE ALL ON SCHEMA public FROM PUBLIC;

-- The schema, owned by the owner role. Without superuser rights the administrator may create it
-- only if it may SET ROLE to the owner (PostgreSQL 16+). A CREATEROLE user gets ADMIN on the roles
-- it creates, but not SET: it takes SET for the CREATE SCHEMA and gives it up right after.
-- A superuser may always SET ROLE: nothing happens for it.
SELECT NOT pg_has_role(current_user, :'owner_role', 'SET') AS need_set \gset
\if :need_set
  SELECT format('GRANT %I TO CURRENT_USER WITH SET TRUE', :'owner_role') \gexec
  CREATE SCHEMA IF NOT EXISTS timeledger AUTHORIZATION :"owner_role";
  SELECT format('REVOKE SET OPTION FOR %I FROM CURRENT_USER', :'owner_role') \gexec
\else
  CREATE SCHEMA IF NOT EXISTS timeledger AUTHORIZATION :"owner_role";
\endif
GRANT USAGE ON SCHEMA timeledger TO :"app_role";

-- Unqualified names mean timeledger's tables, for both roles.
ALTER ROLE :"owner_role" SET search_path = timeledger;
ALTER ROLE :"app_role" SET search_path = timeledger;

COMMIT;
