-- UNI-3111 (BA 1797): QUESTION_SET child types are restricted to SINGLE_CHOICE, SHORT_ANSWER,
-- TRUE_FALSE.
-- 1) Update THPTQG_LITERATURE_2025 template and matching exam structures so the Reading block uses
--    standalone ESSAY questions (5 x 0.8 pts) instead of QUESTION_SET with childAnswerType ESSAY.
--    Note: exam.exam_scoring.sheet stays valid because ScoringPositions resolves both
--    QUESTION_SET(childAnswerType=ESSAY) and standalone ESSAY to cell type ESSAY with the same blockId.
-- 2) Clean any remaining disallowed childAnswerType / childConditions[].answerType values in
--    exam.exam_template.structure, exam.exam_structure.parts (including options[].blocks), and
--    exam.exam_block_ref so legacy drafts remain editable and saveable; TSA Reading position 10
--    MATCHING becomes SHORT_ANSWER to preserve CHILD_TYPE_COVERAGE.
--    Reset structure_hash = NULL whenever exam_structure.parts changes so stale PASS checks recheck.

-- 1. Convert THPTQG_VAN_READING block from QUESTION_SET(ESSAY) to standalone ESSAY.
UPDATE exam.exam_template
SET expert_note = 'Đọc hiểu gồm 5 câu tự luận, tổng 4 điểm; điểm từng câu theo hướng dẫn chấm.',
    structure = jsonb_set(
        structure,
        '{parts,0,sections,0,blocks,0}',
        (structure #> '{parts,0,sections,0,blocks,0}')
            || '{"questionType":"ESSAY","setCount":null,"setSize":null,"childAnswerType":null}'::jsonb
    )
WHERE code = 'THPTQG_LITERATURE_2025'
  AND structure #>> '{parts,0,sections,0,blocks,0,templateGroupCode}' = 'THPTQG_VAN_READING'
  AND structure #>> '{parts,0,sections,0,blocks,0,childAnswerType}' = 'ESSAY';

WITH updated_structures AS (
    UPDATE exam.exam_structure
    SET parts = jsonb_set(
            parts,
            '{parts,0,sections,0,blocks,0}',
            (parts #> '{parts,0,sections,0,blocks,0}')
                || '{"questionType":"ESSAY","setCount":null,"setSize":null,"childAnswerType":null}'::jsonb
        ),
        structure_hash = NULL,
        updated_at = now()
    WHERE parts #>> '{parts,0,sections,0,blocks,0,templateGroupCode}' = 'THPTQG_VAN_READING'
      AND parts #>> '{parts,0,sections,0,blocks,0,childAnswerType}' = 'ESSAY'
    RETURNING exam_id, parts #>> '{parts,0,sections,0,blocks,0,id}' AS block_id
)
UPDATE exam.exam_block_ref r
SET question_type = 'ESSAY',
    answer_types = ARRAY['ESSAY']::text[]
FROM updated_structures u
WHERE r.exam_id = u.exam_id
  AND r.version_no IS NULL
  AND r.block_id = u.block_id
  AND r.question_type = 'QUESTION_SET';

-- 2. Strip any other disallowed childAnswerType / childConditions[].answerType across all templates & drafts.
CREATE OR REPLACE FUNCTION pg_temp.clean_set_child_block(blk jsonb) RETURNS jsonb AS $$
DECLARE
    out_b jsonb := blk;
    cleaned_conds jsonb;
BEGIN
    IF out_b IS NULL OR jsonb_typeof(out_b) <> 'object' THEN
        RETURN out_b;
    END IF;

    IF out_b ? 'childAnswerType'
       AND jsonb_typeof(out_b -> 'childAnswerType') = 'string'
       AND (out_b ->> 'childAnswerType') NOT IN ('SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE') THEN
        out_b := jsonb_set(out_b, '{childAnswerType}', 'null'::jsonb, false);
    END IF;

    IF jsonb_typeof(out_b -> 'childConditions') = 'array' THEN
        SELECT COALESCE(jsonb_agg(
            CASE
                WHEN jsonb_typeof(cond) = 'object'
                     AND cond ? 'answerType'
                     AND jsonb_typeof(cond -> 'answerType') = 'string'
                     AND (out_b ->> 'templateGroupCode') = 'TSA_VAN_READING'
                     AND (cond ->> 'from') = '10'
                     AND (cond ->> 'to') = '10'
                     AND (cond ->> 'answerType') = 'MATCHING'
                THEN jsonb_set(cond, '{answerType}', '"SHORT_ANSWER"'::jsonb, false)
                WHEN jsonb_typeof(cond) = 'object'
                     AND cond ? 'answerType'
                     AND jsonb_typeof(cond -> 'answerType') = 'string'
                     AND (cond ->> 'answerType') NOT IN ('SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE')
                THEN jsonb_set(cond, '{answerType}', 'null'::jsonb, false)
                ELSE cond
            END
            ORDER BY ord
        ), '[]'::jsonb)
        INTO cleaned_conds
        FROM jsonb_array_elements(out_b -> 'childConditions') WITH ORDINALITY AS t(cond, ord);
        out_b := jsonb_set(out_b, '{childConditions}', cleaned_conds, false);
    END IF;

    RETURN out_b;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.clean_set_child_blocks(blks jsonb) RETURNS jsonb AS $$
DECLARE
    cleaned jsonb;
BEGIN
    IF blks IS NULL OR jsonb_typeof(blks) <> 'array' THEN
        RETURN blks;
    END IF;
    SELECT COALESCE(jsonb_agg(pg_temp.clean_set_child_block(blk) ORDER BY ord), '[]'::jsonb)
    INTO cleaned
    FROM jsonb_array_elements(blks) WITH ORDINALITY AS t(blk, ord);
    RETURN cleaned;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.clean_set_child_section(sec jsonb) RETURNS jsonb AS $$
DECLARE
    out_s jsonb := sec;
BEGIN
    IF out_s IS NULL OR jsonb_typeof(out_s) <> 'object' THEN
        RETURN out_s;
    END IF;
    IF jsonb_typeof(out_s -> 'blocks') = 'array' THEN
        out_s := jsonb_set(out_s, '{blocks}', pg_temp.clean_set_child_blocks(out_s -> 'blocks'), false);
    END IF;
    RETURN out_s;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.clean_set_child_sections(secs jsonb) RETURNS jsonb AS $$
DECLARE
    cleaned jsonb;
BEGIN
    IF secs IS NULL OR jsonb_typeof(secs) <> 'array' THEN
        RETURN secs;
    END IF;
    SELECT COALESCE(jsonb_agg(pg_temp.clean_set_child_section(sec) ORDER BY ord), '[]'::jsonb)
    INTO cleaned
    FROM jsonb_array_elements(secs) WITH ORDINALITY AS t(sec, ord);
    RETURN cleaned;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.clean_set_child_option(opt jsonb) RETURNS jsonb AS $$
DECLARE
    out_o jsonb := opt;
BEGIN
    IF out_o IS NULL OR jsonb_typeof(out_o) <> 'object' THEN
        RETURN out_o;
    END IF;
    IF jsonb_typeof(out_o -> 'sections') = 'array' THEN
        out_o := jsonb_set(out_o, '{sections}', pg_temp.clean_set_child_sections(out_o -> 'sections'), false);
    END IF;
    IF jsonb_typeof(out_o -> 'blocks') = 'array' THEN
        out_o := jsonb_set(out_o, '{blocks}', pg_temp.clean_set_child_blocks(out_o -> 'blocks'), false);
    END IF;
    RETURN out_o;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.clean_set_child_structure(doc jsonb) RETURNS jsonb AS $$
DECLARE
    out_d jsonb := doc;
    cleaned_parts jsonb;
BEGIN
    IF out_d IS NULL OR jsonb_typeof(out_d) <> 'object' OR jsonb_typeof(out_d -> 'parts') <> 'array' THEN
        RETURN out_d;
    END IF;

    SELECT COALESCE(jsonb_agg(
        (
            SELECT CASE
                WHEN jsonb_typeof(p2 -> 'options') = 'array' THEN
                    jsonb_set(p2, '{options}', COALESCE((
                        SELECT jsonb_agg(pg_temp.clean_set_child_option(opt) ORDER BY opt_ord)
                        FROM jsonb_array_elements(p2 -> 'options') WITH ORDINALITY AS o(opt, opt_ord)
                    ), '[]'::jsonb), false)
                ELSE p2
            END
            FROM (
                SELECT CASE
                    WHEN jsonb_typeof(p1 -> 'subjectPool') = 'array'
                    THEN jsonb_set(p1, '{subjectPool}', pg_temp.clean_set_child_sections(p1 -> 'subjectPool'), false)
                    ELSE p1
                END AS p2
                FROM (
                    SELECT CASE
                        WHEN jsonb_typeof(part) = 'object' AND jsonb_typeof(part -> 'sections') = 'array'
                        THEN jsonb_set(part, '{sections}', pg_temp.clean_set_child_sections(part -> 'sections'), false)
                        ELSE part
                    END AS p1
                ) s1
            ) s2
        )
        ORDER BY ord
    ), '[]'::jsonb)
    INTO cleaned_parts
    FROM jsonb_array_elements(out_d -> 'parts') WITH ORDINALITY AS t(part, ord);

    RETURN jsonb_set(out_d, '{parts}', cleaned_parts, false);
END;
$$ LANGUAGE plpgsql;

UPDATE exam.exam_template
SET structure = pg_temp.clean_set_child_structure(structure)
WHERE structure IS DISTINCT FROM pg_temp.clean_set_child_structure(structure);

UPDATE exam.exam_structure
SET parts = pg_temp.clean_set_child_structure(parts),
    structure_hash = NULL,
    updated_at = now()
WHERE parts IS DISTINCT FROM pg_temp.clean_set_child_structure(parts);

-- Replace MATCHING with SHORT_ANSWER in exam_block_ref for TSA_VAN_READING drafts whose pos 10 changed above.
WITH tsa_reading_blocks AS (
    SELECT DISTINCT s.exam_id, blk ->> 'id' AS block_id
    FROM exam.exam_structure s
    CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(s.parts -> 'parts') = 'array' THEN s.parts -> 'parts' ELSE '[]'::jsonb END) AS part
    CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(part -> 'sections') = 'array' THEN part -> 'sections' ELSE '[]'::jsonb END) AS sec
    CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(sec -> 'blocks') = 'array' THEN sec -> 'blocks' ELSE '[]'::jsonb END) AS blk
    WHERE blk ->> 'templateGroupCode' = 'TSA_VAN_READING'
      AND blk ->> 'id' IS NOT NULL
)
UPDATE exam.exam_block_ref r
SET answer_types = ARRAY(
    SELECT mapped
    FROM (
        SELECT DISTINCT ON (mapped) mapped, ord
        FROM (
            SELECT CASE WHEN t = 'MATCHING' THEN 'SHORT_ANSWER' ELSE t END AS mapped, ord
            FROM unnest(r.answer_types) WITH ORDINALITY AS u(t, ord)
            WHERE t IN ('QUESTION_SET', 'SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE', 'MATCHING')
        ) m
        ORDER BY mapped, ord
    ) dedup
    ORDER BY ord
)
FROM tsa_reading_blocks tb
WHERE r.exam_id = tb.exam_id
  AND r.block_id = tb.block_id
  AND r.version_no IS NULL
  AND r.question_type = 'QUESTION_SET'
  AND r.answer_types IS NOT NULL
  AND 'MATCHING' = ANY(r.answer_types);

UPDATE exam.exam_block_ref
SET answer_types = ARRAY(
    SELECT t
    FROM unnest(answer_types) WITH ORDINALITY AS u(t, ord)
    WHERE t IN ('QUESTION_SET', 'SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE')
    ORDER BY ord
)
WHERE version_no IS NULL
  AND question_type = 'QUESTION_SET'
  AND answer_types IS NOT NULL
  AND EXISTS (
      SELECT 1
      FROM unnest(answer_types) AS t
      WHERE t NOT IN ('QUESTION_SET', 'SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE')
  );

DROP FUNCTION pg_temp.clean_set_child_structure(jsonb);
DROP FUNCTION pg_temp.clean_set_child_option(jsonb);
DROP FUNCTION pg_temp.clean_set_child_sections(jsonb);
DROP FUNCTION pg_temp.clean_set_child_section(jsonb);
DROP FUNCTION pg_temp.clean_set_child_blocks(jsonb);
DROP FUNCTION pg_temp.clean_set_child_block(jsonb);
