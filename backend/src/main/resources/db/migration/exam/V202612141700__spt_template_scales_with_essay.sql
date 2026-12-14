UPDATE exam.exam_template AS t
SET max_score = v.max_score,
    summary = v.summary,
    structure = CASE
        WHEN v.part_index IS NOT NULL
             AND jsonb_typeof(t.structure #> ARRAY['parts', v.part_index::text, 'maxPoints']) = 'number'
        THEN jsonb_set(
                t.structure,
                ARRAY['parts', v.part_index::text, 'maxPoints'],
                to_jsonb(v.part_max_points),
                false
             )
        ELSE t.structure
    END
FROM (VALUES
    ('SPT_MATH_2025',             10::numeric, 2,         4::numeric, '25 câu, thang 10 điểm (điểm tự luận tạm tính).'),
    ('SPT_LY_2025',                9::numeric, 2,         3::numeric, '21 câu, thang 9 điểm (điểm tự luận tạm tính).'),
    ('SPT_HOA_2025',               9::numeric, 2,         2::numeric, '27 câu, thang 9 điểm (điểm tự luận tạm tính).'),
    ('SPT_SINH_2025',             10::numeric, 2,         4::numeric, '22 câu, thang 10 điểm (điểm tự luận tạm tính).'),
    ('SPT_SU_2025',               10::numeric, 1,         5::numeric, '25 câu, thang 10 điểm (điểm tự luận tạm tính).'),
    ('SPT_DIA_2025',               8::numeric, 2,         2::numeric, '20 câu, thang 8 điểm (điểm tự luận tạm tính).'),
    ('SPT_ECON_LAW_2025',          9::numeric, 1,         5::numeric, '21 câu, thang 9 điểm (điểm tự luận tạm tính).'),
    ('SPT_TECH_INDUSTRY_2025',     9::numeric, 2,         3::numeric, '24 câu, thang 9 điểm (điểm tự luận tạm tính).'),
    ('SPT_TECH_AGRICULTURE_2025',  9::numeric, 2,         3::numeric, '24 câu, thang 9 điểm (điểm tự luận tạm tính).'),
    ('SPT_VAN_2025',               5::numeric, NULL::int, NULL::numeric, '12 câu, thang 5 điểm (điểm tự luận tạm tính).'),
    ('SPT_ANH_2025',               9::numeric, 2,         2::numeric, '33 câu, thang 9 điểm (điểm tự luận tạm tính).'),
    ('SPT_INFORMATICS_2025',      10::numeric, 1,         5::numeric, '25 câu, thang 10 điểm (điểm tự luận tạm tính).')
) AS v(code, max_score, part_index, part_max_points, summary)
WHERE t.code = v.code
  AND t.kind_code = 'SPT'
  AND t.build_mode = 'STANDARD';
