ALTER TABLE exam.exam
    ADD COLUMN IF NOT EXISTS ai_essay_draft boolean NOT NULL DEFAULT false;
