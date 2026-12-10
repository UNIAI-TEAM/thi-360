ALTER TABLE support.ticket
    ADD COLUMN code varchar(16);

UPDATE support.ticket
SET code = 'HT'
    || to_char(received_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYMMDD')
    || upper(substr(md5(id::text), 1, 6))
WHERE code IS NULL;

ALTER TABLE support.ticket
    ALTER COLUMN code SET NOT NULL,
    ADD CONSTRAINT support_ticket_code_format CHECK (code ~ '^HT[0-9]{6}[A-Z0-9]{6}$');

CREATE UNIQUE INDEX uq_support_ticket_code ON support.ticket (code);

CREATE FUNCTION support.fill_ticket_code() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.code IS NULL OR btrim(NEW.code) = '' THEN
        NEW.code := 'HT'
            || to_char(COALESCE(NEW.received_at, now()) AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYMMDD')
            || upper(substr(md5(COALESCE(NEW.id, gen_random_uuid())::text), 1, 6));
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_support_ticket_code BEFORE INSERT ON support.ticket
FOR EACH ROW EXECUTE FUNCTION support.fill_ticket_code();

ALTER TABLE support.incident
    ADD COLUMN code varchar(16);

UPDATE support.incident
SET code = 'SC'
    || to_char(created_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYMMDD')
    || upper(substr(md5(id::text), 1, 6))
WHERE code IS NULL;

ALTER TABLE support.incident
    ALTER COLUMN code SET NOT NULL,
    ADD CONSTRAINT support_incident_code_format CHECK (code ~ '^SC[0-9]{6}[A-Z0-9]{6}$');

CREATE UNIQUE INDEX uq_support_incident_code ON support.incident (code);

CREATE FUNCTION support.fill_incident_code() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.code IS NULL OR btrim(NEW.code) = '' THEN
        NEW.code := 'SC'
            || to_char(COALESCE(NEW.created_at, now()) AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYMMDD')
            || upper(substr(md5(COALESCE(NEW.id, gen_random_uuid())::text), 1, 6));
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_support_incident_code BEFORE INSERT ON support.incident
FOR EACH ROW EXECUTE FUNCTION support.fill_incident_code();
