package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class MobileContractSchemaTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static MobileContractSchema schemaWithNumericBounds() throws Exception {
        String openApi = """
                {
                  "openapi": "3.1.0",
                  "paths": {
                    "/api/v1/test": {
                      "get": {
                        "operationId": "getMetrics",
                        "responses": {
                          "200": {
                            "content": {
                              "application/json": {
                                "schema": {
                                  "type": "object",
                                  "required": ["rate"],
                                  "properties": {
                                    "rate": {
                                      "type": "number",
                                      "format": "double",
                                      "minimum": 0,
                                      "maximum": 1
                                    },
                                    "deltaPoints": {
                                      "type": "number",
                                      "format": "double",
                                      "minimum": -100,
                                      "maximum": 100
                                    }
                                  }
                                }
                              }
                            }
                          }
                        }
                      }
                    }
                  },
                  "components": { "schemas": {} }
                }
                """;
        return new MobileContractSchema(MAPPER.readTree(openApi));
    }

    @Test
    void acceptsValuesWithinAndAtMinimumAndMaximumBounds() throws Exception {
        MobileContractSchema schema = schemaWithNumericBounds();

        assertThat(schema.validateResponse("getMetrics", 200, MAPPER.readTree("""
                {"rate": 0, "deltaPoints": -100}
                """))).isEmpty();
        assertThat(schema.validateResponse("getMetrics", 200, MAPPER.readTree("""
                {"rate": 1, "deltaPoints": 100}
                """))).isEmpty();
        assertThat(schema.validateResponse("getMetrics", 200, MAPPER.readTree("""
                {"rate": 0.45, "deltaPoints": 12.5}
                """))).isEmpty();
        assertThat(schema.validateResponse("getMetrics", 200, MAPPER.readTree("""
                {"rate": 0.5}
                """))).isEmpty();
    }

    @Test
    void reportsViolationWhenValueExceedsMaximumOrFallsBelowMinimum() throws Exception {
        MobileContractSchema schema = schemaWithNumericBounds();

        assertThat(schema.validateResponse("getMetrics", 200, MAPPER.readTree("""
                {"rate": 1.01, "deltaPoints": 100.5}
                """)))
                .extracting(MobileContractSchema.Violation::toString)
                .containsExactlyInAnyOrder(
                        "$.rate: value 1.01 > maximum 1",
                        "$.deltaPoints: value 100.5 > maximum 100");

        assertThat(schema.validateResponse("getMetrics", 200, MAPPER.readTree("""
                {"rate": -0.01, "deltaPoints": -100.5}
                """)))
                .extracting(MobileContractSchema.Violation::toString)
                .containsExactlyInAnyOrder(
                        "$.rate: value -0.01 < minimum 0",
                        "$.deltaPoints: value -100.5 < minimum -100");
    }
}
