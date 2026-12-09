-- UNI-3105 (R-11B, R-13): drop result_view and benefit_practice from commerce tables.
-- Historical JSONB benefits payloads are preserved untouched; readers ignore unknown keys.
ALTER TABLE commerce.bundle
    DROP CONSTRAINT IF EXISTS ck_bundle_result_view,
    DROP COLUMN benefit_practice,
    DROP COLUMN result_view;

ALTER TABLE commerce.purchase_order
    DROP COLUMN result_view;

ALTER TABLE commerce.purchase_order_item
    DROP COLUMN result_view;

ALTER TABLE commerce.entitlement_grant
    DROP COLUMN result_view;
