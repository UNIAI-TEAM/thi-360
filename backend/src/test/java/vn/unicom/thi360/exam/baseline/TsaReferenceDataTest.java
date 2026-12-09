package vn.unicom.thi360.exam.baseline;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The totals are those the specification states apart from the tables (4640eff7: AC-9, R-4, R-5). */
class TsaReferenceDataTest {
    private static final String SPEC = "4640eff7";

    @Test
    void appendixAHoldsFortyPositionsWithTheStatedTotals() throws Exception {
        JsonNode data = read("appendix-a.json");
        List<JsonNode> positions = list(data.path("positions"));
        assertThat(data.path("specSha").asText()).isEqualTo(SPEC);
        assertThat(positions).hasSize(40);
        assertThat(positions).extracting(row -> row.path("position").asInt()).isEqualTo(sequence(40));
        assertThat(count(positions, "grade")).isEqualTo(Map.of("10", 6, "11", 15, "12", 19));
        assertThat(count(positions, "difficulty")).isEqualTo(Map.of("NB", 4, "TH", 17, "VD", 14, "VDC", 5));
        assertThat(count(positions, "answerType"))
                .isEqualTo(Map.of("SINGLE_CHOICE", 20, "SHORT_ANSWER", 11, "TRUE_FALSE", 7, "MATCHING", 2));
        assertThat(positions).allSatisfy(row -> {
            assertThat(row.path("topic").asText()).isNotBlank();
            assertThat(row.path("content").asText()).isNotBlank();
            assertThat(row.path("mapid")).isNotEmpty();
        });
        assertThat(positions.stream().filter(row -> row.path("group").isTextual()).map(row -> row.path("position").asInt()))
                .containsExactly(39, 40);
    }

    @ParameterizedTest
    @CsvSource({"LY,11,14,5,5,4,3,5,6", "HOA,13,13,3,5,5,3,6,4", "SINH,11,13,3,3,7,3,6,4"})
    void appendixBHoldsEveryRowWithTheStatedTotals(String subject, int rows, int questions, int grade10, int grade11,
            int grade12, int recognition, int comprehension, int application) throws Exception {
        JsonNode data = read("appendix-b.json");
        assertThat(data.path("specSha").asText()).isEqualTo(SPEC);
        assertThat(data.path("rows")).hasSize(35);
        List<JsonNode> own = list(data.path("rows")).stream()
                .filter(row -> subject.equals(row.path("subject").asText())).toList();
        assertThat(own).hasSize(rows).allSatisfy(row -> {
            assertThat(row.path("topic").asText()).isNotBlank();
            assertThat(row.path("mapid")).isNotEmpty();
            assertThat(row.path("total").asInt())
                    .isEqualTo(row.path("NB").asInt() + row.path("TH").asInt() + row.path("VD").asInt());
        });
        assertThat(sum(own, "total")).isEqualTo(questions);
        assertThat(sum(own, "NB")).isEqualTo(recognition);
        assertThat(sum(own, "TH")).isEqualTo(comprehension);
        assertThat(sum(own, "VD")).isEqualTo(application);
        assertThat(sum(ofGrade(own, 10), "total")).isEqualTo(grade10);
        assertThat(sum(ofGrade(own, 11), "total")).isEqualTo(grade11);
        assertThat(sum(ofGrade(own, 12), "total")).isEqualTo(grade12);
    }

    @Test
    void theReadingSourceIsOneNodeWithThreeChildren() throws Exception {
        JsonNode data = read("appendix-b.json");
        assertThat(data.path("readingSource").asText()).isEqualTo("VAN12-13282");
        assertThat(list(data.path("readingSourceChildren"))).extracting(row -> row.path("code").asText())
                .containsExactly("VAN12-13283", "VAN12-13284", "VAN12-13285");
    }

    @Test
    void readingHoldsTenPositionsWithTheStatedTotals() throws Exception {
        JsonNode data = read("reading-positions.json");
        List<JsonNode> positions = list(data.path("positions"));
        assertThat(data.path("specSha").asText()).isEqualTo(SPEC);
        assertThat(data.path("sets").asInt()).isEqualTo(2);
        assertThat(data.path("setSize").asInt()).isEqualTo(10);
        assertThat(positions).extracting(row -> row.path("position").asInt()).isEqualTo(sequence(10));
        assertThat(positions).allSatisfy(row -> assertThat(row.path("skill").asText()).isNotBlank());
        assertThat(count(positions, "answerType")).isEqualTo(Map.of("SINGLE_CHOICE", 7, "TRUE_FALSE", 2, "SHORT_ANSWER", 1));
        assertThat(count(positions, "difficulty")).isEqualTo(Map.of("NB", 2, "TH", 4, "VD", 4));
    }

    private static JsonNode read(String name) throws Exception {
        try (var in = TsaReferenceDataTest.class.getResourceAsStream("/tsa/" + name)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> rows = new ArrayList<>();
        array.forEach(rows::add);
        return rows;
    }

    private static List<JsonNode> ofGrade(List<JsonNode> rows, int grade) {
        return rows.stream().filter(row -> row.path("grade").asInt() == grade).toList();
    }

    private static int sum(List<JsonNode> rows, String field) {
        return rows.stream().mapToInt(row -> row.path(field).asInt()).sum();
    }

    private static Map<String, Integer> count(List<JsonNode> rows, String field) {
        Map<String, Integer> counts = new TreeMap<>();
        rows.forEach(row -> counts.merge(row.path(field).asText(), 1, Integer::sum));
        return counts;
    }

    private static List<Integer> sequence(int size) {
        return java.util.stream.IntStream.rangeClosed(1, size).boxed().toList();
    }
}
