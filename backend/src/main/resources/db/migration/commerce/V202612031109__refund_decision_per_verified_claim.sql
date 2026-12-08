CREATE TABLE commerce.money_transition (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    source_xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
    source_seq bigint GENERATED ALWAYS AS IDENTITY,
    kind text NOT NULL CHECK (kind IN ('COLLECTION', 'REFUND', 'REVERSAL')),
    payment_class text NOT NULL CHECK (payment_class IN ('PRINCIPAL', 'EXCESS')),
    payment_id uuid NOT NULL,
    order_id uuid NOT NULL,
    refund_id uuid,
    amount_vnd bigint NOT NULL CHECK (amount_vnd > 0),
    occurred_at timestamptz NOT NULL,
    corrects_id uuid REFERENCES commerce.money_transition(id),
    CHECK ((kind = 'COLLECTION') = (refund_id IS NULL)),
    CHECK ((kind = 'REVERSAL') = (corrects_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_money_collection ON commerce.money_transition(payment_id) WHERE kind = 'COLLECTION';
CREATE UNIQUE INDEX uq_money_refund_step ON commerce.money_transition(refund_id, kind) WHERE refund_id IS NOT NULL;
CREATE UNIQUE INDEX uq_money_reversal ON commerce.money_transition(corrects_id) WHERE corrects_id IS NOT NULL;
CREATE INDEX idx_money_transition_cursor ON commerce.money_transition(source_xid, source_seq);
CREATE INDEX idx_money_review_payment ON commerce.money_transition(payment_id) WHERE kind = 'REVERSAL';

CREATE FUNCTION commerce.capture_collection() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.state = 'SUCCEEDED' AND (TG_OP = 'INSERT' OR OLD.state IS DISTINCT FROM NEW.state) THEN
        INSERT INTO commerce.money_transition(kind, payment_class, payment_id, order_id, amount_vnd, occurred_at)
        VALUES ('COLLECTION', CASE WHEN NEW.is_duplicate THEN 'EXCESS' ELSE 'PRINCIPAL' END,
                NEW.id, NEW.order_id, NEW.amount_vnd, NEW.updated_at);
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER capture_collection AFTER INSERT OR UPDATE OF state ON commerce.payment
    FOR EACH ROW EXECUTE FUNCTION commerce.capture_collection();

CREATE FUNCTION commerce.capture_refund_transition() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    corrected uuid;
    classification text;
    success_at timestamptz;
    reversing boolean;
BEGIN
    reversing := TG_OP = 'UPDATE' AND OLD.state = 'SUCCEEDED' AND NEW.state = 'FAILED'
        AND NEW.vnp_transaction_status = '09';
    IF NEW.state = 'SUCCEEDED' AND (TG_OP = 'INSERT' OR OLD.state IS DISTINCT FROM NEW.state) THEN
        success_at := NEW.finished_at;
    ELSIF reversing THEN
        -- The original completion time is still available when a pre-migration success is first corrected.
        success_at := OLD.finished_at;
    ELSE
        RETURN NULL;
    END IF;

    SELECT CASE WHEN is_duplicate THEN 'EXCESS' ELSE 'PRINCIPAL' END INTO STRICT classification
    FROM commerce.payment WHERE id = NEW.payment_id;
    INSERT INTO commerce.money_transition(kind, payment_class, payment_id, order_id, refund_id, amount_vnd, occurred_at)
    VALUES ('REFUND', classification, NEW.payment_id, NEW.order_id, NEW.id, NEW.amount_vnd, success_at)
    ON CONFLICT (refund_id, kind) WHERE refund_id IS NOT NULL DO NOTHING;
    IF reversing THEN
        SELECT id INTO STRICT corrected FROM commerce.money_transition WHERE kind = 'REFUND' AND refund_id = NEW.id;
        INSERT INTO commerce.money_transition(kind, payment_class, payment_id, order_id, refund_id,
                                              amount_vnd, occurred_at, corrects_id)
        SELECT 'REVERSAL', payment_class, payment_id, order_id, refund_id, amount_vnd, NEW.updated_at, id
        FROM commerce.money_transition WHERE id = corrected;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER capture_refund_transition AFTER INSERT OR UPDATE OF state ON commerce.refund
    FOR EACH ROW EXECUTE FUNCTION commerce.capture_refund_transition();

CREATE FUNCTION commerce.protect_money_transition() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Money transitions are immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER protect_money_transition BEFORE UPDATE OR DELETE OR TRUNCATE ON commerce.money_transition
    FOR EACH STATEMENT EXECUTE FUNCTION commerce.protect_money_transition();

CREATE TABLE commerce.verified_refund_claim (
    id uuid PRIMARY KEY,
    payment_id uuid NOT NULL REFERENCES commerce.payment(id) ON DELETE CASCADE,
    source_type text NOT NULL CHECK (source_type IN ('EXCESS_COLLECTION','VERIFIED_SYSTEM_FAULT')),
    source_case_id uuid NOT NULL,
    ceiling_vnd bigint NOT NULL CHECK (ceiling_vnd > 0),
    verified_at timestamptz NOT NULL,
    UNIQUE (payment_id, source_type, source_case_id),
    UNIQUE (payment_id, id)
);
-- Canonical findings from the source of the investigation; a ticket or refund request cannot mint one.
CREATE TABLE commerce.refund_source_finding (
    document_id uuid PRIMARY KEY,
    canonical_case_id uuid NOT NULL,
    payment_id uuid NOT NULL REFERENCES commerce.payment(id),
    original_txn_ref text NOT NULL,
    ceiling_vnd bigint NOT NULL CHECK (ceiling_vnd > 0),
    verified_at timestamptz NOT NULL
);
CREATE INDEX idx_refund_finding_case ON commerce.refund_source_finding(payment_id,canonical_case_id);
CREATE TABLE commerce.refund_decision (
    id uuid PRIMARY KEY,
    payment_id uuid NOT NULL,
    verified_claim_id uuid NOT NULL,
    amount_vnd bigint NOT NULL CHECK (amount_vnd > 0),
    approved_by uuid NOT NULL,
    approved_at timestamptz NOT NULL,
    previous_id uuid,
    UNIQUE (payment_id, verified_claim_id),
    UNIQUE NULLS NOT DISTINCT (payment_id, previous_id),
    UNIQUE (payment_id, id),
    UNIQUE (payment_id, id, amount_vnd),
    FOREIGN KEY (payment_id, verified_claim_id) REFERENCES commerce.verified_refund_claim(payment_id, id),
    FOREIGN KEY (payment_id, previous_id) REFERENCES commerce.refund_decision(payment_id, id),
    CHECK (previous_id IS DISTINCT FROM id)
);
ALTER TABLE commerce.refund
    ADD COLUMN decision_id uuid,
    ADD COLUMN verified_decline boolean NOT NULL DEFAULT false,
    ADD FOREIGN KEY (payment_id, decision_id, amount_vnd) REFERENCES commerce.refund_decision(payment_id, id, amount_vnd),
    ADD CHECK (NOT verified_decline OR (kind = 'API' AND state = 'FAILED'));
CREATE UNIQUE INDEX uq_refund_command_per_decision ON commerce.refund(decision_id, kind) WHERE decision_id IS NOT NULL;
CREATE TABLE commerce.verified_manual_settlement (
    external_ref text PRIMARY KEY CHECK (btrim(external_ref) <> ''),
    decision_id uuid NOT NULL UNIQUE REFERENCES commerce.refund_decision(id),
    amount_vnd bigint NOT NULL CHECK (amount_vnd > 0),
    verified_at timestamptz NOT NULL
);
CREATE TABLE commerce.refund_decision_ticket (
    decision_id uuid NOT NULL REFERENCES commerce.refund_decision(id),
    ticket_id uuid NOT NULL,
    linked_by uuid NOT NULL,
    linked_at timestamptz NOT NULL,
    PRIMARY KEY (decision_id,ticket_id)
);

CREATE FUNCTION commerce.verify_excess_claim() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO commerce.verified_refund_claim(id, payment_id, source_type, source_case_id, ceiling_vnd, verified_at)
    VALUES (gen_random_uuid(), NEW.payment_id, 'EXCESS_COLLECTION', NEW.payment_id, NEW.amount_vnd, NEW.occurred_at);
    RETURN NULL;
END;
$$;
CREATE TRIGGER verify_excess_claim AFTER INSERT ON commerce.money_transition
    FOR EACH ROW WHEN (NEW.kind = 'COLLECTION' AND NEW.payment_class = 'EXCESS')
    EXECUTE FUNCTION commerce.verify_excess_claim();
