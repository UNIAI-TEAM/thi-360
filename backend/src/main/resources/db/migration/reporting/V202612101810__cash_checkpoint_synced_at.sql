-- UNI-3190: Persist the last successful cash ledger import timestamp on the singleton checkpoint.
ALTER TABLE reporting.cash_checkpoint
    ADD COLUMN synced_at timestamptz;

UPDATE reporting.cash_checkpoint
SET synced_at = NULLIF(GREATEST(
        COALESCE((SELECT max(confirmed_at) FROM reporting.cash_movement), '-infinity'::timestamptz),
        COALESCE((SELECT max(effective_at) FROM reporting.cash_order_history), '-infinity'::timestamptz),
        COALESCE((SELECT max(paid_at) FROM reporting.cash_order_history), '-infinity'::timestamptz),
        COALESCE((SELECT max(free_confirmed_at) FROM reporting.cash_order_history), '-infinity'::timestamptz)
    ), '-infinity'::timestamptz)
WHERE singleton AND watermark > 0 AND synced_at IS NULL;
