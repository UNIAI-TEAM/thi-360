ALTER TABLE attempt.student_notification
    DROP CONSTRAINT IF EXISTS student_notification_kind_check;

ALTER TABLE attempt.student_notification
    ALTER COLUMN attempt_id DROP NOT NULL,
    ADD COLUMN announcement_id uuid NULL;

ALTER TABLE attempt.student_notification
    ADD CONSTRAINT chk_student_notification_kind
        CHECK (kind IN (
            'ESSAY_GRADED',
            'ESSAY_REGRADED',
            'APPEAL_APPROVED',
            'APPEAL_REJECTED',
            'ANNOUNCEMENT')),
    ADD CONSTRAINT chk_student_notification_announcement_id
        CHECK ((kind = 'ANNOUNCEMENT') = (announcement_id IS NOT NULL)),
    ADD CONSTRAINT chk_student_notification_attempt_id
        CHECK ((kind = 'ANNOUNCEMENT') = (attempt_id IS NULL));

CREATE UNIQUE INDEX uq_student_notification_announcement_user
    ON attempt.student_notification (announcement_id, user_id)
    WHERE announcement_id IS NOT NULL;
