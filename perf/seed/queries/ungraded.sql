-- AC-47 (c), AC-48: lượt đã kết thúc mà graded_at rỗng hoặc có grading_error (phải 0); kèm lượt còn IN_PROGRESS đã quá hạn
-- hiệu lực (kẹt, phải 0). Chạy sau khi hàng chờ outbox đã cạn.
-- Chỉ đọc: docker exec -i thi360-perf-postgres-1 psql -U thi360 -d thi360_perf < perf/seed/queries/ungraded.sql
SELECT
  (SELECT count(*) FROM attempt.attempt
   WHERE state NOT IN ('STARTING', 'IN_PROGRESS', 'ABORTED')
     AND (graded_at IS NULL OR grading_error IS NOT NULL)) AS ungraded,
  (SELECT count(*) FROM attempt.attempt a
   WHERE a.state = 'IN_PROGRESS'
     AND ((a.timing = 'SHARED' AND a.deadline_at <= now())
          OR EXISTS (SELECT 1 FROM attempt.attempt_part p
                     WHERE p.attempt_id = a.id AND p.state = 'OPEN' AND p.deadline_at <= now()))) AS stuck_overdue_in_progress;
