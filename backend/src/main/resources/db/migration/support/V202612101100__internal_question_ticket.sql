ALTER TABLE support.ticket
    ALTER COLUMN owner_id DROP NOT NULL,
    DROP CONSTRAINT ticket_category_check,
    DROP CONSTRAINT ticket_channel_check,
    ADD CONSTRAINT ticket_category_check CHECK (category IN ('ORDER','ATTEMPT','RESULT','AI','OTHER','QUESTION')),
    ADD CONSTRAINT ticket_channel_check CHECK (channel IN ('WEB','ANDROID','IOS','SYSTEM')),
    ADD CONSTRAINT ticket_system_owner_check CHECK ((channel = 'SYSTEM') = (owner_id IS NULL)),
    ADD CONSTRAINT ticket_question_channel_check CHECK ((category = 'QUESTION') = (channel = 'SYSTEM'));

CREATE TABLE support.question_conflict (
    ticket_id uuid PRIMARY KEY REFERENCES support.ticket(id),
    question_id uuid NOT NULL,
    question_version_no integer NOT NULL CHECK (question_version_no > 0),
    description text NOT NULL CHECK (btrim(description) <> ''),
    report_count integer NOT NULL CHECK (report_count >= 1),
    open boolean NOT NULL DEFAULT true
);

CREATE UNIQUE INDEX question_conflict_open_per_version
    ON support.question_conflict(question_id, question_version_no)
    WHERE open;

CREATE TABLE support.question_conflict_report (
    output_id uuid PRIMARY KEY,
    ticket_id uuid NOT NULL REFERENCES support.ticket(id),
    reported_at timestamptz NOT NULL
);

CREATE FUNCTION support.sync_question_conflict_open() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.state = 'RESOLVED' AND OLD.state <> 'RESOLVED' THEN
        UPDATE support.question_conflict SET open = false WHERE ticket_id = NEW.id AND open;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER sync_question_conflict_open
    AFTER UPDATE OF state ON support.ticket
    FOR EACH ROW EXECUTE FUNCTION support.sync_question_conflict_open();
