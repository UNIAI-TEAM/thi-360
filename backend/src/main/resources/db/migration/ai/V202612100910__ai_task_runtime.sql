ALTER TABLE ai.task
    ADD COLUMN calls_sent smallint NOT NULL DEFAULT 0 CHECK (calls_sent BETWEEN 0 AND 3),
    ADD COLUMN lease_epoch bigint NOT NULL DEFAULT 0,
    ADD COLUMN lease_until timestamptz,
    ADD CONSTRAINT chk_ai_task_running_lease CHECK ((state = 'RUNNING') = (lease_until IS NOT NULL));

CREATE INDEX idx_ai_task_claimable
    ON ai.task (created_at, id)
    WHERE state IN ('REQUESTED', 'RUNNING');

ALTER TABLE ai.model_call
    ADD COLUMN lease_epoch bigint;

CREATE INDEX idx_ai_model_call_pending
    ON ai.model_call (sent_at)
    WHERE finished_at IS NULL;

CREATE TABLE ai.task_wait (
    task_id uuid NOT NULL REFERENCES ai.task (id),
    step_id uuid NOT NULL REFERENCES ai.task (id),
    PRIMARY KEY (task_id, step_id)
);

CREATE INDEX idx_ai_task_wait_step_id
    ON ai.task_wait (step_id);

CREATE TABLE ai.output_view (
    owner_id uuid NOT NULL,
    output_id uuid NOT NULL REFERENCES ai.output (id),
    viewed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_id, output_id)
);

CREATE INDEX idx_ai_output_view_owner_viewed
    ON ai.output_view (owner_id, viewed_at DESC);
