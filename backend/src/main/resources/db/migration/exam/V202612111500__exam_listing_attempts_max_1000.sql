-- UNI-3224: one purchase may grant up to 1000 attempts (was 100).
ALTER TABLE exam.exam_listing DROP CONSTRAINT exam_listing_attempts_granted_check;
ALTER TABLE exam.exam_listing
    ADD CONSTRAINT exam_listing_attempts_granted_check
        CHECK (attempts_granted IS NULL OR attempts_granted BETWEEN 1 AND 1000);
