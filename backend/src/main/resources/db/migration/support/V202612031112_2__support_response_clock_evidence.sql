ALTER TABLE support.workflow_change DROP CONSTRAINT workflow_change_action_check,
    ADD CONSTRAINT workflow_change_action_check CHECK (action IN (
        'ASSIGN','TRANSFER','LINK','UNLINK','INVESTIGATE','CLOSE','CHANNEL_RECEIPT','TECHNICAL_RESPONSE','REFUND_CLOCK'));

CREATE TABLE support.refund_clock_evidence (
    change_id uuid PRIMARY KEY REFERENCES support.workflow_change(id),
    ticket_id uuid NOT NULL REFERENCES support.ticket(id),
    evidence_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('INCIDENT','EMAIL','SUPPLEMENT_REQUEST','HUMAN_RESPONSE')),
    effective_at timestamptz NOT NULL,
    email_fields smallint CHECK (email_fields BETWEEN 0 AND 7),
    related_email uuid,
    due_at timestamptz,
    rule_version text,
    calendar_refs jsonb,
    missing_year integer,
    UNIQUE(ticket_id,change_id),
    UNIQUE(ticket_id,kind,evidence_id),
    FOREIGN KEY(ticket_id,related_email) REFERENCES support.refund_clock_evidence(ticket_id,change_id),
    CHECK ((kind='EMAIL')=(email_fields IS NOT NULL)),
    CHECK ((kind IN ('SUPPLEMENT_REQUEST','HUMAN_RESPONSE'))=(related_email IS NOT NULL)),
    CHECK ((rule_version IS NOT NULL)=(kind='EMAIL' AND COALESCE(email_fields=7,false))),
    CHECK (rule_version IS NULL OR rule_version='VALID_EMAIL_3D_V1'),
    CHECK ((due_at IS NOT NULL)=(calendar_refs IS NOT NULL)),
    CHECK (CASE WHEN rule_version IS NULL THEN due_at IS NULL AND missing_year IS NULL
                ELSE (due_at IS NULL)=(missing_year IS NOT NULL) END),
    CHECK (due_at IS NULL OR due_at>=effective_at)
);
CREATE UNIQUE INDEX single_refund_incident ON support.refund_clock_evidence(ticket_id) WHERE kind='INCIDENT';
CREATE INDEX refund_evidence_by_ticket ON support.refund_clock_evidence(ticket_id,effective_at,change_id);
