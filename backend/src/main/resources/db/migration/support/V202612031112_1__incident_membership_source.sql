LOCK TABLE support.ticket, support.incident IN SHARE ROW EXCLUSIVE MODE;

CREATE TABLE support.incident_membership_head (
    singleton boolean PRIMARY KEY CHECK (singleton),
    epoch uuid NOT NULL,
    covered_from timestamptz NOT NULL,
    bootstrap_through bigint NOT NULL CHECK (bootstrap_through >= 0),
    recorded_through bigint NOT NULL CHECK (recorded_through >= bootstrap_through)
);

CREATE TABLE support.incident_membership_fact (
    position bigint PRIMARY KEY CHECK (position > 0),
    incident_id uuid NOT NULL,
    incident_created_at timestamptz NOT NULL,
    ticket_id uuid NOT NULL,
    ticket_version bigint NOT NULL CHECK (ticket_version >= 0),
    kind text NOT NULL,
    before_queue uuid,
    after_queue uuid,
    effective_at timestamptz NOT NULL,
    recorded_at timestamptz NOT NULL,
    UNIQUE (ticket_id, ticket_version, incident_id, kind),
    CHECK ((kind IN ('BASELINE','LINK') AND before_queue IS NULL AND after_queue IS NOT NULL)
        OR (kind = 'UNLINK' AND before_queue IS NOT NULL AND after_queue IS NULL)
        OR (kind = 'MOVE' AND before_queue IS NOT NULL AND after_queue IS NOT NULL AND before_queue <> after_queue))
);

CREATE INDEX membership_from_queue ON support.incident_membership_fact(before_queue,position) WHERE before_queue IS NOT NULL;
CREATE INDEX membership_into_queue ON support.incident_membership_fact(after_queue,position) WHERE after_queue IS NOT NULL;

INSERT INTO support.incident_membership_head
SELECT true, gen_random_uuid(), clock_timestamp(), count(*), count(*)
FROM support.ticket WHERE incident_id IS NOT NULL;

INSERT INTO support.incident_membership_fact
    (position, incident_id, incident_created_at, ticket_id, ticket_version, kind, after_queue, effective_at, recorded_at)
SELECT row_number() OVER (ORDER BY t.id), i.id, i.created_at, t.id, t.version, 'BASELINE', t.queue_id,
       h.covered_from, h.covered_from
FROM support.ticket t JOIN support.incident i ON i.id=t.incident_id CROSS JOIN support.incident_membership_head h;

CREATE FUNCTION support.append_incident_membership(
    p_incident uuid, p_ticket uuid, p_revision bigint, operation text, prior_queue uuid, next_queue uuid
) RETURNS void LANGUAGE plpgsql AS $$
DECLARE next_position bigint;
BEGIN
    -- A sequence can assign N+1 before N commits. This row lock orders committed batches and rolls back the cursor.
    UPDATE support.incident_membership_head SET recorded_through=recorded_through+1 WHERE singleton
    RETURNING recorded_through INTO STRICT next_position;
    INSERT INTO support.incident_membership_fact
        (position,incident_id,incident_created_at,ticket_id,ticket_version,kind,before_queue,after_queue,effective_at,recorded_at)
    VALUES (next_position,p_incident,(SELECT created_at FROM support.incident WHERE id=p_incident),p_ticket,p_revision,
            operation,prior_queue,next_queue,statement_timestamp(),clock_timestamp());
END;
$$;

CREATE FUNCTION support.capture_incident_membership() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' THEN
        IF OLD.incident_id IS NOT NULL THEN
            PERFORM support.append_incident_membership(OLD.incident_id,OLD.id,OLD.version,'UNLINK',OLD.queue_id,NULL);
        END IF;
    ELSIF TG_OP='INSERT' THEN
        IF NEW.incident_id IS NOT NULL THEN
            PERFORM support.append_incident_membership(NEW.incident_id,NEW.id,NEW.version,'LINK',NULL,NEW.queue_id);
        END IF;
    ELSIF NEW.incident_id IS DISTINCT FROM OLD.incident_id THEN
        IF OLD.incident_id IS NOT NULL THEN
            PERFORM support.append_incident_membership(OLD.incident_id,NEW.id,NEW.version,'UNLINK',OLD.queue_id,NULL);
        END IF;
        IF NEW.incident_id IS NOT NULL THEN
            PERFORM support.append_incident_membership(NEW.incident_id,NEW.id,NEW.version,'LINK',NULL,NEW.queue_id);
        END IF;
    ELSIF NEW.incident_id IS NOT NULL AND NEW.queue_id <> OLD.queue_id THEN
        PERFORM support.append_incident_membership(NEW.incident_id,NEW.id,NEW.version,'MOVE',OLD.queue_id,NEW.queue_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER capture_incident_membership AFTER INSERT OR UPDATE OF incident_id,queue_id OR DELETE ON support.ticket
FOR EACH ROW EXECUTE FUNCTION support.capture_incident_membership();

CREATE FUNCTION support.reject_membership_rewrite() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Incident membership history is immutable';
END;
$$;

CREATE TRIGGER membership_immutable BEFORE UPDATE OR DELETE ON support.incident_membership_fact
FOR EACH ROW EXECUTE FUNCTION support.reject_membership_rewrite();
