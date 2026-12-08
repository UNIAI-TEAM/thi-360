CREATE TABLE identity.ops_scope_version (
    realm text NOT NULL CHECK (realm IN ('APP', 'MASTER')),
    principal_id uuid NOT NULL,
    version bigint NOT NULL CHECK (version > 0),
    PRIMARY KEY (realm, principal_id)
);

CREATE TABLE identity.ops_group_grant (
    realm text NOT NULL CHECK (realm IN ('APP', 'MASTER')),
    principal_id uuid NOT NULL,
    group_key text NOT NULL,
    kind text NOT NULL,
    PRIMARY KEY (realm, principal_id, kind, group_key),
    CHECK ((kind = 'QUEUE' AND group_key ~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$')
        OR (kind = 'METRIC' AND group_key IN ('COMMERCE','EXAM_LEARNING','AI','SUPPORT')))
);

CREATE FUNCTION identity.advance_ops_scope(subject_realm text, subject_id uuid)
RETURNS void LANGUAGE sql AS $$
    INSERT INTO identity.ops_scope_version AS v (realm, principal_id, version)
    VALUES (subject_realm, subject_id, 1)
    ON CONFLICT (realm, principal_id) DO UPDATE SET version = v.version + 1;
$$;

CREATE FUNCTION identity.ops_group_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND NEW IS NOT DISTINCT FROM OLD THEN RETURN NULL; END IF;
    IF TG_OP <> 'INSERT' THEN
        PERFORM identity.advance_ops_scope(OLD.realm, OLD.principal_id);
    END IF;
    IF TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND
            (NEW.realm, NEW.principal_id) IS DISTINCT FROM (OLD.realm, OLD.principal_id)) THEN
        PERFORM identity.advance_ops_scope(NEW.realm, NEW.principal_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER ops_group_change AFTER INSERT OR UPDATE OR DELETE ON identity.ops_group_grant
    FOR EACH ROW EXECUTE FUNCTION identity.ops_group_changed();

CREATE FUNCTION identity.ops_user_grant_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        PERFORM identity.advance_ops_scope('APP', OLD.user_id);
    END IF;
    IF TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND NEW.user_id <> OLD.user_id) THEN
        PERFORM identity.advance_ops_scope('APP', NEW.user_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER ops_direct_change AFTER INSERT OR DELETE OR UPDATE OF user_id, permission_id ON identity.user_permission
    FOR EACH ROW EXECUTE FUNCTION identity.ops_user_grant_changed();
CREATE TRIGGER ops_role_assignment_change AFTER INSERT OR DELETE OR UPDATE OF user_id, role_id ON identity.user_role
    FOR EACH ROW EXECUTE FUNCTION identity.ops_user_grant_changed();

CREATE FUNCTION identity.advance_ops_role_members(affected_role uuid) RETURNS void LANGUAGE sql AS $$
    INSERT INTO identity.ops_scope_version AS v (realm, principal_id, version)
    SELECT 'APP', user_id, 1 FROM identity.user_role WHERE role_id = affected_role ORDER BY user_id
    ON CONFLICT (realm, principal_id) DO UPDATE SET version = v.version + 1;
$$;

CREATE FUNCTION identity.ops_role_grant_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        PERFORM identity.advance_ops_role_members(OLD.role_id);
    END IF;
    IF TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND NEW.role_id <> OLD.role_id) THEN
        PERFORM identity.advance_ops_role_members(NEW.role_id);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER ops_role_permission_change AFTER INSERT OR DELETE OR UPDATE OF role_id, permission_id ON identity.role_permission
    FOR EACH ROW EXECUTE FUNCTION identity.ops_role_grant_changed();

CREATE FUNCTION identity.ops_role_state_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM identity.advance_ops_role_members(NEW.id);
    RETURN NULL;
END;
$$;

CREATE TRIGGER ops_role_state_change AFTER UPDATE OF access, status ON identity.role
    FOR EACH ROW WHEN ((OLD.access, OLD.status) IS DISTINCT FROM (NEW.access, NEW.status))
    EXECUTE FUNCTION identity.ops_role_state_changed();

CREATE FUNCTION identity.ops_account_state_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM identity.advance_ops_scope('APP', NEW.id);
    RETURN NULL;
END;
$$;

CREATE TRIGGER ops_account_state_change AFTER UPDATE OF status, deleted_at ON identity.user_account
    FOR EACH ROW WHEN ((OLD.status, OLD.deleted_at) IS DISTINCT FROM (NEW.status, NEW.deleted_at))
    EXECUTE FUNCTION identity.ops_account_state_changed();
