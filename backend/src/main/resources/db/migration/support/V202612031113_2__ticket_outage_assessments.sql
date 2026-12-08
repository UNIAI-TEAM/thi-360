-- One source-domain answer to an investigation command. Never use a ticket to infer a deadline.
CREATE TABLE support.ticket_outage_assessment (
    change_id uuid PRIMARY KEY REFERENCES support.workflow_change(id),
    ticket_id uuid NOT NULL REFERENCES support.ticket(id),
    incident_id uuid NOT NULL REFERENCES support.incident(id),
    requested_grant_id uuid NOT NULL,
    expected_version bigint NOT NULL CHECK (expected_version >= 0),
    decision jsonb NOT NULL CHECK (jsonb_typeof(decision)='object'),
    UNIQUE(ticket_id,incident_id,requested_grant_id,expected_version)
);
