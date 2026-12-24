-- Optimistic locking on time entries (A4b), like V2 for the admin's rows: an edit or a delete names
-- the version it was made on, and a change in between is a 409 instead of a lost update.
-- Expand only: the old version of the API neither reads nor writes the column.
ALTER TABLE time_entries ADD COLUMN version bigint NOT NULL DEFAULT 0;
