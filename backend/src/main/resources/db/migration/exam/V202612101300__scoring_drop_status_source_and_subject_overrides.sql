-- UNI-3061 (BA 1744 vòng 4): bỏ trạng thái dữ liệu (status) và nguồn/ghi chú (source); thiết lập điểm theo môn.
-- Chưa có production (dữ liệu thử): ghi đè/track cấp phần chưa gắn môn ở phần có môn bị xóa, không tách sang từng môn.

ALTER TABLE exam.scoring_rule_template
    DROP COLUMN IF EXISTS status,
    DROP COLUMN IF EXISTS source;

ALTER TABLE exam.exam_kind_scoring_default
    DROP COLUMN IF EXISTS status,
    DROP COLUMN IF EXISTS source;

-- Phần (theo id) có ít nhất một nhóm câu gắn môn: sections, subjectPool hoặc sections của options.
CREATE FUNCTION pg_temp.subject_part_ids(parts_raw jsonb) RETURNS text[] LANGUAGE sql IMMUTABLE AS $$
    SELECT COALESCE(array_agg(p ->> 'id'), ARRAY[]::text[])
    FROM jsonb_array_elements(CASE
            WHEN jsonb_typeof(parts_raw) = 'array' THEN parts_raw
            WHEN jsonb_typeof(parts_raw -> 'parts') = 'array' THEN parts_raw -> 'parts'
            ELSE '[]'::jsonb END) p
    WHERE jsonb_path_exists(p, '$.sections[*].subjectCode ? (@ != "")')
       OR jsonb_path_exists(p, '$.subjectPool[*].subjectCode ? (@ != "")')
       OR jsonb_path_exists(p, '$.options[*].sections[*].subjectCode ? (@ != "")');
$$;

CREATE FUNCTION pg_temp.clean_list(items jsonb, subject_parts text[]) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$
    SELECT COALESCE(jsonb_agg(i - 'status' - 'source'), '[]'::jsonb)
    FROM jsonb_array_elements(items) i
    WHERE NOT (COALESCE(i ->> 'scope', 'PART') = 'PART'
               AND COALESCE(btrim(i ->> 'subjectCode'), '') = ''
               AND COALESCE((i ->> 'partId') = ANY (subject_parts), false));
$$;

CREATE FUNCTION pg_temp.clean_sheet(sheet jsonb, subject_parts text[]) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE WHEN jsonb_typeof(sheet) <> 'object' THEN sheet ELSE
        sheet
        || CASE WHEN jsonb_typeof(sheet -> 'overrides') = 'array'
                THEN jsonb_build_object('overrides', pg_temp.clean_list(sheet -> 'overrides', subject_parts))
                ELSE '{}'::jsonb END
        || CASE WHEN jsonb_typeof(sheet -> 'tracks') = 'array'
                THEN jsonb_build_object('tracks', pg_temp.clean_list(sheet -> 'tracks', subject_parts))
                ELSE '{}'::jsonb END
    END;
$$;

UPDATE exam.exam_scoring x
SET sheet = pg_temp.clean_sheet(x.sheet, pg_temp.subject_part_ids(s.parts)), updated_at = now()
FROM exam.exam_structure s
WHERE s.exam_id = x.exam_id;

UPDATE exam.exam_scoring x
SET sheet = pg_temp.clean_sheet(x.sheet, ARRAY[]::text[]), updated_at = now()
WHERE NOT EXISTS (SELECT 1 FROM exam.exam_structure s WHERE s.exam_id = x.exam_id);

-- Bản chụp phiên bản: bỏ labels, gỡ status/source (giữ nguyên rules đã đóng băng).
UPDATE exam.exam_version v
SET config = jsonb_set(v.config, '{scoring}',
        CASE WHEN jsonb_typeof(v.config -> 'scoring' -> 'sheet') = 'object'
             THEN jsonb_set((v.config -> 'scoring') - 'labels', '{sheet}',
                            pg_temp.clean_sheet(v.config -> 'scoring' -> 'sheet', ARRAY[]::text[]))
             ELSE (v.config -> 'scoring') - 'labels' END)
WHERE jsonb_typeof(v.config -> 'scoring') = 'object';
