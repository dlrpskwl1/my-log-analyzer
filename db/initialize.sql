\set ON_ERROR_STOP on
\getenv runtime_password MYLA_DB_PASSWORD
\getenv readonly_password MYLA_READONLY_PASSWORD
SELECT 'CREATE ROLE mla_owner NOLOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'mla_owner') \gexec
SELECT format('CREATE ROLE mla_app LOGIN PASSWORD %L', :'runtime_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'mla_app') \gexec
SELECT format('CREATE ROLE mla_readonly LOGIN PASSWORD %L', :'readonly_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'mla_readonly') \gexec
SELECT 'CREATE DATABASE my_log_analyzer OWNER mla_owner'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'my_log_analyzer') \gexec
REVOKE CONNECT, TEMP ON DATABASE my_log_analyzer FROM PUBLIC;
GRANT CONNECT ON DATABASE my_log_analyzer TO mla_app, mla_readonly;
\connect my_log_analyzer
BEGIN;
CREATE SCHEMA IF NOT EXISTS mla AUTHORIZATION mla_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA mla TO mla_app, mla_readonly;
SET ROLE mla_owner;
CREATE TABLE IF NOT EXISTS mla.target (
    id uuid PRIMARY KEY,
    name varchar(80) NOT NULL UNIQUE,
    host varchar(253) NOT NULL,
    token_hash bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE mla.target ADD COLUMN IF NOT EXISTS synthetic boolean NOT NULL DEFAULT false;
CREATE TABLE IF NOT EXISTS mla.log_event (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    target_id uuid NOT NULL REFERENCES mla.target(id),
    event_time timestamptz NOT NULL,
    severity varchar(8) NOT NULL,
    message varchar(4096) NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS log_event_target_time ON mla.log_event (target_id, event_time DESC);
CREATE INDEX IF NOT EXISTS log_event_time ON mla.log_event (event_time DESC);
GRANT SELECT, INSERT ON mla.target, mla.log_event TO mla_app;
GRANT USAGE ON SEQUENCE mla.log_event_id_seq TO mla_app;
GRANT SELECT (id, name, host, created_at, synthetic) ON mla.target TO mla_readonly;
GRANT SELECT ON mla.log_event TO mla_readonly;
COMMIT;
\ir collector-controls.sql
\ir workspace.sql
