DO $expand_ai_feature_checks$
DECLARE
    con_name name;
BEGIN
    FOR con_name IN
        SELECT c.conname
        FROM pg_constraint c
        JOIN pg_attribute a ON a.attrelid = c.conrelid AND c.conkey = ARRAY[a.attnum]
        WHERE c.conrelid = 'ai.task'::regclass
          AND c.contype = 'c'
          AND a.attname = 'feature'
    LOOP
        EXECUTE format('ALTER TABLE ai.task DROP CONSTRAINT %I', con_name);
    END LOOP;

    FOR con_name IN
        SELECT c.conname
        FROM pg_constraint c
        JOIN pg_attribute a ON a.attrelid = c.conrelid AND c.conkey = ARRAY[a.attnum]
        WHERE c.conrelid = 'ai.model_call'::regclass
          AND c.contype = 'c'
          AND a.attname = 'usage_feature'
    LOOP
        EXECUTE format('ALTER TABLE ai.model_call DROP CONSTRAINT %I', con_name);
    END LOOP;

    FOR con_name IN
        SELECT c.conname
        FROM pg_constraint c
        JOIN pg_attribute a ON a.attrelid = c.conrelid AND c.conkey = ARRAY[a.attnum]
        WHERE c.conrelid = 'ai.output'::regclass
          AND c.contype = 'c'
          AND a.attname = 'feature'
    LOOP
        EXECUTE format('ALTER TABLE ai.output DROP CONSTRAINT %I', con_name);
    END LOOP;
END;
$expand_ai_feature_checks$;

ALTER TABLE ai.task
    ADD CONSTRAINT chk_ai_task_feature
    CHECK (feature IN ('EXPLANATION', 'STRENGTH_WEAKNESS', 'IMAGE_DESCRIPTION', 'AUDIO_TRANSCRIPT', 'ESSAY_DRAFT'));

ALTER TABLE ai.model_call
    ADD CONSTRAINT chk_ai_model_call_usage_feature
    CHECK (usage_feature IN ('EXPLANATION', 'ANALYSIS', 'IMAGE_DESCRIPTION', 'AUDIO_TRANSCRIPT', 'CONNECTION_TEST', 'ESSAY_DRAFT'));

ALTER TABLE ai.output
    ADD CONSTRAINT chk_ai_output_feature
    CHECK (feature IN ('EXPLANATION', 'STRENGTH_WEAKNESS', 'IMAGE_DESCRIPTION', 'AUDIO_TRANSCRIPT', 'ESSAY_DRAFT'));
