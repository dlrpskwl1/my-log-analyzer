\set ON_ERROR_STOP on
BEGIN;
SET LOCAL ROLE mla_owner;
ALTER TABLE mla.log_event ADD COLUMN IF NOT EXISTS source varchar(40) NOT NULL DEFAULT 'gitlab-access';
CREATE INDEX IF NOT EXISTS log_event_source_cursor ON mla.log_event(target_id,source,id DESC);
CREATE INDEX IF NOT EXISTS log_event_received ON mla.log_event(received_at DESC);
ALTER TABLE mla.target ADD COLUMN IF NOT EXISTS ip_address varchar(64) NOT NULL DEFAULT '';
ALTER TABLE mla.target ADD COLUMN IF NOT EXISTS network_group varchar(80) NOT NULL DEFAULT 'Unclassified';
ALTER TABLE mla.target ADD COLUMN IF NOT EXISTS device_group varchar(80) NOT NULL DEFAULT 'Unclassified';
ALTER TABLE mla.target_source DROP CONSTRAINT IF EXISTS target_source_source_fkey;
ALTER TABLE mla.target_source ADD COLUMN IF NOT EXISTS label varchar(80) NOT NULL DEFAULT '';
ALTER TABLE mla.target_source ADD COLUMN IF NOT EXISTS log_path varchar(500) NOT NULL DEFAULT '';
ALTER TABLE mla.target_source ADD COLUMN IF NOT EXISTS file_glob varchar(200) NOT NULL DEFAULT '';
ALTER TABLE mla.target_source ADD COLUMN IF NOT EXISTS rotation_regex varchar(250) NOT NULL DEFAULT '';
ALTER TABLE mla.target_source ADD COLUMN IF NOT EXISTS log_format varchar(40) NOT NULL DEFAULT 'AUTO';
CREATE TABLE IF NOT EXISTS mla.classification (
    kind varchar(16) NOT NULL CHECK (kind IN ('NETWORK','DEVICE')),
    label varchar(80) NOT NULL,
    PRIMARY KEY(kind,label)
);
INSERT INTO mla.classification VALUES ('NETWORK','Unclassified'),('DEVICE','Unclassified')
ON CONFLICT DO NOTHING;
CREATE TABLE IF NOT EXISTS mla.saved_report (
    id uuid PRIMARY KEY,
    kind varchar(16) NOT NULL,
    title varchar(120) NOT NULL,
    period_start timestamptz NOT NULL,
    period_end timestamptz NOT NULL CHECK(period_end > period_start),
    include_samples boolean NOT NULL,
    summary jsonb NOT NULL,
    stage varchar(16) NOT NULL DEFAULT 'DRAFT' CHECK(stage IN ('DRAFT','REVIEW','APPROVED')),
    comment varchar(1000) NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now()
);
GRANT UPDATE(name,host,ip_address,network_group,device_group) ON mla.target TO mla_app;
GRANT UPDATE(label,log_path,file_glob,rotation_regex,log_format) ON mla.target_source TO mla_app;
GRANT SELECT,INSERT ON mla.classification TO mla_app;
GRANT SELECT,INSERT ON mla.saved_report TO mla_app;
GRANT UPDATE(stage,comment) ON mla.saved_report TO mla_app;
COMMIT;
