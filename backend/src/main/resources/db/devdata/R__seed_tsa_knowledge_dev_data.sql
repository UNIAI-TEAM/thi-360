-- TSA candidate MAPID nodes (KNOWLEDGE tree) for dev, e2e and test profiles; idempotent rerun.
-- Reuses existing 0D1 from R__seed_catalog_dev_data.sql and leaves existing blocks untouched.
-- Links roots only to SUBJECT (omitting GRADE refs keeps R__seed_catalog_dev_data.sql's G10 leaf counts intact).

WITH root_seed(ordinal, id, code, name_vi, name_en, subject_code) AS (
    VALUES
      ( 1, '00000000-0000-7000-8a00-000000000001'::uuid, '0D7', 'Bất phương trình bậc hai một ẩn', 'Quadratic inequalities in one variable', 'TOAN'),
      ( 2, '00000000-0000-7000-8a00-000000000002'::uuid, '0H4', 'Hệ thức lượng trong tam giác', 'Trigonometric relations in triangles', 'TOAN'),
      ( 3, '00000000-0000-7000-8a00-000000000003'::uuid, '0H5', 'Véctơ', 'Vectors', 'TOAN'),
      ( 4, '00000000-0000-7000-8a00-000000000004'::uuid, '0H9', 'Phương pháp toạ độ trong mặt phẳng Oxy', 'Coordinate geometry in the Oxy plane', 'TOAN'),
      ( 5, '00000000-0000-7000-8a00-000000000005'::uuid, '0D8', 'Đại số tổ hợp', 'Combinatorics', 'TOAN'),
      ( 6, '00000000-0000-7000-8a00-000000000006'::uuid, '1D1', 'Hàm số lượng giác và phương trình lượng giác', 'Trigonometric functions and equations', 'TOAN'),
      ( 7, '00000000-0000-7000-8a00-000000000007'::uuid, '1D2', 'Dãy số. Cấp số cộng. Cấp số nhân', 'Sequences, arithmetic and geometric progressions', 'TOAN'),
      ( 8, '00000000-0000-7000-8a00-000000000008'::uuid, '1D3', 'Giới hạn. Hàm số liên tục', 'Limits and continuous functions', 'TOAN'),
      ( 9, '00000000-0000-7000-8a00-000000000009'::uuid, '1D6', 'Hàm số mũ và hàm số lôgarít', 'Exponential and logarithmic functions', 'TOAN'),
      (10, '00000000-0000-7000-8a00-000000000010'::uuid, '1D7', 'Đạo hàm', 'Derivatives', 'TOAN'),
      (11, '00000000-0000-7000-8a00-000000000011'::uuid, '1H8', 'Quan hệ vuông góc trong không gian', 'Perpendicular relations in space', 'TOAN'),
      (12, '00000000-0000-7000-8a00-000000000012'::uuid, '1D5', 'Các số đặc trưng đo xu thế trung tâm cho mẫu số liệu ghép nhóm', 'Measures of central tendency for grouped data', 'TOAN'),
      (13, '00000000-0000-7000-8a00-000000000013'::uuid, '1D9', 'Xác suất', 'Probability', 'TOAN'),
      (14, '00000000-0000-7000-8a00-000000000014'::uuid, '2D1', 'Ứng dụng đạo hàm để khảo sát hàm số', 'Applications of derivatives to function investigation', 'TOAN'),
      (15, '00000000-0000-7000-8a00-000000000015'::uuid, '2D4', 'Nguyên hàm, tích phân và ứng dụng', 'Antiderivatives, integrals and applications', 'TOAN'),
      (16, '00000000-0000-7000-8a00-000000000016'::uuid, '2H2', 'Tọa độ của véc-tơ trong không gian', 'Vector coordinates in space', 'TOAN'),
      (17, '00000000-0000-7000-8a00-000000000017'::uuid, '2H5', 'Phương trình mặt phẳng, đường thẳng, mặt cầu trong không gian Oxyz', 'Planes, lines and spheres in Oxyz space', 'TOAN'),
      (18, '00000000-0000-7000-8a00-000000000018'::uuid, '2D3', 'Các số đặc trưng đo mức độ phân tán cho mẫu số liệu ghép nhóm', 'Measures of dispersion for grouped data', 'TOAN'),
      (19, '00000000-0000-7000-8a00-000000000019'::uuid, 'TOAN12-152', 'Xác suất có điều kiện', 'Conditional probability', 'TOAN'),
      (20, '00000000-0000-7000-8a00-000000000020'::uuid, 'TOAN12-213', 'Tư duy logic', 'Logical reasoning', 'TOAN'),
      (21, '00000000-0000-7000-8a00-000000000021'::uuid, 'TOAN12-13145', 'Bài toán số học, tư duy', 'Arithmetic and reasoning problems', 'TOAN'),
      (22, '00000000-0000-7000-8a00-000000000022'::uuid, 'TOAN12-204', 'Ứng dụng toán học để giải quyết 1 số bài toán tối ưu', 'Applied mathematical optimization', 'TOAN'),
      (23, '00000000-0000-7000-8a00-000000000023'::uuid, 'DS-TSA-HAM-SO', 'Hàm số', 'Functions', 'TOAN'),
      (24, '00000000-0000-7000-8a00-000000000024'::uuid, 'VAN12-13282', 'ĐGTD Bách Khoa', 'HUST Thinking Skills Assessment', 'VAN'),
      (25, '00000000-0000-7000-8a00-000000000025'::uuid, 'LY10-3994', 'Động học', 'Kinematics', 'LY'),
      (26, '00000000-0000-7000-8a00-000000000026'::uuid, 'LY10-4040', 'Động lực học', 'Dynamics', 'LY'),
      (27, '00000000-0000-7000-8a00-000000000027'::uuid, 'LY10-4086', 'Công, năng lượng, công suất', 'Work, energy and power', 'LY'),
      (28, '00000000-0000-7000-8a00-000000000028'::uuid, 'LY10-4104', 'Động lượng', 'Momentum', 'LY'),
      (29, '00000000-0000-7000-8a00-000000000029'::uuid, 'LY11-2342', 'Dao động', 'Oscillations', 'LY'),
      (30, '00000000-0000-7000-8a00-000000000030'::uuid, 'LY11-2381', 'Sóng', 'Waves', 'LY'),
      (31, '00000000-0000-7000-8a00-000000000031'::uuid, 'LY11-2413', 'Điện trường', 'Electric fields', 'LY'),
      (32, '00000000-0000-7000-8a00-000000000032'::uuid, 'LY11-2449', 'Dòng điện. Mạch điện', 'Electric current and circuits', 'LY'),
      (33, '00000000-0000-7000-8a00-000000000033'::uuid, 'LY12-834', 'Vật lí nhiệt', 'Thermal physics', 'LY'),
      (34, '00000000-0000-7000-8a00-000000000034'::uuid, 'LY12-851', 'Khí lí tưởng', 'Ideal gases', 'LY'),
      (35, '00000000-0000-7000-8a00-000000000035'::uuid, 'LY12-868', 'Từ trường', 'Magnetic fields', 'LY'),
      (36, '00000000-0000-7000-8a00-000000000036'::uuid, 'LY12-895', 'Vật lí hạt nhân', 'Nuclear physics', 'LY'),
      (37, '00000000-0000-7000-8a00-000000000037'::uuid, 'HOA10-12911', 'Cấu tạo nguyên tử', 'Atomic structure', 'HOA'),
      (38, '00000000-0000-7000-8a00-000000000038'::uuid, 'HOA10-12923', 'Bảng tuần hoàn các nguyên tố hoá học', 'Periodic table of elements', 'HOA'),
      (39, '00000000-0000-7000-8a00-000000000039'::uuid, 'HOA10-12959', 'Năng lượng hoá học', 'Chemical energy', 'HOA'),
      (40, '00000000-0000-7000-8a00-000000000040'::uuid, 'HOA10-12965', 'Tốc độ phản ứng', 'Reaction rate', 'HOA'),
      (41, '00000000-0000-7000-8a00-000000000041'::uuid, 'HOA11-2483', 'Cân bằng hoá học', 'Chemical equilibrium', 'HOA'),
      (42, '00000000-0000-7000-8a00-000000000042'::uuid, 'HOA11-2496', 'Nitrogen - Sulfur', 'Nitrogen and Sulfur', 'HOA'),
      (43, '00000000-0000-7000-8a00-000000000043'::uuid, 'HOA11-2534', 'Đại cương về hoá học hữu cơ', 'Introduction to organic chemistry', 'HOA'),
      (44, '00000000-0000-7000-8a00-000000000044'::uuid, 'HOA11-2552', 'Hydrocarbon', 'Hydrocarbons', 'HOA'),
      (45, '00000000-0000-7000-8a00-000000000045'::uuid, 'HOA11-2576', 'Dẫn xuất halogen - Alcohol - Phenol', 'Halogen derivatives, alcohols and phenols', 'HOA'),
      (46, '00000000-0000-7000-8a00-000000000046'::uuid, 'HOA11-2595', 'Hợp chất carbonyl - Carboxylic acid', 'Carbonyl compounds and carboxylic acids', 'HOA'),
      (47, '00000000-0000-7000-8a00-000000000047'::uuid, 'HOA12-943', 'Ester - Lipid', 'Esters and lipids', 'HOA'),
      (48, '00000000-0000-7000-8a00-000000000048'::uuid, 'HOA12-961', 'Carbohydrate', 'Carbohydrates', 'HOA'),
      (49, '00000000-0000-7000-8a00-000000000049'::uuid, 'HOA12-980', 'Hợp chất chứa nitrogen', 'Nitrogen-containing compounds', 'HOA'),
      (50, '00000000-0000-7000-8a00-000000000050'::uuid, 'HOA12-1003', 'Polymer', 'Polymers', 'HOA'),
      (51, '00000000-0000-7000-8a00-000000000051'::uuid, 'HOA12-1024', 'Pin điện', 'Galvanic cells', 'HOA'),
      (52, '00000000-0000-7000-8a00-000000000052'::uuid, 'HOA12-1033', 'Điện phân', 'Electrolysis', 'HOA'),
      (53, '00000000-0000-7000-8a00-000000000053'::uuid, 'HOA12-1040', 'Đại cương về kim loại', 'Introduction to metals', 'HOA'),
      (54, '00000000-0000-7000-8a00-000000000054'::uuid, 'SINH10-4223', 'Cấu trúc của tế bào', 'Cell structure', 'SINH'),
      (55, '00000000-0000-7000-8a00-000000000055'::uuid, 'SINH10-4237', 'Trao đổi chất và chuyển hoá năng lượng trong tế bào', 'Cellular metabolism and energy conversion', 'SINH'),
      (56, '00000000-0000-7000-8a00-000000000056'::uuid, 'SINH10-4256', 'Sinh học vi sinh vật', 'Microbiology', 'SINH'),
      (57, '00000000-0000-7000-8a00-000000000057'::uuid, 'SINH11-12819', 'Trao đổi chất và chuyển hoá năng lượng', 'Metabolism and energy conversion', 'SINH'),
      (58, '00000000-0000-7000-8a00-000000000058'::uuid, 'SINH11-12866', 'Cảm ứng ở sinh vật', 'Responsiveness in organisms', 'SINH'),
      (59, '00000000-0000-7000-8a00-000000000059'::uuid, 'SINH11-12882', 'Sinh trưởng và phát triển ở sinh vật', 'Growth and development in organisms', 'SINH'),
      (60, '00000000-0000-7000-8a00-000000000060'::uuid, 'SINH12-1144', 'Di truyền phân tử', 'Molecular genetics', 'SINH'),
      (61, '00000000-0000-7000-8a00-000000000061'::uuid, 'SINH12-1164', 'Di truyền Nhiễm sắc thể', 'Chromosomal inheritance', 'SINH'),
      (62, '00000000-0000-7000-8a00-000000000062'::uuid, 'SINH12-1197', 'Di truyền quần thể', 'Population genetics', 'SINH'),
      (63, '00000000-0000-7000-8a00-000000000063'::uuid, 'SINH12-1203', 'Bằng chứng và các học thuyết tiến hoá', 'Evidence and theories of evolution', 'SINH'),
      (64, '00000000-0000-7000-8a00-000000000064'::uuid, 'SINH12-1225', 'Môi trường và quần thể sinh vật', 'Environment and populations', 'SINH'),
      (65, '00000000-0000-7000-8a00-000000000065'::uuid, 'SINH12-1239', 'Quần xã sinh vật và hệ sinh thái', 'Communities and ecosystems', 'SINH')
), missing AS (
    SELECT s.*, row_number() OVER (ORDER BY s.ordinal) AS allocation
    FROM root_seed s
    WHERE NOT EXISTS (
        SELECT 1 FROM catalog.catalog_item i
        WHERE i.group_id = '00000000-0000-7000-8100-000000000009'
          AND i.code_normalized = lower(s.code)
    )
    AND NOT EXISTS (
        SELECT 1 FROM catalog.catalog_item i WHERE i.id = s.id
    )
)
INSERT INTO catalog.catalog_item
    (id, group_id, code, code_normalized, value, name_vi, name_en, description, display_order, status, is_system, parent_id, depth, path)
SELECT m.id, g.id, m.code, lower(m.code),
       GREATEST(g.last_value, COALESCE((SELECT MAX(i.value) FROM catalog.catalog_item i WHERE i.group_id = g.id), 0)) + m.allocation,
       m.name_vi, m.name_en, '[MẪU] TSA MAPID ' || m.code, 99 + m.ordinal, 1, false, NULL, 1, '/' || m.id::text || '/'
FROM missing m
JOIN catalog.catalog_group g ON g.id = '00000000-0000-7000-8100-000000000009'
ON CONFLICT DO NOTHING;

WITH child_seed(ordinal, id, parent_code, code, name_vi, name_en, display_order) AS (
    VALUES
      (1, '00000000-0000-7000-8a00-000000000066'::uuid, 'VAN12-13282', 'VAN12-13283', 'Văn bản khoa học – kỹ thuật', 'Scientific and technical texts', 0),
      (2, '00000000-0000-7000-8a00-000000000067'::uuid, 'VAN12-13282', 'VAN12-13284', 'Văn bản văn học – báo chí', 'Literary and journalistic texts', 1),
      (3, '00000000-0000-7000-8a00-000000000068'::uuid, 'VAN12-13282', 'VAN12-13285', 'Văn bản khoa học xã hội', 'Social science texts', 2),
      (4, '00000000-0000-7000-8a00-000000000069'::uuid, 'DS-TSA-HAM-SO', 'DS-TSA-HAM-SO-10', 'Hàm số lớp 10', 'Grade 10 Functions', 0),
      (5, '00000000-0000-7000-8a00-000000000070'::uuid, 'DS-TSA-HAM-SO', 'DS-TSA-HAM-SO-11', 'Hàm số lớp 11', 'Grade 11 Functions', 1),
      (6, '00000000-0000-7000-8a00-000000000071'::uuid, 'DS-TSA-HAM-SO', 'DS-TSA-HAM-SO-12', 'Hàm số lớp 12', 'Grade 12 Functions', 2)
), missing AS (
    SELECT s.*, row_number() OVER (ORDER BY s.ordinal) AS allocation
    FROM child_seed s
    WHERE NOT EXISTS (
        SELECT 1 FROM catalog.catalog_item i
        WHERE i.group_id = '00000000-0000-7000-8100-000000000009'
          AND i.code_normalized = lower(s.code)
    )
    AND NOT EXISTS (
        SELECT 1 FROM catalog.catalog_item i WHERE i.id = s.id
    )
)
INSERT INTO catalog.catalog_item
    (id, group_id, code, code_normalized, value, name_vi, name_en, description, display_order, status, is_system, parent_id, depth, path)
SELECT m.id, g.id, m.code, lower(m.code),
       GREATEST(g.last_value, COALESCE((SELECT MAX(i.value) FROM catalog.catalog_item i WHERE i.group_id = g.id), 0)) + m.allocation,
       m.name_vi, m.name_en, '[MẪU] TSA MAPID ' || m.code, m.display_order, 1, false, p.id, p.depth + 1, p.path || m.id::text || '/'
FROM missing m
JOIN catalog.catalog_group g ON g.id = '00000000-0000-7000-8100-000000000009'
JOIN catalog.catalog_item p ON p.group_id = g.id AND p.code_normalized = lower(m.parent_code)
ON CONFLICT DO NOTHING;

WITH ref_seed(code, subject_code) AS (
    VALUES
      ('0D7', 'TOAN'),
      ('0H4', 'TOAN'),
      ('0H5', 'TOAN'),
      ('0H9', 'TOAN'),
      ('0D8', 'TOAN'),
      ('1D1', 'TOAN'),
      ('1D2', 'TOAN'),
      ('1D3', 'TOAN'),
      ('1D6', 'TOAN'),
      ('1D7', 'TOAN'),
      ('1H8', 'TOAN'),
      ('1D5', 'TOAN'),
      ('1D9', 'TOAN'),
      ('2D1', 'TOAN'),
      ('2D4', 'TOAN'),
      ('2H2', 'TOAN'),
      ('2H5', 'TOAN'),
      ('2D3', 'TOAN'),
      ('TOAN12-152', 'TOAN'),
      ('TOAN12-213', 'TOAN'),
      ('TOAN12-13145', 'TOAN'),
      ('TOAN12-204', 'TOAN'),
      ('DS-TSA-HAM-SO', 'TOAN'),
      ('VAN12-13282', 'VAN'),
      ('LY10-3994', 'LY'),
      ('LY10-4040', 'LY'),
      ('LY10-4086', 'LY'),
      ('LY10-4104', 'LY'),
      ('LY11-2342', 'LY'),
      ('LY11-2381', 'LY'),
      ('LY11-2413', 'LY'),
      ('LY11-2449', 'LY'),
      ('LY12-834', 'LY'),
      ('LY12-851', 'LY'),
      ('LY12-868', 'LY'),
      ('LY12-895', 'LY'),
      ('HOA10-12911', 'HOA'),
      ('HOA10-12923', 'HOA'),
      ('HOA10-12959', 'HOA'),
      ('HOA10-12965', 'HOA'),
      ('HOA11-2483', 'HOA'),
      ('HOA11-2496', 'HOA'),
      ('HOA11-2534', 'HOA'),
      ('HOA11-2552', 'HOA'),
      ('HOA11-2576', 'HOA'),
      ('HOA11-2595', 'HOA'),
      ('HOA12-943', 'HOA'),
      ('HOA12-961', 'HOA'),
      ('HOA12-980', 'HOA'),
      ('HOA12-1003', 'HOA'),
      ('HOA12-1024', 'HOA'),
      ('HOA12-1033', 'HOA'),
      ('HOA12-1040', 'HOA'),
      ('SINH10-4223', 'SINH'),
      ('SINH10-4237', 'SINH'),
      ('SINH10-4256', 'SINH'),
      ('SINH11-12819', 'SINH'),
      ('SINH11-12866', 'SINH'),
      ('SINH11-12882', 'SINH'),
      ('SINH12-1144', 'SINH'),
      ('SINH12-1164', 'SINH'),
      ('SINH12-1197', 'SINH'),
      ('SINH12-1203', 'SINH'),
      ('SINH12-1225', 'SINH'),
      ('SINH12-1239', 'SINH')
)
INSERT INTO catalog.catalog_item_ref (item_id, ref_item_id)
SELECT item.id, subj.id
FROM ref_seed r
JOIN catalog.catalog_item item
  ON item.group_id = '00000000-0000-7000-8100-000000000009'
 AND item.code_normalized = lower(r.code)
JOIN catalog.catalog_item subj
  ON subj.group_id = '00000000-0000-7000-8100-000000000002'
 AND subj.code_normalized = lower(r.subject_code)
ON CONFLICT (item_id, ref_item_id) DO NOTHING;

UPDATE catalog.catalog_group g
SET last_value = GREATEST(
    g.last_value,
    COALESCE((SELECT MAX(i.value) FROM catalog.catalog_item i WHERE i.group_id = g.id), 0)
)
WHERE g.id = '00000000-0000-7000-8100-000000000009';
