package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * K-12 unit verification for {@link MobileFixtureCertifier#assertLegacyNodesMatch}: exact declared paths pass,
 * undeclared extra keys fail, mutated legacy static values fail, and missing declared paths fail.
 */
class MobileFixtureCertifierTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void passesWhenOnlyExactDeclaredAddedPathsArePresent() throws Exception {
        JsonNode expected = mapper.readTree("""
                {
                  "items": [
                    {"code": "EXAM-1", "coverUrl": null, "bundles": []},
                    {"code": "EXAM-2", "coverUrl": null, "bundles": [{"bundleId": "b1", "coverUrl": null}]}
                  ]
                }
                """);
        JsonNode actual = mapper.readTree("""
                {
                  "items": [
                    {"code": "EXAM-1", "coverUrl": null, "coverFocus": null, "bundles": []},
                    {"code": "EXAM-2", "coverUrl": null, "coverFocus": null,
                     "bundles": [{"bundleId": "b1", "coverUrl": null, "coverFocus": null}]}
                  ]
                }
                """);

        assertThatCode(() -> MobileFixtureCertifier.assertLegacyNodesMatch(
                "legacy.json", expected, actual, Set.of(),
                Set.of("$.items[*].coverFocus", "$.items[*].bundles[*].coverFocus")))
                .doesNotThrowAnyException();
    }

    @Test
    void failsWhenResponseContainsUndeclaredThirdKey() throws Exception {
        JsonNode expected = mapper.readTree("""
                {"code": "EXAM-1", "coverUrl": null}
                """);
        JsonNode actual = mapper.readTree("""
                {"code": "EXAM-1", "coverUrl": null, "coverFocus": null, "unexpectedExtra": 123}
                """);

        assertThatThrownBy(() -> MobileFixtureCertifier.assertLegacyNodesMatch(
                "legacy.json", expected, actual, Set.of(), Set.of("$.coverFocus")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("unexpectedExtra");
    }

    @Test
    void failsWhenLegacyStaticValueChanged() throws Exception {
        JsonNode expected = mapper.readTree("""
                {"code": "EXAM-1", "name": "Original", "coverUrl": null}
                """);
        JsonNode actual = mapper.readTree("""
                {"code": "EXAM-1", "name": "Mutated", "coverUrl": null, "coverFocus": null}
                """);

        assertThatThrownBy(() -> MobileFixtureCertifier.assertLegacyNodesMatch(
                "legacy.json", expected, actual, Set.of(), Set.of("$.coverFocus")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("$.name");
    }

    @Test
    void failsWhenDeclaredAddedPathIsMissingFromResponse() throws Exception {
        JsonNode expected = mapper.readTree("""
                {"code": "EXAM-1", "coverUrl": null}
                """);
        JsonNode actual = mapper.readTree("""
                {"code": "EXAM-1", "coverUrl": null}
                """);

        assertThatThrownBy(() -> MobileFixtureCertifier.assertLegacyNodesMatch(
                "legacy.json", expected, actual, Set.of(), Set.of("$.coverFocus")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("coverFocus");
    }
}
