package vn.unicom.thi360.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class FocusPointOpenApiTest {

    private static final String FOCUS_REF = "#/components/schemas/FocusPoint";

    private static final List<String> WEB_SCHEMAS = List.of(
            "BundleDetailResponse",
            "CreateBundleRequest",
            "ExamListing",
            "ExamListingSale",
            "MyExamBundleRef",
            "MyExamCard",
            "ProductCard",
            "ProductDetail",
            "UpdateBundleRequest",
            "UpdateExamListingRequest");

    private static final List<String> MOBILE_SCHEMAS = List.of(
            "MyExamBundleRef",
            "MyExamCard",
            "ProductCard",
            "ProductDetail");

    @Test
    void coverFocusSchemasAllowNullUnion() throws IOException {
        Path repoRoot = findRepoRoot();
        ObjectMapper mapper = new ObjectMapper();

        JsonNode webSpec = mapper.readTree(
                Files.readString(repoRoot.resolve("packages/api-client/openapi.json"), StandardCharsets.UTF_8));
        assertNullableFocusProperties("openapi.json", webSpec, WEB_SCHEMAS);

        JsonNode mobileSpec = mapper.readTree(
                Files.readString(repoRoot.resolve("contracts/mobile/openapi-mobile.json"), StandardCharsets.UTF_8));
        assertNullableFocusProperties("openapi-mobile.json", mobileSpec, MOBILE_SCHEMAS);
    }

    private static void assertNullableFocusProperties(String label, JsonNode spec, List<String> schemaNames) {
        JsonNode schemas = spec.path("components").path("schemas");
        for (String schemaName : schemaNames) {
            JsonNode schema = schemas.path(schemaName);
            assertThat(schema.isObject()).as("%s schema %s must exist", label, schemaName).isTrue();

            JsonNode required = schema.path("required");
            if (required.isArray()) {
                for (JsonNode req : required) {
                    assertThat(req.asText())
                            .as("%s %s.coverFocus must remain optional", label, schemaName)
                            .isNotEqualTo("coverFocus");
                }
            }

            JsonNode prop = schema.path("properties").path("coverFocus");
            assertThat(prop.isObject()).as("%s %s.coverFocus must exist", label, schemaName).isTrue();
            assertThat(prop.has("$ref"))
                    .as("%s %s.coverFocus must use anyOf union with null instead of bare $ref", label, schemaName)
                    .isFalse();
            JsonNode anyOf = prop.path("anyOf");
            assertThat(anyOf.isArray())
                    .as("%s %s.coverFocus must declare anyOf union [FocusPoint, null]", label, schemaName)
                    .isTrue();

            boolean hasFocusRef = false;
            boolean hasNullType = false;
            for (JsonNode branch : anyOf) {
                if (FOCUS_REF.equals(branch.path("$ref").asText())) {
                    hasFocusRef = true;
                }
                if ("null".equals(branch.path("type").asText())) {
                    hasNullType = true;
                }
            }
            assertThat(hasFocusRef).as("%s %s.coverFocus anyOf must include %s", label, schemaName, FOCUS_REF).isTrue();
            assertThat(hasNullType).as("%s %s.coverFocus anyOf must include {type: null}", label, schemaName).isTrue();
        }
    }

    private static Path findRepoRoot() {
        Path cur = Path.of("").toAbsolutePath().normalize();
        while (cur != null) {
            if (Files.isRegularFile(cur.resolve("packages/api-client/openapi.json"))) {
                return cur;
            }
            cur = cur.getParent();
        }
        throw new IllegalStateException("Could not locate repository root containing packages/api-client/openapi.json");
    }
}
