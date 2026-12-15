-- UNI-3371: hồ sơ mặc định của 9 kỳ thi còn lại; hồ sơ TSA ở V202612020131.
-- Kỳ thi tìm theo mã trong nhóm EXAM (mục có thể do quản trị tạo với id khác); hồ sơ đã có được giữ nguyên.
-- max_score trống ở H-SCA, V-SAT vì thang khác nhau theo môn, lấy từ mẫu; H-SCA chọn nhiều PARTIAL tạm theo Q-32.
INSERT INTO exam.exam_kind_profile
    (exam_item_id, scopes, template_by, timing, max_score, reference_max,
     practice_scoring, tf_scoring, mc_rule, revision)
SELECT i.id, p.scopes::text[], p.template_by, p.timing, p.max_score, p.reference_max, p.practice_scoring,
       jsonb_build_object('method', p.tf_method, 'table', p.tf_table::jsonb, 'statementPoints', NULL), p.mc_rule, 0
FROM (VALUES
    ('hsa',    '{FULL,PART,SUBJECT}', 'KIND',    'PER_PART', 150,           NULL::numeric, 'RAW',    'PER_STATEMENT', '[]',               'ALL_OR_NOTHING'),
    ('qda',    '{FULL,PART,SUBJECT}', 'KIND',    'PER_PART', 150,           NULL,          'RAW',    'PER_STATEMENT', '[]',               'ALL_OR_NOTHING'),
    ('bca',    '{FULL,PART,SUBJECT}', 'KIND',    'SHARED',   100,           NULL,          'RAW',    'PER_STATEMENT', '[]',               'ALL_OR_NOTHING'),
    ('vact',   '{FULL,PART,SUBJECT}', 'KIND',    'SHARED',   NULL::numeric, 1200,          'LINEAR', 'PER_STATEMENT', '[]',               'ALL_OR_NOTHING'),
    ('spt',    '{SUBJECT,PART}',      'SUBJECT', 'PER_PART', 10,            NULL,          'RAW',    'COUNT_TABLE',   '[0.1,0.25,0.5,1]', 'ALL_OR_NOTHING'),
    ('sp2e',   '{SUBJECT,PART}',      'SUBJECT', 'PER_PART', 10,            NULL,          'RAW',    'COUNT_TABLE',   '[0.1,0.25,0.5,1]', 'ALL_OR_NOTHING'),
    ('thptqg', '{SUBJECT,PART}',      'SUBJECT', 'PER_PART', 10,            NULL,          'RAW',    'COUNT_TABLE',   '[0.1,0.25,0.5,1]', 'ALL_OR_NOTHING'),
    ('hsca',   '{SUBJECT,PART}',      'SUBJECT', 'SHARED',   NULL,          NULL,          'RAW',    'PER_STATEMENT', '[]',               'PARTIAL'),
    ('vsat',   '{SUBJECT,PART}',      'SUBJECT', 'SHARED',   NULL,          NULL,          'RAW',    'COUNT_TABLE',   '[1,2,3,6]',        'ALL_OR_NOTHING')
) AS p(code_normalized, scopes, template_by, timing, max_score, reference_max, practice_scoring, tf_method, tf_table, mc_rule)
JOIN catalog.catalog_item i ON i.code_normalized = p.code_normalized
JOIN catalog.catalog_group g ON g.id = i.group_id AND g.code_normalized = 'exam'
ON CONFLICT (exam_item_id) DO NOTHING;
