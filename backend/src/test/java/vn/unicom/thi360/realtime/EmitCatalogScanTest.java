package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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

    @Test
    @Timeout(value = 2, unit = TimeUnit.SECONDS)
    void longTextBlockFixtureScansWithoutOverflowOrHang() throws Exception {
        Path fixture = Path.of(
                "src", "test", "java", "vn", "unicom", "thi360", "realtime", "fixture", "LongTextBlockWriter.java");
        List<String> catalog = List.of(
                "LongTextBlockWriter\trecordTask\tai.task\tSQL_INSERT\t1\tattempt\ttask created",
                "LongTextBlockWriter\tmarkTaskRunning\tai.task\tSQL_UPDATE\t1\tkhông phát\tclaim lease");

        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "ai",
                fixture,
                EmitCatalogScanner.MODULE_SOURCE_TABLES.get("ai"),
                catalog);

        assertThat(report.errors()).isEmpty();
        assertThat(report.missing()).isEmpty();
        assertThat(report.stale()).isEmpty();
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void allBackendMainSourcesScanUnderOneSecondPerFile() throws Exception {
        Path mainRoot = Path.of("src", "main", "java");
        List<Path> javaFiles;
        try (Stream<Path> stream = Files.walk(mainRoot)) {
            javaFiles = stream.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
        assertThat(javaFiles).isNotEmpty();

        Set<String> observedNames = new HashSet<>();
        long perFileBudgetNanos = TimeUnit.SECONDS.toNanos(1);
        for (Path file : javaFiles) {
            observedNames.add(file.getFileName().toString());
            long started = System.nanoTime();
            EmitCatalogScanner.ScanReport report =
                    scanner.scanFiles("scan", List.of(file), Set.of(), List.of(), Map.of());
            long elapsedNanos = System.nanoTime() - started;

            assertThat(report.errors()).as("scan errors for %s", file).isEmpty();
            assertThat(elapsedNanos)
                    .as("scan duration for %s should stay under 1s (was %d ms)",
                            file, TimeUnit.NANOSECONDS.toMillis(elapsedNanos))
                    .isLessThan(perFileBudgetNanos);
        }

        assertThat(observedNames)
                .contains(
                        "CommentaryPromptBuilder.java",
                        "AiReportSourceAdapter.java",
                        "EssayDraftPromptBuilder.java",
                        "ExplanationPromptBuilder.java",
                        "AiTaskRepository.java",
                        "PracticeAnalysisRepository.java");
    }

    @Test
    void multiTopicColumnSixAcceptedAndCountUnchanged(@TempDir Path tempDir) throws Exception {
        Files.writeString(
                tempDir.resolve("MultiTopicWriter.java"),
                """
                package test;
                public class MultiTopicWriter {
                    public void finalizeGrade() {
                        jdbc.update("UPDATE attempt.essay_grade SET score = ? WHERE id = ?");
                    }

                    public void completeTask() {
                        jdbc.update("UPDATE attempt.attempt SET state = 'GRADED' WHERE id = ?");
                    }
                }
                """,
                StandardCharsets.UTF_8);

        List<String> validCatalog = List.of(
                "MultiTopicWriter\tfinalizeGrade\tattempt.essay_grade\tSQL_UPDATE\t1\tattempt,ops.queues\tgrade and queue",
                "MultiTopicWriter\tcompleteTask\tattempt.attempt\tSQL_UPDATE\t1\tattempt, practice.commentary\tattempt and commentary");

        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "attempt", tempDir, Set.of("attempt.essay_grade", "attempt.attempt"), validCatalog);

        assertThat(report.errors()).isEmpty();
        assertThat(report.missing()).isEmpty();
        assertThat(report.stale()).isEmpty();

        List<String> inflatedCountCatalog = List.of(
                "MultiTopicWriter\tfinalizeGrade\tattempt.essay_grade\tSQL_UPDATE\t2\tattempt,ops.queues\twrong count",
                "MultiTopicWriter\tcompleteTask\tattempt.attempt\tSQL_UPDATE\t1\tattempt,practice.commentary\tok");

        EmitCatalogScanner.ScanReport staleReport = scanner.scanModule(
                "attempt", tempDir, Set.of("attempt.essay_grade", "attempt.attempt"), inflatedCountCatalog);

        assertThat(staleReport.errors()).isEmpty();
        assertThat(staleReport.stale())
                .anySatisfy(entry -> assertThat(entry)
                        .contains("MultiTopicWriter.finalizeGrade")
                        .contains("actual=1, catalog=2"));
    }

    @Test
    void invalidMultiTopicOutcomesRejected(@TempDir Path tempDir) throws Exception {
        Files.writeString(
                tempDir.resolve("OutcomeSampleWriter.java"),
                """
                package test;
                public class OutcomeSampleWriter {
                    public void mutate() {
                        jdbc.update("UPDATE attempt.attempt SET state = 'GRADED' WHERE id = ?");
                    }
                }
                """,
                StandardCharsets.UTF_8);

        List<String> invalidCatalog = List.of(
                "OutcomeSampleWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\tkhông phát,attempt\tmixed",
                "OutcomeSampleWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\tattempt,không phát\tmixed",
                "OutcomeSampleWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\tattempt,unknown.topic\tbad topic",
                "OutcomeSampleWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\tattempt,\ttrailing comma",
                "OutcomeSampleWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\t,attempt\tleading comma",
                "OutcomeSampleWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\tattempt,,ops.queues\tempty entry",
                "OutcomeSampleWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\tattempt,attempt\tduplicate",
                "OutcomeSampleWriter\tmutate\tattempt.attempt\tSQL_UPDATE\t1\tkhông phát\t");

        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "attempt", tempDir, Set.of("attempt.attempt"), invalidCatalog);

        assertThat(report.errors()).hasSize(8);
    }
}
