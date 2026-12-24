-- Optimistic locking (A4a): every row an admin edits has a version. An edit names the version it
-- was made on; if the row changed in between, the edit is refused with 409 instead of silently
-- overwriting the other change.
--
-- Expand only: the old version of the API does not read or write the column, and the default
-- fills it for existing rows and for rows the old version inserts. Adding a column with a
-- constant default does not rewrite the table (PostgreSQL 11+).
ALTER TABLE tenants ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE members ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE projects ADD COLUMN version bigint NOT NULL DEFAULT 0;

-- On tenants, UPDATE is granted column by column (V1): the new column needs its own grant.
GRANT UPDATE (version) ON tenants TO "${appRole}";
