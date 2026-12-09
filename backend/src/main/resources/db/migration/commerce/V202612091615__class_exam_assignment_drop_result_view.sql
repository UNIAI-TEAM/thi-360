-- Bỏ cấu hình mức xem kết quả riêng khi giao bài thi cho lớp (UNI-3118, BA 1800):
-- Lượt cấp qua lớp dùng mức xem kết quả của chính bài thi hoặc bộ đề (tương tự lượt mua).
ALTER TABLE commerce.class_exam_assignment
    DROP CONSTRAINT IF EXISTS ck_class_exam_assignment_result_view,
    DROP COLUMN IF EXISTS result_view;
