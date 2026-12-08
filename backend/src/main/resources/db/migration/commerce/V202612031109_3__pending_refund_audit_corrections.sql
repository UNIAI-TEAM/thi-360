-- A financial reversal does not depend on the audit capture being available.
CREATE TABLE commerce.pending_refund_audit_correction (
    reversal_id uuid PRIMARY KEY REFERENCES commerce.money_transition(id),
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    pending_reason text NOT NULL DEFAULT 'UNEXAMINED'
        CHECK (pending_reason IN ('UNEXAMINED','CONFIRMATION_MISSING','CAPTURE_MISSING','CAPTURE_CONFLICT'))
);
CREATE INDEX pending_refund_audit_correction_due
    ON commerce.pending_refund_audit_correction(next_attempt_at, reversal_id);

CREATE FUNCTION commerce.queue_refund_audit_correction() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO commerce.pending_refund_audit_correction(reversal_id) VALUES (NEW.id)
    ON CONFLICT DO NOTHING;
    RETURN NEW;
END;
$$;
CREATE TRIGGER queue_refund_audit_correction AFTER INSERT ON commerce.money_transition
FOR EACH ROW WHEN (NEW.kind = 'REVERSAL') EXECUTE FUNCTION commerce.queue_refund_audit_correction();

-- With no matching audit receipt, even a historical reversal remains pending.
INSERT INTO commerce.pending_refund_audit_correction(reversal_id)
SELECT id FROM commerce.money_transition WHERE kind='REVERSAL'
ON CONFLICT DO NOTHING;
