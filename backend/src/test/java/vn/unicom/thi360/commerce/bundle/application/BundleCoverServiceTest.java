package vn.unicom.thi360.commerce.bundle.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.catalog.spi.CatalogStatus;
import vn.unicom.thi360.commerce.bundle.api.BundleCoverResponse;
import vn.unicom.thi360.commerce.bundle.domain.Bundle;
import vn.unicom.thi360.commerce.bundle.domain.BundleCoverAsset;
import vn.unicom.thi360.commerce.bundle.domain.BundleSnapshot;
import vn.unicom.thi360.commerce.bundle.domain.BundleVersion;
import vn.unicom.thi360.commerce.bundle.infrastructure.BundleCoverAssetRepository;
import vn.unicom.thi360.commerce.storefront.api.ProductCard;
import vn.unicom.thi360.commerce.storefront.api.ProductDetail;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjector;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.commerce.storefront.domain.StorefrontRow;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.CoverImages;
import vn.unicom.thi360.shared.storage.CoverTestImages;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.shared.web.AppMessages;

class BundleCoverServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-08T05:00:00Z");

    private BundleCoverAssetRepository repository;
    private ObjectStorage storage;
    private AuditRecorder audit;
    private CurrentUserProvider currentUser;
    private PlatformTransactionManager txManager;
    private BundleCoverService service;

    @BeforeEach
    void setUp() {
        repository = mock(BundleCoverAssetRepository.class);
        storage = mock(ObjectStorage.class);
        audit = mock(AuditRecorder.class);
        currentUser = mock(CurrentUserProvider.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(currentUser.requireCurrentUser()).thenReturn(
                new CurrentUser(UUID.randomUUID(), "ops.admin", Realm.APP, Access.MANAGE, PermissionSet.all()));
        when(repository.saveAndFlush(any(BundleCoverAsset.class))).thenAnswer(inv -> inv.getArgument(0));

        service = new BundleCoverService(
                repository,
                storage,
                audit,
                currentUser,
                txManager,
                AppMessages.defaultInstance(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void uploadNormalizesOpaquePngToJpegAndAcceptsSmallImages() throws Exception {
        byte[] png = CoverTestImages.rgbPng(479, 479);
        MockMultipartFile file = new MockMultipartFile("file", "small.png", "image/png", png);

        BundleCoverResponse response = service.upload(file);

        assertThat(response.assetId()).isNotNull();
        assertThat(response.url()).isEqualTo("/api/v1/admin/bundles/covers/" + response.assetId());
        verify(storage).put(eq(BundleCoverAsset.KEY_PREFIX + response.assetId()), any(byte[].class), eq("image/jpeg"));
        verify(repository).saveAndFlush(any(BundleCoverAsset.class));
        verify(audit).record(any());
    }

    @Test
    void uploadPreservesTransparentPngAsPng() throws Exception {
        byte[] rgbaPng = CoverTestImages.streamedRgbaPngWithTransparentCorner(640, 360, 64);
        MockMultipartFile file = new MockMultipartFile("file", "alpha.png", "image/png", rgbaPng);

        BundleCoverResponse response = service.upload(file);

        assertThat(response.assetId()).isNotNull();
        verify(storage).put(eq(BundleCoverAsset.KEY_PREFIX + response.assetId()), any(byte[].class), eq("image/png"));
    }

    @Test
    void uploadRejectsUnsupportedFormatAndAnimatedWebp() throws Exception {
        MockMultipartFile gif = new MockMultipartFile("file", "bad.gif", "image/gif", "GIF89a1234567890".getBytes());
        assertRejected(gif, "UNSUPPORTED_TYPE");

        MockMultipartFile animated = new MockMultipartFile(
                "file", "anim.webp", "image/webp", CoverTestImages.animatedWebp(600, 400));
        assertRejected(animated, "UNSUPPORTED_TYPE");

        MockMultipartFile animatedPng = new MockMultipartFile(
                "file", "anim.png", "image/png", CoverTestImages.animatedPng(640, 360));
        assertRejected(animatedPng, "UNSUPPORTED_TYPE");

        verify(storage, never()).put(anyString(), any(), anyString());
    }

    @Test
    void uploadRejectsEmptyOversizedOver50MpAndCorruptPayload() throws Exception {
        MockMultipartFile empty = new MockMultipartFile("file", "empty.png", "image/png", new byte[0]);
        assertRejected(empty, "EMPTY");

        byte[] overLimit = new byte[(int) CoverImages.MAX_BYTES + 1];
        MockMultipartFile tooBig = new MockMultipartFile("file", "big.png", "image/png", overLimit);
        assertRejected(tooBig, "TOO_LARGE");

        byte[] over50Mp = CoverTestImages.validOver50MpPng();
        MockMultipartFile tooLargeDims = new MockMultipartFile("file", "huge.png", "image/png", over50Mp);
        assertRejected(tooLargeDims, "DIMENSIONS_TOO_LARGE");

        byte[] validPng = CoverTestImages.rgbPng(600, 600);
        byte[] truncated = Arrays.copyOf(validPng, 60);
        MockMultipartFile corruptFile = new MockMultipartFile("file", "cut.png", "image/png", truncated);
        assertRejected(corruptFile, "CORRUPT");

        verify(storage, never()).put(anyString(), any(), anyString());
    }

    @Test
    void uploadDeletesStoredObjectWhenDatabaseSaveFails() throws Exception {
        byte[] png = CoverTestImages.rgbPng(640, 480);
        MockMultipartFile file = new MockMultipartFile("file", "thumb.png", "image/png", png);
        when(repository.saveAndFlush(any(BundleCoverAsset.class))).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.upload(file))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("db down");

        verify(storage).put(anyString(), any(byte[].class), eq("image/jpeg"));
        verify(storage).delete(anyString());
    }

    @Test
    void bundleStorefrontProjectorProjectsCoverAssetIdAndCoverUrl() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        BundleExamSnapshotSupport snapshotSupport = mock(BundleExamSnapshotSupport.class);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        when(snapshotSupport.subjectCatalog()).thenReturn(new BundleExamSnapshotSupport.SubjectCatalog(Map.of(), Map.of()));
        UUID kindId = UUID.randomUUID();
        when(catalogLookup.findItem(kindId)).thenReturn(Optional.of(new CatalogItemView(
                kindId, UUID.randomUUID(), "EXAM", "SP2E", "sp2e", 1, "SP2E", "SP2E",
                CatalogStatus.ACTIVE, CatalogStatus.ACTIVE, true, null, (short) 1, kindId.toString())));

        UUID coverId = UUID.randomUUID();
        UUID bundleId = UUID.randomUUID();
        Bundle bundle = Bundle.createDraft(
                bundleId, "BO-SP2E-001", "Bộ đề SP2E", "Tóm tắt", "Mô tả", coverId,
                kindId, 200_000L, 2, false, false, null,
                NOW, UUID.randomUUID(), "admin");
        BundleSnapshot snapshot = new BundleSnapshot(
                "BO-SP2E-001", kindId, "Bộ đề SP2E", "Tóm tắt", "Mô tả", coverId,
                200_000L, 2, new BundleSnapshot.BundleBenefits(false, false, null),
                List.of());
        BundleVersion version = new BundleVersion(UUID.randomUUID(), bundleId, 1, snapshot, NOW, UUID.randomUUID(), "admin");

        BundleStorefrontProjector projector = new BundleStorefrontProjector(
                mock(StorefrontProductRepository.class), snapshotSupport, catalogLookup, mapper);

        StorefrontRow row = projector.buildRow(bundle, version, SaleState.ON_SALE, Map.of());

        assertThat(row.coverAssetId()).isEqualTo(coverId);
        ProductCard card = mapper.readValue(row.card(), ProductCard.class);
        ProductDetail detail = mapper.readValue(row.detail(), ProductDetail.class);
        String expectedUrl = StorefrontProjector.COVER_URL_PREFIX + coverId;
        assertThat(card.coverUrl()).isEqualTo(expectedUrl);
        assertThat(detail.coverUrl()).isEqualTo(expectedUrl);
    }

    private void assertRejected(MockMultipartFile file, String expectedCode) {
        assertThatThrownBy(() -> service.upload(file))
                .isInstanceOf(BusinessRuleException.class)
                .satisfies(ex -> {
                    BusinessRuleException bre = (BusinessRuleException) ex;
                    assertThat(bre.getCode()).isEqualTo(BundleErrorCodes.BUNDLE_COVER_INVALID);
                    assertThat(bre.getFieldErrors()).hasSize(1);
                    assertThat(bre.getFieldErrors().get(0).field()).isEqualTo("file");
                    assertThat(bre.getFieldErrors().get(0).code()).isEqualTo(expectedCode);
                });
    }
}
