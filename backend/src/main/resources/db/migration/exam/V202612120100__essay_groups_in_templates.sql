-- UNI-3254 (R-15, D-5, D-13, E-19): đưa nhóm tự luận bị tạm bỏ qua vào đề trên 16 mẫu đề
-- và xoá thuộc tính "omitted" khỏi mọi khối lồng trong exam.exam_template.structure.
-- Chỉ cập nhật dữ liệu hệ thống (exam.exam_template); không đụng dữ liệu bài thi/lượt thi.

CREATE OR REPLACE FUNCTION pg_temp.t3_block_count(blk jsonb) RETURNS int AS $$
BEGIN
    IF blk IS NULL OR jsonb_typeof(blk) <> 'object' THEN
        RETURN 0;
    END IF;
    IF blk ? 'questionCount' AND jsonb_typeof(blk -> 'questionCount') = 'number' THEN
        RETURN (blk ->> 'questionCount')::int;
    END IF;
    IF blk ? 'setCount' AND jsonb_typeof(blk -> 'setCount') = 'number'
       AND blk ? 'setSize' AND jsonb_typeof(blk -> 'setSize') = 'number' THEN
        RETURN (blk ->> 'setCount')::int * (blk ->> 'setSize')::int;
    END IF;
    RETURN 0;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.t3_clean_block(blk jsonb) RETURNS jsonb AS $$
DECLARE
    out_b jsonb := blk;
BEGIN
    IF out_b IS NULL OR jsonb_typeof(out_b) <> 'object' THEN
        RETURN out_b;
    END IF;
    IF COALESCE((out_b ->> 'omitted')::boolean, false)
       AND out_b ->> 'name' = 'Tự luận – tạm bỏ qua' THEN
        out_b := jsonb_set(out_b, '{name}', '"Tự luận"'::jsonb, false);
    END IF;
    IF out_b ? 'omitted' THEN
        out_b := out_b - 'omitted';
    END IF;
    RETURN out_b;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.t3_omitted_sum(blks jsonb) RETURNS int AS $$
DECLARE
    total int := 0;
BEGIN
    IF blks IS NULL OR jsonb_typeof(blks) <> 'array' THEN
        RETURN 0;
    END IF;
    SELECT COALESCE(SUM(
        CASE
            WHEN jsonb_typeof(blk) = 'object' AND COALESCE((blk ->> 'omitted')::boolean, false)
            THEN pg_temp.t3_block_count(blk)
            ELSE 0
        END
    ), 0)
    INTO total
    FROM jsonb_array_elements(blks) AS blk;
    RETURN total;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.t3_clean_blocks(blks jsonb) RETURNS jsonb AS $$
DECLARE
    cleaned jsonb;
BEGIN
    IF blks IS NULL OR jsonb_typeof(blks) <> 'array' THEN
        RETURN blks;
    END IF;
    SELECT COALESCE(jsonb_agg(pg_temp.t3_clean_block(blk) ORDER BY ord), '[]'::jsonb)
    INTO cleaned
    FROM jsonb_array_elements(blks) WITH ORDINALITY AS t(blk, ord);
    RETURN cleaned;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.t3_clean_section(sec jsonb) RETURNS jsonb AS $$
DECLARE
    out_s jsonb := sec;
    delta int;
BEGIN
    IF out_s IS NULL OR jsonb_typeof(out_s) <> 'object' THEN
        RETURN out_s;
    END IF;
    delta := pg_temp.t3_omitted_sum(out_s -> 'blocks');
    IF jsonb_typeof(out_s -> 'blocks') = 'array' THEN
        out_s := jsonb_set(out_s, '{blocks}', pg_temp.t3_clean_blocks(out_s -> 'blocks'), false);
    END IF;
    IF delta > 0 AND out_s ? 'questionCount' AND jsonb_typeof(out_s -> 'questionCount') = 'number' THEN
        out_s := jsonb_set(out_s, '{questionCount}', to_jsonb((out_s ->> 'questionCount')::int + delta), false);
    END IF;
    RETURN out_s;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.t3_clean_sections(secs jsonb) RETURNS jsonb AS $$
DECLARE
    cleaned jsonb;
BEGIN
    IF secs IS NULL OR jsonb_typeof(secs) <> 'array' THEN
        RETURN secs;
    END IF;
    SELECT COALESCE(jsonb_agg(pg_temp.t3_clean_section(sec) ORDER BY ord), '[]'::jsonb)
    INTO cleaned
    FROM jsonb_array_elements(secs) WITH ORDINALITY AS t(sec, ord);
    RETURN cleaned;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.t3_clean_option(opt jsonb) RETURNS jsonb AS $$
DECLARE
    out_o jsonb := opt;
BEGIN
    IF out_o IS NULL OR jsonb_typeof(out_o) <> 'object' THEN
        RETURN out_o;
    END IF;
    IF jsonb_typeof(out_o -> 'sections') = 'array' THEN
        out_o := jsonb_set(out_o, '{sections}', pg_temp.t3_clean_sections(out_o -> 'sections'), false);
    END IF;
    IF jsonb_typeof(out_o -> 'blocks') = 'array' THEN
        out_o := jsonb_set(out_o, '{blocks}', pg_temp.t3_clean_blocks(out_o -> 'blocks'), false);
    END IF;
    RETURN out_o;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.t3_clean_part(part jsonb) RETURNS jsonb AS $$
DECLARE
    out_p jsonb := part;
    part_delta int := 0;
    cleaned_opts jsonb;
BEGIN
    IF out_p IS NULL OR jsonb_typeof(out_p) <> 'object' THEN
        RETURN out_p;
    END IF;

    IF jsonb_typeof(out_p -> 'sections') = 'array' THEN
        SELECT COALESCE(SUM(pg_temp.t3_omitted_sum(sec -> 'blocks')), 0)
        INTO part_delta
        FROM jsonb_array_elements(out_p -> 'sections') AS sec;
        out_p := jsonb_set(out_p, '{sections}', pg_temp.t3_clean_sections(out_p -> 'sections'), false);
    END IF;

    IF jsonb_typeof(out_p -> 'subjectPool') = 'array' THEN
        out_p := jsonb_set(out_p, '{subjectPool}', pg_temp.t3_clean_sections(out_p -> 'subjectPool'), false);
    END IF;

    IF jsonb_typeof(out_p -> 'options') = 'array' THEN
        SELECT COALESCE(jsonb_agg(pg_temp.t3_clean_option(opt) ORDER BY ord), '[]'::jsonb)
        INTO cleaned_opts
        FROM jsonb_array_elements(out_p -> 'options') WITH ORDINALITY AS t(opt, ord);
        out_p := jsonb_set(out_p, '{options}', cleaned_opts, false);
    END IF;

    IF part_delta > 0 THEN
        IF out_p ? 'questionCount' AND jsonb_typeof(out_p -> 'questionCount') = 'number' THEN
            out_p := jsonb_set(out_p, '{questionCount}', to_jsonb((out_p ->> 'questionCount')::int + part_delta), false);
        END IF;
        IF out_p ? 'questionCountOnPaper' AND jsonb_typeof(out_p -> 'questionCountOnPaper') = 'number' THEN
            out_p := jsonb_set(out_p, '{questionCountOnPaper}', to_jsonb((out_p ->> 'questionCountOnPaper')::int + part_delta), false);
        END IF;
        IF out_p ? 'questionCountRequired' AND jsonb_typeof(out_p -> 'questionCountRequired') = 'number' THEN
            out_p := jsonb_set(out_p, '{questionCountRequired}', to_jsonb((out_p ->> 'questionCountRequired')::int + part_delta), false);
        END IF;
    END IF;

    RETURN out_p;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION pg_temp.t3_clean_structure(doc jsonb) RETURNS jsonb AS $$
DECLARE
    cleaned_parts jsonb;
BEGIN
    IF doc IS NULL OR jsonb_typeof(doc) <> 'object' OR jsonb_typeof(doc -> 'parts') <> 'array' THEN
        RETURN doc;
    END IF;
    SELECT COALESCE(jsonb_agg(pg_temp.t3_clean_part(p) ORDER BY ord), '[]'::jsonb)
    INTO cleaned_parts
    FROM jsonb_array_elements(doc -> 'parts') WITH ORDINALITY AS t(p, ord);
    RETURN jsonb_set(doc, '{parts}', cleaned_parts, false);
END;
$$ LANGUAGE plpgsql;

UPDATE exam.exam_template
SET structure = pg_temp.t3_clean_structure(structure)
WHERE structure::text LIKE '%"omitted"%';

UPDATE exam.exam_template
SET max_score = 10,
    summary = '31 câu, thang 10 điểm.',
    structure = jsonb_set(structure, '{parts,1,maxPoints}', '4'::jsonb, false)
WHERE code = 'SP2E_VAN_OLD';

UPDATE exam.exam_template
SET max_score = 150,
    summary = '21 câu, thang 150 điểm.',
    expert_note = 'Thời lượng nhập khi tạo (Q-35).',
    structure = jsonb_set(structure, '{parts,3,maxPoints}', '30'::jsonb, false)
WHERE code = 'VSAT_SUBJECT_VAN';

UPDATE exam.exam_template
SET summary = '22 câu, thang 20 điểm.',
    expert_note = 'Điểm 1 mỗi câu, thang bằng số câu (Q-39).'
WHERE code = 'HSCA_SUBJECT_VAN';

UPDATE exam.exam_template
SET summary = replace(summary, '; phần tự luận tạm bỏ qua', '')
WHERE summary LIKE '%; phần tự luận tạm bỏ qua%';
