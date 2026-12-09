-- UNI-3061 (BA 09/12 vòng 3): bỏ chính sách "Không trừ điểm" (IGNORE → ZERO_QUESTION), đổi DEDUCT_PER_WRONG
-- thiếu hoặc có wrongPenalty <= 0 → ZERO_QUESTION, và bỏ cờ nonNegative (điểm câu nhiều đáp án luôn chặn dưới 0).

CREATE OR REPLACE FUNCTION pg_temp.clean_multi_answer_rule(r jsonb) RETURNS jsonb AS $$
DECLARE
    out_r jsonb := r;
    ma jsonb;
    cleaned_children jsonb;
BEGIN
    IF out_r IS NULL OR jsonb_typeof(out_r) <> 'object' THEN
        RETURN out_r;
    END IF;

    IF jsonb_typeof(out_r -> 'multiAnswer') = 'object' THEN
        ma := (out_r -> 'multiAnswer') - 'nonNegative';
        IF ma ->> 'wrongPolicy' = 'IGNORE'
            OR (
                ma ->> 'wrongPolicy' = 'DEDUCT_PER_WRONG'
                AND (
                    ma -> 'wrongPenalty' IS NULL
                    OR jsonb_typeof(ma -> 'wrongPenalty') = 'null'
                    OR (jsonb_typeof(ma -> 'wrongPenalty') = 'number' AND (ma ->> 'wrongPenalty')::numeric <= 0)
                    OR (
                        jsonb_typeof(ma -> 'wrongPenalty') = 'string'
                        AND (
                            btrim(ma ->> 'wrongPenalty') = ''
                            OR (
                                btrim(ma ->> 'wrongPenalty') ~ '^[+-]?[0-9]+(\.[0-9]+)?$'
                                AND (btrim(ma ->> 'wrongPenalty'))::numeric <= 0
                            )
                        )
                    )
                )
            ) THEN
            ma := jsonb_set(ma - 'wrongPenalty', '{wrongPolicy}', '"ZERO_QUESTION"'::jsonb, true);
        END IF;
        out_r := jsonb_set(out_r, '{multiAnswer}', ma, false);
    END IF;

    IF jsonb_typeof(out_r -> 'children') = 'object' THEN
        SELECT COALESCE(jsonb_object_agg(kv.key, pg_temp.clean_multi_answer_rule(kv.value)), '{}'::jsonb)
        INTO cleaned_children
        FROM jsonb_each(out_r -> 'children') AS kv;
        out_r := jsonb_set(out_r, '{children}', cleaned_children, false);
    END IF;

    RETURN out_r;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.clean_scoring_sheet(sheet jsonb) RETURNS jsonb AS $$
DECLARE
    out_s jsonb := sheet;
    cleaned_overrides jsonb;
BEGIN
    IF out_s IS NULL OR jsonb_typeof(out_s) <> 'object' THEN
        RETURN out_s;
    END IF;

    IF jsonb_typeof(out_s -> 'examRule') = 'object' THEN
        out_s := jsonb_set(out_s, '{examRule}', pg_temp.clean_multi_answer_rule(out_s -> 'examRule'), false);
    END IF;

    IF jsonb_typeof(out_s -> 'overrides') = 'array' THEN
        SELECT COALESCE(jsonb_agg(
            CASE
                WHEN jsonb_typeof(elem -> 'rule') = 'object'
                THEN jsonb_set(elem, '{rule}', pg_temp.clean_multi_answer_rule(elem -> 'rule'), false)
                ELSE elem
            END
        ), '[]'::jsonb)
        INTO cleaned_overrides
        FROM jsonb_array_elements(out_s -> 'overrides') AS elem;
        out_s := jsonb_set(out_s, '{overrides}', cleaned_overrides, false);
    END IF;

    RETURN out_s;
END;
$$ LANGUAGE plpgsql;

UPDATE exam.exam_kind_scoring_default
SET rule = pg_temp.clean_multi_answer_rule(rule),
    updated_at = now()
WHERE rule IS DISTINCT FROM pg_temp.clean_multi_answer_rule(rule);

UPDATE exam.scoring_rule_template
SET rule = pg_temp.clean_multi_answer_rule(rule),
    updated_at = now()
WHERE rule IS DISTINCT FROM pg_temp.clean_multi_answer_rule(rule);

UPDATE exam.exam_scoring
SET sheet = pg_temp.clean_scoring_sheet(sheet),
    updated_at = now()
WHERE sheet IS DISTINCT FROM pg_temp.clean_scoring_sheet(sheet);

WITH cleaned_versions AS (
    SELECT v.id,
           (
               CASE
                   WHEN jsonb_typeof(v.config -> 'scoring' -> 'sheet') = 'object' THEN
                       jsonb_set(
                           CASE
                               WHEN jsonb_typeof(v.config -> 'scoring' -> 'rules') = 'object' THEN
                                   jsonb_set(
                                       v.config,
                                       '{scoring,rules}',
                                       COALESCE((
                                           SELECT jsonb_object_agg(kv.key, pg_temp.clean_multi_answer_rule(kv.value))
                                           FROM jsonb_each(v.config -> 'scoring' -> 'rules') AS kv
                                       ), '{}'::jsonb),
                                       false)
                               ELSE v.config
                           END,
                           '{scoring,sheet}',
                           pg_temp.clean_scoring_sheet(v.config -> 'scoring' -> 'sheet'),
                           false)
                   WHEN jsonb_typeof(v.config -> 'scoring' -> 'rules') = 'object' THEN
                       jsonb_set(
                           v.config,
                           '{scoring,rules}',
                           COALESCE((
                               SELECT jsonb_object_agg(kv.key, pg_temp.clean_multi_answer_rule(kv.value))
                               FROM jsonb_each(v.config -> 'scoring' -> 'rules') AS kv
                           ), '{}'::jsonb),
                           false)
                   ELSE v.config
               END
           ) AS new_config
    FROM exam.exam_version v
    WHERE jsonb_typeof(v.config -> 'scoring') = 'object'
)
UPDATE exam.exam_version v
SET config = cv.new_config
FROM cleaned_versions cv
WHERE v.id = cv.id
  AND v.config IS DISTINCT FROM cv.new_config;

UPDATE attempt.attempt_item
SET scoring_rule = pg_temp.clean_multi_answer_rule(scoring_rule)
WHERE scoring_rule IS DISTINCT FROM pg_temp.clean_multi_answer_rule(scoring_rule);

DROP FUNCTION pg_temp.clean_scoring_sheet(jsonb);
DROP FUNCTION pg_temp.clean_multi_answer_rule(jsonb);
