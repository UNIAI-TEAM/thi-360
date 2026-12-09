CREATE TABLE attempt.analysis_run (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    exam_kind_code text NOT NULL,
    subject_item_id uuid,
    range_code text NOT NULL CHECK (range_code IN ('D30', 'D90', 'ALL')),
    rule_version integer NOT NULL,
    input_digest text NOT NULL,
    thresholds jsonb NOT NULL,
    exam_versions jsonb NOT NULL,
    strands jsonb NOT NULL,
    basis_items jsonb NOT NULL,
    labels jsonb NOT NULL,
    computed_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_analysis_run_repro UNIQUE NULLS NOT DISTINCT (
        owner_id, exam_kind_code, subject_item_id, range_code, rule_version, input_digest
    )
);

CREATE INDEX idx_analysis_run_owner_scope
    ON attempt.analysis_run (owner_id, exam_kind_code, subject_item_id, range_code, computed_at DESC);

CREATE INDEX idx_attempt_user_kind_valid_finished
    ON attempt.attempt (user_id, exam_kind_code, finished_at DESC)
    WHERE state IN ('SCORED', 'PENDING_REVIEW') AND fault_flag IS NULL;
