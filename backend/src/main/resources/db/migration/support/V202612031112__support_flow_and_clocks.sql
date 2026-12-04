CREATE TABLE support.incident (
    id uuid PRIMARY KEY,
    queue_id uuid NOT NULL,
    created_by uuid NOT NULL,
    creator_realm text NOT NULL CHECK (creator_realm IN ('APP','MASTER')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_at timestamptz NOT NULL,
    title varchar(160) NOT NULL CHECK (btrim(title) <> '')
);

ALTER TABLE support.ticket
    ADD COLUMN assignee_id uuid,
    ADD COLUMN internal_response_rule text NOT NULL DEFAULT 'WEB_APP_24_WEEKDAY_V1'
        CHECK (internal_response_rule = 'WEB_APP_24_WEEKDAY_V1'),
    ADD COLUMN assignee_realm text CHECK (assignee_realm IN ('APP','MASTER')),
    ADD CONSTRAINT ticket_assignee_identity CHECK ((assignee_id IS NULL) = (assignee_realm IS NULL)),
    ADD COLUMN incident_id uuid REFERENCES support.incident(id),
    ADD COLUMN scope_version bigint NOT NULL DEFAULT 0 CHECK (scope_version >= 0);

CREATE FUNCTION support.advance_ticket_scope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.scope_version := OLD.scope_version + CASE WHEN NEW.queue_id <> OLD.queue_id THEN 1 ELSE 0 END;
    RETURN NEW;
END;
$$;

CREATE TRIGGER advance_ticket_scope BEFORE UPDATE ON support.ticket
FOR EACH ROW EXECUTE FUNCTION support.advance_ticket_scope();

CREATE TABLE support.workflow_change (
    id uuid PRIMARY KEY,
    ticket_id uuid NOT NULL REFERENCES support.ticket(id),
    ticket_version bigint NOT NULL CHECK (ticket_version > 0),
    scope_version bigint NOT NULL CHECK (scope_version >= 0),
    action text NOT NULL CHECK (action IN ('ASSIGN','TRANSFER','LINK','UNLINK','INVESTIGATE','CLOSE','CHANNEL_RECEIPT','TECHNICAL_RESPONSE')),
    occurred_at timestamptz NOT NULL,
    actor_id uuid NOT NULL,
    actor_realm text NOT NULL CHECK (actor_realm IN ('APP','MASTER')),
    queue_id uuid NOT NULL,
    assignee_id uuid,
    assignee_realm text CHECK (assignee_realm IN ('APP','MASTER')),
    incident_id uuid REFERENCES support.incident(id),
    incident_revision bigint,
    CHECK ((incident_id IS NULL) = (incident_revision IS NULL)),
    UNIQUE(incident_id,incident_revision),
    reason varchar(2000),
    UNIQUE(ticket_id,ticket_version)
);
CREATE INDEX workflow_by_incident ON support.ticket(incident_id) WHERE incident_id IS NOT NULL;
CREATE INDEX incidents_by_queue ON support.incident(queue_id,created_at DESC,id DESC);

CREATE TABLE support.channel_receipt (
    id uuid PRIMARY KEY REFERENCES support.workflow_change(id),
    ticket_id uuid NOT NULL REFERENCES support.ticket(id),
    channel text NOT NULL CHECK (channel IN ('EMAIL','HOTLINE')),
    source_reference varchar(160) NOT NULL CHECK (btrim(source_reference) <> ''),
    received_at timestamptz NOT NULL,
    due_at timestamptz NOT NULL,
    rule_version text NOT NULL CHECK (rule_version='TECHNICAL_24_WEEKDAY_V1'),
    response_change_id uuid UNIQUE REFERENCES support.workflow_change(id),
    response_reference varchar(160),
    responded_at timestamptz,
    CHECK ((response_change_id IS NULL) = (responded_at IS NULL)
       AND (responded_at IS NULL) = (response_reference IS NULL)
       AND (responded_at IS NULL OR responded_at >= received_at)),
    UNIQUE(ticket_id,channel,source_reference)
);
