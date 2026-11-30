-- UNI-2925: H-SCA là kỳ Đánh giá năng lực chuyên biệt của Trường ĐH Sư phạm TP.HCM. Seed cũ chỉ có tên viết tắt.
-- Mỗi cột chỉ đổi khi còn giữ tên mặc định cũ, để tên quản trị viên đã sửa được giữ nguyên.
UPDATE catalog.catalog_item i
SET name_vi = CASE WHEN i.name_vi = 'Đánh giá năng lực H-SCA'
                   THEN 'Đánh giá năng lực chuyên biệt ĐHSP TP.HCM (H-SCA)' ELSE i.name_vi END,
    name_en = CASE WHEN i.name_en = 'H-SCA assessment'
                   THEN 'HCMUE Specialized Competency Assessment (H-SCA)' ELSE i.name_en END,
    version = i.version + 1,
    updated_at = now()
FROM catalog.catalog_group g
WHERE g.id = i.group_id
  AND g.code_normalized = 'exam'
  AND i.code_normalized = 'hsca'
  AND (i.name_vi = 'Đánh giá năng lực H-SCA' OR i.name_en = 'H-SCA assessment');
