ALTER TABLE attempt.attempt ADD COLUMN fault_evidence_id uuid;

CREATE TABLE attempt.score_correction (
    id uuid PRIMARY KEY,
    question_id uuid NOT NULL,
    issued_question_version integer NOT NULL CHECK (issued_question_version > 0),
    rule_version integer NOT NULL CHECK (rule_version > issued_question_version),
    evidence_id uuid NOT NULL,
    maker_id uuid NOT NULL,
    maker_realm text NOT NULL,
    created_at timestamptz NOT NULL,
    state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT','IN_REVIEW','REJECTED','APPROVED')),
    version bigint NOT NULL DEFAULT 0,
    rule_digest text,
    CHECK ((state = 'DRAFT' AND rule_digest IS NULL) OR (state <> 'DRAFT' AND rule_digest IS NOT NULL AND length(rule_digest) = 64)),
    decided_at timestamptz,
    reviewer_id uuid,
    reviewer_realm text,
    delegation_id uuid,
    delegation_version bigint,
    reviewer_session text,
    CONSTRAINT ck_correction_decision CHECK (
        (state IN ('DRAFT','IN_REVIEW') AND decided_at IS NULL AND reviewer_id IS NULL
            AND reviewer_realm IS NULL AND delegation_id IS NULL AND delegation_version IS NULL AND reviewer_session IS NULL)
        OR (state IN ('APPROVED','REJECTED') AND decided_at IS NOT NULL AND reviewer_id IS NOT NULL
            AND reviewer_realm IS NOT NULL AND delegation_id IS NOT NULL AND delegation_version IS NOT NULL
            AND reviewer_session IS NOT NULL AND (maker_realm, maker_id) <> (reviewer_realm, reviewer_id)))
);

CREATE TABLE attempt.score_correction_target (
    correction_id uuid NOT NULL REFERENCES attempt.score_correction(id),
    attempt_id uuid NOT NULL REFERENCES attempt.attempt(id),
    base_version bigint NOT NULL,
    before_score numeric(10,4) NOT NULL,
    preview_score numeric(10,4) NOT NULL,
    PRIMARY KEY (correction_id, attempt_id),
    UNIQUE (correction_id, attempt_id, base_version)
);

CREATE TABLE attempt.score_publication (
    id uuid PRIMARY KEY,
    correction_id uuid NOT NULL,
    attempt_id uuid NOT NULL,
    base_version bigint NOT NULL,
    result_version bigint NOT NULL CHECK (result_version > base_version),
    before_result jsonb NOT NULL,
    after_result jsonb NOT NULL,
    publisher_id uuid NOT NULL,
    publisher_realm text NOT NULL,
    published_at timestamptz NOT NULL,
    FOREIGN KEY (correction_id, attempt_id, base_version)
        REFERENCES attempt.score_correction_target(correction_id, attempt_id, base_version),
    UNIQUE (correction_id, attempt_id),
    UNIQUE (attempt_id, base_version),
    UNIQUE (attempt_id, result_version)
);

CREATE INDEX ix_score_correction_issued_item ON attempt.attempt_item(question_id, question_version_no, attempt_id)
    WHERE in_scope;

CREATE FUNCTION attempt.retain_score_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Published score history and preview targets are immutable' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER correction_target_immutable BEFORE UPDATE OR DELETE ON attempt.score_correction_target
    FOR EACH ROW EXECUTE FUNCTION attempt.retain_score_history();
CREATE TRIGGER score_publication_immutable BEFORE UPDATE OR DELETE ON attempt.score_publication
    FOR EACH ROW EXECUTE FUNCTION attempt.retain_score_history();
