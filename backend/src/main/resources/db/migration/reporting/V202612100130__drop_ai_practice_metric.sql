-- UNI-3105 (R-11B): remove legacy AI PRACTICE facts/events and narrow metric_event_fact feature check.
DELETE FROM reporting.metric_event_fact
WHERE feature = 'PRACTICE';

DO $narrow_check$
DECLARE
    con_name name;
BEGIN
    FOR con_name IN
        SELECT c.conname
        FROM pg_constraint c
        WHERE c.conrelid = 'reporting.metric_event_fact'::regclass
          AND c.contype = 'c'
          AND pg_get_constraintdef(c.oid) LIKE '%PRACTICE%'
    LOOP
        EXECUTE format('ALTER TABLE reporting.metric_event_fact DROP CONSTRAINT %I', con_name);
    END LOOP;
END;
$narrow_check$;

ALTER TABLE reporting.metric_event_fact
    ADD CONSTRAINT ck_metric_event_fact_feature
    CHECK (feature IN ('EXPLANATION', 'STRENGTH_WEAKNESS'));

DO $purge_audit_practice$
DECLARE
    migrator name := current_user;
    old_inherit boolean;
    old_set boolean;
    temporary_grant boolean;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'thi360_audit_maint')
       OR to_regclass('audit.audit_event') IS NULL THEN
        RETURN;
    END IF;
    temporary_grant := NOT pg_has_role(current_user, 'thi360_audit_maint', 'SET');
    IF temporary_grant THEN
        SELECT m.inherit_option, m.set_option INTO old_inherit, old_set
        FROM pg_auth_members m
        WHERE m.roleid = 'thi360_audit_maint'::regrole
          AND m.member = migrator::regrole AND m.grantor = migrator::regrole;
        EXECUTE format('GRANT thi360_audit_maint TO %I WITH INHERIT FALSE, SET TRUE', migrator);
    END IF;
    SET LOCAL ROLE thi360_audit_maint;

    ALTER TABLE audit.operation_transition DISABLE TRIGGER operation_transition_append_only;
    ALTER TABLE audit.audit_event DISABLE TRIGGER trg_audit_event_append_only;
    ALTER TABLE audit.audit_event_archive DISABLE TRIGGER trg_audit_event_archive_append_only;

    WITH doomed AS (
        SELECT id FROM audit.audit_event
        WHERE module = 'ai' AND target_type = 'AI_TASK' AND after ->> 'feature' = 'PRACTICE'
        UNION
        SELECT id FROM audit.audit_event_archive
        WHERE module = 'ai' AND target_type = 'AI_TASK' AND after ->> 'feature' = 'PRACTICE'
    )
    UPDATE audit.operation_transition
    SET corrects_event_id = NULL
    WHERE corrects_event_id IN (SELECT id FROM doomed);

    DELETE FROM audit.operation_transition
    WHERE event_id IN (
        SELECT id FROM audit.audit_event
        WHERE module = 'ai' AND target_type = 'AI_TASK' AND after ->> 'feature' = 'PRACTICE'
        UNION
        SELECT id FROM audit.audit_event_archive
        WHERE module = 'ai' AND target_type = 'AI_TASK' AND after ->> 'feature' = 'PRACTICE'
    );

    DELETE FROM audit.audit_event
    WHERE module = 'ai' AND target_type = 'AI_TASK' AND after ->> 'feature' = 'PRACTICE';

    DELETE FROM audit.audit_event_archive
    WHERE module = 'ai' AND target_type = 'AI_TASK' AND after ->> 'feature' = 'PRACTICE';

    ALTER TABLE audit.operation_transition ENABLE TRIGGER operation_transition_append_only;
    ALTER TABLE audit.audit_event ENABLE TRIGGER trg_audit_event_append_only;
    ALTER TABLE audit.audit_event_archive ENABLE TRIGGER trg_audit_event_archive_append_only;

    EXECUTE format('SET LOCAL ROLE %I', migrator);
    IF temporary_grant AND old_set IS NULL THEN
        EXECUTE format('REVOKE thi360_audit_maint FROM %I', migrator);
    ELSIF temporary_grant THEN
        EXECUTE format('GRANT thi360_audit_maint TO %I WITH INHERIT %s, SET %s',
                migrator, CASE WHEN old_inherit THEN 'TRUE' ELSE 'FALSE' END,
                CASE WHEN old_set THEN 'TRUE' ELSE 'FALSE' END);
    END IF;
END;
$purge_audit_practice$;
