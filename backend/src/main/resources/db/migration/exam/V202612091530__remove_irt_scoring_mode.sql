-- UNI-3061 (BA 09/12): bỏ phương thức chấm điểm IRT, chuyển dữ liệu cũ sang FIXED_POINTS
-- (V-ACT dùng điểm cố định 10 điểm/câu khớp thang luyện 1.200; các dữ liệu IRT khác nếu có chuyển sang 1 điểm/câu).

UPDATE exam.exam_kind_scoring_default
SET rule = '{"mode":"FIXED_POINTS","points":10,"wrongPoints":0,"blankPoints":0}'::jsonb,
    source = 'Quy ước luyện tập V-ACT (10 đ/câu)',
    updated_at = now()
WHERE kind_code = 'VACT'
  AND rule ->> 'mode' = 'IRT';

UPDATE exam.exam_kind_scoring_default
SET rule = jsonb_build_object(
        'mode', 'FIXED_POINTS',
        'points', 1,
        'wrongPoints', 0,
        'blankPoints', COALESCE(rule -> 'blankPoints', '0'::jsonb)),
    updated_at = now()
WHERE rule ->> 'mode' = 'IRT';

UPDATE exam.scoring_rule_template
SET rule = jsonb_build_object(
        'mode', 'FIXED_POINTS',
        'points', 1,
        'wrongPoints', 0,
        'blankPoints', COALESCE(rule -> 'blankPoints', '0'::jsonb)),
    updated_at = now()
WHERE rule ->> 'mode' = 'IRT';

UPDATE exam.exam_scoring
SET sheet = jsonb_set(
        sheet,
        '{examRule}',
        jsonb_build_object(
            'mode', 'FIXED_POINTS',
            'points', CASE WHEN UPPER(COALESCE(sheet -> 'source' ->> 'kindCode', '')) = 'VACT' THEN 10 ELSE 1 END,
            'wrongPoints', 0,
            'blankPoints', COALESCE(sheet -> 'examRule' -> 'blankPoints', '0'::jsonb)),
        false),
    updated_at = now()
WHERE sheet -> 'examRule' ->> 'mode' = 'IRT';

UPDATE exam.exam_scoring s
SET sheet = jsonb_set(
        s.sheet,
        '{overrides}',
        COALESCE((
            SELECT jsonb_agg(
                CASE
                    WHEN elem -> 'rule' ->> 'mode' = 'IRT' THEN
                        jsonb_set(
                            elem,
                            '{rule}',
                            jsonb_build_object(
                                'mode', 'FIXED_POINTS',
                                'points', CASE WHEN UPPER(COALESCE(s.sheet -> 'source' ->> 'kindCode', '')) = 'VACT' THEN 10 ELSE 1 END,
                                'wrongPoints', 0,
                                'blankPoints', COALESCE(elem -> 'rule' -> 'blankPoints', '0'::jsonb)),
                            false)
                    ELSE elem
                END
            )
            FROM jsonb_array_elements(s.sheet -> 'overrides') AS elem
        ), '[]'::jsonb),
        false),
    updated_at = now()
WHERE jsonb_typeof(s.sheet -> 'overrides') = 'array'
  AND EXISTS (
      SELECT 1
      FROM jsonb_array_elements(s.sheet -> 'overrides') AS elem
      WHERE elem -> 'rule' ->> 'mode' = 'IRT'
  );

UPDATE exam.exam_version v
SET config = jsonb_set(
        v.config,
        '{scoring,rules}',
        COALESCE((
            SELECT jsonb_object_agg(
                kv.key,
                CASE
                    WHEN kv.value ->> 'mode' = 'IRT' THEN
                        jsonb_build_object(
                            'mode', 'FIXED_POINTS',
                            'points', CASE WHEN UPPER(COALESCE(v.config -> 'scoring' -> 'sheet' -> 'source' ->> 'kindCode', '')) = 'VACT' THEN 10 ELSE 1 END,
                            'wrongPoints', 0,
                            'blankPoints', COALESCE(kv.value -> 'blankPoints', '0'::jsonb))
                    ELSE kv.value
                END
            )
            FROM jsonb_each(v.config -> 'scoring' -> 'rules') AS kv
        ), '{}'::jsonb),
        false)
WHERE jsonb_typeof(v.config -> 'scoring' -> 'rules') = 'object'
  AND EXISTS (
      SELECT 1
      FROM jsonb_each(v.config -> 'scoring' -> 'rules') AS kv
      WHERE kv.value ->> 'mode' = 'IRT'
  );

UPDATE attempt.attempt_item
SET scoring_rule = jsonb_build_object(
        'mode', 'FIXED_POINTS',
        'points', COALESCE(points_max, 1),
        'wrongPoints', 0,
        'blankPoints', COALESCE(scoring_rule -> 'blankPoints', '0'::jsonb))
WHERE scoring_rule ->> 'mode' = 'IRT';

-- Điền requiredPointsPerQuestion = 10 cho các khối V-ACT chưa bị bỏ qua đang để null (do trước đây dùng IRT).
CREATE OR REPLACE FUNCTION pg_temp.fill_vact_blocks(blocks jsonb) RETURNS jsonb AS $$
SELECT CASE
    WHEN jsonb_typeof(blocks) <> 'array' THEN blocks
    ELSE COALESCE((
        SELECT jsonb_agg(
            CASE
                WHEN jsonb_typeof(b) = 'object'
                     AND COALESCE((b ->> 'omitted')::boolean, false) = false
                     AND (b -> 'requiredPointsPerQuestion' IS NULL OR jsonb_typeof(b -> 'requiredPointsPerQuestion') = 'null')
                THEN jsonb_set(b, '{requiredPointsPerQuestion}', '10'::jsonb, true)
                ELSE b
            END
        )
        FROM jsonb_array_elements(blocks) AS b
    ), '[]'::jsonb)
END;
$$ LANGUAGE sql;

CREATE OR REPLACE FUNCTION pg_temp.fill_vact_sections(sections jsonb) RETURNS jsonb AS $$
SELECT CASE
    WHEN jsonb_typeof(sections) <> 'array' THEN sections
    ELSE COALESCE((
        SELECT jsonb_agg(
            CASE
                WHEN jsonb_typeof(sec) = 'object' AND jsonb_typeof(sec -> 'blocks') = 'array'
                THEN jsonb_set(sec, '{blocks}', pg_temp.fill_vact_blocks(sec -> 'blocks'), false)
                ELSE sec
            END
        )
        FROM jsonb_array_elements(sections) AS sec
    ), '[]'::jsonb)
END;
$$ LANGUAGE sql;

CREATE OR REPLACE FUNCTION pg_temp.fill_vact_options(options jsonb) RETURNS jsonb AS $$
SELECT CASE
    WHEN jsonb_typeof(options) <> 'array' THEN options
    ELSE COALESCE((
        SELECT jsonb_agg(
            CASE
                WHEN jsonb_typeof(opt) = 'object' THEN
                    CASE
                        WHEN jsonb_typeof(opt -> 'blocks') = 'array' THEN
                            jsonb_set(
                                CASE
                                    WHEN jsonb_typeof(opt -> 'sections') = 'array'
                                    THEN jsonb_set(opt, '{sections}', pg_temp.fill_vact_sections(opt -> 'sections'), false)
                                    ELSE opt
                                END,
                                '{blocks}',
                                pg_temp.fill_vact_blocks(opt -> 'blocks'),
                                false)
                        WHEN jsonb_typeof(opt -> 'sections') = 'array'
                        THEN jsonb_set(opt, '{sections}', pg_temp.fill_vact_sections(opt -> 'sections'), false)
                        ELSE opt
                    END
                ELSE opt
            END
        )
        FROM jsonb_array_elements(options) AS opt
    ), '[]'::jsonb)
END;
$$ LANGUAGE sql;

CREATE OR REPLACE FUNCTION pg_temp.fill_vact_parts_array(parts_arr jsonb) RETURNS jsonb AS $$
SELECT CASE
    WHEN jsonb_typeof(parts_arr) <> 'array' THEN parts_arr
    ELSE COALESCE((
        SELECT jsonb_agg(
            CASE
                WHEN jsonb_typeof(p) = 'object' THEN
                    (
                        CASE
                            WHEN jsonb_typeof(p -> 'options') = 'array'
                            THEN jsonb_set(
                                CASE
                                    WHEN jsonb_typeof(p -> 'subjectPool') = 'array'
                                    THEN jsonb_set(
                                        CASE
                                            WHEN jsonb_typeof(p -> 'sections') = 'array'
                                            THEN jsonb_set(p, '{sections}', pg_temp.fill_vact_sections(p -> 'sections'), false)
                                            ELSE p
                                        END,
                                        '{subjectPool}',
                                        pg_temp.fill_vact_sections(p -> 'subjectPool'),
                                        false)
                                    WHEN jsonb_typeof(p -> 'sections') = 'array'
                                    THEN jsonb_set(p, '{sections}', pg_temp.fill_vact_sections(p -> 'sections'), false)
                                    ELSE p
                                END,
                                '{options}',
                                pg_temp.fill_vact_options(p -> 'options'),
                                false)
                            WHEN jsonb_typeof(p -> 'subjectPool') = 'array'
                            THEN jsonb_set(
                                CASE
                                    WHEN jsonb_typeof(p -> 'sections') = 'array'
                                    THEN jsonb_set(p, '{sections}', pg_temp.fill_vact_sections(p -> 'sections'), false)
                                    ELSE p
                                END,
                                '{subjectPool}',
                                pg_temp.fill_vact_sections(p -> 'subjectPool'),
                                false)
                            WHEN jsonb_typeof(p -> 'sections') = 'array'
                            THEN jsonb_set(p, '{sections}', pg_temp.fill_vact_sections(p -> 'sections'), false)
                            ELSE p
                        END
                    )
                ELSE p
            END
        )
        FROM jsonb_array_elements(parts_arr) AS p
    ), '[]'::jsonb)
END;
$$ LANGUAGE sql;

WITH vact_exams AS (
    SELECT e.id
    FROM exam.exam e
    LEFT JOIN catalog.catalog_item k ON k.id = e.kind_item_id
    WHERE UPPER(COALESCE(k.code, '')) = 'VACT'
       OR COALESCE(e.template_code, '') LIKE 'VACT%'
),
patched AS (
    SELECT s.exam_id,
           CASE
               WHEN jsonb_typeof(s.parts) = 'array'
               THEN pg_temp.fill_vact_parts_array(s.parts)
               WHEN jsonb_typeof(s.parts) = 'object' AND jsonb_typeof(s.parts -> 'parts') = 'array'
               THEN jsonb_set(s.parts, '{parts}', pg_temp.fill_vact_parts_array(s.parts -> 'parts'), false)
               ELSE s.parts
           END AS new_parts
    FROM exam.exam_structure s
    JOIN vact_exams ve ON ve.id = s.exam_id
)
UPDATE exam.exam_structure s
SET parts = p.new_parts,
    updated_at = now()
FROM patched p
WHERE s.exam_id = p.exam_id
  AND s.parts IS DISTINCT FROM p.new_parts;

DROP FUNCTION pg_temp.fill_vact_parts_array(jsonb);
DROP FUNCTION pg_temp.fill_vact_options(jsonb);
DROP FUNCTION pg_temp.fill_vact_sections(jsonb);
DROP FUNCTION pg_temp.fill_vact_blocks(jsonb);
