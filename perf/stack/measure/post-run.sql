-- Truy vấn kiểm sau một lần đo (chỉ đọc): docker exec -i thi360-perf-postgres-1 psql -U thi360 -d thi360_perf < perf/stack/measure/post-run.sql
-- Hạn hiệu lực: đề PER_PART lưu hạn ở attempt_part.deadline_at; lượt SHARED lưu ở attempt.deadline_at.
\echo '== lượt theo trạng thái, lý do kết thúc, lý do hủy'
SELECT state, end_reason, abort_reason, count(*) FROM attempt.attempt GROUP BY 1, 2, 3 ORDER BY 4 DESC;
\echo '== số lượt mỗi người (ABORTED không trừ lượt dùng; mọi trạng thái khác trừ một)'
SELECT n_attempts, n_aborted, count(*) AS users FROM (
  SELECT user_id, count(*) AS n_attempts, count(*) FILTER (WHERE state = 'ABORTED') AS n_aborted
  FROM attempt.attempt GROUP BY user_id) t GROUP BY 1, 2 ORDER BY 1, 2;
\echo '== tạo lượt -> IN_PROGRESS phía máy chủ (giây): p50, p95, p99, max'
SELECT percentile_cont(ARRAY[0.5, 0.95, 0.99]) WITHIN GROUP (ORDER BY extract(epoch FROM started_at - created_at)) AS p,
       max(extract(epoch FROM started_at - created_at)) AS max
FROM attempt.attempt WHERE started_at IS NOT NULL;
\echo '== chấm điểm sau hạn hiệu lực (giây) với lượt kết thúc: p50, p95, max; chưa chấm; lỗi chấm'
WITH eff AS (
  SELECT a.id, a.graded_at, a.grading_error, coalesce(max(p.deadline_at), a.deadline_at) AS deadline
  FROM attempt.attempt a LEFT JOIN attempt.attempt_part p ON p.attempt_id = a.id
  WHERE a.state NOT IN ('STARTING', 'IN_PROGRESS', 'ABORTED')
  GROUP BY a.id)
SELECT percentile_cont(ARRAY[0.5, 0.95]) WITHIN GROUP (ORDER BY extract(epoch FROM graded_at - deadline)) AS p,
       max(extract(epoch FROM graded_at - deadline)) AS max,
       count(*) FILTER (WHERE graded_at IS NULL) AS not_graded,
       count(*) FILTER (WHERE grading_error IS NOT NULL) AS grading_errors
FROM eff;
\echo '== đáp án nhận sau hạn hiệu lực của phần chứa câu'
SELECT count(*) FROM attempt.attempt_item i
JOIN attempt.attempt_part p ON p.id = i.part_id
JOIN attempt.attempt a ON a.id = i.attempt_id
WHERE i.answer_received_at > coalesce(p.deadline_at, a.deadline_at);
