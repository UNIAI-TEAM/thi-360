package vn.unicom.thi360.questionbank.spi;

import java.util.Optional;
import java.util.UUID;
import vn.unicom.thi360.shared.storage.ByteRange;
import vn.unicom.thi360.shared.storage.StoredObject;

/** Read-only SPI port exposing stored question asset bytes without leaking domain entities (AT-3). */
public interface QuestionAssetContentPort {

    enum AssetKind {
        IMAGE,
        ATTACHMENT
    }

    record AssetContent(UUID id, AssetKind kind, String fileName, String mime, byte[] content) {
    }

    /** {@code length} is the stored size in bytes. */
    record AssetMeta(UUID id, AssetKind kind, String fileName, String mime, long length) {
    }

    Optional<AssetContent> loadContent(UUID assetId);

    Optional<AssetMeta> findMeta(UUID assetId);

    /** Opens the whole asset when {@code range} is {@code null}, otherwise only that range. The caller closes it. */
    Optional<StoredObject> open(UUID assetId, ByteRange range);
}
