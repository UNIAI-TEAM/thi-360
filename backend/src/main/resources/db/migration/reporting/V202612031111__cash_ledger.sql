-- UNI-3025. The cursor is a closed commerce prefix; the watermark orders committed reporting observations.
CREATE TABLE reporting.cash_checkpoint (
    singleton boolean PRIMARY KEY CHECK (singleton),
    money_xid xid8 NOT NULL,
    money_seq bigint NOT NULL CHECK (money_seq >= 0),
    watermark bigint NOT NULL CHECK (watermark >= 0)
);
INSERT INTO reporting.cash_checkpoint VALUES (true, '0', 0, 0);

CREATE TABLE reporting.cash_order_history (
    history_id uuid PRIMARY KEY,
    observed bigint NOT NULL UNIQUE CHECK (observed > 0),
    order_id uuid NOT NULL,
    buyer_id uuid NOT NULL,
    product_type text NOT NULL CHECK (product_type IN ('EXAM','BUNDLE')),
    product_id uuid NOT NULL,
    voucher_id uuid,
    channel text NOT NULL CHECK (channel IN ('WEB','APP','UNKNOWN')),
    bucket text NOT NULL CHECK (bucket IN ('PENDING','FREE','OTHER')),
    created_at timestamptz NOT NULL,
    effective_at timestamptz NOT NULL,
    paid_at timestamptz,
    free_confirmed_at timestamptz
);
CREATE INDEX cash_order_replay ON reporting.cash_order_history(order_id, effective_at DESC, observed DESC);
CREATE INDEX cash_order_paid_day ON reporting.cash_order_history(paid_at, order_id) WHERE paid_at IS NOT NULL;
CREATE INDEX cash_order_free_day ON reporting.cash_order_history(free_confirmed_at, order_id) WHERE free_confirmed_at IS NOT NULL;
CREATE INDEX cash_order_pending_day ON reporting.cash_order_history(created_at, order_id) WHERE bucket='PENDING';

CREATE TABLE reporting.cash_movement (
    transition_id uuid PRIMARY KEY,
    observed bigint NOT NULL UNIQUE CHECK (observed > 0),
    order_id uuid NOT NULL,
    payment_id uuid NOT NULL,
    refund_id uuid,
    decision_id uuid,
    -- The FK lives at the source. A closed xid prefix can contain the correction before its original.
    -- Retain this immutable reference now; the reducer applies it only when both facts are visible.
    corrects_id uuid UNIQUE CHECK (corrects_id IS DISTINCT FROM transition_id),
    kind text NOT NULL CHECK (kind IN ('PRIMARY','EXCESS','REFUND_PRIMARY','REFUND_EXCESS','REVERSAL')),
    excess boolean NOT NULL,
    amount_vnd bigint NOT NULL CHECK (amount_vnd > 0),
    confirmed_at timestamptz NOT NULL,
    CHECK ((refund_id IS NULL) = (kind IN ('PRIMARY','EXCESS'))),
    CHECK ((corrects_id IS NOT NULL) = (kind='REVERSAL')),
    CHECK (decision_id IS NULL OR refund_id IS NOT NULL),
    CHECK (kind='REVERSAL' OR excess=(kind IN ('EXCESS','REFUND_EXCESS')))
);
CREATE UNIQUE INDEX cash_collection_once ON reporting.cash_movement(payment_id) WHERE refund_id IS NULL;
CREATE UNIQUE INDEX cash_refund_once ON reporting.cash_movement(refund_id) WHERE kind IN ('REFUND_PRIMARY','REFUND_EXCESS');
CREATE UNIQUE INDEX cash_reversal_once ON reporting.cash_movement(refund_id) WHERE kind='REVERSAL';
CREATE INDEX cash_movement_day ON reporting.cash_movement(confirmed_at, order_id);
CREATE INDEX cash_movement_order ON reporting.cash_movement(order_id, observed);

CREATE FUNCTION reporting.protect_cash_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Cash observations are append-only' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER protect_cash_order_history BEFORE UPDATE OR DELETE OR TRUNCATE ON reporting.cash_order_history
    FOR EACH STATEMENT EXECUTE FUNCTION reporting.protect_cash_history();
CREATE TRIGGER protect_cash_movement BEFORE UPDATE OR DELETE OR TRUNCATE ON reporting.cash_movement
    FOR EACH STATEMENT EXECUTE FUNCTION reporting.protect_cash_history();
