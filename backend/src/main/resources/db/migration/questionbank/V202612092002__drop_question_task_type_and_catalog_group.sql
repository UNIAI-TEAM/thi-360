-- UNI-3112 (BA 1798): bỏ trường Dạng bài (task_type_item_id) khỏi câu hỏi và xóa nhóm danh mục
-- TASK_TYPE vì không còn thành phần nào sử dụng.

ALTER TABLE questionbank.question
    DROP COLUMN IF EXISTS task_type_item_id;

UPDATE questionbank.question_version
SET snapshot = snapshot - 'taskTypeItemId'
WHERE snapshot ? 'taskTypeItemId';

DELETE FROM catalog.catalog_group_ref
WHERE group_id IN (SELECT id FROM catalog.catalog_group WHERE code_normalized = 'task_type')
   OR ref_group_id IN (SELECT id FROM catalog.catalog_group WHERE code_normalized = 'task_type');

DELETE FROM catalog.catalog_item
WHERE group_id IN (SELECT id FROM catalog.catalog_group WHERE code_normalized = 'task_type');

DELETE FROM catalog.catalog_group
WHERE code_normalized = 'task_type';
