package vn.unicom.thi360.commerce.storefront;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The commerce module reads the exam module only through {@code exam.spi} ({@code RULES.md} "Ranh giới module", plan
 * T5 AC-7): no reference to another exam package, no SQL on the {@code exam} schema. The product card's
 * {@code cardDetails} flag and figures reach the storefront projection this way only.
 */
class StorefrontModuleBoundaryTest {
    private static final Path COMMERCE = Path.of("src/main/java/vn/unicom/thi360/commerce");
    private static final String FIXTURES = "/commerce/module-boundary/";
    private static final Pattern EXAM_REFERENCE = Pattern.compile("\\bvn\\.unicom\\.thi360\\.exam\\.(?!spi\\.)\\w+");
    private static final Pattern EXAM_SCHEMA = Pattern.compile("\"[^\"\\n]*\\bexam\\.\\w+[^\"\\n]*\"");
    // A whole versioned signature domain ending in ':' is not a SQL schema reference.
    private static final Pattern SIGNATURE_DOMAIN = Pattern.compile("\"thi360(?:\\.[a-z][a-z0-9-]*)+\\.v[0-9]+:\"");

    @Test
    void commerceProductCodeReadsTheExamModuleOnlyThroughItsSpi() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(COMMERCE)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                violations.addAll(violations(COMMERCE.relativize(file).toString(), Files.readString(file)));
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void theCheckCatchesAnInternalImportAQualifiedNameAndSqlOnTheExamSchema() throws IOException {
        assertThat(violations("ImportsInternal", fixture("ImportsInternal")))
                .containsExactly("ImportsInternal: vn.unicom.thi360.exam.application");
        assertThat(violations("QualifiedInternal", fixture("QualifiedInternal")))
                .containsExactly("QualifiedInternal: vn.unicom.thi360.exam.domain");
        assertThat(violations("ReadsExamSchema", fixture("ReadsExamSchema")))
                .hasSize(2).allMatch(violation -> violation.startsWith("ReadsExamSchema: SQL "));
        assertThat(violations("UsesSpi", fixture("UsesSpi"))).isEmpty();
    }

    private static List<String> violations(String file, String source) {
        List<String> found = new ArrayList<>();
        Matcher reference = EXAM_REFERENCE.matcher(source);
        while (reference.find()) found.add(file + ": " + reference.group());
        Matcher literal = EXAM_SCHEMA.matcher(source);
        while (literal.find()) {
            if (!SIGNATURE_DOMAIN.matcher(literal.group()).matches()) {
                found.add(file + ": SQL " + literal.group());
            }
        }
        return found;
    }

    private static String fixture(String name) throws IOException {
        try (InputStream in = StorefrontModuleBoundaryTest.class.getResourceAsStream(FIXTURES + name + ".java.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
