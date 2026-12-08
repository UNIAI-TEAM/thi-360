package vn.unicom.thi360.commerce.storefront.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.converter.ResolvedSchema;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.util.Json31;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.catalog.spi.CatalogStatus;
import vn.unicom.thi360.commerce.bundle.application.BundleCoverService;
import vn.unicom.thi360.commerce.pricing.PriceCalculator;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.PriceResult;
import vn.unicom.thi360.commerce.storefront.api.BundleDetailItem;
import vn.unicom.thi360.commerce.storefront.api.DetailBenefits;
import vn.unicom.thi360.commerce.storefront.api.DetailScoring;
import vn.unicom.thi360.commerce.storefront.api.ExamKindRef;
import vn.unicom.thi360.commerce.storefront.api.ProductDetail;
import vn.unicom.thi360.commerce.storefront.api.StorefrontFilters;
import vn.unicom.thi360.commerce.storefront.api.StorefrontFilters.CatalogKind;
import vn.unicom.thi360.commerce.storefront.api.StorefrontFilters.KindFilter;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository.Count;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository.StoredProduct;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.VersionKey;
import vn.unicom.thi360.shared.web.AppMessages;

class StorefrontQueryServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void filtersPopulateCatalogKindsFromActiveExamCatalogInOrderWhileKeepingKindsNonZero() {
        StorefrontProductRepository repository = mock(StorefrontProductRepository.class);
        CatalogLookup catalog = mock(CatalogLookup.class);
        StorefrontQueryService service = new StorefrontQueryService(
                repository,
                catalog,
                mock(PriceCalculator.class),
                mock(PublishedExamPort.class),
                mock(BundleCoverService.class),
                objectMapper,
                mock(AppMessages.class));

        UUID groupId = UUID.randomUUID();
        when(catalog.listGroupItems("EXAM")).thenReturn(List.of(
                examItem(groupId, 1, "HSA", "Đánh giá năng lực ĐHQG Hà Nội (HSA)", "VNU Hanoi (HSA)", CatalogStatus.ACTIVE),
                examItem(groupId, 2, "QDA", "Đánh giá năng lực Bộ Quốc phòng (QDA)", "MOD (QDA)", CatalogStatus.ACTIVE),
                examItem(groupId, 3, "OLD", "Kỳ thi ngừng dùng", "Retired exam", CatalogStatus.INACTIVE),
                examItem(groupId, 4, "HSCA", "Đánh giá năng lực H-SCA", "H-SCA assessment", CatalogStatus.ACTIVE),
                examItem(groupId, 5, "VSAT", "Đánh giá năng lực V-SAT", "V-SAT assessment", CatalogStatus.ACTIVE)));
        when(catalog.listGroupItems("SUBJECT")).thenReturn(List.of());
        when(repository.countByKind()).thenReturn(List.of(new Count("HSA", 3), new Count("OLD", 1)));
        when(repository.countByScope()).thenReturn(List.of(new Count("FULL", 3)));
        when(repository.countBySubject()).thenReturn(List.of());
        when(repository.countByPart()).thenReturn(List.of());

        StorefrontFilters filters = service.filters();

        assertThat(filters.catalogKinds()).containsExactly(
                new CatalogKind("HSA", "Đánh giá năng lực ĐHQG Hà Nội (HSA)", "VNU Hanoi (HSA)"),
                new CatalogKind("QDA", "Đánh giá năng lực Bộ Quốc phòng (QDA)", "MOD (QDA)"),
                new CatalogKind("HSCA", "Đánh giá năng lực H-SCA", "H-SCA assessment"),
                new CatalogKind("VSAT", "Đánh giá năng lực V-SAT", "V-SAT assessment"));
        assertThat(filters.kinds()).containsExactly(
                new KindFilter("HSA", "Đánh giá năng lực ĐHQG Hà Nội (HSA)", "VNU Hanoi (HSA)", 3),
                new KindFilter("OLD", "Kỳ thi ngừng dùng", "Retired exam", 1));
    }

    @Test
    void coverFallsBackToBundleCoverWhenNotFoundInExamCovers() {
        StorefrontProductRepository repository = mock(StorefrontProductRepository.class);
        PublishedExamPort examPort = mock(PublishedExamPort.class);
        BundleCoverService bundleCovers = mock(BundleCoverService.class);
        UUID assetId = UUID.randomUUID();
        byte[] bytes = new byte[] {1, 2, 3};
        when(repository.isCurrentCover(assetId)).thenReturn(true);
        when(examPort.openCover(assetId)).thenReturn(java.util.Optional.empty());
        when(bundleCovers.open(assetId)).thenReturn(java.util.Optional.of(new BundleCoverService.Cover("image/png", bytes)));

        StorefrontQueryService service = new StorefrontQueryService(
                repository,
                mock(CatalogLookup.class),
                mock(PriceCalculator.class),
                examPort,
                bundleCovers,
                objectMapper,
                mock(AppMessages.class));

        PublishedExamPort.CoverImage image = service.cover(assetId);
        assertThat(image.contentType()).isEqualTo("image/png");
        assertThat(image.content()).isEqualTo(bytes);
    }

    @Test
    void openApiJsonMatchesSpringDocStorefrontFiltersAndCatalogKindSchemas() throws Exception {
        Path openApiPath = resolveWorkspaceFile(Path.of("packages", "api-client", "openapi.json"));
        String content = Files.readString(openApiPath, StandardCharsets.UTF_8);
        assertThat(content).doesNotContain("\r");

        JsonNode root = objectMapper.readTree(content);
        JsonNode schemas = root.path("components").path("schemas");
        assertKeysSorted(schemas, "$.components.schemas");

        ModelConverters converters = new ModelConverters();
        converters.addConverter(new ModelResolver(Json31.mapper()).openapi31(true));
        ResolvedSchema resolved = converters.resolveAsResolvedSchema(new AnnotatedType(StorefrontFilters.class));

        JsonNode expectedStorefrontFilters = sortKeys(
                objectMapper.readTree(Json31.pretty(resolved.schema)));
        JsonNode expectedCatalogKind = sortKeys(
                objectMapper.readTree(Json31.pretty(resolved.referencedSchemas.get("CatalogKind"))));

        assertThat(schemas.path("CatalogKind")).isEqualTo(expectedCatalogKind);
        assertThat(schemas.path("StorefrontFilters")).isEqualTo(expectedStorefrontFilters);
    }

    @Test
    void bundleDetailEnrichesMissingPartNamesInSingleBatchLookup() throws Exception {
        StorefrontProductRepository repository = mock(StorefrontProductRepository.class);
        PriceCalculator prices = mock(PriceCalculator.class);
        PublishedExamPort port = mock(PublishedExamPort.class);
        StorefrontQueryService service = new StorefrontQueryService(
                repository, mock(CatalogLookup.class), prices, port, mock(BundleCoverService.class), objectMapper,
                mock(AppMessages.class));

        UUID bundleId = UUID.randomUUID();
        UUID examId1 = UUID.randomUUID();
        UUID examId2 = UUID.randomUUID();
        UUID examId3 = UUID.randomUUID();
        UUID examId4 = UUID.randomUUID();
        UUID kindId = UUID.randomUUID();
        DetailBenefits benefits = new DetailBenefits(false, false, false, null);
        BundleDetailItem legacyPartItem1 = new BundleDetailItem(
                examId1, "BCA-VAN-01", "BCA Tự luận Ngữ văn", "PART", "VAN_TU_LUAN", null,
                null, "STANDARD", null, null, null, 2, benefits, "FULL_SOLUTION", 1);
        BundleDetailItem legacyPartItem2 = new BundleDetailItem(
                examId2, "BCA-TN-01", "BCA Trắc nghiệm", "PART", "TN_BAT_BUOC", "   ",
                null, "STANDARD", null, null, null, 2, benefits, "FULL_SOLUTION", 2);
        BundleDetailItem alreadyNamedPartItem = new BundleDetailItem(
                examId3, "BCA-TC-01", "BCA Tự chọn", "PART", "TN_TU_CHON", "Trắc nghiệm tự chọn",
                null, "STANDARD", null, null, null, 2, benefits, "FULL_SOLUTION", 1);
        BundleDetailItem subjectItem = new BundleDetailItem(
                examId4, "SUB-TOAN-01", "Môn Toán", "SUBJECT", null, null,
                null, "STANDARD", null, null, null, 2, benefits, "FULL_SOLUTION", 1);
        ProductDetail storedDetail = new ProductDetail(
                "BO-BCA-01", "Bộ đề BCA", null, null,
                new ExamKindRef("BCA", "BCA", "BCA"), "BUNDLE", null, "STANDARD",
                null, null, null, 2, 100_000L, 100_000L, null, 1,
                null, null, null, List.of(), List.of(), new DetailScoring(null, null, null, null),
                List.of(), benefits, "FULL_SOLUTION", "BUNDLE",
                List.of(legacyPartItem1, legacyPartItem2, alreadyNamedPartItem, subjectItem));

        StoredProduct stored = new StoredProduct(
                UUID.randomUUID(), null, kindId, "BO-BCA-01", "Bộ đề BCA",
                SaleState.ON_SALE, 1, 100_000L, 2, "{}", objectMapper.writeValueAsString(storedDetail),
                vn.unicom.thi360.commerce.order.domain.ProductType.BUNDLE, bundleId);
        when(repository.findByCode("bo-bca-01")).thenReturn(Optional.of(stored));
        when(prices.priceOf(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new PriceResult(100_000L, 100_000L, null));

        Set<VersionKey> expectedKeys = Set.of(new VersionKey(examId1, 1), new VersionKey(examId2, 2));
        when(port.loadPartNames(expectedKeys)).thenReturn(Map.of(
                new VersionKey(examId1, 1), "Tự luận Ngữ văn",
                new VersionKey(examId2, 2), "Trắc nghiệm bắt buộc"));

        ProductDetail result = service.detail("BO-BCA-01");
        assertThat(result.items()).hasSize(4);
        assertThat(result.items().get(0).partCode()).isEqualTo("VAN_TU_LUAN");
        assertThat(result.items().get(0).partName()).isEqualTo("Tự luận Ngữ văn");
        assertThat(result.items().get(1).partCode()).isEqualTo("TN_BAT_BUOC");
        assertThat(result.items().get(1).partName()).isEqualTo("Trắc nghiệm bắt buộc");
        assertThat(result.items().get(2).partName()).isEqualTo("Trắc nghiệm tự chọn");
        assertThat(result.items().get(3).partName()).isNull();

        verify(port, times(1)).loadPartNames(expectedKeys);
        verify(port, never()).loadVersion(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt());
        verify(port, never()).findServing(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void bundleDetailSkipsPortLookupWhenPartNamesAlreadyPresent() throws Exception {
        StorefrontProductRepository repository = mock(StorefrontProductRepository.class);
        PriceCalculator prices = mock(PriceCalculator.class);
        PublishedExamPort port = mock(PublishedExamPort.class);
        StorefrontQueryService service = new StorefrontQueryService(
                repository, mock(CatalogLookup.class), prices, port, mock(BundleCoverService.class), objectMapper,
                mock(AppMessages.class));

        UUID bundleId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();
        UUID kindId = UUID.randomUUID();
        DetailBenefits benefits = new DetailBenefits(false, false, false, null);
        BundleDetailItem namedItem = new BundleDetailItem(
                examId, "BCA-VAN-01", "BCA Tự luận Ngữ văn", "PART", "VAN_TU_LUAN", "Tự luận Ngữ văn",
                null, "STANDARD", null, null, null, 2, benefits, "FULL_SOLUTION", 1);
        ProductDetail storedDetail = new ProductDetail(
                "BO-BCA-02", "Bộ đề BCA 2", null, null,
                new ExamKindRef("BCA", "BCA", "BCA"), "BUNDLE", null, "STANDARD",
                null, null, null, 2, 100_000L, 100_000L, null, 1,
                null, null, null, List.of(), List.of(), new DetailScoring(null, null, null, null),
                List.of(), benefits, "FULL_SOLUTION", "BUNDLE", List.of(namedItem));

        StoredProduct stored = new StoredProduct(
                UUID.randomUUID(), null, kindId, "BO-BCA-02", "Bộ đề BCA 2",
                SaleState.ON_SALE, 1, 100_000L, 2, "{}", objectMapper.writeValueAsString(storedDetail),
                vn.unicom.thi360.commerce.order.domain.ProductType.BUNDLE, bundleId);
        when(repository.findByCode("bo-bca-02")).thenReturn(Optional.of(stored));
        when(prices.priceOf(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new PriceResult(100_000L, 100_000L, null));

        ProductDetail result = service.detail("BO-BCA-02");
        assertThat(result.items().get(0).partName()).isEqualTo("Tự luận Ngữ văn");
        verifyNoInteractions(port);
    }

    private static CatalogItemView examItem(
            UUID groupId, int value, String code, String nameVi, String nameEn, CatalogStatus status) {
        UUID id = UUID.randomUUID();
        return new CatalogItemView(
                id,
                groupId,
                "EXAM",
                code,
                code.toLowerCase(),
                value,
                nameVi,
                nameEn,
                status,
                status,
                true,
                null,
                (short) 1,
                id.toString());
    }

    private static Path resolveWorkspaceFile(Path relative) throws IOException {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        for (Path dir = cwd; dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IOException("Cannot locate " + relative + " from " + cwd);
    }

    private static JsonNode sortKeys(JsonNode node) {
        if (node.isObject()) {
            ObjectNode sorted = JsonNodeFactory.instance.objectNode();
            TreeMap<String, JsonNode> fields = new TreeMap<>();
            node.properties().forEach(entry -> fields.put(entry.getKey(), sortKeys(entry.getValue())));
            fields.forEach(sorted::set);
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode sorted = JsonNodeFactory.instance.arrayNode(node.size());
            node.forEach(element -> sorted.add(sortKeys(element)));
            return sorted;
        }
        return node;
    }

    private static void assertKeysSorted(JsonNode node, String path) {
        if (node.isObject()) {
            List<String> keys = new ArrayList<>();
            node.fieldNames().forEachRemaining(keys::add);
            assertThat(keys).as("Keys sorted at %s", path).containsExactlyElementsOf(keys.stream().sorted().toList());
            node.properties().forEach(entry -> assertKeysSorted(entry.getValue(), path + "." + entry.getKey()));
        }
    }
}
