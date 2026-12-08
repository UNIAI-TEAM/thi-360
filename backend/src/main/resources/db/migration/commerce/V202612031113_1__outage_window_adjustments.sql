CREATE TABLE commerce.outage_window_adjustment (
    incident_id uuid NOT NULL,
    source_grant_id uuid NOT NULL REFERENCES commerce.entitlement_grant(id),
    scope_id uuid NOT NULL,
    assignment_id uuid NOT NULL REFERENCES commerce.class_exam_assignment(id),
    policy_revision bigint NOT NULL CHECK (policy_revision > 0),
    policy_decision_id uuid NOT NULL,
    outage_evidence_id uuid NOT NULL,
    reason text NOT NULL CHECK (reason = 'PLATFORM_OUTAGE'),
    lost_at timestamptz NOT NULL,
    restored_at timestamptz NOT NULL,
    original_exclusive timestamptz NOT NULL,
    previous_exclusive timestamptz NOT NULL,
    new_exclusive timestamptz NOT NULL,
    applied_at timestamptz NOT NULL,
    PRIMARY KEY (incident_id, source_grant_id),
    CHECK (restored_at - lost_at >= interval '48 hours' AND applied_at >= restored_at),
    CHECK (previous_exclusive >= original_exclusive AND new_exclusive - previous_exclusive = restored_at - lost_at)
);
CREATE INDEX ix_outage_window_by_grant ON commerce.outage_window_adjustment(source_grant_id, applied_at);
