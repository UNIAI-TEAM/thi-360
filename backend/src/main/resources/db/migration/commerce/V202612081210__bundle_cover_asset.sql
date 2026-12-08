-- UNI-1786: Ảnh bìa (thumbnail) cho bộ đề, tái dùng cùng cơ chế với exam.exam_cover_asset.
-- bundle_id cho phép NULL lúc mới tải lên từ màn Tạo bộ đề (chưa có bản ghi bundle), rồi gắn vào bundle khi tạo/cập nhật.
CREATE TABLE commerce.bundle_cover_asset (
    id uuid PRIMARY KEY,
    bundle_id uuid REFERENCES commerce.bundle (id),
    object_key text NOT NULL,
    content_type text NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png', 'image/webp')),
    size_bytes bigint NOT NULL CHECK (size_bytes > 0),
    width integer NOT NULL CHECK (width > 0),
    height integer NOT NULL CHECK (height > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid,
    orphaned_at timestamptz,
    delete_requested_at timestamptz,
    delete_claimed_until timestamptz,
    CONSTRAINT uq_bundle_cover_asset_object_key UNIQUE (object_key)
);

CREATE INDEX idx_bundle_cover_asset_bundle ON commerce.bundle_cover_asset (bundle_id);
CREATE INDEX idx_bundle_cover_asset_orphaned ON commerce.bundle_cover_asset (orphaned_at) WHERE orphaned_at IS NOT NULL;
CREATE INDEX idx_bundle_cover_asset_delete ON commerce.bundle_cover_asset (delete_requested_at) WHERE delete_requested_at IS NOT NULL;

ALTER TABLE commerce.bundle
    ADD COLUMN cover_asset_id uuid REFERENCES commerce.bundle_cover_asset (id);
