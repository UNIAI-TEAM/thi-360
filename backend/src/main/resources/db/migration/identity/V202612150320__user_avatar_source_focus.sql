ALTER TABLE identity.user_avatar
    ADD COLUMN source_object_key text NULL,
    ADD COLUMN source_id uuid NULL,
    ADD COLUMN focus_x numeric(4,3) NULL,
    ADD COLUMN focus_y numeric(4,3) NULL,
    ADD CONSTRAINT chk_user_avatar_source_pair
        CHECK ((source_id IS NULL) = (source_object_key IS NULL)),
    ADD CONSTRAINT chk_user_avatar_focus_pair
        CHECK ((focus_x IS NULL) = (focus_y IS NULL)),
    ADD CONSTRAINT chk_user_avatar_focus_range
        CHECK (focus_x IS NULL OR (focus_x >= 0 AND focus_x <= 1 AND focus_y >= 0 AND focus_y <= 1));

CREATE UNIQUE INDEX uq_user_avatar_source_id
    ON identity.user_avatar (source_id)
    WHERE source_id IS NOT NULL;
