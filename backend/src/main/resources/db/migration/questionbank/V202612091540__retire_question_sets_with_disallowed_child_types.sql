-- UNI-3111 (BA 1797): retire existing demo question sets containing child types other than
-- SINGLE_CHOICE, SHORT_ANSWER, TRUE_FALSE. Retiring preserves FK integrity and historical
-- attempts/versions while removing invalid sets from the active READY question pool.

WITH invalid_sets AS (
    SELECT DISTINCT p.id, p.subject_item_id, p.status
    FROM questionbank.question p
    JOIN questionbank.question c ON c.parent_id = p.id
    WHERE p.type = 'QUESTION_SET'
      AND p.deleted_at IS NULL
      AND c.deleted_at IS NULL
      AND c.type NOT IN ('SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE')
      AND p.status <> 'RETIRED'
),
retired_parents AS (
    UPDATE questionbank.question q
    SET status = 'RETIRED',
        revision = q.revision + 1,
        updated_at = now()
    FROM invalid_sets s
    WHERE q.id = s.id
    RETURNING q.id, s.subject_item_id, s.status AS previous_status
),
retired_children AS (
    UPDATE questionbank.question c
    SET status = 'RETIRED',
        revision = c.revision + 1,
        updated_at = now()
    FROM retired_parents rp
    WHERE c.parent_id = rp.id
      AND c.status <> 'RETIRED'
    RETURNING c.id
)
INSERT INTO questionbank.question_source_revision (subject_item_id, revision)
SELECT subject_item_id, count(*)
FROM retired_parents
WHERE previous_status = 'READY'
  AND subject_item_id IS NOT NULL
GROUP BY subject_item_id
ON CONFLICT (subject_item_id) DO UPDATE
SET revision = questionbank.question_source_revision.revision + EXCLUDED.revision;
