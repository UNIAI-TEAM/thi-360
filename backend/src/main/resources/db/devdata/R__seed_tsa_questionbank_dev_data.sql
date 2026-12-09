-- TSA sample questions for dev, e2e and test profiles; runs after R__seed_questionbank_dev_data.sql.
-- Single-quoted SQL function bodies (no dollar-quoting or inner semicolons) keep execution compatible with both Flyway and Spring ScriptUtils.

CREATE FUNCTION pg_temp.tsa_seed_text(html text) RETURNS text LANGUAGE sql IMMUTABLE AS
'SELECT btrim(regexp_replace(regexp_replace(coalesce(html, ''''), ''<[^>]+>'', '''', ''g''), ''\s+'', '' '', ''g''))';

CREATE FUNCTION pg_temp.tsa_seed_leaf_text(body jsonb) RETURNS text LANGUAGE sql IMMUTABLE AS
'SELECT concat_ws('' '',
    (SELECT string_agg(pg_temp.tsa_seed_text(e.v->>''content''), '' '' ORDER BY e.o)
     FROM jsonb_array_elements(body->''options'') WITH ORDINALITY e(v, o)),
    (SELECT string_agg(pg_temp.tsa_seed_text(e.v->>''content''), '' '' ORDER BY e.o)
     FROM jsonb_array_elements(body->''statements'') WITH ORDINALITY e(v, o)),
    (SELECT string_agg(pg_temp.tsa_seed_text(e.v->>''content''), '' '' ORDER BY e.o)
     FROM jsonb_array_elements(body->''left'') WITH ORDINALITY e(v, o)),
    (SELECT string_agg(pg_temp.tsa_seed_text(e.v->>''content''), '' '' ORDER BY e.o)
     FROM jsonb_array_elements(body->''right'') WITH ORDINALITY e(v, o)),
    (SELECT string_agg(e.v #>> ''{}'', '' '' ORDER BY e.o)
     FROM jsonb_array_elements(body->''answers'') WITH ORDINALITY e(v, o)))';

CREATE FUNCTION pg_temp.tsa_seed_plain(content text, body jsonb) RETURNS text LANGUAGE sql IMMUTABLE AS
'SELECT btrim(regexp_replace(concat_ws('' '', nullif(pg_temp.tsa_seed_text(content), ''''),
    CASE WHEN body->>''type'' = ''QUESTION_SET'' THEN concat_ws('' '', nullif(pg_temp.tsa_seed_text(body->>''passage''), ''''),
        (SELECT string_agg(concat_ws('' '', nullif(pg_temp.tsa_seed_text(e.v->>''content''), ''''), pg_temp.tsa_seed_leaf_text(e.v->''body'')),
                           '' '' ORDER BY e.o)
         FROM jsonb_array_elements(body->''children'') WITH ORDINALITY e(v, o)))
    ELSE pg_temp.tsa_seed_leaf_text(body) END), ''\s+'', '' '', ''g''))';

CREATE FUNCTION pg_temp.tsa_seed_single() RETURNS jsonb LANGUAGE sql IMMUTABLE AS
'SELECT jsonb_build_object(''type'', ''SINGLE_CHOICE'', ''options'',
    (SELECT jsonb_agg(jsonb_build_object(''id'', chr(96 + i), ''content'', ''<p>Choice '' || i || ''</p>'', ''correct'', i = 1) ORDER BY i)
     FROM generate_series(1, 4) i))';

CREATE FUNCTION pg_temp.tsa_seed_true_false(stmt_count integer) RETURNS jsonb LANGUAGE sql IMMUTABLE AS
'SELECT jsonb_build_object(''type'', ''TRUE_FALSE'', ''scoringMethod'', ''COUNT_TABLE'',
    ''scoreTable'', CASE WHEN stmt_count = 3 THEN jsonb_build_array(0.1, 0.25, 1) ELSE jsonb_build_array(0.1, 0.25, 0.5, 1) END,
    ''statements'', (SELECT jsonb_agg(jsonb_build_object(''id'', chr(96 + i),
        ''content'', ''<p>Statement '' || i || ''</p>'', ''answer'', i % 2 = 1) ORDER BY i)
        FROM generate_series(1, stmt_count) i))';

CREATE FUNCTION pg_temp.tsa_seed_short_answer(fmt text, ans text) RETURNS jsonb LANGUAGE sql IMMUTABLE AS
'SELECT jsonb_build_object(''type'', ''SHORT_ANSWER'', ''answerFormat'', fmt, ''answers'', jsonb_build_array(ans), ''inputHint'', '''')';

CREATE FUNCTION pg_temp.tsa_seed_matching() RETURNS jsonb LANGUAGE sql IMMUTABLE AS
'SELECT jsonb_build_object(''type'', ''MATCHING'', ''reuseRight'', false,
    ''left'', (SELECT jsonb_agg(jsonb_build_object(''id'', ''l'' || i, ''content'', ''<p>Left '' || i || ''</p>'') ORDER BY i)
             FROM generate_series(1, 4) i),
    ''right'', (SELECT jsonb_agg(jsonb_build_object(''id'', ''r'' || i, ''content'', ''<p>Right '' || i || ''</p>'') ORDER BY i)
              FROM generate_series(1, 4) i),
    ''pairs'', (SELECT jsonb_agg(jsonb_build_object(''leftId'', ''l'' || i, ''rightId'', ''r'' || i, ''points'', 0.25) ORDER BY i)
              FROM generate_series(1, 4) i))';

CREATE FUNCTION pg_temp.tsa_seed_leaf_body(qtype text, fmt text, ans text, stmt_count integer) RETURNS jsonb LANGUAGE sql IMMUTABLE AS
'SELECT CASE qtype
    WHEN ''SINGLE_CHOICE'' THEN pg_temp.tsa_seed_single()
    WHEN ''TRUE_FALSE'' THEN pg_temp.tsa_seed_true_false(stmt_count)
    WHEN ''SHORT_ANSWER'' THEN pg_temp.tsa_seed_short_answer(fmt, ans)
    WHEN ''MATCHING'' THEN pg_temp.tsa_seed_matching()
END';

CREATE TEMP TABLE seed_tsa_rows (
    id uuid PRIMARY KEY,
    code text NOT NULL,
    type text NOT NULL,
    subject_id uuid NOT NULL,
    grade_id uuid NOT NULL,
    level_id uuid NOT NULL,
    knowledge_id uuid,
    points numeric(8,4) NOT NULL,
    content text NOT NULL,
    body jsonb NOT NULL,
    parent_id uuid,
    position integer
) ON COMMIT DROP;

CREATE TEMP TABLE seed_tsa_set_spec (
    root_id uuid PRIMARY KEY,
    code text NOT NULL,
    subject_code text NOT NULL,
    grade_code text NOT NULL,
    level_code text NOT NULL,
    knowledge_code text NOT NULL,
    content text NOT NULL,
    passage text NOT NULL,
    expected_children integer NOT NULL
) ON COMMIT DROP;

CREATE TEMP TABLE seed_tsa_child_spec (
    root_id uuid NOT NULL,
    position integer NOT NULL,
    type text NOT NULL,
    grade_code text NOT NULL,
    level_code text NOT NULL,
    knowledge_code text NOT NULL,
    answer_format text,
    answer_value text,
    tf_statements integer,
    PRIMARY KEY (root_id, position)
) ON COMMIT DROP;

CREATE TEMP TABLE seed_tsa_blocked_sets (id uuid PRIMARY KEY) ON COMMIT DROP;
CREATE TEMP TABLE seed_tsa_inserted_roots (id uuid PRIMARY KEY, subject_id uuid NOT NULL) ON COMMIT DROP;
CREATE TEMP TABLE seed_tsa_inserted_children (id uuid PRIMARY KEY) ON COMMIT DROP;

-- TOAN MATCHING (positions 26 and 38 of Appendix A, and TSA_SUBJECT_TOAN drag-and-drop block).
INSERT INTO seed_tsa_rows
SELECT md5('thi360-tsa-seed-' || spec.code_tag || '-' || n)::uuid,
       'SEED-TSA-TOAN-MATCH-' || spec.code_tag || '-' || lpad(n::text, 3, '0'),
       'MATCHING', subject.id, grade.id, level.id, kn.id, 1,
       '<p>TSA TOAN matching ' || spec.code_tag || ' ' || n || '</p>',
       pg_temp.tsa_seed_matching(),
       NULL, NULL
FROM (VALUES ('P26', 'TH', '2D1'), ('P38', 'VDC', 'TOAN12-152')) AS spec(code_tag, level_code, knowledge_code)
JOIN catalog.catalog_item subject ON subject.group_id = '00000000-0000-7000-8100-000000000002' AND subject.code_normalized = 'toan' AND subject.status = 1
JOIN catalog.catalog_item grade ON grade.group_id = '00000000-0000-7000-8100-000000000003' AND grade.code_normalized = 'g12' AND grade.status = 1
JOIN catalog.catalog_item level ON level.group_id = '00000000-0000-7000-8100-000000000004' AND level.code_normalized = lower(spec.level_code) AND level.status = 1
LEFT JOIN catalog.catalog_item kn ON kn.group_id = '00000000-0000-7000-8100-000000000009' AND kn.code_normalized = lower(spec.knowledge_code) AND kn.status = 1
CROSS JOIN generate_series(1, 3) n;

-- VAN reading sets (3 distinct 10-child sets matching reading-positions.json and VAN12-13283..85).
-- v2 IDs avoid colliding with legacy retired v1 sets (UNI-3111) so historical attempt_item rows stay intact.
WITH van_sets(n, branch_code, tf_statements) AS (
    VALUES (1, 'VAN12-13283', 4), (2, 'VAN12-13284', 3), (3, 'VAN12-13285', 4)
)
INSERT INTO seed_tsa_set_spec
SELECT md5('thi360-tsa-seed-van-v2-' || n)::uuid,
       'SEED-TSA-VAN-READ-' || lpad(n::text, 3, '0'),
       'VAN', 'G12', 'TH', branch_code,
       '<p>TSA VAN reading set ' || n || '</p>',
       '<p>TSA VAN reading passage ' || n || '</p>',
       10
FROM van_sets;

WITH van_sets(n, branch_code, tf_statements) AS (
    VALUES (1, 'VAN12-13283', 4), (2, 'VAN12-13284', 3), (3, 'VAN12-13285', 4)
), van_positions(pos, qtype, level_code) AS (
    VALUES
        (0, 'SINGLE_CHOICE', 'TH'),
        (1, 'SINGLE_CHOICE', 'NB'),
        (2, 'TRUE_FALSE',    'TH'),
        (3, 'SINGLE_CHOICE', 'NB'),
        (4, 'SINGLE_CHOICE', 'TH'),
        (5, 'SINGLE_CHOICE', 'VD'),
        (6, 'SINGLE_CHOICE', 'VD'),
        (7, 'TRUE_FALSE',    'VD'),
        (8, 'SINGLE_CHOICE', 'TH'),
        (9, 'SHORT_ANSWER',  'VD')
)
INSERT INTO seed_tsa_child_spec
SELECT md5('thi360-tsa-seed-van-v2-' || s.n)::uuid,
       p.pos, p.qtype, 'G12', p.level_code, s.branch_code, NULL,
       CASE WHEN p.qtype = 'SHORT_ANSWER' THEN '42' ELSE NULL END,
       CASE WHEN p.qtype = 'TRUE_FALSE' THEN s.tf_statements ELSE NULL END
FROM van_sets s
CROSS JOIN van_positions p;

-- Science clusters (LY 5+5+4=14; HOA 4+4+5=13; SINH 4+4+5=13) matching Appendix B, TSA unit shapes, and >=1 numeric SHORT_ANSWER per set.
-- Sets whose children changed in UNI-3111 (ly-1..3, hoa-2, sinh-1, sinh-3) use v2 IDs so legacy retired sets keep their IDs/versions.
INSERT INTO seed_tsa_set_spec (root_id, code, subject_code, grade_code, level_code, knowledge_code, content, passage, expected_children)
VALUES
    (md5('thi360-tsa-seed-ly-v2-1')::uuid,   'SEED-TSA-LY-SET-001',   'LY',   'G10', 'NB', 'LY10-3994',   '<p>TSA LY set 1</p>',   '<p>TSA LY passage 1</p>',   5),
    (md5('thi360-tsa-seed-ly-v2-2')::uuid,   'SEED-TSA-LY-SET-002',   'LY',   'G11', 'TH', 'LY11-2342',   '<p>TSA LY set 2</p>',   '<p>TSA LY passage 2</p>',   5),
    (md5('thi360-tsa-seed-ly-v2-3')::uuid,   'SEED-TSA-LY-SET-003',   'LY',   'G12', 'NB', 'LY12-834',    '<p>TSA LY set 3</p>',   '<p>TSA LY passage 3</p>',   4),
    (md5('thi360-tsa-seed-hoa-1')::uuid,     'SEED-TSA-HOA-SET-001',  'HOA',  'G10', 'NB', 'HOA10-12911', '<p>TSA HOA set 1</p>',  '<p>TSA HOA passage 1</p>',  4),
    (md5('thi360-tsa-seed-hoa-v2-2')::uuid,  'SEED-TSA-HOA-SET-002',  'HOA',  'G11', 'NB', 'HOA11-2496',  '<p>TSA HOA set 2</p>',  '<p>TSA HOA passage 2</p>',  4),
    (md5('thi360-tsa-seed-hoa-3')::uuid,     'SEED-TSA-HOA-SET-003',  'HOA',  'G12', 'VD', 'HOA12-943',   '<p>TSA HOA set 3</p>',  '<p>TSA HOA passage 3</p>',  5),
    (md5('thi360-tsa-seed-sinh-v2-1')::uuid, 'SEED-TSA-SINH-SET-001', 'SINH', 'G10', 'NB', 'SINH10-4223', '<p>TSA SINH set 1</p>', '<p>TSA SINH passage 1</p>', 4),
    (md5('thi360-tsa-seed-sinh-2')::uuid,    'SEED-TSA-SINH-SET-002', 'SINH', 'G11', 'TH', 'SINH11-12819','<p>TSA SINH set 2</p>', '<p>TSA SINH passage 2</p>', 4),
    (md5('thi360-tsa-seed-sinh-v2-3')::uuid, 'SEED-TSA-SINH-SET-003', 'SINH', 'G12', 'TH', 'SINH12-1164', '<p>TSA SINH set 3</p>', '<p>TSA SINH passage 3</p>', 5);

INSERT INTO seed_tsa_child_spec (root_id, position, type, grade_code, level_code, knowledge_code, answer_format, answer_value, tf_statements)
VALUES
    (md5('thi360-tsa-seed-ly-v2-1')::uuid,   0, 'SHORT_ANSWER',  'G10', 'NB', 'LY10-3994',   'INTEGER',  '42',  NULL),
    (md5('thi360-tsa-seed-ly-v2-1')::uuid,   1, 'SINGLE_CHOICE', 'G10', 'TH', 'LY10-3994',   NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-ly-v2-1')::uuid,   2, 'TRUE_FALSE',    'G10', 'TH', 'LY10-4040',   NULL,       NULL,  4),
    (md5('thi360-tsa-seed-ly-v2-1')::uuid,   3, 'SINGLE_CHOICE', 'G10', 'VD', 'LY10-4086',   NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-ly-v2-1')::uuid,   4, 'SINGLE_CHOICE', 'G10', 'VD', 'LY10-4104',   NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-ly-v2-2')::uuid,   0, 'SHORT_ANSWER',  'G11', 'TH', 'LY11-2342',   'DECIMAL',  '1.5', NULL),
    (md5('thi360-tsa-seed-ly-v2-2')::uuid,   1, 'TRUE_FALSE',    'G11', 'NB', 'LY11-2381',   NULL,       NULL,  3),
    (md5('thi360-tsa-seed-ly-v2-2')::uuid,   2, 'SINGLE_CHOICE', 'G11', 'VD', 'LY11-2413',   NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-ly-v2-2')::uuid,   3, 'SINGLE_CHOICE', 'G11', 'TH', 'LY11-2449',   NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-ly-v2-2')::uuid,   4, 'TRUE_FALSE',    'G11', 'VD', 'LY11-2449',   NULL,       NULL,  4),
    (md5('thi360-tsa-seed-ly-v2-3')::uuid,   0, 'SHORT_ANSWER',  'G12', 'NB', 'LY12-834',    'FRACTION', '3/4', NULL),
    (md5('thi360-tsa-seed-ly-v2-3')::uuid,   1, 'SINGLE_CHOICE', 'G12', 'VD', 'LY12-851',    NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-ly-v2-3')::uuid,   2, 'SINGLE_CHOICE', 'G12', 'VD', 'LY12-868',    NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-ly-v2-3')::uuid,   3, 'TRUE_FALSE',    'G12', 'TH', 'LY12-895',    NULL,       NULL,  3),

    (md5('thi360-tsa-seed-hoa-1')::uuid,     0, 'SHORT_ANSWER',  'G10', 'NB', 'HOA10-12911', 'INTEGER',  '42',  NULL),
    (md5('thi360-tsa-seed-hoa-1')::uuid,     1, 'SINGLE_CHOICE', 'G10', 'TH', 'HOA10-12959', NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-hoa-1')::uuid,     2, 'TRUE_FALSE',    'G10', 'VD', 'HOA10-12965', NULL,       NULL,  4),
    (md5('thi360-tsa-seed-hoa-1')::uuid,     3, 'SINGLE_CHOICE', 'G11', 'TH', 'HOA11-2483',  NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-hoa-v2-2')::uuid,  0, 'SHORT_ANSWER',  'G11', 'NB', 'HOA11-2496',  'DECIMAL',  '1.5', NULL),
    (md5('thi360-tsa-seed-hoa-v2-2')::uuid,  1, 'SINGLE_CHOICE', 'G11', 'TH', 'HOA11-2534',  NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-hoa-v2-2')::uuid,  2, 'TRUE_FALSE',    'G11', 'VD', 'HOA11-2576',  NULL,       NULL,  3),
    (md5('thi360-tsa-seed-hoa-v2-2')::uuid,  3, 'SINGLE_CHOICE', 'G11', 'TH', 'HOA11-2595',  NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-hoa-3')::uuid,     0, 'SHORT_ANSWER',  'G12', 'VD', 'HOA12-943',   'FRACTION', '3/4', NULL),
    (md5('thi360-tsa-seed-hoa-3')::uuid,     1, 'SINGLE_CHOICE', 'G12', 'NB', 'HOA12-961',   NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-hoa-3')::uuid,     2, 'SINGLE_CHOICE', 'G12', 'TH', 'HOA12-980',   NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-hoa-3')::uuid,     3, 'TRUE_FALSE',    'G12', 'VD', 'HOA12-1024',  NULL,       NULL,  4),
    (md5('thi360-tsa-seed-hoa-3')::uuid,     4, 'SINGLE_CHOICE', 'G12', 'TH', 'HOA12-1040',  NULL,       NULL,  NULL),

    (md5('thi360-tsa-seed-sinh-v2-1')::uuid, 0, 'SHORT_ANSWER',  'G10', 'NB', 'SINH10-4223', 'INTEGER',  '42',  NULL),
    (md5('thi360-tsa-seed-sinh-v2-1')::uuid, 1, 'SINGLE_CHOICE', 'G10', 'TH', 'SINH10-4237', NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-sinh-v2-1')::uuid, 2, 'TRUE_FALSE',    'G10', 'VD', 'SINH10-4256', NULL,       NULL,  4),
    (md5('thi360-tsa-seed-sinh-v2-1')::uuid, 3, 'SINGLE_CHOICE', 'G11', 'TH', 'SINH11-12819',NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-sinh-2')::uuid,    0, 'SHORT_ANSWER',  'G11', 'TH', 'SINH11-12819','DECIMAL',  '1.5', NULL),
    (md5('thi360-tsa-seed-sinh-2')::uuid,    1, 'TRUE_FALSE',    'G11', 'NB', 'SINH11-12866',NULL,       NULL,  3),
    (md5('thi360-tsa-seed-sinh-2')::uuid,    2, 'SINGLE_CHOICE', 'G12', 'NB', 'SINH12-1144', NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-sinh-2')::uuid,    3, 'SINGLE_CHOICE', 'G12', 'TH', 'SINH12-1144', NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-sinh-v2-3')::uuid, 0, 'SHORT_ANSWER',  'G12', 'TH', 'SINH12-1164', 'FRACTION', '3/4', NULL),
    (md5('thi360-tsa-seed-sinh-v2-3')::uuid, 1, 'SINGLE_CHOICE', 'G12', 'VD', 'SINH12-1164', NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-sinh-v2-3')::uuid, 2, 'SINGLE_CHOICE', 'G12', 'VD', 'SINH12-1197', NULL,       NULL,  NULL),
    (md5('thi360-tsa-seed-sinh-v2-3')::uuid, 3, 'TRUE_FALSE',    'G12', 'TH', 'SINH12-1203', NULL,       NULL,  4),
    (md5('thi360-tsa-seed-sinh-v2-3')::uuid, 4, 'SINGLE_CHOICE', 'G12', 'VD', 'SINH12-1225', NULL,       NULL,  NULL);

-- Assemble whole sets only when required subject, grade and level catalog items resolve; link knowledge nodes when present.
WITH resolved_sets AS (
    SELECT s.*, subj.id AS subject_id, gr.id AS grade_id, lv.id AS level_id, kn.id AS knowledge_id
    FROM seed_tsa_set_spec s
    JOIN catalog.catalog_item subj ON subj.group_id = '00000000-0000-7000-8100-000000000002' AND subj.code_normalized = lower(s.subject_code) AND subj.status = 1
    JOIN catalog.catalog_item gr ON gr.group_id = '00000000-0000-7000-8100-000000000003' AND gr.code_normalized = lower(s.grade_code) AND gr.status = 1
    JOIN catalog.catalog_item lv ON lv.group_id = '00000000-0000-7000-8100-000000000004' AND lv.code_normalized = lower(s.level_code) AND lv.status = 1
    LEFT JOIN catalog.catalog_item kn ON kn.group_id = '00000000-0000-7000-8100-000000000009' AND kn.code_normalized = lower(s.knowledge_code) AND kn.status = 1
), resolved_children AS (
    SELECT rs.root_id, rs.code AS root_code, rs.subject_id,
           md5('thi360-tsa-seed-child-' || rs.root_id::text || '-' || c.position)::uuid AS child_id,
           rs.code || '-' || c.position AS child_code,
           c.position, c.type,
           gr.id AS grade_id, lv.id AS level_id, kn.id AS knowledge_id,
           '<p>' || rs.code || ' child ' || (c.position + 1) || '</p>' AS content,
           pg_temp.tsa_seed_leaf_body(c.type, c.answer_format, c.answer_value, c.tf_statements) AS body
    FROM resolved_sets rs
    JOIN seed_tsa_child_spec c ON c.root_id = rs.root_id
    JOIN catalog.catalog_item gr ON gr.group_id = '00000000-0000-7000-8100-000000000003' AND gr.code_normalized = lower(c.grade_code) AND gr.status = 1
    JOIN catalog.catalog_item lv ON lv.group_id = '00000000-0000-7000-8100-000000000004' AND lv.code_normalized = lower(c.level_code) AND lv.status = 1
    LEFT JOIN catalog.catalog_item kn ON kn.group_id = '00000000-0000-7000-8100-000000000009' AND kn.code_normalized = lower(c.knowledge_code) AND kn.status = 1
), complete_roots AS (
    SELECT rs.root_id AS id, rs.code, 'QUESTION_SET'::text AS type,
           rs.subject_id, rs.grade_id, rs.level_id, rs.knowledge_id,
           rs.expected_children::numeric(8,4) AS points, rs.content,
           jsonb_build_object('type', 'QUESTION_SET', 'passage', rs.passage, 'children',
               jsonb_agg(jsonb_build_object(
                   'id', rc.child_id,
                   'type', rc.type,
                   'content', rc.content,
                   'body', rc.body,
                   'points', 1,
                   'gradeItemId', rc.grade_id,
                   'levelItemId', rc.level_id,
                   'knowledgeItemIds', CASE WHEN rc.knowledge_id IS NULL THEN '[]'::jsonb
                                            ELSE jsonb_build_array(rc.knowledge_id) END) ORDER BY rc.position)) AS body,
           NULL::uuid AS parent_id, NULL::integer AS position
    FROM resolved_sets rs
    JOIN resolved_children rc ON rc.root_id = rs.root_id
    GROUP BY rs.root_id, rs.code, rs.subject_id, rs.grade_id, rs.level_id, rs.knowledge_id,
             rs.expected_children, rs.content, rs.passage
    HAVING count(*) = rs.expected_children
)
INSERT INTO seed_tsa_rows
SELECT * FROM complete_roots
UNION ALL
SELECT rc.child_id, rc.child_code, rc.type, rc.subject_id, rc.grade_id, rc.level_id, rc.knowledge_id,
       1, rc.content, rc.body, rc.root_id, rc.position
FROM resolved_children rc
WHERE EXISTS (SELECT 1 FROM complete_roots cr WHERE cr.id = rc.root_id);

-- Skip an entire set if its root or any child id/code is already occupied.
INSERT INTO seed_tsa_blocked_sets (id)
SELECT DISTINCT s.root_id
FROM seed_tsa_set_spec s
WHERE EXISTS (SELECT 1 FROM questionbank.question q WHERE q.id = s.root_id OR q.code = s.code)
   OR EXISTS (
       SELECT 1
       FROM seed_tsa_child_spec c
       JOIN questionbank.question q
         ON q.id = md5('thi360-tsa-seed-child-' || s.root_id::text || '-' || c.position)::uuid
         OR q.code = s.code || '-' || c.position
       WHERE c.root_id = s.root_id
   );

WITH prepared_roots AS (
    SELECT r.*, pg_temp.tsa_seed_plain(r.content, r.body) AS plain
    FROM seed_tsa_rows r
    WHERE r.parent_id IS NULL
      AND NOT EXISTS (SELECT 1 FROM seed_tsa_blocked_sets b WHERE b.id = r.id)
), inserted AS (
    INSERT INTO questionbank.question
        (id, code, type, status, parent_id, position, subject_item_id, grade_item_id,
         level_item_id, points, current_version_no, working_version_no,
         content_text, search_text)
    SELECT id, code, type, 'READY', NULL, NULL, subject_id, grade_id, level_id,
           points, 1, NULL, plain, lower(code || ' ' || plain)
    FROM prepared_roots
    ON CONFLICT DO NOTHING RETURNING id, subject_item_id
)
INSERT INTO seed_tsa_inserted_roots (id, subject_id)
SELECT id, subject_item_id FROM inserted;

INSERT INTO questionbank.question_source_revision (subject_item_id, revision)
SELECT subject_id, count(*) FROM seed_tsa_inserted_roots GROUP BY subject_id
ON CONFLICT (subject_item_id) DO UPDATE
SET revision = questionbank.question_source_revision.revision + EXCLUDED.revision;

WITH prepared_children AS (
    SELECT r.*, pg_temp.tsa_seed_plain(r.content, r.body) AS plain
    FROM seed_tsa_rows r
    WHERE r.parent_id IS NOT NULL
      AND EXISTS (SELECT 1 FROM seed_tsa_inserted_roots ir WHERE ir.id = r.parent_id)
), inserted AS (
    INSERT INTO questionbank.question
        (id, code, type, status, parent_id, position, subject_item_id, grade_item_id,
         level_item_id, points, current_version_no, working_version_no,
         content_text, search_text)
    SELECT id, code, type, 'READY', parent_id, position, subject_id, grade_id, level_id,
           points, 1, NULL, plain, lower(code || ' ' || plain)
    FROM prepared_children
    ON CONFLICT DO NOTHING RETURNING id
)
INSERT INTO seed_tsa_inserted_children (id)
SELECT id FROM inserted;

INSERT INTO questionbank.question_knowledge (question_id, knowledge_item_id, is_primary)
SELECT r.id, r.knowledge_id, true
FROM seed_tsa_rows r
WHERE r.knowledge_id IS NOT NULL
  AND (EXISTS (SELECT 1 FROM seed_tsa_inserted_roots ir WHERE ir.id = r.id)
       OR EXISTS (SELECT 1 FROM seed_tsa_inserted_children ic WHERE ic.id = r.id))
ON CONFLICT DO NOTHING;

INSERT INTO questionbank.question_version (question_id, version_no, snapshot, ready_at)
SELECT r.id, 1,
       jsonb_build_object(
           'subjectItemId', r.subject_id,
           'gradeItemId', r.grade_id,
           'levelItemId', r.level_id,
           'competencyItemId', NULL,
           'points', r.points,
           'knowledge', CASE WHEN r.knowledge_id IS NULL THEN '[]'::jsonb
                             ELSE jsonb_build_array(jsonb_build_object('itemId', r.knowledge_id, 'primary', true)) END,
           'tagItemIds', '[]'::jsonb,
           'content', r.content,
           'solution', NULL,
           'commonMistakes', '[]'::jsonb,
           'attachmentIds', '[]'::jsonb,
           'body', r.body
       ),
       now()
FROM seed_tsa_rows r
WHERE EXISTS (SELECT 1 FROM seed_tsa_inserted_roots ir WHERE ir.id = r.id)
   OR EXISTS (SELECT 1 FROM seed_tsa_inserted_children ic WHERE ic.id = r.id)
ON CONFLICT DO NOTHING;

DROP TABLE seed_tsa_rows, seed_tsa_set_spec, seed_tsa_child_spec, seed_tsa_blocked_sets,
    seed_tsa_inserted_roots, seed_tsa_inserted_children;

DROP FUNCTION pg_temp.tsa_seed_plain(text, jsonb), pg_temp.tsa_seed_leaf_text(jsonb), pg_temp.tsa_seed_text(text),
    pg_temp.tsa_seed_leaf_body(text, text, text, integer), pg_temp.tsa_seed_single(),
    pg_temp.tsa_seed_true_false(integer), pg_temp.tsa_seed_short_answer(text, text), pg_temp.tsa_seed_matching();
