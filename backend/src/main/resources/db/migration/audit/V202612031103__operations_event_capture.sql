DO $migration$
DECLARE
    migrator name := current_user;
    old_inherit boolean;
    old_set boolean;
    temporary_grant boolean := NOT pg_has_role(current_user, 'thi360_audit_maint', 'SET');
BEGIN
    IF temporary_grant THEN
        SELECT m.inherit_option, m.set_option INTO old_inherit, old_set
        FROM pg_auth_members m
        WHERE m.roleid = 'thi360_audit_maint'::regrole
          AND m.member = migrator::regrole AND m.grantor = migrator::regrole;
        EXECUTE format('GRANT thi360_audit_maint TO %I WITH INHERIT FALSE, SET TRUE', migrator);
    END IF;
    SET LOCAL ROLE thi360_audit_maint;

    CREATE TABLE audit.operation_transition (
        module text NOT NULL,
        target_type text NOT NULL,
        target_id uuid NOT NULL,
        transition_key text NOT NULL,
        event_id uuid NOT NULL UNIQUE,
        occurred_at timestamptz NOT NULL,
        corrects_event_id uuid REFERENCES audit.operation_transition(event_id),
        PRIMARY KEY (module, target_type, target_id, transition_key),
        CHECK (corrects_event_id IS DISTINCT FROM event_id)
    );

    CREATE INDEX operation_transition_target_time
        ON audit.operation_transition (target_type, target_id, occurred_at DESC);

    CREATE TRIGGER operation_transition_append_only BEFORE UPDATE OR DELETE
        ON audit.operation_transition FOR EACH ROW EXECUTE FUNCTION audit.prevent_audit_mutation();

    EXECUTE format('GRANT SELECT, INSERT ON audit.operation_transition TO %I', '${auditAppRole}');
    EXECUTE format('SET LOCAL ROLE %I', migrator);
    IF temporary_grant AND old_set IS NULL THEN
        EXECUTE format('REVOKE thi360_audit_maint FROM %I', migrator);
    ELSIF temporary_grant THEN
        EXECUTE format('GRANT thi360_audit_maint TO %I WITH INHERIT %s, SET %s',
                migrator, CASE WHEN old_inherit THEN 'TRUE' ELSE 'FALSE' END,
                CASE WHEN old_set THEN 'TRUE' ELSE 'FALSE' END);
    END IF;
END;
$migration$;
