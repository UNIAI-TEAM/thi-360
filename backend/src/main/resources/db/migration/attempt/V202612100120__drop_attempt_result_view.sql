-- UNI-3105 (R-13): drop result_view from attempt.attempt.
ALTER TABLE attempt.attempt
    DROP COLUMN result_view;
