\set ON_ERROR_STOP on
BEGIN;
SET LOCAL ROLE mla_owner;
ALTER TABLE mla.target ADD COLUMN IF NOT EXISTS enabled boolean NOT NULL DEFAULT true;
ALTER TABLE mla.target ADD COLUMN IF NOT EXISTS archived_at timestamptz;
ALTER TABLE mla.target DROP CONSTRAINT IF EXISTS target_archived_disabled_ck;
ALTER TABLE mla.target ADD CONSTRAINT target_archived_disabled_ck CHECK (archived_at IS NULL OR NOT enabled);
ALTER TABLE mla.target DROP CONSTRAINT IF EXISTS target_name_key;
CREATE UNIQUE INDEX IF NOT EXISTS target_active_name_uidx ON mla.target(name) WHERE archived_at IS NULL;

CREATE TABLE IF NOT EXISTS mla.source_kind (
    code varchar(40) PRIMARY KEY CHECK (code ~ '^[a-z][a-z0-9-]{0,39}$')
);
INSERT INTO mla.source_kind VALUES ('gitlab-access'), ('gitlab-application'), ('syslog'), ('custom')
ON CONFLICT DO NOTHING;
CREATE TABLE IF NOT EXISTS mla.target_source (
    target_id uuid NOT NULL REFERENCES mla.target(id) ON DELETE RESTRICT,
    source varchar(40) NOT NULL REFERENCES mla.source_kind(code),
    enabled boolean NOT NULL DEFAULT true,
    PRIMARY KEY(target_id,source)
);
INSERT INTO mla.target_source(target_id,source,enabled)
SELECT t.id,kind.code,kind.code='gitlab-access' FROM mla.target t CROSS JOIN mla.source_kind kind
ON CONFLICT DO NOTHING;

CREATE OR REPLACE FUNCTION mla.seed_target_sources() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, mla AS $$
BEGIN
    INSERT INTO mla.target_source(target_id,source,enabled)
    SELECT NEW.id,code,code='gitlab-access' FROM mla.source_kind;
    RETURN NULL;
END $$;
DROP TRIGGER IF EXISTS target_default_source ON mla.target;
CREATE TRIGGER target_default_source AFTER INSERT ON mla.target
FOR EACH ROW EXECUTE FUNCTION mla.seed_target_sources();
REVOKE ALL ON FUNCTION mla.seed_target_sources() FROM PUBLIC;
GRANT SELECT ON mla.source_kind TO mla_app;
GRANT SELECT, INSERT ON mla.target_source TO mla_app;
GRANT UPDATE(enabled) ON mla.target_source TO mla_app;
GRANT UPDATE(enabled,archived_at) ON mla.target TO mla_app;
GRANT SELECT(enabled,archived_at) ON mla.target TO mla_readonly;
COMMIT;
