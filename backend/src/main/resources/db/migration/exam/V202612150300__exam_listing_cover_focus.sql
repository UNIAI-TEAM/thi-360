ALTER TABLE exam.exam_listing
    ADD COLUMN cover_focus_x numeric(4,3) NULL,
    ADD COLUMN cover_focus_y numeric(4,3) NULL,
    ADD CONSTRAINT chk_exam_listing_cover_focus_pair
        CHECK ((cover_focus_x IS NULL) = (cover_focus_y IS NULL)),
    ADD CONSTRAINT chk_exam_listing_cover_focus_range
        CHECK (cover_focus_x IS NULL OR (cover_focus_x >= 0 AND cover_focus_x <= 1 AND cover_focus_y >= 0 AND cover_focus_y <= 1));
