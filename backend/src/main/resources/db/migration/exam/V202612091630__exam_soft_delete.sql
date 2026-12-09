-- UNI-3122: Xóa mềm bài thi chưa từng công bố; mã bài thi được phép dùng lại sau khi xóa.
ALTER TABLE exam.exam
    ADD COLUMN deleted_at timestamptz,
    ADD COLUMN deleted_by uuid;

ALTER TABLE exam.exam
    DROP CONSTRAINT uq_exam_code_normalized;

CREATE UNIQUE INDEX uq_exam_code_normalized_active
    ON exam.exam (code_normalized)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_exam_active_updated_at
    ON exam.exam (updated_at DESC, id)
    WHERE deleted_at IS NULL;
