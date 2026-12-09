-- UNI-3111 (BA 1797): handle existing question sets containing child types other than
-- SINGLE_CHOICE, SHORT_ANSWER, TRUE_FALSE.
-- 1) Seed sets (SEED-TSA-%, DS-Q-%, TESTQ-%) without immutable question_content_revision rows
--    are deleted along with their children so repeatable SQL/Java seeders recreate valid sets.
--    If a seed set already has an immutable question_content_revision (referenced by past attempts),
--    it is retired and its code/source_code/claim are renamed/released so seeders can recreate it.
-- 2) Non-seed user sets are retired (preserving FK integrity and historical attempts/versions).

DO $migration$
DECLARE
    v_deletable_roots uuid[];
    v_deletable_all uuid[];
    v_retire_seed_roots uuid[];
    v_retire_seed_all uuid[];
    v_retire_user_roots uuid[];
BEGIN
    CREATE TEMP TABLE tmp_invalid_sets (
        id uuid PRIMARY KEY,
        subject_item_id uuid,
        previous_status text NOT NULL,
        is_seed boolean NOT NULL,
        has_revision boolean NOT NULL
    ) ON COMMIT DROP;

    INSERT INTO tmp_invalid_sets (id, subject_item_id, previous_status, is_seed, has_revision)
    SELECT DISTINCT
        p.id,
        p.subject_item_id,
        p.status,
        (p.code LIKE 'SEED-TSA-%' OR p.code LIKE 'TESTQ-%' OR p.source_code LIKE 'DS-Q-%') AS is_seed,
        EXISTS (
            SELECT 1
            FROM questionbank.question_content_revision r
            WHERE r.question_id = p.id
               OR r.question_id IN (SELECT c2.id FROM questionbank.question c2 WHERE c2.parent_id = p.id)
        ) AS has_revision
    FROM questionbank.question p
    JOIN questionbank.question c ON c.parent_id = p.id
    WHERE p.type = 'QUESTION_SET'
      AND p.deleted_at IS NULL
      AND c.deleted_at IS NULL
      AND c.type NOT IN ('SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE')
      AND (
          p.status <> 'RETIRED'
          OR p.code LIKE 'SEED-TSA-%'
          OR p.code LIKE 'TESTQ-%'
          OR p.source_code LIKE 'DS-Q-%'
      );

    IF NOT EXISTS (SELECT 1 FROM tmp_invalid_sets) THEN
        RETURN;
    END IF;

    -- 1a. Delete unreferenced seed sets so SQL/Java seeders recreate valid sets with the same codes/IDs.
    SELECT COALESCE(array_agg(id), '{}')
    INTO v_deletable_roots
    FROM tmp_invalid_sets
    WHERE is_seed AND NOT has_revision;

    IF cardinality(v_deletable_roots) > 0 THEN
        SELECT COALESCE(array_agg(q.id), '{}')
        INTO v_deletable_all
        FROM questionbank.question q
        WHERE q.id = ANY(v_deletable_roots) OR q.parent_id = ANY(v_deletable_roots);

        DELETE FROM questionbank.question_asset_ref WHERE question_id = ANY(v_deletable_all);
        DELETE FROM questionbank.question_source_code_claim WHERE question_id = ANY(v_deletable_all);
        DELETE FROM questionbank.question_usage_ledger WHERE question_id = ANY(v_deletable_all);
        DELETE FROM questionbank.question_tag WHERE question_id = ANY(v_deletable_all);
        DELETE FROM questionbank.question_knowledge WHERE question_id = ANY(v_deletable_all);
        DELETE FROM questionbank.question_version WHERE question_id = ANY(v_deletable_all);
        DELETE FROM questionbank.question WHERE parent_id = ANY(v_deletable_roots);
        DELETE FROM questionbank.question WHERE id = ANY(v_deletable_roots);
    END IF;

    -- 1b. Seed sets with immutable content revisions: retire and release code/source_code claims.
    SELECT COALESCE(array_agg(id), '{}')
    INTO v_retire_seed_roots
    FROM tmp_invalid_sets
    WHERE is_seed AND has_revision;

    IF cardinality(v_retire_seed_roots) > 0 THEN
        SELECT COALESCE(array_agg(q.id), '{}')
        INTO v_retire_seed_all
        FROM questionbank.question q
        WHERE q.id = ANY(v_retire_seed_roots) OR q.parent_id = ANY(v_retire_seed_roots);

        DELETE FROM questionbank.question_source_code_claim WHERE question_id = ANY(v_retire_seed_all);

        UPDATE questionbank.question q
        SET status = 'RETIRED',
            code = 'RETIRED-' || left(q.id::text, 8) || '-' || q.code,
            source_code = NULL,
            source_code_normalized = NULL,
            revision = q.revision + 1,
            updated_at = now()
        WHERE q.id = ANY(v_retire_seed_roots);

        UPDATE questionbank.question c
        SET status = 'RETIRED',
            code = 'RETIRED-' || left(c.id::text, 8) || '-' || c.code,
            revision = c.revision + 1,
            updated_at = now()
        WHERE c.parent_id = ANY(v_retire_seed_roots);
    END IF;

    -- 2. Non-seed user sets: retire parents and children while preserving FKs and history.
    SELECT COALESCE(array_agg(id), '{}')
    INTO v_retire_user_roots
    FROM tmp_invalid_sets
    WHERE NOT is_seed AND previous_status <> 'RETIRED';

    IF cardinality(v_retire_user_roots) > 0 THEN
        UPDATE questionbank.question q
        SET status = 'RETIRED',
            revision = q.revision + 1,
            updated_at = now()
        WHERE q.id = ANY(v_retire_user_roots);

        UPDATE questionbank.question c
        SET status = 'RETIRED',
            revision = c.revision + 1,
            updated_at = now()
        WHERE c.parent_id = ANY(v_retire_user_roots)
          AND c.status <> 'RETIRED';
    END IF;

    -- 3. Invalidate cached question source proofs for every READY root removed or retired.
    INSERT INTO questionbank.question_source_revision (subject_item_id, revision)
    SELECT subject_item_id, count(*)
    FROM tmp_invalid_sets
    WHERE previous_status = 'READY'
      AND subject_item_id IS NOT NULL
    GROUP BY subject_item_id
    ON CONFLICT (subject_item_id) DO UPDATE
    SET revision = questionbank.question_source_revision.revision + EXCLUDED.revision;
END
$migration$;
