-- T1 (UNI-2941, R-1): thêm giá trị hệ thống TSA vào nhóm EXAM đứng sau V-SAT.
-- Khớp theo luật (a)/(b)/(c) của V202611191822: giữ nguyên id và tên quản trị viên đã tạo; chạy lại không đổi gì.
DO $migration$
DECLARE
    v_group_id constant uuid := '00000000-0000-7000-8100-000000000001'::uuid;
    v_item_id constant uuid := '00000000-0000-7000-8400-000000000110'::uuid;
    v_code constant text := 'TSA';
    v_name_vi constant text := 'Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)';
    v_name_en constant text := 'HUST Thinking Skills Assessment (TSA)';
    v_default_value constant integer := 10;

    existing_id uuid;
    existing_group uuid;
    existing_code text;
    existing_is_system boolean;
    in_use boolean;
    new_value integer;
    new_order integer;
BEGIN
    -- (a) Đã có mã TSA trong nhóm EXAM: giữ id, tên, value; chỉ bật is_system nếu chưa bật.
    SELECT i.id, i.is_system
    INTO existing_id, existing_is_system
    FROM catalog.catalog_item i
    WHERE i.group_id = v_group_id AND i.code_normalized = lower(v_code);

    IF existing_id IS NOT NULL THEN
        IF NOT existing_is_system THEN
            UPDATE catalog.catalog_item
            SET is_system = true, version = version + 1, updated_at = now()
            WHERE id = existing_id;
        END IF;
    ELSE
        -- (b) Có id chuẩn dưới mã khác (đã đổi mã trước đó).
        SELECT i.group_id, i.code, i.is_system
        INTO existing_group, existing_code, existing_is_system
        FROM catalog.catalog_item i
        WHERE i.id = v_item_id;

        IF existing_group IS NOT NULL THEN
            IF existing_group <> v_group_id THEN
                RAISE EXCEPTION 'catalog item % belongs to group %, expected % (EXAM)',
                    v_item_id, existing_group, v_group_id;
            END IF;

            in_use := EXISTS (SELECT 1 FROM catalog.catalog_item_ref x WHERE x.ref_item_id = v_item_id)
                OR EXISTS (SELECT 1 FROM exam.exam e WHERE e.kind_item_id = v_item_id)
                OR EXISTS (SELECT 1 FROM catalog.combination_version cv WHERE cv.exam_item_id = v_item_id);

            IF in_use THEN
                IF NOT existing_is_system THEN
                    UPDATE catalog.catalog_item
                    SET is_system = true, version = version + 1, updated_at = now()
                    WHERE id = v_item_id;
                END IF;
                RAISE NOTICE 'catalog system value kept under renamed code (in use): group=EXAM, id=%, canonical code=%, current code=%',
                    v_item_id, v_code, existing_code;
            ELSE
                UPDATE catalog.catalog_item
                SET code = v_code, code_normalized = lower(v_code), is_system = true,
                    version = version + 1, updated_at = now()
                WHERE id = v_item_id;
                RAISE NOTICE 'catalog system value code restored: group=EXAM, id=%, code % -> %',
                    v_item_id, existing_code, v_code;
            END IF;
        ELSE
            -- (c) Chưa có: chèn mới với id chuẩn, value = 10 hoặc max + 1 nếu 10 đã bị chiếm, đứng sau V-SAT.
            new_value := v_default_value;
            IF EXISTS (SELECT 1 FROM catalog.catalog_item i WHERE i.group_id = v_group_id AND i.value = new_value) THEN
                SELECT GREATEST(
                    g.last_value,
                    COALESCE((SELECT MAX(i.value) FROM catalog.catalog_item i WHERE i.group_id = g.id), 0)
                ) + 1
                INTO new_value
                FROM catalog.catalog_group g
                WHERE g.id = v_group_id;
                RAISE NOTICE 'catalog system value EXAM % takes value % (listed value % is taken)',
                    v_code, new_value, v_default_value;
            END IF;

            SELECT COALESCE(
                (SELECT i.display_order + 1
                 FROM catalog.catalog_item i
                 WHERE i.group_id = v_group_id
                   AND (i.code_normalized = 'vsat' OR i.id = '00000000-0000-7000-8400-000000000109'::uuid)
                 ORDER BY CASE WHEN i.code_normalized = 'vsat' THEN 0 ELSE 1 END
                 LIMIT 1),
                9)
            INTO new_order;

            INSERT INTO catalog.catalog_item
                (id, group_id, code, code_normalized, value, name_vi, name_en, description, display_order,
                 status, is_system, parent_id, depth, path)
            VALUES
                (v_item_id, v_group_id, v_code, lower(v_code), new_value, v_name_vi, v_name_en, NULL, new_order,
                 1, true, NULL, 1, '/' || v_item_id::text || '/');
        END IF;
    END IF;

    UPDATE catalog.catalog_group g
    SET last_value = m.max_value
    FROM (
        SELECT i.group_id, MAX(i.value) AS max_value
        FROM catalog.catalog_item i
        WHERE i.group_id = v_group_id
        GROUP BY i.group_id
    ) m
    WHERE g.id = m.group_id AND g.last_value < m.max_value;
END
$migration$;
