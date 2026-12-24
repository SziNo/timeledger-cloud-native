-- The first schema of Timeledger. Run by the "migrate" command as the owner role, in the
-- "timeledger" schema made by db/bootstrap.sql. ${appRole} is the app's role (TIMELEDGER_DB_USER).
--
-- Rules for every table of a tenant:
--   * a tenant_id column, and foreign keys that include it: (tenant_id, x_id) points to
--     (tenant_id, id), so a row can never point to another tenant's row, whatever the role;
--   * row-level security enabled AND forced (the owner is bound too), with one policy that
--     compares tenant_id with app.tenant_id, for reading (USING) and writing (WITH CHECK);
--   * the app role's rights granted here, table by table, and nothing more.
--
-- NULLIF: after a transaction that set app.tenant_id, the setting reads '' (not NULL) on that
-- connection, and ''::uuid would be an error. NULLIF turns it into NULL, which matches no row.

CREATE TABLE tenants (
  id               uuid        PRIMARY KEY DEFAULT uuidv7(),
  name             text        NOT NULL CHECK (char_length(name) BETWEEN 1 AND 200),
  time_zone        text        NOT NULL DEFAULT 'UTC'
                               CHECK (char_length(time_zone) BETWEEN 1 AND 64),
  -- ISO day of the week: 1 = Monday ... 7 = Sunday.
  week_start       smallint    NOT NULL DEFAULT 1 CHECK (week_start BETWEEN 1 AND 7),
  rounding_minutes smallint    NOT NULL DEFAULT 1 CHECK (rounding_minutes IN (1, 5, 6, 10, 15, 30)),
  created_at       timestamptz NOT NULL DEFAULT now()
);

-- A member is the user and their membership in one: one user belongs to one tenant.
-- "add-member" makes the row with an e-mail address; the first sign-in fills in sub.
CREATE TABLE members (
  id           uuid        NOT NULL DEFAULT uuidv7(),
  tenant_id    uuid        NOT NULL REFERENCES tenants (id),
  email        text        NOT NULL CHECK (char_length(email) BETWEEN 3 AND 320),
  sub          text        CHECK (char_length(sub) BETWEEN 1 AND 255),
  display_name text        NOT NULL CHECK (char_length(display_name) BETWEEN 1 AND 200),
  role         text        NOT NULL CHECK (role IN ('admin', 'manager', 'member')),
  approver_id  uuid,
  active       boolean     NOT NULL DEFAULT true,
  created_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (id),
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, approver_id) REFERENCES members (tenant_id, id),
  -- Nobody approves their own week.
  CHECK (approver_id <> id)
);
CREATE UNIQUE INDEX members_email_key ON members (tenant_id, lower(email));
CREATE UNIQUE INDEX members_sub_key ON members (tenant_id, sub);

CREATE TABLE projects (
  id         uuid        NOT NULL DEFAULT uuidv7(),
  tenant_id  uuid        NOT NULL REFERENCES tenants (id),
  name       text        NOT NULL CHECK (char_length(name) BETWEEN 1 AND 200),
  lead_id    uuid,
  archived   boolean     NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (id),
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, lead_id) REFERENCES members (tenant_id, id)
);
CREATE UNIQUE INDEX projects_name_key ON projects (tenant_id, lower(name));

-- Who may log time on a project. Taking someone off a project deletes the row; their entries
-- point to the project and the member directly, so the history stays.
CREATE TABLE project_members (
  tenant_id  uuid NOT NULL REFERENCES tenants (id),
  project_id uuid NOT NULL,
  member_id  uuid NOT NULL,
  PRIMARY KEY (tenant_id, project_id, member_id),
  FOREIGN KEY (tenant_id, project_id) REFERENCES projects (tenant_id, id),
  FOREIGN KEY (tenant_id, member_id) REFERENCES members (tenant_id, id)
);
CREATE INDEX project_members_member_idx ON project_members (tenant_id, member_id);

-- One week of one member. The first entry of a week makes a draft row; saving an entry locks
-- the row (SELECT ... FOR UPDATE) to check the daily limit.
CREATE TABLE timesheets (
  id           uuid        NOT NULL DEFAULT uuidv7(),
  tenant_id    uuid        NOT NULL REFERENCES tenants (id),
  member_id    uuid        NOT NULL,
  week_start   date        NOT NULL,
  status       text        NOT NULL DEFAULT 'draft'
                           CHECK (status IN ('draft', 'submitted', 'approved', 'rejected')),
  submitted_at timestamptz,
  decided_by   uuid,
  decided_at   timestamptz,
  comment      text        CHECK (char_length(comment) <= 1000),
  created_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (id),
  UNIQUE (tenant_id, id, member_id),
  UNIQUE (tenant_id, member_id, week_start),
  FOREIGN KEY (tenant_id, member_id) REFERENCES members (tenant_id, id),
  FOREIGN KEY (tenant_id, decided_by) REFERENCES members (tenant_id, id),
  -- Nobody decides on their own week.
  CHECK (decided_by <> member_id)
);

CREATE TABLE time_entries (
  id           uuid        NOT NULL DEFAULT uuidv7(),
  tenant_id    uuid        NOT NULL REFERENCES tenants (id),
  timesheet_id uuid        NOT NULL,
  member_id    uuid        NOT NULL,
  project_id   uuid        NOT NULL,
  entry_date   date        NOT NULL,
  minutes      smallint    NOT NULL CHECK (minutes BETWEEN 1 AND 1440),
  note         text        NOT NULL DEFAULT '' CHECK (char_length(note) <= 500),
  created_at   timestamptz NOT NULL DEFAULT now(),
  updated_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (id),
  -- The entry belongs to its timesheet's member, in the same tenant.
  FOREIGN KEY (tenant_id, timesheet_id, member_id) REFERENCES timesheets (tenant_id, id, member_id),
  FOREIGN KEY (tenant_id, project_id) REFERENCES projects (tenant_id, id)
);
CREATE INDEX time_entries_member_date_idx ON time_entries (tenant_id, member_id, entry_date);
CREATE INDEX time_entries_project_date_idx ON time_entries (tenant_id, project_id, entry_date);
CREATE INDEX time_entries_timesheet_idx ON time_entries (tenant_id, timesheet_id);

-- Append-only: the app role may only read and add rows. An IDENTITY column needs no grant on
-- its sequence (a bigserial column would need USAGE).
CREATE TABLE audit_log (
  id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  tenant_id   uuid        NOT NULL REFERENCES tenants (id),
  at          timestamptz NOT NULL DEFAULT now(),
  -- Empty for an operator command.
  actor_id    uuid,
  action      text        NOT NULL CHECK (char_length(action) BETWEEN 1 AND 100),
  entity_type text        NOT NULL CHECK (char_length(entity_type) BETWEEN 1 AND 100),
  entity_id   uuid,
  details     jsonb       NOT NULL DEFAULT '{}',
  FOREIGN KEY (tenant_id, actor_id) REFERENCES members (tenant_id, id)
);
CREATE INDEX audit_log_tenant_at_idx ON audit_log (tenant_id, at);

-- Row-level security: enabled and forced on every table, the tenants table included.

ALTER TABLE tenants ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenants FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tenants
  USING (id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE members ENABLE ROW LEVEL SECURITY;
ALTER TABLE members FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON members
  USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE projects ENABLE ROW LEVEL SECURITY;
ALTER TABLE projects FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON projects
  USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE project_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE project_members FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON project_members
  USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE timesheets ENABLE ROW LEVEL SECURITY;
ALTER TABLE timesheets FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON timesheets
  USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE time_entries ENABLE ROW LEVEL SECURITY;
ALTER TABLE time_entries FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON time_entries
  USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_log FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON audit_log
  USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

-- The app role's rights. No TRUNCATE, REFERENCES or TRIGGER anywhere; DELETE only where a
-- feature deletes. Tenants are created by the operator (the owner role); the app changes only
-- the settings columns, never the id.
GRANT SELECT ON tenants TO "${appRole}";
GRANT UPDATE (name, time_zone, week_start, rounding_minutes) ON tenants TO "${appRole}";
-- Members are deactivated, never deleted (history).
GRANT SELECT, INSERT, UPDATE ON members TO "${appRole}";
-- Projects are archived, never deleted (history).
GRANT SELECT, INSERT, UPDATE ON projects TO "${appRole}";
-- An assignment is only a pair: added or removed, never changed.
GRANT SELECT, INSERT, DELETE ON project_members TO "${appRole}";
-- Timesheets change state; they are never deleted.
GRANT SELECT, INSERT, UPDATE ON timesheets TO "${appRole}";
-- A member deletes their own entries in an open week.
GRANT SELECT, INSERT, UPDATE, DELETE ON time_entries TO "${appRole}";
GRANT SELECT, INSERT ON audit_log TO "${appRole}";
