-- UNI-3229 (T1): Bảng dòng đơn, đơn vị, trả lại đơn vị và phân bổ hoàn theo đơn vị; backfill dữ liệu cũ.

CREATE TABLE commerce.purchase_order_line (
    id uuid PRIMARY KEY,
    order_id uuid NOT NULL REFERENCES commerce.purchase_order (id) ON DELETE CASCADE,
    position smallint NOT NULL,
    product_type text NOT NULL,
    exam_id uuid,
    exam_version_no integer,
    bundle_id uuid REFERENCES commerce.bundle (id),
    bundle_version_no integer,
    product_code text NOT NULL,
    product_name text NOT NULL,
    option_codes text[] NOT NULL DEFAULT '{}',
    benefits jsonb NOT NULL DEFAULT '{}'::jsonb,
    quantity smallint NOT NULL,
    attempts_per_unit integer NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_purchase_order_line_order_position UNIQUE (order_id, position),
    CONSTRAINT uq_purchase_order_line_id_order UNIQUE (id, order_id),
    CONSTRAINT ck_purchase_order_line_position CHECK (position BETWEEN 1 AND 20),
    CONSTRAINT ck_purchase_order_line_product_type CHECK (product_type IN ('EXAM', 'BUNDLE')),
    CONSTRAINT ck_purchase_order_line_exam_version CHECK (exam_version_no IS NULL OR exam_version_no >= 1),
    CONSTRAINT ck_purchase_order_line_bundle_version CHECK (bundle_version_no IS NULL OR bundle_version_no >= 1),
    CONSTRAINT ck_purchase_order_line_product_owner CHECK (
        (product_type = 'EXAM' AND exam_id IS NOT NULL AND exam_version_no IS NOT NULL AND bundle_id IS NULL)
        OR (product_type = 'BUNDLE' AND exam_id IS NULL AND bundle_id IS NOT NULL)),
    CONSTRAINT ck_purchase_order_line_quantity CHECK (quantity BETWEEN 1 AND 10),
    CONSTRAINT ck_purchase_order_line_attempts_per_unit CHECK (attempts_per_unit >= 1)
);

CREATE UNIQUE INDEX uq_purchase_order_line_order_product_code
    ON commerce.purchase_order_line (order_id, lower(product_code));

CREATE INDEX idx_purchase_order_line_order
    ON commerce.purchase_order_line (order_id, position);

CREATE INDEX idx_purchase_order_line_exam
    ON commerce.purchase_order_line (exam_id)
    WHERE exam_id IS NOT NULL;

CREATE INDEX idx_purchase_order_line_bundle
    ON commerce.purchase_order_line (bundle_id)
    WHERE bundle_id IS NOT NULL;

CREATE TABLE commerce.purchase_order_unit (
    id uuid PRIMARY KEY,
    line_id uuid NOT NULL,
    order_id uuid NOT NULL,
    ordinal smallint NOT NULL,
    list_price_vnd bigint NOT NULL,
    promotion_id uuid REFERENCES commerce.promotion (id),
    promotion_discount_vnd bigint NOT NULL DEFAULT 0,
    voucher_discount_vnd bigint NOT NULL DEFAULT 0,
    amount_due_vnd bigint NOT NULL,
    CONSTRAINT fk_purchase_order_unit_line FOREIGN KEY (line_id, order_id)
        REFERENCES commerce.purchase_order_line (id, order_id) ON DELETE CASCADE,
    CONSTRAINT uq_purchase_order_unit_line_ordinal UNIQUE (line_id, ordinal),
    CONSTRAINT ck_purchase_order_unit_ordinal CHECK (ordinal >= 1),
    CONSTRAINT ck_purchase_order_unit_list_price CHECK (list_price_vnd >= 0),
    CONSTRAINT ck_purchase_order_unit_promo_discount CHECK (promotion_discount_vnd >= 0),
    CONSTRAINT ck_purchase_order_unit_voucher_discount CHECK (voucher_discount_vnd >= 0),
    CONSTRAINT ck_purchase_order_unit_amount_due_non_negative CHECK (amount_due_vnd >= 0),
    CONSTRAINT ck_purchase_order_unit_amount_due_formula CHECK (
        amount_due_vnd = list_price_vnd - promotion_discount_vnd - voucher_discount_vnd)
);

CREATE INDEX idx_purchase_order_unit_order
    ON commerce.purchase_order_unit (order_id, line_id, ordinal);

ALTER TABLE commerce.purchase_order
    DROP CONSTRAINT ck_purchase_order_product_owner,
    ALTER COLUMN product_type DROP NOT NULL,
    ALTER COLUMN option_codes DROP NOT NULL,
    ALTER COLUMN product_code DROP NOT NULL,
    ALTER COLUMN product_name DROP NOT NULL,
    ALTER COLUMN list_price_vnd DROP NOT NULL,
    ALTER COLUMN promotion_discount_vnd DROP NOT NULL,
    ALTER COLUMN attempts_granted DROP NOT NULL,
    ALTER COLUMN benefits DROP NOT NULL;

ALTER TABLE commerce.purchase_order_item
    ADD COLUMN order_line_id uuid,
    ADD CONSTRAINT fk_purchase_order_item_line FOREIGN KEY (order_line_id, order_id)
        REFERENCES commerce.purchase_order_line (id, order_id) ON DELETE CASCADE,
    DROP CONSTRAINT uq_purchase_order_item_order_exam;

CREATE UNIQUE INDEX uq_purchase_order_item_order_exam
    ON commerce.purchase_order_item (order_id, exam_id)
    WHERE order_line_id IS NULL;

CREATE UNIQUE INDEX uq_purchase_order_item_line_exam
    ON commerce.purchase_order_item (order_line_id, exam_id)
    WHERE order_line_id IS NOT NULL;

CREATE INDEX idx_purchase_order_item_line
    ON commerce.purchase_order_item (order_line_id)
    WHERE order_line_id IS NOT NULL;

ALTER TABLE commerce.entitlement_grant
    ADD COLUMN order_line_id uuid,
    ADD CONSTRAINT fk_entitlement_grant_order_line FOREIGN KEY (order_line_id, order_id)
        REFERENCES commerce.purchase_order_line (id, order_id),
    ADD CONSTRAINT ck_entitlement_grant_order_line_kind CHECK (
        kind = 'PURCHASE' OR order_line_id IS NULL),
    DROP CONSTRAINT uq_entitlement_grant_order_exam;

CREATE UNIQUE INDEX uq_entitlement_grant_order_exam
    ON commerce.entitlement_grant (order_id, exam_id)
    WHERE order_line_id IS NULL;

CREATE UNIQUE INDEX uq_entitlement_grant_line_exam
    ON commerce.entitlement_grant (order_line_id, exam_id)
    WHERE order_line_id IS NOT NULL;

CREATE INDEX idx_entitlement_grant_order_line
    ON commerce.entitlement_grant (order_line_id)
    WHERE order_line_id IS NOT NULL;

ALTER TABLE commerce.promotion
    ADD COLUMN min_eligible_subtotal_vnd bigint,
    ADD CONSTRAINT ck_promotion_min_eligible_subtotal CHECK (
        min_eligible_subtotal_vnd IS NULL
        OR (kind = 'VOUCHER' AND min_eligible_subtotal_vnd >= 1000)),
    DROP CONSTRAINT ck_promotion_kind_fields,
    ADD CONSTRAINT ck_promotion_kind_fields CHECK (
        (kind = 'AUTO'
            AND code IS NULL AND code_normalized IS NULL
            AND audience IS NULL AND combinable IS NULL)
        OR (kind = 'VOUCHER'
            AND code IS NOT NULL AND code_normalized IS NOT NULL
            AND audience IS NOT NULL AND combinable IS NOT NULL));

ALTER TABLE commerce.promotion_redemption
    ADD COLUMN units integer NOT NULL DEFAULT 1,
    ADD CONSTRAINT ck_promotion_redemption_units CHECK (units >= 1);

ALTER TABLE commerce.verified_refund_claim
    DROP CONSTRAINT IF EXISTS verified_refund_claim_source_type_check,
    ADD CONSTRAINT ck_verified_refund_claim_source_type CHECK (
        source_type IN ('EXCESS_COLLECTION', 'VERIFIED_SYSTEM_FAULT', 'LINE_RETURN'));

ALTER TABLE commerce.refund_decision
    ADD COLUMN closed_at timestamptz,
    ADD COLUMN closed_by uuid,
    ADD COLUMN close_reason text;

CREATE TABLE commerce.order_line_return (
    id uuid PRIMARY KEY,
    order_id uuid NOT NULL,
    line_id uuid NOT NULL,
    units smallint NOT NULL,
    amount_vnd bigint NOT NULL,
    state text NOT NULL,
    reason text NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    idempotency_key text NOT NULL,
    decision_id uuid,
    attempts_restored_at timestamptz,
    attempts_restored_by uuid,
    restore_reason text,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT fk_order_line_return_line FOREIGN KEY (line_id, order_id)
        REFERENCES commerce.purchase_order_line (id, order_id) ON DELETE CASCADE,
    CONSTRAINT fk_order_line_return_decision FOREIGN KEY (decision_id)
        REFERENCES commerce.refund_decision (id),
    CONSTRAINT uq_order_line_return_idempotency UNIQUE (order_id, idempotency_key),
    CONSTRAINT uq_order_line_return_id_line UNIQUE (id, line_id),
    CONSTRAINT ck_order_line_return_units CHECK (units >= 1),
    CONSTRAINT ck_order_line_return_amount CHECK (amount_vnd >= 0),
    CONSTRAINT ck_order_line_return_state CHECK (
        state IN ('PROCESSING', 'WAITING_MANUAL', 'COMPLETED', 'CANCELLED', 'REVERSED')),
    CONSTRAINT ck_order_line_return_reason CHECK (btrim(reason) <> '')
);

CREATE INDEX idx_order_line_return_order
    ON commerce.order_line_return (order_id, created_at DESC);

CREATE INDEX idx_order_line_return_line
    ON commerce.order_line_return (line_id, created_at DESC);

CREATE INDEX idx_order_line_return_decision
    ON commerce.order_line_return (decision_id)
    WHERE decision_id IS NOT NULL;

CREATE TABLE commerce.order_line_return_unit (
    return_id uuid NOT NULL,
    line_id uuid NOT NULL,
    ordinal smallint NOT NULL,
    holds boolean NOT NULL DEFAULT true,
    CONSTRAINT pk_order_line_return_unit PRIMARY KEY (return_id, ordinal),
    CONSTRAINT fk_order_line_return_unit_return FOREIGN KEY (return_id, line_id)
        REFERENCES commerce.order_line_return (id, line_id) ON DELETE CASCADE,
    CONSTRAINT fk_order_line_return_unit_unit FOREIGN KEY (line_id, ordinal)
        REFERENCES commerce.purchase_order_unit (line_id, ordinal) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_order_line_return_unit_held
    ON commerce.order_line_return_unit (line_id, ordinal)
    WHERE holds;

CREATE TABLE commerce.unit_refund_allocation (
    id uuid PRIMARY KEY,
    unit_id uuid NOT NULL,
    refund_id uuid NOT NULL,
    amount_vnd bigint NOT NULL,
    corrects_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_unit_refund_allocation_unit FOREIGN KEY (unit_id)
        REFERENCES commerce.purchase_order_unit (id) ON DELETE CASCADE,
    CONSTRAINT fk_unit_refund_allocation_refund FOREIGN KEY (refund_id)
        REFERENCES commerce.refund (id) ON DELETE CASCADE,
    CONSTRAINT fk_unit_refund_allocation_corrects FOREIGN KEY (corrects_id)
        REFERENCES commerce.unit_refund_allocation (id) ON DELETE CASCADE,
    CONSTRAINT ck_unit_refund_allocation_amount CHECK (
        (corrects_id IS NULL AND amount_vnd > 0)
        OR (corrects_id IS NOT NULL AND amount_vnd < 0)),
    CONSTRAINT ck_unit_refund_allocation_self_corrects CHECK (corrects_id IS DISTINCT FROM id)
);

CREATE INDEX idx_unit_refund_allocation_unit
    ON commerce.unit_refund_allocation (unit_id);

CREATE INDEX idx_unit_refund_allocation_refund
    ON commerce.unit_refund_allocation (refund_id);

CREATE UNIQUE INDEX uq_unit_refund_allocation_corrects
    ON commerce.unit_refund_allocation (corrects_id)
    WHERE corrects_id IS NOT NULL;

CREATE FUNCTION commerce.forbid_immutable_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Rows in %.% are immutable (%)', TG_TABLE_SCHEMA, TG_TABLE_NAME, TG_NAME
        USING ERRCODE = '23514', CONSTRAINT = TG_NAME;
END;
$$;

CREATE TRIGGER trg_purchase_order_line_immutable
    BEFORE UPDATE ON commerce.purchase_order_line
    FOR EACH ROW EXECUTE FUNCTION commerce.forbid_immutable_update();

CREATE TRIGGER trg_purchase_order_unit_immutable
    BEFORE UPDATE ON commerce.purchase_order_unit
    FOR EACH ROW EXECUTE FUNCTION commerce.forbid_immutable_update();

CREATE TRIGGER trg_unit_refund_allocation_immutable
    BEFORE UPDATE ON commerce.unit_refund_allocation
    FOR EACH ROW EXECUTE FUNCTION commerce.forbid_immutable_update();

CREATE FUNCTION commerce.set_order_line_return_unit_holds() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_state text;
    v_restored_at timestamptz;
BEGIN
    SELECT state, attempts_restored_at
    INTO v_state, v_restored_at
    FROM commerce.order_line_return
    WHERE id = NEW.return_id;

    IF FOUND THEN
        NEW.holds := NOT (v_state = 'CANCELLED' OR (v_state = 'REVERSED' AND v_restored_at IS NOT NULL));
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_order_line_return_unit_set_holds
    BEFORE INSERT ON commerce.order_line_return_unit
    FOR EACH ROW EXECUTE FUNCTION commerce.set_order_line_return_unit_holds();

CREATE FUNCTION commerce.sync_order_line_return_holds() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_holds boolean;
BEGIN
    v_holds := NOT (NEW.state = 'CANCELLED' OR (NEW.state = 'REVERSED' AND NEW.attempts_restored_at IS NOT NULL));
    UPDATE commerce.order_line_return_unit
    SET holds = v_holds
    WHERE return_id = NEW.id
      AND holds IS DISTINCT FROM v_holds;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_order_line_return_sync_holds
    AFTER UPDATE OF state, attempts_restored_at ON commerce.order_line_return
    FOR EACH ROW EXECUTE FUNCTION commerce.sync_order_line_return_holds();

CREATE FUNCTION commerce.protect_order_line_return_unit_update() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_expected boolean;
BEGIN
    IF pg_trigger_depth() >= 2
       AND OLD.return_id = NEW.return_id
       AND OLD.line_id = NEW.line_id
       AND OLD.ordinal = NEW.ordinal THEN
        SELECT NOT (state = 'CANCELLED' OR (state = 'REVERSED' AND attempts_restored_at IS NOT NULL))
        INTO v_expected
        FROM commerce.order_line_return
        WHERE id = NEW.return_id;

        IF FOUND AND NEW.holds = v_expected THEN
            RETURN NEW;
        END IF;
    END IF;

    RAISE EXCEPTION 'Rows in commerce.order_line_return_unit are immutable (trg_order_line_return_unit_immutable)'
        USING ERRCODE = '23514', CONSTRAINT = 'trg_order_line_return_unit_immutable';
END;
$$;

CREATE TRIGGER trg_order_line_return_unit_immutable
    BEFORE UPDATE ON commerce.order_line_return_unit
    FOR EACH ROW EXECUTE FUNCTION commerce.protect_order_line_return_unit_update();

CREATE FUNCTION commerce.check_order_line_units_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_line_id uuid;
    v_quantity smallint;
    v_unit_count bigint;
    v_max_ordinal smallint;
BEGIN
    IF TG_TABLE_NAME = 'purchase_order_line' THEN
        v_line_id := NEW.id;
    ELSIF TG_OP = 'DELETE' THEN
        v_line_id := OLD.line_id;
    ELSE
        v_line_id := NEW.line_id;
    END IF;

    SELECT quantity INTO v_quantity
    FROM commerce.purchase_order_line
    WHERE id = v_line_id;

    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    SELECT count(*), max(ordinal)
    INTO v_unit_count, v_max_ordinal
    FROM commerce.purchase_order_unit
    WHERE line_id = v_line_id;

    IF v_unit_count <> v_quantity OR v_max_ordinal IS DISTINCT FROM v_quantity THEN
        RAISE EXCEPTION 'Order line % requires % units (1..%), found count=% max_ordinal=% (trg_purchase_order_line_units_complete)',
            v_line_id, v_quantity, v_quantity, v_unit_count, v_max_ordinal
            USING ERRCODE = '23514', CONSTRAINT = 'trg_purchase_order_line_units_complete';
    END IF;

    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_purchase_order_line_units_complete
    AFTER INSERT ON commerce.purchase_order_line
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION commerce.check_order_line_units_complete();

CREATE CONSTRAINT TRIGGER trg_purchase_order_unit_line_complete
    AFTER INSERT OR DELETE ON commerce.purchase_order_unit
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION commerce.check_order_line_units_complete();

CREATE FUNCTION commerce.check_purchase_order_amount_due() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_order_id uuid;
    v_amount_due bigint;
    v_has_lines boolean;
    v_unit_sum bigint;
BEGIN
    IF TG_TABLE_NAME = 'purchase_order' THEN
        v_order_id := NEW.id;
    ELSIF TG_OP = 'DELETE' THEN
        v_order_id := OLD.order_id;
    ELSE
        v_order_id := NEW.order_id;
    END IF;

    SELECT amount_due_vnd INTO v_amount_due
    FROM commerce.purchase_order
    WHERE id = v_order_id;

    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    SELECT EXISTS (
        SELECT 1 FROM commerce.purchase_order_line WHERE order_id = v_order_id
    ) INTO v_has_lines;

    IF NOT v_has_lines THEN
        RETURN NULL;
    END IF;

    SELECT COALESCE(SUM(amount_due_vnd), 0)
    INTO v_unit_sum
    FROM commerce.purchase_order_unit
    WHERE order_id = v_order_id;

    IF v_amount_due <> v_unit_sum THEN
        RAISE EXCEPTION 'Order % amount_due_vnd (%) does not match sum of unit amounts (%) (trg_purchase_order_amount_due_matches_units)',
            v_order_id, v_amount_due, v_unit_sum
            USING ERRCODE = '23514', CONSTRAINT = 'trg_purchase_order_amount_due_matches_units';
    END IF;

    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_purchase_order_amount_due_matches_units
    AFTER INSERT OR UPDATE OF amount_due_vnd ON commerce.purchase_order
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION commerce.check_purchase_order_amount_due();

CREATE CONSTRAINT TRIGGER trg_purchase_order_unit_order_total
    AFTER INSERT OR DELETE ON commerce.purchase_order_unit
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION commerce.check_purchase_order_amount_due();

CREATE FUNCTION commerce.check_order_line_return_unit_count() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_return_id uuid;
    v_expected_units smallint;
    v_actual_units bigint;
BEGIN
    IF TG_TABLE_NAME = 'order_line_return' THEN
        v_return_id := NEW.id;
    ELSIF TG_OP = 'DELETE' THEN
        v_return_id := OLD.return_id;
    ELSE
        v_return_id := NEW.return_id;
    END IF;

    SELECT units INTO v_expected_units
    FROM commerce.order_line_return
    WHERE id = v_return_id;

    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    SELECT count(*) INTO v_actual_units
    FROM commerce.order_line_return_unit
    WHERE return_id = v_return_id;

    IF v_actual_units <> v_expected_units THEN
        RAISE EXCEPTION 'Order line return % requires % unit rows, found % (trg_order_line_return_unit_count)',
            v_return_id, v_expected_units, v_actual_units
            USING ERRCODE = '23514', CONSTRAINT = 'trg_order_line_return_unit_count';
    END IF;

    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_order_line_return_unit_count
    AFTER INSERT OR UPDATE OF units ON commerce.order_line_return
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION commerce.check_order_line_return_unit_count();

CREATE CONSTRAINT TRIGGER trg_order_line_return_unit_row_count
    AFTER INSERT OR DELETE ON commerce.order_line_return_unit
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION commerce.check_order_line_return_unit_count();

-- Backfill idempotent cho dữ liệu đơn hàng hiện có (mỗi đơn -> 1 dòng quantity = 1, 1 đơn vị).
INSERT INTO commerce.purchase_order_line (
    id, order_id, position, product_type, exam_id, exam_version_no,
    bundle_id, bundle_version_no, product_code, product_name,
    option_codes, benefits, quantity, attempts_per_unit, created_at
)
SELECT
    gen_random_uuid(),
    o.id,
    1,
    o.product_type,
    o.exam_id,
    o.exam_version_no,
    o.bundle_id,
    o.bundle_version_no,
    o.product_code,
    o.product_name,
    COALESCE(o.option_codes, '{}'::text[]),
    COALESCE(o.benefits, '{}'::jsonb),
    1,
    CASE
        WHEN o.product_type = 'BUNDLE' THEN COALESCE(
            (SELECT i.attempts_granted
             FROM commerce.purchase_order_item i
             WHERE i.order_id = o.id
             ORDER BY i.position ASC, i.id ASC
             LIMIT 1),
            o.attempts_granted)
        ELSE o.attempts_granted
    END,
    o.created_at
FROM commerce.purchase_order o
WHERE o.product_type IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM commerce.purchase_order_line l WHERE l.order_id = o.id
  );

INSERT INTO commerce.purchase_order_unit (
    id, line_id, order_id, ordinal, list_price_vnd,
    promotion_id, promotion_discount_vnd, voucher_discount_vnd, amount_due_vnd
)
SELECT
    gen_random_uuid(),
    l.id,
    o.id,
    1,
    o.list_price_vnd,
    o.promotion_id,
    o.promotion_discount_vnd,
    o.voucher_discount_vnd,
    o.amount_due_vnd
FROM commerce.purchase_order o
JOIN commerce.purchase_order_line l ON l.order_id = o.id AND l.position = 1
WHERE NOT EXISTS (
    SELECT 1 FROM commerce.purchase_order_unit u WHERE u.line_id = l.id AND u.ordinal = 1
);

UPDATE commerce.purchase_order_item i
SET order_line_id = l.id
FROM commerce.purchase_order_line l
WHERE l.order_id = i.order_id
  AND l.position = 1
  AND i.order_line_id IS NULL;

UPDATE commerce.entitlement_grant g
SET order_line_id = l.id
FROM commerce.purchase_order_line l
WHERE g.kind = 'PURCHASE'
  AND l.order_id = g.order_id
  AND l.position = 1
  AND g.order_line_id IS NULL;

INSERT INTO commerce.unit_refund_allocation (
    id, unit_id, refund_id, amount_vnd, corrects_id, created_at
)
SELECT
    gen_random_uuid(),
    u.id,
    r.id,
    r.amount_vnd,
    NULL,
    COALESCE(mt.occurred_at, r.finished_at, r.updated_at, r.created_at)
FROM commerce.refund r
JOIN commerce.payment p ON p.id = r.payment_id AND p.is_duplicate = false
JOIN commerce.purchase_order_line l ON l.order_id = r.order_id AND l.position = 1
JOIN commerce.purchase_order_unit u ON u.line_id = l.id AND u.ordinal = 1
LEFT JOIN commerce.money_transition mt
    ON mt.refund_id = r.id AND mt.kind = 'REFUND' AND mt.payment_class = 'PRINCIPAL'
WHERE (r.state = 'SUCCEEDED' OR mt.id IS NOT NULL)
  AND NOT EXISTS (
      SELECT 1 FROM commerce.unit_refund_allocation a
      WHERE a.refund_id = r.id AND a.corrects_id IS NULL
  );

INSERT INTO commerce.unit_refund_allocation (
    id, unit_id, refund_id, amount_vnd, corrects_id, created_at
)
SELECT
    gen_random_uuid(),
    orig.unit_id,
    orig.refund_id,
    -orig.amount_vnd,
    orig.id,
    rev.occurred_at
FROM commerce.money_transition rev
JOIN commerce.unit_refund_allocation orig
    ON orig.refund_id = rev.refund_id AND orig.corrects_id IS NULL
WHERE rev.kind = 'REVERSAL'
  AND rev.payment_class = 'PRINCIPAL'
  AND NOT EXISTS (
      SELECT 1 FROM commerce.unit_refund_allocation a
      WHERE a.corrects_id = orig.id
  );
