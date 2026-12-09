-- UNI-3111 (BA 1797): retire existing question sets containing child types other than
-- SINGLE_CHOICE, SHORT_ANSWER, TRUE_FALSE.
-- No question set is ever deleted: every matched root and its children are retired in place
-- and given a RETIRED-<id8>- code prefix, preserving id, question_version, question_usage_ledger,
-- knowledge/tag/asset links and historical attempt.attempt_item references.
-- Seeders recreate valid replacements under new IDs (and new DS-Q-TSA-*-V2-* source codes).

DO $migration$
DECLARE
    v_invalid_roots uuid[];
BEGIN
    CREATE TEMP TABLE tmp_invalid_sets (
        id uuid PRIMARY KEY,
        subject_item_id uuid,
        previous_status text NOT NULL
    ) ON COMMIT DROP;

    INSERT INTO tmp_invalid_sets (id, subject_item_id, previous_status)
    SELECT DISTINCT
        p.id,
        p.subject_item_id,
        p.status
    FROM questionbank.question p
    JOIN questionbank.question c ON c.parent_id = p.id
    WHERE p.type = 'QUESTION_SET'
      AND p.deleted_at IS NULL
      AND c.deleted_at IS NULL
      AND c.type NOT IN ('SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE')
      AND (
          p.status <> 'RETIRED'
          OR p.code NOT LIKE 'RETIRED-%'
      );

    IF NOT EXISTS (SELECT 1 FROM tmp_invalid_sets) THEN
        RETURN;
    END IF;

    SELECT COALESCE(array_agg(id), '{}')
    INTO v_invalid_roots
    FROM tmp_invalid_sets;

    UPDATE questionbank.question q
    SET status = 'RETIRED',
        code = CASE
            WHEN q.code LIKE 'RETIRED-%' THEN q.code
            ELSE 'RETIRED-' || left(q.id::text, 8) || '-' || q.code
        END,
        revision = q.revision + 1,
        updated_at = now()
    WHERE q.id = ANY(v_invalid_roots)
      AND (q.status <> 'RETIRED' OR q.code NOT LIKE 'RETIRED-%');

    UPDATE questionbank.question c
    SET status = 'RETIRED',
        code = CASE
            WHEN c.code LIKE 'RETIRED-%' THEN c.code
            ELSE 'RETIRED-' || left(c.id::text, 8) || '-' || c.code
        END,
        revision = c.revision + 1,
        updated_at = now()
    WHERE c.parent_id = ANY(v_invalid_roots)
      AND c.deleted_at IS NULL
      AND (c.status <> 'RETIRED' OR c.code NOT LIKE 'RETIRED-%');

    -- Invalidate cached question source proofs for every READY root retired above.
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
