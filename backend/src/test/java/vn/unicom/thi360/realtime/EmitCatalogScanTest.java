package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EmitCatalogScanTest {

    private final EmitCatalogScanner scanner = new EmitCatalogScanner();

    @Test
    void negativeFixtureReported() throws Exception {
        Path fixture = Path.of(
                "src", "test", "java", "vn", "unicom", "thi360", "realtime", "fixture", "UndeclaredWriter.java");
        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "attempt",
                fixture,
                Set.of("attempt.attempt"),
                List.of());

        assertThat(report.missing())
                .anySatisfy(entry -> assertThat(entry).contains("UndeclaredWriter.save"));
    }

    @Test
    void extraSqlWriteInDeclaredClassReported(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("DeclaredWriter.java");
        Files.writeString(
                file,
                """
                package test;
                public class DeclaredWriter {
                    public void mutate() {
                        jdbc.update("UPDATE attempt.attempt SET state = 'GRADING' WHERE id = ?");
                        jdbc.update("UPDATE attempt.attempt SET graded_at = now() WHERE id = ?");
                    }
                }
                """,
                StandardCharsets.UTF_8);

        List<String> catalog = List.of(
                "DeclaredWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\tattempt\tfirst update");

        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "attempt", tempDir, Set.of("attempt.attempt"), catalog);

        assertThat(report.missing())
                .anySatisfy(entry -> assertThat(entry)
                        .contains("DeclaredWriter.mutate")
                        .contains("actual=2, catalog=1"));
    }

    @Test
    void extraCaptureOfficialGradeCallReported() throws Exception {
        Path fixture = Path.of(
                "src", "test", "java", "vn", "unicom", "thi360", "realtime", "fixture", "ExtraCaptureCall.java");
        List<String> catalog = List.of(
                "ExtraCaptureCall\tpublish\tattempt.official_grade_revision\tFN_CALL\t1\tattempt\tsingle declared call");

        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "attempt",
                fixture,
                EmitCatalogScanner.MODULE_SOURCE_TABLES.get("attempt"),
                catalog);

        assertThat(report.missing())
                .anySatisfy(entry -> assertThat(entry)
                        .contains("ExtraCaptureCall.publish")
                        .contains("actual=2, catalog=1"));
    }

    @Test
    void jpaRepositorySaveDeleteAndModifyingDetected(@TempDir Path tempDir) throws Exception {
        Files.writeString(
                tempDir.resolve("SampleEntity.java"),
                """
                package test;
                import jakarta.persistence.Table;
                @Table(name = "purchase_order", schema = "commerce")
                public class SampleEntity {}
                """,
                StandardCharsets.UTF_8);
        Files.writeString(
                tempDir.resolve("SampleRepo.java"),
                """
                package test;
                import org.springframework.data.jpa.repository.JpaRepository;
                import org.springframework.data.jpa.repository.Modifying;
                public interface SampleRepo extends JpaRepository<SampleEntity, java.util.UUID> {
                    @Modifying
                    int markPaid(java.util.UUID id);
                }
                """,
                StandardCharsets.UTF_8);
        Files.writeString(
                tempDir.resolve("OrderWriter.java"),
                """
                package test;
                public class OrderWriter {
                    private final SampleRepo repo;
                    public void handle(SampleEntity e, java.util.UUID id) {
                        repo.save(e);
                        repo.markPaid(id);
                        repo.deleteById(id);
                    }
                }
                """,
                StandardCharsets.UTF_8);

        List<String> catalog = List.of(
                "OrderWriter\thandle\tcommerce.purchase_order\tJPA_SAVE\t1\torder.status\tcreated",
                "OrderWriter\thandle\tcommerce.purchase_order\tJPA_MODIFYING\t1\torder.status\tpaid",
                "OrderWriter\thandle\tcommerce.purchase_order\tJPA_DELETE\t1\tkhông phát\ttest cleanup");

        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "commerce", tempDir, Set.of("commerce.purchase_order"), catalog);

        assertThat(report.missing()).isEmpty();
        assertThat(report.stale()).isEmpty();
        assertThat(report.errors()).isEmpty();
    }

    @Test
    void lineShiftDoesNotFail(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("ShiftedWriter.java");
        Files.writeString(
                file,
                """
                package test;



                // Leading blank lines and comments shift every line number.
                public class ShiftedWriter {


                    public void insertOrder() {


                        jdbc.update("INSERT INTO commerce.purchase_order (id) VALUES (?)");
                    }
                }
                """,
                StandardCharsets.UTF_8);

        List<String> catalog = List.of(
                "ShiftedWriter\tinsertOrder\tcommerce.purchase_order\tSQL_INSERT\t1\torder.status\torder created");

        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "commerce", tempDir, Set.of("commerce.purchase_order"), catalog);

        assertThat(report.missing()).isEmpty();
        assertThat(report.stale()).isEmpty();
        assertThat(report.errors()).isEmpty();
    }

    @Test
    void moduleCatalogsMatchBackendSources() throws Exception {
        Path catalogDir = Path.of("src", "test", "resources", "realtime", "emit-catalog");
        Path backendMain = Path.of("src", "main", "java", "vn", "unicom", "thi360");

        for (Map.Entry<String, Set<String>> entry : EmitCatalogScanner.MODULE_SOURCE_TABLES.entrySet()) {
            String module = entry.getKey();
            Path tsv = catalogDir.resolve(module + ".tsv");
            assertThat(tsv).as("emit catalog file for %s", module).exists();

            List<String> lines = Files.readAllLines(tsv, StandardCharsets.UTF_8);
            EmitCatalogScanner.ScanReport report = scanner.scanModule(
                    module, backendMain.resolve(module), entry.getValue(), lines);

            assertThat(report.errors()).as("catalog errors for %s", module).isEmpty();
            assertThat(report.missing()).as("undeclared write sites for %s", module).isEmpty();
            assertThat(report.stale()).as("stale catalog rows for %s", module).isEmpty();
        }
    }
}
