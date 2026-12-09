-- UNI-3105 (R-11B, R-13): drop result_view and benefit_practice from exam.exam_listing.
-- Rollback requires re-adding benefit_practice (boolean NOT NULL DEFAULT false) and
-- result_view (text NOT NULL DEFAULT 'FULL_SOLUTION') before deploying the previous backend.
ALTER TABLE exam.exam_listing
    DROP COLUMN benefit_practice,
    DROP COLUMN result_view;
