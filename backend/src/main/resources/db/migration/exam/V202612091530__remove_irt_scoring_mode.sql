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
