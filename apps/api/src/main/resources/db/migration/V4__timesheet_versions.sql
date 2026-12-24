-- Optimistic locking on timesheets (A5a). An approval or a rejection names the version the
-- approver looked at; a week that was withdrawn, changed and submitted again in the meantime has a
-- new version, so the decision is a 409 instead of a decision on something else.
-- Expand only: the old version of the API neither reads nor writes the column.
ALTER TABLE timesheets ADD COLUMN version bigint NOT NULL DEFAULT 0;
