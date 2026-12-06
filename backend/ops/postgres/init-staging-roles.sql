-- HMT Estate Phase 1 — Separated Least-Privilege PostgreSQL Roles (Staging Template)
-- Separates DDL migration privileges (hmt_stg_migrator) from runtime API DML privileges (hmt_stg_app).
-- Replace placeholder passwords via secure psql variables or ALTER ROLE immediately after provisioning.

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'hmt_stg_migrator') THEN
    CREATE ROLE hmt_stg_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE CONNECTION LIMIT 5;
  END IF;

  IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'hmt_stg_app') THEN
    CREATE ROLE hmt_stg_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE CONNECTION LIMIT 40;
  END IF;
END
$$;

-- Restrict default PUBLIC schema creation privileges
REVOKE CREATE ON SCHEMA public FROM PUBLIC;

-- Migrator owns public schema so Prisma migrate deploy can run DDL safely
ALTER SCHEMA public OWNER TO hmt_stg_migrator;
GRANT ALL ON SCHEMA public TO hmt_stg_migrator;

-- Runtime app role gets DML ONLY (SELECT, INSERT, UPDATE, DELETE) — NO DROP, NO ALTER, NO CREATE
GRANT USAGE ON SCHEMA public TO hmt_stg_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO hmt_stg_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO hmt_stg_app;

-- Ensure future tables created by hmt_stg_migrator automatically grant DML-only to hmt_stg_app
ALTER DEFAULT PRIVILEGES FOR ROLE hmt_stg_migrator IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO hmt_stg_app;

ALTER DEFAULT PRIVILEGES FOR ROLE hmt_stg_migrator IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO hmt_stg_app;
