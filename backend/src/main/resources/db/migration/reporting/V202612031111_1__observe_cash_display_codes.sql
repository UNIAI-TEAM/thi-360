-- Copy only the source evidence visible when a movement is first observed.
-- Existing rows stay NULL and retain the append-only protection from 1111.
ALTER TABLE reporting.cash_movement
    ADD COLUMN payment_lookup_code text,
    ADD COLUMN refund_lookup_code text,
    ADD CHECK (refund_id IS NOT NULL OR refund_lookup_code IS NULL);
