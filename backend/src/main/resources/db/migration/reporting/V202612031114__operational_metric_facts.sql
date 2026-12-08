-- Each source/collection/team advances independently. Serializing the partition's
-- checkpoint also keeps imports committing later out of earlier report snapshots.
CREATE TABLE reporting.metric_partition (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    dataset text NOT NULL CHECK (dataset IN ('OFFICIAL','PREVIEW','TEST')),
    feed text NOT NULL CHECK (feed IN ('AI_TASK','TICKET_RECEIVED','TICKET_RESOLVED')),
    team_id uuid,
    watermark bigint NOT NULL DEFAULT 0 CHECK (watermark >= 0),
    CHECK ((feed = 'AI_TASK') = (team_id IS NULL)),
    UNIQUE NULLS NOT DISTINCT (dataset, feed, team_id)
);

CREATE TABLE reporting.metric_event_fact (
    partition_id uuid NOT NULL REFERENCES reporting.metric_partition,
    event_id uuid NOT NULL,
    business_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL,
    import_order bigint NOT NULL CHECK (import_order > 0),
    task_version integer CHECK (task_version > 0),
    feature text CHECK (feature IN ('EXPLANATION','PRACTICE','STRENGTH_WEAKNESS')),
    task_state text CHECK (task_state IN ('REQUESTED','RUNNING','COMPLETED','FAILED')),
    CHECK (num_nonnulls(task_version, feature, task_state) IN (0, 3)),
    PRIMARY KEY (partition_id, event_id),
    UNIQUE (partition_id, import_order)
);
CREATE INDEX metric_event_period ON reporting.metric_event_fact (partition_id, occurred_at, business_id);
CREATE INDEX metric_event_history ON reporting.metric_event_fact (partition_id, business_id, import_order);

-- No row at a checkpoint means no attestation, including when the fact count is zero.
CREATE TABLE reporting.metric_coverage (
    partition_id uuid NOT NULL REFERENCES reporting.metric_partition,
    watermark bigint NOT NULL CHECK (watermark > 0),
    from_time timestamptz NOT NULL,
    until_time timestamptz NOT NULL,
    CHECK (from_time < until_time),
    PRIMARY KEY (partition_id, watermark)
);
