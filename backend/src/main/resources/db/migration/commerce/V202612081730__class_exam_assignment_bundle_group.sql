-- UNI-1785: Nhóm các dòng giao bài thi thuộc cùng một lần giao bộ đề cho lớp.
-- Mỗi lần giao một bộ đề sinh một bundle_assignment_id dùng chung cho mọi bài thi thành phần
-- để hiển thị gọn thành một dòng bộ đề, cập nhật auto_grant và thu hồi cả đợt nguyên tử.

ALTER TABLE commerce.class_exam_assignment
    ADD COLUMN bundle_assignment_id uuid;

WITH grouped AS (
    SELECT class_id,
           bundle_id,
           assigned_by,
           assigned_at,
           gen_random_uuid() AS group_id
    FROM commerce.class_exam_assignment
    WHERE bundle_id IS NOT NULL
      AND bundle_assignment_id IS NULL
    GROUP BY class_id, bundle_id, assigned_by, assigned_at
)
UPDATE commerce.class_exam_assignment AS a
SET bundle_assignment_id = g.group_id
FROM grouped AS g
WHERE a.class_id = g.class_id
  AND a.bundle_id = g.bundle_id
  AND a.assigned_by = g.assigned_by
  AND a.assigned_at = g.assigned_at
  AND a.bundle_assignment_id IS NULL;

ALTER TABLE commerce.class_exam_assignment
    DROP CONSTRAINT ck_class_exam_assignment_bundle_fields,
    ADD CONSTRAINT ck_class_exam_assignment_bundle_fields CHECK (
        (bundle_id IS NULL AND bundle_code IS NULL AND bundle_name IS NULL AND bundle_assignment_id IS NULL)
        OR (bundle_id IS NOT NULL AND bundle_code IS NOT NULL AND bundle_name IS NOT NULL AND bundle_assignment_id IS NOT NULL));

CREATE INDEX idx_class_exam_assignment_class_bundle_group
    ON commerce.class_exam_assignment (class_id, bundle_assignment_id)
    WHERE bundle_assignment_id IS NOT NULL;
