-- UNI-1729: BCA Tiếng Anh dùng biểu mẫu ma trận như các môn BCA còn lại (TOAN, SU, LY, HOA, SINH, DIA), không khai khối lớp.
-- Giữ nguyên ma trận độ khó tham khảo cấp môn (NB 3, TH 9, VD 8, VDC 0; tổng 20 câu, byGrade rỗng, gradeEnforcement & difficultyEnforcement REFERENCE)
-- và bỏ điều kiện dòng mặc định (matrix, tagCodes) trên các dòng của môn ANH trong mẫu BCA chuẩn.
-- Bài nháp đã tạo không đổi: mở thiết lập đầy đủ nếu còn điều kiện cấp dòng.

CREATE FUNCTION pg_temp.uni1729_bca_anh_section(section jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE
               WHEN section->>'subjectCode' <> 'ANH' OR jsonb_typeof(section->'blocks') <> 'array' THEN section
               ELSE jsonb_set(
                   jsonb_set(
                       section,
                       '{blocks}',
                       (SELECT coalesce(jsonb_agg((block.value - 'matrix' - 'tagCodes') ORDER BY block.ordinality), '[]'::jsonb)
                        FROM jsonb_array_elements(section->'blocks') WITH ORDINALITY AS block(value, ordinality))
                   ),
                   '{matrix}',
                   '{"mode":"SEPARATE","unit":"COUNT","basis":"QUESTION","gradeEnforcement":"REFERENCE","difficultyEnforcement":"REFERENCE","byGrade":[],"byDifficulty":[{"code":"NB","value":3},{"code":"TH","value":9},{"code":"VD","value":8},{"code":"VDC","value":0}]}'::jsonb
               )
           END
$$;

UPDATE exam.exam_template t
SET structure = jsonb_set(
    t.structure,
    '{parts}',
    (SELECT jsonb_agg(
                CASE
                    WHEN jsonb_typeof(part.value->'sections') <> 'array'
                      OR jsonb_array_length(part.value->'sections') = 0 THEN part.value
                    ELSE jsonb_set(
                        part.value,
                        '{sections}',
                        (SELECT coalesce(jsonb_agg(pg_temp.uni1729_bca_anh_section(section.value) ORDER BY section.ordinality), '[]'::jsonb)
                         FROM jsonb_array_elements(part.value->'sections') WITH ORDINALITY AS section(value, ordinality))
                    )
                END ORDER BY part.ordinality)
     FROM jsonb_array_elements(t.structure->'parts') WITH ORDINALITY AS part(value, ordinality))
)
WHERE t.kind_code = 'BCA'
  AND t.build_mode = 'STANDARD'
  AND jsonb_typeof(t.structure->'parts') = 'array'
  AND jsonb_array_length(t.structure->'parts') > 0;

DROP FUNCTION pg_temp.uni1729_bca_anh_section(jsonb);
