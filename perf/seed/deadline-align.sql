-- Biến thể hết giờ dồn (đặc tả mục 5): dời hạn nộp của mọi lượt IN_PROGRESS thuộc tài khoản perf-* vào
-- [lúc chạy + :lead_sec, + :window_sec), rải đều theo mã lượt, trong một transaction: attempt.deadline_at (chỉ có ở lượt
-- SHARED, lượt PER_PART để rỗng) và deadline_at của phần OPEN.
-- Chỉ chạy qua perf/seed/deadline-align.mjs (kiểm đích trước). Biến psql: lead_sec, window_sec.
-- Tăng `version` vì Attempt, AttemptPart dùng khóa lạc quan: request đang giữ bản cũ sẽ lỗi thay vì ghi đè hạn mới.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '10s';
CREATE TEMP TABLE aligned ON COMMIT DROP AS
WITH targets AS (
  SELECT a.id, row_number() OVER (ORDER BY a.id) AS rn, count(*) OVER () AS n
  FROM attempt.attempt a
  JOIN identity.user_account u ON u.id = a.user_id
  WHERE a.state = 'IN_PROGRESS' AND u.username_normalized LIKE 'perf-%'
), w AS (
  SELECT clock_timestamp() + make_interval(secs => :lead_sec) AS window_start
)
SELECT t.id, w.window_start,
       w.window_start + make_interval(secs => :window_sec * (t.rn - 1)::float8 / t.n) AS deadline
FROM targets t CROSS JOIN w;

WITH moved AS (
  UPDATE attempt.attempt a
  SET deadline_at = x.deadline, version = a.version + 1, updated_at = clock_timestamp()
  FROM aligned x
  WHERE a.id = x.id AND a.deadline_at IS NOT NULL
  RETURNING a.id
) SELECT 'attempts', count(*) FROM moved;

WITH moved AS (
  UPDATE attempt.attempt_part p
  SET deadline_at = x.deadline, version = p.version + 1
  FROM aligned x
  WHERE p.attempt_id = x.id AND p.state = 'OPEN'
  RETURNING p.id
) SELECT 'parts', count(*) FROM moved;

SELECT 'window', to_char(min(window_start) AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
       to_char(max(deadline) AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'), count(*)
FROM aligned;

SELECT 'covered', count(*) FROM aligned x JOIN attempt.attempt a ON a.id = x.id
WHERE (a.timing = 'SHARED' AND a.deadline_at = x.deadline)
   OR EXISTS (SELECT 1 FROM attempt.attempt_part p WHERE p.attempt_id = x.id AND p.state = 'OPEN' AND p.deadline_at = x.deadline);

DO $$
BEGIN
  IF (SELECT min(window_start) FROM aligned) < clock_timestamp() + interval '60 seconds' THEN
    RAISE EXCEPTION 'khoảng đích bắt đầu chưa tới 60 giây sau lúc commit; không đổi dữ liệu';
  END IF;
END $$;
COMMIT;
SELECT 'committed', to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"');
