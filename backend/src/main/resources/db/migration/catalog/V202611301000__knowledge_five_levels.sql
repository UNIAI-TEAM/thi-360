-- UNI-2913: cây KNOWLEDGE lên 5 cấp (bộ MAPID tổng hợp, môn Ngữ văn sâu 5 cấp). Ba cấp đầu giữ nguyên;
-- môn không có cấp sâu dừng ở cấp Kiến thức. Nhóm hệ thống không sửa được qua API nên nâng bằng migration.
UPDATE catalog.catalog_group
SET levels = '["Chương", "Bài", "Kiến thức", "Kiến thức chi tiết", "Chi tiết"]'::jsonb,
    description = 'Cây cấu trúc kiến thức theo Chương, Bài, Kiến thức, Kiến thức chi tiết, Chi tiết',
    version = version + 1,
    updated_at = now()
WHERE code_normalized = 'knowledge'
  AND kind = 3
  AND levels = '["Chương", "Bài", "Kiến thức"]'::jsonb;
