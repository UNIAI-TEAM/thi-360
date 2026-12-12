CREATE TABLE attempt.essay_ai_draft (
    item_id uuid PRIMARY KEY REFERENCES attempt.attempt_item (id) ON DELETE CASCADE,
    auto_decision text CHECK (auto_decision IS NULL OR auto_decision IN (
        'REQUESTED', 'SKIPPED_EXAM_OFF', 'SKIPPED_AI_PAUSED', 'SKIPPED_MEDIA')),
    auto_decided_at timestamptz,
    state text NOT NULL DEFAULT 'NONE' CHECK (state IN ('NONE', 'GENERATING', 'FAILED', 'READY')),
    failure text CHECK (failure IS NULL OR failure IN (
        'TIMEOUT', 'PROVIDER_ERROR', 'INVALID_RESULT', 'SOURCE_UNAVAILABLE')),
    result_key text,
    draft jsonb,
    output_id uuid,
    published_at timestamptz,
    version bigint NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_essay_ai_draft_state
    ON attempt.essay_ai_draft (state);

CREATE TABLE attempt.regrade_case (
    id uuid PRIMARY KEY,
    attempt_id uuid NOT NULL REFERENCES attempt.attempt (id) ON DELETE CASCADE,
    source text NOT NULL CHECK (source IN ('STAFF', 'APPEAL')),
    state text NOT NULL CHECK (state IN ('PENDING', 'SUBMITTED', 'APPROVED', 'REJECTED', 'RESOLVED')),
    requested_by uuid NOT NULL,
    reason text,
    decided_by uuid,
    self_approved boolean NOT NULL DEFAULT false,
    reject_reason text,
    regrader_id uuid,
    submitted_at timestamptz NOT NULL DEFAULT now(),
    decided_at timestamptz,
    resolved_at timestamptz,
    idempotency_key text,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT chk_regrade_case_source_state CHECK (
        (source = 'STAFF' AND state IN ('PENDING', 'APPROVED', 'REJECTED', 'RESOLVED'))
        OR (source = 'APPEAL' AND state IN ('SUBMITTED', 'APPROVED', 'REJECTED', 'RESOLVED'))
    ),
    CONSTRAINT chk_regrade_case_decider CHECK (
        decided_by IS NULL OR decided_by <> requested_by OR self_approved
    )
);

CREATE UNIQUE INDEX uq_regrade_case_open_attempt
    ON attempt.regrade_case (attempt_id)
    WHERE state IN ('PENDING', 'SUBMITTED', 'APPROVED');

CREATE UNIQUE INDEX uq_regrade_case_idempotency
    ON attempt.regrade_case (attempt_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX idx_regrade_case_source_state_submitted
    ON attempt.regrade_case (source, state, submitted_at);

CREATE INDEX idx_regrade_case_attempt_submitted
    ON attempt.regrade_case (attempt_id, submitted_at DESC);

CREATE TABLE attempt.regrade_case_item (
    case_id uuid NOT NULL REFERENCES attempt.regrade_case (id) ON DELETE CASCADE,
    item_id uuid NOT NULL REFERENCES attempt.attempt_item (id) ON DELETE CASCADE,
    base_final_id uuid NOT NULL REFERENCES attempt.essay_grade (id) ON DELETE CASCADE,
    new_draft_id uuid REFERENCES attempt.essay_grade (id) ON DELETE SET NULL,
    PRIMARY KEY (case_id, item_id)
);

CREATE INDEX idx_regrade_case_item_item_id
    ON attempt.regrade_case_item (item_id);

CREATE TABLE attempt.essay_assignment (
    item_id uuid PRIMARY KEY REFERENCES attempt.attempt_item (id) ON DELETE CASCADE,
    assignee_id uuid,
    assigned_by uuid,
    assigned_at timestamptz,
    round text NOT NULL CHECK (round IN ('FIRST', 'STAFF_REGRADE', 'APPEAL')),
    regrade_case_id uuid REFERENCES attempt.regrade_case (id),
    sla_start_at timestamptz NOT NULL,
    due_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 0
);

CREATE INDEX idx_essay_assignment_assignee_due
    ON attempt.essay_assignment (assignee_id, due_at);

CREATE INDEX idx_essay_assignment_due
    ON attempt.essay_assignment (due_at);

ALTER TABLE attempt.essay_grade
    ADD COLUMN round text CHECK (round IS NULL OR round IN ('FIRST', 'STAFF_REGRADE', 'APPEAL')),
    ADD COLUMN regrade_case_id uuid REFERENCES attempt.regrade_case (id),
    ADD COLUMN sla_start_at timestamptz,
    ADD COLUMN due_at timestamptz,
    ADD COLUMN previous_final_id uuid REFERENCES attempt.essay_grade (id) DEFERRABLE INITIALLY DEFERRED,
    ADD COLUMN ai_output_id uuid,
    ADD COLUMN ai_points numeric(10,4) CHECK (ai_points IS NULL OR ai_points >= 0),
    ADD COLUMN matches_ai boolean;

CREATE INDEX idx_essay_grade_final_stats
    ON attempt.essay_grade (finalized_at, grader_id)
    WHERE state = 'FINAL';

CREATE OR REPLACE FUNCTION attempt.guard_essay_grade_final_immutable()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.state = 'FINAL' AND (
        NEW.state IS DISTINCT FROM OLD.state
        OR NEW.round IS DISTINCT FROM OLD.round
        OR NEW.regrade_case_id IS DISTINCT FROM OLD.regrade_case_id
        OR NEW.sla_start_at IS DISTINCT FROM OLD.sla_start_at
        OR NEW.due_at IS DISTINCT FROM OLD.due_at
        OR NEW.previous_final_id IS DISTINCT FROM OLD.previous_final_id
        OR NEW.ai_output_id IS DISTINCT FROM OLD.ai_output_id
        OR NEW.ai_points IS DISTINCT FROM OLD.ai_points
        OR NEW.matches_ai IS DISTINCT FROM OLD.matches_ai
    ) THEN
        RAISE EXCEPTION 'Finalized essay_grade columns are immutable'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_essay_grade_final_immutable
    BEFORE UPDATE ON attempt.essay_grade
    FOR EACH ROW
    EXECUTE FUNCTION attempt.guard_essay_grade_final_immutable();

CREATE TABLE attempt.student_notification (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN (
        'ESSAY_GRADED', 'ESSAY_REGRADED', 'APPEAL_APPROVED', 'APPEAL_REJECTED')),
    source_key text NOT NULL UNIQUE,
    attempt_id uuid NOT NULL,
    payload jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz
);

CREATE INDEX idx_student_notification_user_created
    ON attempt.student_notification (user_id, created_at DESC);

CREATE INDEX idx_student_notification_user_unread
    ON attempt.student_notification (user_id)
    WHERE read_at IS NULL;
