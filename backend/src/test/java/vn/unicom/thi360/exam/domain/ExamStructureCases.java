package vn.unicom.thi360.exam.domain;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reads the case files shared by the server and the web, {@code contracts/exam-structure/cases/*.json}. */
final class ExamStructureCases {
    static final ObjectMapper MAPPER = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private ExamStructureCases() {
    }

    static JsonNode read(String file) {
        try {
            return MAPPER.readTree(casesDir().resolve(file).toFile());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static List<BigDecimal> decimals(JsonNode array) {
        List<BigDecimal> values = new ArrayList<>();
        array.forEach(value -> values.add(value.decimalValue()));
        return values;
    }

    static int[] ints(JsonNode array) {
        int[] values = new int[array.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = array.get(i).intValue();
        }
        return values;
    }

    private static Path casesDir() {
        for (Path candidate : List.of(Path.of("..", "contracts", "exam-structure", "cases"),
                Path.of("contracts", "exam-structure", "cases"))) {
            if (Files.isDirectory(candidate)) {
                return candidate.normalize();
            }
        }
        throw new IllegalStateException("Could not locate contracts/exam-structure/cases");
    }
}
