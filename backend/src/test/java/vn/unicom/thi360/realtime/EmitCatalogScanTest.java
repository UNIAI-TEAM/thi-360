package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EmitCatalogScanTest {

    private final EmitCatalogScanner scanner = new EmitCatalogScanner();

    @Test
    void negativeFixtureReported() throws Exception {
        Path fixtureDir = Path.of("src", "test", "java", "vn", "unicom", "thi360", "realtime", "fixture");
        EmitCatalogScanner.ScanReport report = scanner.scanModule(
                "attempt",
                fixtureDir,
                Set.of("attempt.attempt"),
                List.of());

        assertThat(report.missing())
                .anySatisfy(entry -> assertThat(entry).contains("UndeclaredWriter.save"));
    }
}
