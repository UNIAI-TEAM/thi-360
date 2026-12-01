-- AC-47 (b): max(graded_at − hạn hiệu lực) trên các lượt kết thúc vì hết giờ (giây); ngưỡng mục 9: <= 120.
-- Hạn hiệu lực: SHARED lấy attempt.deadline_at; PER_PART lấy hạn muộn nhất trong các phần (phần cuối đóng vì hết giờ).
-- Chỉ đọc: docker exec -i thi360-perf-postgres-1 psql -U thi360 -d thi360_perf < perf/seed/queries/grading-lag.sql
WITH timed_out AS (
  SELECT a.graded_at,
         CASE a.timing WHEN 'SHARED' THEN a.deadline_at ELSE max(p.deadline_at) END AS deadline
  FROM attempt.attempt a
  LEFT JOIN attempt.attempt_part p ON p.attempt_id = a.id
  WHERE a.end_reason = 'TIME_UP'
  GROUP BY a.id
)
SELECT count(*) AS timed_out,
       count(graded_at) AS graded,
       round(max(extract(epoch FROM graded_at - deadline))::numeric, 1) AS max_lag_sec,
       round((percentile_cont(0.95) WITHIN GROUP (ORDER BY extract(epoch FROM graded_at - deadline)))::numeric, 1) AS p95_lag_sec,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM graded_at - deadline)))::numeric, 1) AS p50_lag_sec
FROM timed_out;
