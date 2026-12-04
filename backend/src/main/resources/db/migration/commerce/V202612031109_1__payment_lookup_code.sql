-- A display identifier is issued only at creation of an attempt. Historical attempts
-- have no binding. Neither gateway metadata nor payment/order identifiers are inputs.
CREATE TABLE commerce.payment_lookup_code (
    payment_id uuid PRIMARY KEY REFERENCES commerce.payment(id) ON DELETE CASCADE,
    code text NOT NULL UNIQUE CHECK (code ~ '^TT-[0-9A-F]{16}$')
);

CREATE FUNCTION commerce.next_payment_lookup_code() RETURNS text
LANGUAGE sql VOLATILE AS $$
    SELECT 'TT-' || upper(right(replace(gen_random_uuid()::text, '-', ''), 16));
$$;

CREATE FUNCTION commerce.issue_payment_lookup_code() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    FOR attempt IN 1..8 LOOP
        INSERT INTO commerce.payment_lookup_code(payment_id, code)
        VALUES (NEW.id, commerce.next_payment_lookup_code())
        ON CONFLICT (code) DO NOTHING;
        IF FOUND THEN RETURN NEW; END IF;
    END LOOP;
    RAISE EXCEPTION 'Could not allocate a unique payment lookup code';
END;
$$;
CREATE TRIGGER issue_payment_lookup_code AFTER INSERT ON commerce.payment
FOR EACH ROW EXECUTE FUNCTION commerce.issue_payment_lookup_code();

CREATE FUNCTION commerce.protect_payment_lookup_code() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        -- The binding may leave only with its attempt (ON DELETE CASCADE).
        IF NOT EXISTS (SELECT FROM commerce.payment WHERE id = OLD.payment_id) THEN
            RETURN OLD;
        END IF;
    END IF;
    RAISE EXCEPTION 'Payment lookup bindings are immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER protect_payment_lookup_code BEFORE UPDATE OR DELETE ON commerce.payment_lookup_code
FOR EACH ROW EXECUTE FUNCTION commerce.protect_payment_lookup_code();
CREATE TRIGGER protect_payment_lookup_code_truncate BEFORE TRUNCATE ON commerce.payment_lookup_code
FOR EACH STATEMENT EXECUTE FUNCTION commerce.protect_payment_lookup_code();
