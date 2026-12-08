ALTER TABLE reporting.metric_event_fact
    ADD COLUMN ai_user_key uuid,
    ADD COLUMN ai_units bigint,
    ADD CONSTRAINT measured_ai_task_usage CHECK (
        (ai_user_key IS NULL AND ai_units IS NULL) OR
        (task_version IS NOT NULL AND ai_user_key IS NOT NULL AND ai_units IS NOT NULL AND ai_units >= 0)
    );
