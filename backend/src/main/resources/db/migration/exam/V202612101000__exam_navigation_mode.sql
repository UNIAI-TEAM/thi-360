-- UNI-3146 (uniworkos 1803): thiết lập điều hướng cấp bài thi (SEQUENTIAL = chia nhiều phần, FREE = gộp một bài).
ALTER TABLE exam.exam
    ADD COLUMN IF NOT EXISTS navigation_mode text NOT NULL DEFAULT 'SEQUENTIAL'
        CONSTRAINT chk_exam_navigation_mode CHECK (navigation_mode IN ('SEQUENTIAL', 'FREE'));

-- Giữ đúng hành vi hiện tại của các bài cũ: THPTQG (SHARED hoặc tối đa 1 phần) dùng FREE, các kỳ khác dùng SEQUENTIAL.
UPDATE exam.exam e
SET navigation_mode = 'FREE'
FROM catalog.catalog_item k
WHERE e.kind_item_id = k.id
  AND UPPER(k.code) = 'THPTQG'
  AND (
      e.timing = 'SHARED'
      OR COALESCE(
          (SELECT jsonb_array_length(s.parts -> 'parts') FROM exam.exam_structure s WHERE s.exam_id = e.id),
          0
      ) <= 1
  );
