CREATE SCHEMA IF NOT EXISTS reporting;

-- Immutable applied summaries. The nullable invalidation time is an explicit tombstone;
-- age alone says nothing about the availability of a materialized result.
CREATE TABLE reporting.applied_snapshot (
    id uuid PRIMARY KEY,
    principal_id uuid NOT NULL,
    realm text NOT NULL,
    metric_group text NOT NULL,
    has_order_details boolean NOT NULL,
    summary jsonb NOT NULL,
    invalidated_at timestamptz
);

-- Tokens are random private sort anchors. No row references are written for aggregate-only snapshots.
CREATE TABLE reporting.applied_order_line (
    snapshot_id uuid NOT NULL REFERENCES reporting.applied_snapshot(id) ON DELETE CASCADE,
    anchor uuid NOT NULL DEFAULT gen_random_uuid(),
    order_id uuid NOT NULL,
    relationship_version bigint NOT NULL CHECK (relationship_version >= 0),
    transition_id uuid NOT NULL,
    confirmed_at timestamptz NOT NULL,
    kind text NOT NULL,
    vnd bigint NOT NULL CHECK (vnd > 0),
    PRIMARY KEY(snapshot_id,transition_id),
    UNIQUE(snapshot_id,anchor)
);
CREATE INDEX applied_order_line_read ON reporting.applied_order_line(snapshot_id,confirmed_at DESC,transition_id DESC);
