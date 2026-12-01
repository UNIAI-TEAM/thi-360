-- Shared time predicate for the report and admin drill-down, including attempts which did not open.
CREATE INDEX idx_attempt_activity_time ON attempt.attempt ((coalesce(started_at, created_at)));
