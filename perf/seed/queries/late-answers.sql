-- AC-47 (a): số attempt_item có answer_received_at sau hạn hiệu lực (PER_PART: hạn của phần chứa câu; SHARED: hạn của lượt).
-- Chỉ đọc: docker exec -i thi360-perf-postgres-1 psql -U thi360 -d thi360_perf < perf/seed/queries/late-answers.sql
SELECT count(*) AS late_answers
FROM attempt.attempt_item i
JOIN attempt.attempt_part p ON p.id = i.part_id
JOIN attempt.attempt a ON a.id = i.attempt_id
WHERE i.answer_received_at > CASE a.timing WHEN 'SHARED' THEN a.deadline_at ELSE p.deadline_at END;
