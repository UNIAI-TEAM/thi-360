CREATE TABLE identity.ops_delegation (
    id uuid PRIMARY KEY,
    owner_realm text NOT NULL CHECK (owner_realm IN ('APP', 'MASTER')),
    owner_id uuid NOT NULL,
    action text NOT NULL CHECK (action IN ('VERIFY_REFUND_CREDIT', 'APPROVE_SCORE_CORRECTION',
                                           'MANAGE_EVIDENCE_HOLD', 'READ_HELD_EVIDENCE')),
    case_id uuid NOT NULL,
    source_id uuid NOT NULL,
    source_revision bigint NOT NULL CHECK (source_revision >= 0),
    item_ids uuid[] NOT NULL CHECK (cardinality(item_ids) > 0 AND array_position(item_ids, NULL) IS NULL),
    maker_realm text CHECK (maker_realm IN ('APP', 'MASTER')),
    maker_id uuid,
    valid_from timestamptz NOT NULL,
    valid_until timestamptz NOT NULL CHECK (valid_until > valid_from),
    granted_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    grantor_realm text NOT NULL CHECK (grantor_realm IN ('APP', 'MASTER')),
    grantor_id uuid NOT NULL,
    basis_id uuid NOT NULL,
    revoked_at timestamptz,
    revoker_realm text CHECK (revoker_realm IN ('APP', 'MASTER')),
    revoker_id uuid,
    revocation_basis_id uuid,
    version bigint NOT NULL DEFAULT 1,
    CHECK ((owner_realm, owner_id) <> (grantor_realm, grantor_id)),
    CHECK ((action = 'APPROVE_SCORE_CORRECTION') = (maker_realm IS NOT NULL)
           AND (maker_realm IS NULL) = (maker_id IS NULL)
           AND (owner_realm, owner_id) IS DISTINCT FROM (maker_realm, maker_id)),
    CHECK (action NOT IN ('MANAGE_EVIDENCE_HOLD', 'READ_HELD_EVIDENCE') OR cardinality(item_ids) = 1),
    CHECK ((version = 1 AND revoked_at IS NULL AND revoker_realm IS NULL
                        AND revoker_id IS NULL AND revocation_basis_id IS NULL)
        OR (version = 2 AND revoked_at IS NOT NULL AND revoker_realm IS NOT NULL
                        AND revoker_id IS NOT NULL AND revocation_basis_id IS NOT NULL))
);

CREATE INDEX ops_delegation_current ON identity.ops_delegation (owner_realm, owner_id, action, case_id, source_id)
    WHERE revoked_at IS NULL;

CREATE FUNCTION identity.ops_delegation_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM identity.advance_ops_scope(NEW.owner_realm, NEW.owner_id);
    RETURN NULL;
END;
$$;

CREATE TRIGGER ops_delegation_change AFTER INSERT OR UPDATE OF revoked_at ON identity.ops_delegation
    FOR EACH ROW EXECUTE FUNCTION identity.ops_delegation_changed();
