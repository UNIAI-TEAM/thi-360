-- UNI-1769 (UNI-3060): bỏ hai cột cờ khóa theo mẫu (publishable, omitted_locked) không còn dùng.
ALTER TABLE exam.exam_template
    DROP COLUMN IF EXISTS publishable,
    DROP COLUMN IF EXISTS omitted_locked;
