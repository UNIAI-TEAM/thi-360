package vn.unicom.thi360.commerce.bundle.application;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.bundle.api.BundleCoverResponse;
import vn.unicom.thi360.commerce.bundle.domain.BundleCoverAsset;
import vn.unicom.thi360.commerce.bundle.infrastructure.BundleCoverAssetRepository;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.storage.CoverImages;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.shared.web.AppMessages;

/**
 * Cover images of a bundle: reuses the exact validation rules and storage lifecycle as {@code ExamCoverService}
 * (jpg/png/webp by magic bytes, at most 2 MB and 4.096 x 4.096 px, short side at least 480 px). Bytes are uploaded
 * to the private bucket under {@code bundle-covers/} outside any DB transaction; a failed DB write deletes the object.
 */
@Service
public class BundleCoverService {
    private static final Logger log = LoggerFactory.getLogger(BundleCoverService.class);

    private final BundleCoverAssetRepository covers;
    private final ObjectStorage storage;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUser;
    private final TransactionTemplate transaction;
    private final AppMessages messages;
    private final Clock clock;

    public BundleCoverService(
            BundleCoverAssetRepository covers,
            ObjectStorage storage,
            AuditRecorder audit,
            CurrentUserProvider currentUser,
            PlatformTransactionManager transactionManager,
            AppMessages messages,
            Clock clock) {
        this.covers = covers;
        this.storage = storage;
        this.audit = audit;
        this.currentUser = currentUser;
        this.transaction = new TransactionTemplate(transactionManager);
        this.messages = messages;
        this.clock = clock;
    }

    /** Where the admin web previews a draft/uploaded bundle cover. */
    public static String urlOf(UUID assetId) {
        return "/api/v1/admin/bundles/covers/" + assetId;
    }

    public record Cover(String contentType, byte[] content) { }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public BundleCoverResponse upload(MultipartFile file) {
        if (file == null || file.isEmpty()) throw invalid("EMPTY", "EXAM_COVER_EMPTY");
        if (file.getSize() > CoverImages.MAX_BYTES) throw invalid("TOO_LARGE", "EXAM_COVER_TOO_LARGE");
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw invalid("UNREADABLE", "EXAM_COVER_UNSUPPORTED_TYPE");
        }
        if (content.length > CoverImages.MAX_BYTES) throw invalid("TOO_LARGE", "EXAM_COVER_TOO_LARGE");
        CoverImages.Probe probe = CoverImages.probe(content)
                .orElseThrow(() -> invalid("UNSUPPORTED_TYPE", "EXAM_COVER_UNSUPPORTED_TYPE"));
        if (probe.width() > CoverImages.MAX_SIDE_PX || probe.height() > CoverImages.MAX_SIDE_PX) {
            throw invalid("DIMENSIONS_TOO_LARGE", "EXAM_COVER_DIMENSIONS_TOO_LARGE");
        }
        if (Math.min(probe.width(), probe.height()) < CoverImages.MIN_SHORT_SIDE_PX) {
            throw invalid("DIMENSIONS_TOO_SMALL", "EXAM_COVER_DIMENSIONS_TOO_SMALL");
        }
        if (!CoverImages.decodes(content, probe)) throw invalid("CORRUPT", "EXAM_COVER_CORRUPT");

        UUID assetId = Ids.newId();
        UUID actor = currentUser.requireCurrentUser().id();
        String key = BundleCoverAsset.KEY_PREFIX + assetId;
        storage.put(key, content, probe.contentType());
        BundleCoverAsset asset = new BundleCoverAsset(
                assetId,
                null,
                key,
                probe.contentType(),
                content.length,
                probe.width(),
                probe.height(),
                Instant.now(clock),
                actor);
        try {
            transaction.executeWithoutResult(status -> {
                covers.saveAndFlush(asset);
                audit.record(AuditEvent.builder("commerce", "BUNDLE_COVER_UPLOADED")
                        .target("bundle", assetId.toString(), null)
                        .after(Map.of(
                                "assetId", assetId.toString(),
                                "contentType", probe.contentType(),
                                "sizeBytes", (long) content.length,
                                "width", probe.width(),
                                "height", probe.height()))
                        .build());
            });
        } catch (RuntimeException e) {
            deleteQuietly(key);
            throw e;
        }
        return new BundleCoverResponse(assetId, urlOf(assetId));
    }

    /** Opens a bundle cover by asset id for admin preview or public storefront serving. */
    @Transactional(readOnly = true)
    public Optional<Cover> open(UUID assetId) {
        return covers.findById(assetId).flatMap(this::read);
    }

    /** Opens a bundle cover for admin preview, throwing 404 when absent. */
    @Transactional(readOnly = true)
    public Cover requireOpen(UUID assetId) {
        return open(assetId).orElseThrow(() -> new NotFoundException("Cover not found"));
    }

    private Optional<Cover> read(BundleCoverAsset asset) {
        return storage.get(asset.getObjectKey()).map(bytes -> new Cover(asset.getContentType(), bytes));
    }

    private BusinessRuleException invalid(String code, String messageKey) {
        String message = messages.get(messageKey);
        return new BusinessRuleException(
                BundleErrorCodes.BUNDLE_COVER_INVALID,
                messages.get(BundleErrorCodes.BUNDLE_COVER_INVALID),
                List.of(new FieldError("file", code, message)));
    }

    private void deleteQuietly(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.atWarn().setCause(e).addKeyValue("objectKey", key).log("Could not delete a bundle cover object");
        }
    }
}
