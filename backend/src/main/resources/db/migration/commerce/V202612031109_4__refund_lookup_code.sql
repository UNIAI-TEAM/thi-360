-- No history backfill. Issuance and the new refund command commit together.
-- Bindings deliberately outlive the operational row: neither the code nor the
-- command UUID can be reassigned after routine removal of an old command.
CREATE TABLE commerce.refund_lookup_code (
    refund_id uuid PRIMARY KEY,
    payment_id uuid NOT NULL,
    order_id uuid NOT NULL,
    code text NOT NULL UNIQUE CHECK (code ~ '^RF-[0-9A-F]{16}$')
);

CREATE FUNCTION commerce.next_refund_lookup_code() RETURNS text
LANGUAGE sql VOLATILE AS $$
    SELECT 'RF-' || upper(right(replace(gen_random_uuid()::text, '-', ''), 16));
$$;

CREATE FUNCTION commerce.issue_refund_lookup_code() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    FOR attempt IN 1..8 LOOP
        INSERT INTO commerce.refund_lookup_code(refund_id,payment_id,order_id,code)
        VALUES (NEW.id,NEW.payment_id,NEW.order_id,commerce.next_refund_lookup_code())
        ON CONFLICT (code) DO NOTHING;
        IF FOUND THEN RETURN NEW; END IF;
    END LOOP;
    RAISE EXCEPTION 'Could not allocate a unique refund lookup code';
END;
$$;
CREATE TRIGGER issue_refund_lookup_code AFTER INSERT ON commerce.refund
    FOR EACH ROW EXECUTE FUNCTION commerce.issue_refund_lookup_code();

CREATE FUNCTION commerce.protect_refund_lookup_code() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Refund lookup bindings are immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER protect_refund_lookup_code BEFORE UPDATE OR DELETE OR TRUNCATE ON commerce.refund_lookup_code
    FOR EACH STATEMENT EXECUTE FUNCTION commerce.protect_refund_lookup_code();
