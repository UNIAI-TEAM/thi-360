-- Only a verified counted payment starts this clock. Historical rows have no frozen calendar.
CREATE TABLE commerce.purchase_grant_clock (
    order_id uuid PRIMARY KEY REFERENCES commerce.purchase_order(id) ON DELETE CASCADE,
    payment_id uuid NOT NULL UNIQUE REFERENCES commerce.payment(id) ON DELETE CASCADE,
    received_at timestamptz NOT NULL,
    rule_version text NOT NULL,
    due_at timestamptz,
    calendars jsonb NOT NULL,
    missing_year integer,
    CHECK ((due_at IS NULL) = (missing_year IS NOT NULL))
);
