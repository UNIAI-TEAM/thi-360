-- UNI-3061 (BA 1744 vòng 4):
-- 1) Bỏ trường trạng thái dữ liệu (status) và nguồn/ghi chú (source) khỏi mẫu quy tắc, mặc định loại đề, biểu điểm và bản chụp.
-- 2) Chuyển ghi đè cấp phần chưa gắn môn (scope = PART, subjectCode NULL) sang ghi đè theo từng môn trong phần đó.

ALTER TABLE exam.scoring_rule_template
    DROP COLUMN IF EXISTS status,
    DROP COLUMN IF EXISTS source;

ALTER TABLE exam.exam_kind_scoring_default
    DROP COLUMN IF EXISTS status,
    DROP COLUMN IF EXISTS source;

CREATE OR REPLACE FUNCTION pg_temp.strip_override_meta(ov jsonb) RETURNS jsonb AS $$
BEGIN
    IF ov IS NULL OR jsonb_typeof(ov) <> 'object' THEN
        RETURN ov;
    END IF;
    RETURN ov - 'status' - 'source';
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.part_subjects_info(parts_raw jsonb, target_part_id text)
RETURNS TABLE(subject_code text, subject_questions integer, part_required integer) AS $$
DECLARE
    parts_arr jsonb;
    p jsonb;
    req integer;
BEGIN
    IF parts_raw IS NULL OR target_part_id IS NULL THEN
        RETURN;
    END IF;
    parts_arr := CASE
        WHEN jsonb_typeof(parts_raw) = 'array' THEN parts_raw
        WHEN jsonb_typeof(parts_raw -> 'parts') = 'array' THEN parts_raw -> 'parts'
        ELSE '[]'::jsonb
    END;

    SELECT elem INTO p
    FROM jsonb_array_elements(parts_arr) AS elem
    WHERE elem ->> 'id' = target_part_id
    LIMIT 1;

    IF p IS NULL THEN
        RETURN;
    END IF;

    req := COALESCE(
        NULLIF(p ->> 'questionCountRequired', '')::integer,
        NULLIF(p ->> 'questionCount', '')::integer
    );

    RETURN QUERY
    WITH all_sections AS (
        SELECT s, 1 AS src_ord, ord
        FROM jsonb_array_elements(COALESCE(p -> 'sections', '[]'::jsonb)) WITH ORDINALITY AS t(s, ord)
        UNION ALL
        SELECT s, 2 AS src_ord, ord
        FROM jsonb_array_elements(COALESCE(p -> 'subjectPool', '[]'::jsonb)) WITH ORDINALITY AS t(s, ord)
        UNION ALL
        SELECT s, 3 AS src_ord, (opt_ord * 1000 + sec_ord) AS ord
        FROM jsonb_array_elements(COALESCE(p -> 'options', '[]'::jsonb)) WITH ORDINALITY AS o(opt, opt_ord)
        CROSS JOIN LATERAL jsonb_array_elements(COALESCE(opt -> 'sections', '[]'::jsonb)) WITH ORDINALITY AS t(s, sec_ord)
    ),
    grouped AS (
        SELECT btrim(s ->> 'subjectCode') AS sc,
               SUM(COALESCE(NULLIF(s ->> 'questionCount', '')::integer, 0))::integer AS q_cnt,
               MIN(src_ord * 100000 + ord) AS first_ord
        FROM all_sections
        WHERE s ? 'subjectCode' AND btrim(COALESCE(s ->> 'subjectCode', '')) <> ''
        GROUP BY btrim(s ->> 'subjectCode')
    )
    SELECT g.sc, g.q_cnt, req
    FROM grouped g
    ORDER BY g.first_ord;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.migrate_scoring_sheet(sheet jsonb, parts_raw jsonb) RETURNS jsonb AS $$
DECLARE
    out_s jsonb := sheet;
    ov jsonb;
    cleaned jsonb;
    expanded_ov jsonb;
    new_overrides jsonb := '[]'::jsonb;
    seen_keys text[] := ARRAY[]::text[];
    existing_specific text[] := ARRAY[]::text[];
    ov_key text;
    sc_rec record;
    has_subjects boolean;
    pt_val numeric;
    scaled_pt numeric;
    tr jsonb;
    new_tracks jsonb := '[]'::jsonb;
    seen_tracks text[] := ARRAY[]::text[];
    tr_key text;
BEGIN
    IF out_s IS NULL OR jsonb_typeof(out_s) <> 'object' THEN
        RETURN out_s;
    END IF;

    IF jsonb_typeof(out_s -> 'overrides') = 'array' THEN
        -- Ghi nhận trước các ghi đè đã gắn rõ (partId, subjectCode, questionType) để không bị ghi đè rộng chèn trùng.
        FOR ov IN SELECT elem FROM jsonb_array_elements(out_s -> 'overrides') AS elem LOOP
            IF ov ->> 'scope' = 'PART'
               AND NULLIF(btrim(COALESCE(ov ->> 'subjectCode', '')), '') IS NOT NULL THEN
                existing_specific := array_append(
                    existing_specific,
                    COALESCE(ov ->> 'partId', '') || '|' || btrim(ov ->> 'subjectCode') || '|' || COALESCE(ov ->> 'questionType', '')
                );
            END IF;
        END LOOP;

        FOR ov IN SELECT elem FROM jsonb_array_elements(out_s -> 'overrides') AS elem LOOP
            cleaned := pg_temp.strip_override_meta(ov);
            IF cleaned ->> 'scope' = 'PART'
               AND NULLIF(btrim(COALESCE(cleaned ->> 'subjectCode', '')), '') IS NULL
               AND NULLIF(btrim(COALESCE(cleaned ->> 'partId', '')), '') IS NOT NULL THEN
                has_subjects := false;
                FOR sc_rec IN SELECT * FROM pg_temp.part_subjects_info(parts_raw, cleaned ->> 'partId') LOOP
                    has_subjects := true;
                    ov_key := 'PART|' || (cleaned ->> 'partId') || '|' || sc_rec.subject_code || '|' || COALESCE(cleaned ->> 'questionType', '');
                    IF NOT (
                        (cleaned ->> 'partId') || '|' || sc_rec.subject_code || '|' || COALESCE(cleaned ->> 'questionType', '') = ANY(existing_specific)
                        OR ov_key = ANY(seen_keys)
                    ) THEN
                        expanded_ov := jsonb_set(cleaned, '{subjectCode}', to_jsonb(sc_rec.subject_code), true);
                        IF expanded_ov ->> 'inputMode' = 'PART_TOTAL'
                           AND jsonb_typeof(expanded_ov -> 'partTotal') = 'number'
                           AND sc_rec.part_required IS NOT NULL AND sc_rec.part_required > 0
                           AND sc_rec.subject_questions IS NOT NULL AND sc_rec.subject_questions > 0
                           AND sc_rec.subject_questions <> sc_rec.part_required THEN
                            pt_val := (expanded_ov ->> 'partTotal')::numeric;
                            scaled_pt := round(pt_val * sc_rec.subject_questions / sc_rec.part_required, 4);
                            expanded_ov := jsonb_set(expanded_ov, '{partTotal}', to_jsonb(scaled_pt), true);
                        END IF;
                        seen_keys := array_append(seen_keys, ov_key);
                        new_overrides := new_overrides || jsonb_build_array(expanded_ov);
                    END IF;
                END LOOP;
                IF NOT has_subjects THEN
                    ov_key := 'PART|' || COALESCE(cleaned ->> 'partId', '') || '||' || COALESCE(cleaned ->> 'questionType', '');
                    IF NOT (ov_key = ANY(seen_keys)) THEN
                        seen_keys := array_append(seen_keys, ov_key);
                        new_overrides := new_overrides || jsonb_build_array(cleaned);
                    END IF;
                END IF;
            ELSE
                ov_key := COALESCE(cleaned ->> 'scope', '') || '|'
                       || COALESCE(cleaned ->> 'partId', '') || '|'
                       || COALESCE(cleaned ->> 'subjectCode', '') || '|'
                       || COALESCE(cleaned ->> 'questionType', '');
                IF NOT (ov_key = ANY(seen_keys)) THEN
                    seen_keys := array_append(seen_keys, ov_key);
                    new_overrides := new_overrides || jsonb_build_array(cleaned);
                END IF;
            END IF;
        END LOOP;
        out_s := jsonb_set(out_s, '{overrides}', new_overrides, false);
    END IF;

    IF jsonb_typeof(out_s -> 'tracks') = 'array' AND parts_raw IS NOT NULL THEN
        FOR tr IN SELECT elem FROM jsonb_array_elements(out_s -> 'tracks') AS elem LOOP
            IF COALESCE((tr ->> 'needsReview')::boolean, false)
               AND NULLIF(btrim(COALESCE(tr ->> 'subjectCode', '')), '') IS NULL
               AND NULLIF(btrim(COALESCE(tr ->> 'partId', '')), '') IS NOT NULL THEN
                has_subjects := false;
                FOR sc_rec IN SELECT * FROM pg_temp.part_subjects_info(parts_raw, tr ->> 'partId') LOOP
                    has_subjects := true;
                    tr_key := (tr ->> 'partId') || '|' || sc_rec.subject_code || '|' || COALESCE(tr ->> 'questionType', '');
                    IF NOT (tr_key = ANY(seen_tracks)) THEN
                        seen_tracks := array_append(seen_tracks, tr_key);
                        new_tracks := new_tracks || jsonb_build_array(
                            jsonb_set(tr, '{subjectCode}', to_jsonb(sc_rec.subject_code), true)
                        );
                    END IF;
                END LOOP;
                IF NOT has_subjects THEN
                    tr_key := COALESCE(tr ->> 'partId', '') || '||' || COALESCE(tr ->> 'questionType', '');
                    IF NOT (tr_key = ANY(seen_tracks)) THEN
                        seen_tracks := array_append(seen_tracks, tr_key);
                        new_tracks := new_tracks || jsonb_build_array(tr);
                    END IF;
                END IF;
            ELSE
                tr_key := COALESCE(tr ->> 'partId', '') || '|'
                       || COALESCE(tr ->> 'subjectCode', '') || '|'
                       || COALESCE(tr ->> 'questionType', '');
                IF NOT (tr_key = ANY(seen_tracks)) THEN
                    seen_tracks := array_append(seen_tracks, tr_key);
                    new_tracks := new_tracks || jsonb_build_array(tr);
                END IF;
            END IF;
        END LOOP;
        out_s := jsonb_set(out_s, '{tracks}', new_tracks, false);
    END IF;

    RETURN out_s;
END;
$$ LANGUAGE plpgsql;

UPDATE exam.exam_scoring x
SET sheet = pg_temp.migrate_scoring_sheet(x.sheet, s.parts),
    updated_at = now()
FROM exam.exam_structure s
WHERE s.exam_id = x.exam_id
  AND x.sheet IS DISTINCT FROM pg_temp.migrate_scoring_sheet(x.sheet, s.parts);

-- Dọn metadata status/source cho các bản ghi exam_scoring chưa có dòng exam_structure (nếu có).
UPDATE exam.exam_scoring x
SET sheet = pg_temp.migrate_scoring_sheet(x.sheet, NULL),
    updated_at = now()
WHERE NOT EXISTS (SELECT 1 FROM exam.exam_structure s WHERE s.exam_id = x.exam_id)
  AND x.sheet IS DISTINCT FROM pg_temp.migrate_scoring_sheet(x.sheet, NULL);

-- Dọn khóa labels và status/source trên bản chụp exam_version.config->'scoring' (giữ nguyên rules đã đóng băng).
WITH cleaned_versions AS (
    SELECT v.id,
           jsonb_set(
               v.config,
               '{scoring}',
               CASE
                   WHEN jsonb_typeof(v.config -> 'scoring' -> 'sheet') = 'object' THEN
                       jsonb_set(
                           (v.config -> 'scoring') - 'labels',
                           '{sheet}',
                           pg_temp.migrate_scoring_sheet(v.config -> 'scoring' -> 'sheet', NULL),
                           false
                       )
                   ELSE (v.config -> 'scoring') - 'labels'
               END,
               false
           ) AS new_config
    FROM exam.exam_version v
    WHERE jsonb_typeof(v.config -> 'scoring') = 'object'
)
UPDATE exam.exam_version v
SET config = cv.new_config
FROM cleaned_versions cv
WHERE v.id = cv.id
  AND v.config IS DISTINCT FROM cv.new_config;

DROP FUNCTION pg_temp.migrate_scoring_sheet(jsonb, jsonb);
DROP FUNCTION pg_temp.part_subjects_info(jsonb, text);
DROP FUNCTION pg_temp.strip_override_meta(jsonb);
