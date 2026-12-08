CREATE TABLE questionbank.question_content_revision (
    id uuid PRIMARY KEY,
    question_id uuid NOT NULL REFERENCES questionbank.question(id),
    fingerprint text NOT NULL CHECK (length(fingerprint) = 64),
    snapshot jsonb NOT NULL,
    UNIQUE (question_id, fingerprint)
);

CREATE TABLE questionbank.question_content_revision_asset (
    revision_id uuid NOT NULL REFERENCES questionbank.question_content_revision(id),
    asset_id uuid NOT NULL REFERENCES questionbank.question_asset(id),
    PRIMARY KEY (revision_id, asset_id)
);
CREATE INDEX question_content_revision_asset_by_asset ON questionbank.question_content_revision_asset(asset_id);

CREATE FUNCTION questionbank.prevent_revision_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Question content revision is immutable';
END;
$$;

CREATE TRIGGER immutable_question_revision BEFORE UPDATE OR DELETE
    ON questionbank.question_content_revision FOR EACH ROW EXECUTE FUNCTION questionbank.prevent_revision_change();
CREATE TRIGGER immutable_question_revision_asset BEFORE UPDATE OR DELETE
    ON questionbank.question_content_revision_asset FOR EACH ROW EXECUTE FUNCTION questionbank.prevent_revision_change();
