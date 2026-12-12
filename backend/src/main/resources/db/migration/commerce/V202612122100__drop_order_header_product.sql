-- UNI-3244 (TC): Dọn cột sản phẩm và giá ở đầu đơn, khoá NOT NULL cho purchase_order_item.order_line_id,
-- bắt buộc order_line_id với grant PURCHASE, xoá chỉ mục chuyển tiếp WHERE order_line_id IS NULL,
-- và khoá bất biến cuối cho trigger tổng đầu đơn.

CREATE OR REPLACE FUNCTION commerce.check_purchase_order_amount_due() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_order_id uuid;
    v_amount_due bigint;
    v_line_count bigint;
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

    SELECT count(*) INTO v_line_count
    FROM commerce.purchase_order_line
    WHERE order_id = v_order_id;

    IF v_line_count < 1 OR v_line_count > 20 THEN
        RAISE EXCEPTION 'Order % requires 1..20 lines, found % (trg_purchase_order_amount_due_matches_units)',
            v_order_id, v_line_count
            USING ERRCODE = '23514', CONSTRAINT = 'trg_purchase_order_amount_due_matches_units';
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

CREATE CONSTRAINT TRIGGER trg_purchase_order_line_order_total
    AFTER DELETE ON commerce.purchase_order_line
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION commerce.check_purchase_order_amount_due();

ALTER TABLE commerce.purchase_order
    DROP COLUMN product_type,
    DROP COLUMN exam_id,
    DROP COLUMN exam_version_no,
    DROP COLUMN bundle_id,
    DROP COLUMN bundle_version_no,
    DROP COLUMN option_codes,
    DROP COLUMN product_code,
    DROP COLUMN product_name,
    DROP COLUMN list_price_vnd,
    DROP COLUMN promotion_id,
    DROP COLUMN promotion_discount_vnd,
    DROP COLUMN attempts_granted,
    DROP COLUMN benefits;

ALTER TABLE commerce.purchase_order_item
    ALTER COLUMN order_line_id SET NOT NULL;

DROP INDEX IF EXISTS commerce.uq_purchase_order_item_order_exam;

ALTER TABLE commerce.entitlement_grant
    DROP CONSTRAINT ck_entitlement_grant_order_line_kind,
    ADD CONSTRAINT ck_entitlement_grant_order_line_kind CHECK (
        (kind = 'PURCHASE' AND order_line_id IS NOT NULL)
        OR (kind <> 'PURCHASE' AND order_line_id IS NULL));

DROP INDEX IF EXISTS commerce.uq_entitlement_grant_order_exam;
