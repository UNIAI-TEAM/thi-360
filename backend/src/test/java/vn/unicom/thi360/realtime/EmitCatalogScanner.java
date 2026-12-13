package vn.unicom.thi360.realtime;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

public final class EmitCatalogScanner {

    public record ScanReport(List<String> missing, List<String> stale) {
        public static ScanReport empty() {
            return new ScanReport(List.of(), List.of());
        }
    }

    public ScanReport scanModule(
            String moduleName,
            Path sourceRoot,
            Set<String> sourceTables,
            List<String> catalogLines) throws IOException {
        return ScanReport.empty();
    }
}
