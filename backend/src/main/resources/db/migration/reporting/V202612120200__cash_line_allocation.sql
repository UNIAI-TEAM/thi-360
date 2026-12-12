-- UNI-3238 (T9): Bảng dòng đơn và phân bổ sổ tiền theo dòng (chỉ thêm) kèm backfill.

CREATE TABLE reporting.cash_order_line (
    history_id uuid NOT NULL REFERENCES reporting.cash_order_history (history_id),
    line_id uuid NOT NULL,
    position smallint NOT NULL CHECK (position >= 1),
    product_type text NOT NULL CHECK (product_type IN ('EXAM', 'BUNDLE')),
    product_id uuid NOT NULL,
    quantity integer NOT NULL CHECK (quantity >= 1),
    voucher_discount_vnd bigint NOT NULL DEFAULT 0 CHECK (voucher_discount_vnd >= 0),
    PRIMARY KEY (history_id, line_id),
    UNIQUE (history_id, position)
);
CREATE INDEX cash_order_line_product ON reporting.cash_order_line (product_type, product_id, history_id);

CREATE TABLE reporting.cash_line_allocation (
    transition_id uuid NOT NULL REFERENCES reporting.cash_movement (transition_id),
    line_id uuid NOT NULL,
    product_type text NOT NULL CHECK (product_type IN ('EXAM', 'BUNDLE')),
    product_id uuid NOT NULL,
    amount_vnd bigint NOT NULL CHECK (amount_vnd > 0),
    PRIMARY KEY (transition_id, line_id)
);
CREATE INDEX cash_line_allocation_product ON reporting.cash_line_allocation (product_type, product_id, transition_id);

CREATE TRIGGER protect_cash_order_line BEFORE UPDATE OR DELETE OR TRUNCATE ON reporting.cash_order_line
    FOR EACH STATEMENT EXECUTE FUNCTION reporting.protect_cash_history();
CREATE TRIGGER protect_cash_line_allocation BEFORE UPDATE OR DELETE OR TRUNCATE ON reporting.cash_line_allocation
    FOR EACH STATEMENT EXECUTE FUNCTION reporting.protect_cash_history();

DO $$
BEGIN
    ALTER TABLE reporting.cash_order_line DISABLE TRIGGER protect_cash_order_line;
    ALTER TABLE reporting.cash_line_allocation DISABLE TRIGGER protect_cash_line_allocation;

    IF to_regclass('commerce.purchase_order_line') IS NOT NULL
       AND to_regclass('commerce.purchase_order_unit') IS NOT NULL THEN
        INSERT INTO reporting.cash_order_line (
            history_id, line_id, position, product_type, product_id, quantity, voucher_discount_vnd
        )
        SELECT
            h.history_id,
            l.id,
            l.position,
            l.product_type,
            COALESCE(l.bundle_id, l.exam_id),
            l.quantity,
            COALESCE((
                SELECT SUM(u.voucher_discount_vnd)
                FROM commerce.purchase_order_unit u
                WHERE u.line_id = l.id
            ), 0)
        FROM reporting.cash_order_history h
        JOIN commerce.purchase_order_line l ON l.order_id = h.order_id
        ON CONFLICT (history_id, line_id) DO NOTHING;

        INSERT INTO reporting.cash_line_allocation (
            transition_id, line_id, product_type, product_id, amount_vnd
        )
        SELECT
            m.transition_id,
            l.id,
            l.product_type,
            COALESCE(l.bundle_id, l.exam_id),
            m.amount_vnd
        FROM reporting.cash_movement m
        JOIN (
            SELECT order_id
            FROM commerce.purchase_order_line
            GROUP BY order_id
            HAVING COUNT(*) = 1
        ) single_line ON single_line.order_id = m.order_id
        JOIN commerce.purchase_order_line l ON l.order_id = m.order_id
        ON CONFLICT (transition_id, line_id) DO NOTHING;
    END IF;

    INSERT INTO reporting.cash_order_line (
        history_id, line_id, position, product_type, product_id, quantity, voucher_discount_vnd
    )
    SELECT
        h.history_id,
        h.order_id,
        1,
        h.product_type,
        h.product_id,
        1,
        h.voucher_discount_vnd
    FROM reporting.cash_order_history h
    WHERE NOT EXISTS (
        SELECT 1 FROM reporting.cash_order_line col WHERE col.history_id = h.history_id
    )
    ON CONFLICT (history_id, line_id) DO NOTHING;

    INSERT INTO reporting.cash_line_allocation (
        transition_id, line_id, product_type, product_id, amount_vnd
    )
    SELECT
        m.transition_id,
        m.order_id,
        h.product_type,
        h.product_id,
        m.amount_vnd
    FROM reporting.cash_movement m
    JOIN LATERAL (
        SELECT product_type, product_id
        FROM reporting.cash_order_history
        WHERE order_id = m.order_id
        ORDER BY effective_at DESC, observed DESC
        LIMIT 1
    ) h ON true
    WHERE NOT EXISTS (
        SELECT 1 FROM reporting.cash_line_allocation cla WHERE cla.transition_id = m.transition_id
    )
    ON CONFLICT (transition_id, line_id) DO NOTHING;

    ALTER TABLE reporting.cash_order_line ENABLE TRIGGER protect_cash_order_line;
    ALTER TABLE reporting.cash_line_allocation ENABLE TRIGGER protect_cash_line_allocation;
END;
$$;
