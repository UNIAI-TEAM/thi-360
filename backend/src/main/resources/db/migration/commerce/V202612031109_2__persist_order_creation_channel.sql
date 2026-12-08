-- Do not infer the channel of historical orders from later payment sessions.
ALTER TABLE commerce.purchase_order ADD COLUMN creation_channel text
    CHECK (creation_channel IN ('WEB', 'MOBILE'));

CREATE FUNCTION commerce.protect_order_creation_channel() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.creation_channel IS DISTINCT FROM NEW.creation_channel THEN
        RAISE EXCEPTION 'Order creation channel is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protect_order_creation_channel BEFORE UPDATE OF creation_channel
ON commerce.purchase_order FOR EACH ROW EXECUTE FUNCTION commerce.protect_order_creation_channel();
