CREATE TABLE reporting.export_job (
    id uuid PRIMARY KEY,
    creator_id uuid NOT NULL,
    realm text NOT NULL,
    request_key uuid NOT NULL,
    binding jsonb NOT NULL,
    columns jsonb NOT NULL,
    stage text NOT NULL CHECK (stage IN ('QUEUED','RUNNING','READY','FAILED','REVOKED','EXPIRED')),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL,
    retry_at timestamptz,
    ready_at timestamptz,
    expires_at timestamptz,
    object_id uuid NOT NULL UNIQUE,
    description bytea,
    byte_length bigint,
    failure text,
    cleaned boolean NOT NULL DEFAULT false,
    UNIQUE (creator_id,realm,request_key),
    CHECK (stage <> 'READY' OR (ready_at IS NOT NULL AND expires_at IS NOT NULL
        AND description IS NOT NULL AND byte_length IS NOT NULL)),
    CHECK (expires_at IS NULL OR (expires_at > ready_at AND expires_at <= ready_at + interval '24 hours'))
);
CREATE INDEX export_job_work_idx ON reporting.export_job (created_at)
    WHERE stage IN ('QUEUED','RUNNING');
CREATE INDEX export_job_retire_idx ON reporting.export_job (expires_at)
    WHERE stage='READY' OR (NOT cleaned AND stage IN ('EXPIRED','FAILED','REVOKED'));
