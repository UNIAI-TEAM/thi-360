-- A separately attested credit is not a refund command or a money transition.
CREATE TABLE commerce.refund_credit_verification (
    refund_id uuid PRIMARY KEY REFERENCES commerce.refund(id),
    decision_id uuid NOT NULL REFERENCES commerce.refund_decision(id),
    payment_id uuid NOT NULL REFERENCES commerce.payment(id),
    order_id uuid NOT NULL REFERENCES commerce.purchase_order(id),
    approval_revision bigint NOT NULL CHECK (approval_revision > 0),
    document_id uuid NOT NULL,
    effective_at timestamptz NOT NULL,
    verified_at timestamptz NOT NULL CHECK (verified_at >= effective_at),
    verifier_id uuid NOT NULL,
    verifier_realm text NOT NULL CHECK (verifier_realm IN ('MASTER','APP'))
);
