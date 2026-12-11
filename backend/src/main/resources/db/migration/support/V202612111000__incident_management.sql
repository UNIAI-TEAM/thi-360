ALTER TABLE support.incident
    ADD COLUMN status text NOT NULL DEFAULT 'OPEN'
        CHECK (status IN ('OPEN', 'CLOSED')),
    ADD COLUMN lost_at timestamptz,
    ADD COLUMN restored_at timestamptz,
    ADD COLUMN closed_at timestamptz,
    ADD COLUMN closed_by uuid,
    ADD COLUMN closed_by_realm text
        CHECK (closed_by_realm IN ('APP', 'MASTER')),
    ADD COLUMN platform_fault_confirmed_at timestamptz,
    ADD COLUMN platform_fault_confirmed_by uuid,
    ADD COLUMN platform_fault_confirmed_realm text
        CHECK (platform_fault_confirmed_realm IN ('APP', 'MASTER')),
    ADD COLUMN platform_fault_evidence_id uuid,
    ADD CONSTRAINT support_incident_window_order
        CHECK (lost_at IS NULL OR restored_at IS NULL OR lost_at <= restored_at),
    ADD CONSTRAINT support_incident_closure_consistency
        CHECK (
            (status = 'OPEN' AND closed_at IS NULL AND closed_by IS NULL AND closed_by_realm IS NULL)
            OR (status = 'CLOSED' AND closed_at IS NOT NULL AND closed_by IS NOT NULL AND closed_by_realm IS NOT NULL)
        ),
    ADD CONSTRAINT support_incident_confirmation_consistency
        CHECK (
            (platform_fault_confirmed_at IS NULL) = (platform_fault_confirmed_by IS NULL)
            AND (platform_fault_confirmed_at IS NULL) = (platform_fault_confirmed_realm IS NULL)
            AND (platform_fault_confirmed_at IS NULL) = (platform_fault_evidence_id IS NULL)
            AND (platform_fault_confirmed_at IS NULL OR (lost_at IS NOT NULL AND restored_at IS NOT NULL))
        );

CREATE INDEX ix_support_incident_status_created
    ON support.incident (status, created_at DESC, id DESC);

CREATE TABLE support.incident_scope (
    incident_id uuid NOT NULL REFERENCES support.incident(id) ON DELETE CASCADE,
    scope_id uuid NOT NULL,
    scope_type text NOT NULL DEFAULT 'CLASS' CHECK (scope_type IN ('CLASS')),
    added_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (incident_id, scope_id)
);

CREATE INDEX ix_support_incident_scope_by_scope
    ON support.incident_scope (scope_id);

CREATE TABLE support.incident_change (
    id uuid PRIMARY KEY,
    incident_id uuid NOT NULL REFERENCES support.incident(id) ON DELETE CASCADE,
    incident_revision bigint NOT NULL CHECK (incident_revision >= 0),
    action text NOT NULL CHECK (action IN (
        'CREATED',
        'UPDATED',
        'PLATFORM_FAULT_CONFIRMED',
        'PLATFORM_FAULT_UNCONFIRMED',
        'CLOSED',
        'REOPENED',
        'BATCH_ASSESSED'
    )),
    occurred_at timestamptz NOT NULL,
    actor_id uuid NOT NULL,
    actor_realm text NOT NULL CHECK (actor_realm IN ('APP', 'MASTER')),
    details jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(details) = 'object')
);

CREATE INDEX ix_support_incident_change_by_incident
    ON support.incident_change (incident_id, occurred_at DESC, id DESC);
