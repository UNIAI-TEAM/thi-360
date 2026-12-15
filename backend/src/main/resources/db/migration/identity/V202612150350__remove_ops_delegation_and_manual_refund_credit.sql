DROP TRIGGER IF EXISTS ops_delegation_change ON identity.ops_delegation;
DROP FUNCTION IF EXISTS identity.ops_delegation_changed();
DROP TABLE IF EXISTS identity.ops_delegation;

ALTER TABLE attempt.score_correction
    DROP CONSTRAINT ck_correction_decision,
    DROP COLUMN delegation_id,
    DROP COLUMN delegation_version,
    ADD CONSTRAINT ck_correction_decision CHECK (
        (state IN ('DRAFT','IN_REVIEW') AND decided_at IS NULL AND reviewer_id IS NULL
            AND reviewer_realm IS NULL AND reviewer_session IS NULL)
        OR (state IN ('APPROVED','REJECTED') AND decided_at IS NOT NULL AND reviewer_id IS NOT NULL
            AND reviewer_realm IS NOT NULL AND reviewer_session IS NOT NULL
            AND (maker_realm, maker_id) <> (reviewer_realm, reviewer_id)));

ALTER TABLE commerce.refund_credit_verification
    ADD COLUMN effective_date date;

UPDATE commerce.refund_credit_verification
    SET effective_date = (effective_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
    WHERE effective_date IS NULL;

DO $$
DECLARE
    c record;
BEGIN
    FOR c IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'commerce.refund_credit_verification'::regclass
          AND contype = 'c'
          AND pg_get_constraintdef(oid) LIKE '%effective_at%'
    LOOP
        EXECUTE format('ALTER TABLE commerce.refund_credit_verification DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;

ALTER TABLE commerce.refund_credit_verification
    DROP COLUMN effective_at,
    ALTER COLUMN effective_date SET NOT NULL,
    ALTER COLUMN document_id TYPE text USING document_id::text,
    ADD CONSTRAINT ck_refund_credit_document_id
        CHECK (btrim(document_id) = document_id AND length(document_id) BETWEEN 1 AND 128),
    ADD CONSTRAINT ck_refund_credit_effective_date
        CHECK (effective_date <= (verified_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date);
