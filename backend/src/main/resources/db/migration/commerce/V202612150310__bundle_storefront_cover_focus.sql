ALTER TABLE commerce.bundle
    ADD COLUMN cover_focus_x numeric(4,3) NULL,
    ADD COLUMN cover_focus_y numeric(4,3) NULL,
    ADD CONSTRAINT chk_bundle_cover_focus_pair
        CHECK ((cover_focus_x IS NULL) = (cover_focus_y IS NULL)),
    ADD CONSTRAINT chk_bundle_cover_focus_range
        CHECK (cover_focus_x IS NULL OR (cover_focus_x >= 0 AND cover_focus_x <= 1 AND cover_focus_y >= 0 AND cover_focus_y <= 1));

ALTER TABLE commerce.storefront_product
    ADD COLUMN cover_focus_x numeric(4,3) NULL,
    ADD COLUMN cover_focus_y numeric(4,3) NULL,
    ADD CONSTRAINT chk_storefront_product_cover_focus_pair
        CHECK ((cover_focus_x IS NULL) = (cover_focus_y IS NULL)),
    ADD CONSTRAINT chk_storefront_product_cover_focus_range
        CHECK (cover_focus_x IS NULL OR (cover_focus_x >= 0 AND cover_focus_x <= 1 AND cover_focus_y >= 0 AND cover_focus_y <= 1));
