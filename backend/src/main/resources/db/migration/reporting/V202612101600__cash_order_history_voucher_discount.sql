-- UNI-3201: Record order-level voucher discount (excluding automatic promotion) in cash_order_history.
ALTER TABLE reporting.cash_order_history
    ADD COLUMN voucher_discount_vnd bigint NOT NULL DEFAULT 0 CHECK (voucher_discount_vnd >= 0);

DO $$
BEGIN
    IF to_regclass('commerce.purchase_order') IS NOT NULL THEN
        ALTER TABLE reporting.cash_order_history DISABLE TRIGGER protect_cash_order_history;
        UPDATE reporting.cash_order_history h
        SET voucher_discount_vnd = o.voucher_discount_vnd
        FROM commerce.purchase_order o
        WHERE h.order_id = o.id
          AND o.voucher_discount_vnd > 0;
        ALTER TABLE reporting.cash_order_history ENABLE TRIGGER protect_cash_order_history;
    END IF;
END;
$$;
