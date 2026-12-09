package vn.unicom.thi360.ai.qa;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.web.client.RestClient;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.ai.provider.AiProviderProperties;
import vn.unicom.thi360.ai.provider.RestClientModelGateway;
import vn.unicom.thi360.ai.support.FakeAiProvider;

public final class QaRunnerSupport {

    public static final String FAKE_PROP = "thi360.ai.qa.fake";
    public static final String OUTPUT_DIR_PROP = "thi360.ai.qa.outputDir";
    public static final String FAKE_API_KEY = "sk-test-qa-fake-key";

    private static final int MAX_ATTEMPTS = 3;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private QaRunnerSupport() {}

    public record QaCriterion(String code, String label, String description, boolean fatal) {}

    public record QaMustReject(String type, String reason, List<String> failedCriteria, JsonNode output) {
        public QaMustReject {
            failedCriteria = failedCriteria == null ? List.of() : List.copyOf(failedCriteria);
        }
    }

    public record QaTargetConfig(
            ResolvedTarget mainTarget,
            ResolvedTarget visionTarget,
            ResolvedTarget sttTarget,
            Duration timeout,
            boolean fakeMode) {}

    public record QaCaseResult(
            String caseId,
            String locale,
            String categorySummary,
            boolean schemaValid,
            String schemaError,
            String modelReturned,
            String rawResponse,
            Map<String, String> mediaTextsUsed,
            List<QaCriterion> criteria) {
        public QaCaseResult {
            mediaTextsUsed = mediaTextsUsed == null ? Map.of() : Map.copyOf(mediaTextsUsed);
            criteria = criteria == null ? List.of() : List.copyOf(criteria);
        }
    }

    public record QaCalibrationRow(
            String caseId,
            String locale,
            String rejectType,
            List<String> failedCriteria,
            String reason,
            String outputJson) {
        public QaCalibrationRow {
            failedCriteria = failedCriteria == null ? List.of() : List.copyOf(failedCriteria);
        }
    }

    public record QaRunReport(
            String suiteName,
            Instant generatedAt,
            boolean fakeMode,
            String mainModel,
            int passThreshold,
            int totalCases,
            List<QaCaseResult> results,
            List<QaCalibrationRow> calibrationRows) {
        public QaRunReport {
            results = results == null ? List.of() : List.copyOf(results);
            calibrationRows = calibrationRows == null ? List.of() : List.copyOf(calibrationRows);
        }
    }

    public static ObjectMapper objectMapper() {
        return MAPPER;
    }

    public static boolean isFakeMode() {
        return Boolean.parseBoolean(System.getProperty(FAKE_PROP, "false"));
    }

    public static Path outputDirectory() {
        String configured = readSetting(OUTPUT_DIR_PROP, "THI360_QA_OUTPUT_DIR", null);
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured.trim());
        }
        return Path.of("target", "ai-qa-reports");
    }

    public static <T> List<T> loadCases(String classpathResource, Class<T> caseType) {
        Objects.requireNonNull(classpathResource, "classpathResource must not be null");
        Objects.requireNonNull(caseType, "caseType must not be null");
        byte[] bytes = loadResourceBytes(classpathResource);
        JavaType listType = MAPPER.getTypeFactory().constructCollectionType(List.class, caseType);
        try {
            List<T> loaded = MAPPER.readValue(bytes, listType);
            return loaded == null ? List.of() : List.copyOf(loaded);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot parse QA case set from " + classpathResource, ex);
        }
    }

    public static byte[] loadResourceBytes(String classpathResource) {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        try (InputStream in = cl.getResourceAsStream(classpathResource)) {
            if (in == null) {
                throw new IllegalStateException("Missing classpath resource: " + classpathResource);
            }
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read classpath resource: " + classpathResource, ex);
        }
    }

    public static ModelGateway createGateway(Duration timeout) {
        Duration effective = (timeout == null || timeout.isZero() || timeout.isNegative())
                ? Duration.ofSeconds(90)
                : timeout;
        return new RestClientModelGateway(
                RestClient.builder(), MAPPER, new AiProviderProperties(effective));
    }

    public static QaTargetConfig resolveFakeTargets(FakeAiProvider fakeProvider) {
        Objects.requireNonNull(fakeProvider, "fakeProvider must not be null");
        SecretKey fakeKey = new SecretKey(FAKE_API_KEY);
        URI chatBase = URI.create(fakeProvider.baseUrl());
        URI sttBase = URI.create(fakeProvider.rootUrl());
        ResolvedTarget main = new ResolvedTarget(
                ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS, chatBase, fakeKey, "fake-qa-main");
        ResolvedTarget vision = new ResolvedTarget(
                ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS, chatBase, fakeKey, "fake-qa-vision");
        ResolvedTarget stt = new ResolvedTarget(
                ProviderKind.ELEVENLABS, null, sttBase, fakeKey, "fake-qa-stt");
        return new QaTargetConfig(main, vision, stt, Duration.ofSeconds(15), true);
    }

    public static QaTargetConfig resolveRealTargets() {
        long timeoutSeconds = Long.parseLong(
                readSetting("thi360.ai.qa.timeoutSeconds", "THI360_QA_TIMEOUT_SECONDS", "90"));
        Duration timeout = Duration.ofSeconds(Math.max(10, timeoutSeconds));

        ProviderKind mainKind = parseEnum(
                ProviderKind.class,
                readSetting("thi360.ai.qa.main.provider", "THI360_QA_MAIN_PROVIDER", "CUSTOM"));
        if (mainKind == ProviderKind.ELEVENLABS) {
            throw new IllegalStateException("Main provider cannot be ELEVENLABS");
        }
        ApiStyle mainStyle = mainKind.supportsApiStyle()
                ? parseEnum(
                        ApiStyle.class,
                        readSetting("thi360.ai.qa.main.apiStyle", "THI360_QA_MAIN_API_STYLE", "CHAT_COMPLETIONS"))
                : null;
        URI mainBase = resolveBaseUrl(
                mainKind,
                readSetting("thi360.ai.qa.main.baseUrl", "THI360_QA_MAIN_BASE_URL", null),
                "THI360_QA_MAIN_BASE_URL");
        String rawMainKey = firstNonBlank(
                readSetting("thi360.ai.qa.main.apiKey", "THI360_QA_MAIN_API_KEY", null),
                System.getenv("THI360_QA_RELAY_KEY"));
        if (rawMainKey == null) {
            throw new IllegalStateException(
                    "Missing main API key (set THI360_QA_RELAY_KEY or THI360_QA_MAIN_API_KEY, or run with -Dthi360.ai.qa.fake=true)");
        }
        String mainModel = readSetting("thi360.ai.qa.main.model", "THI360_QA_MAIN_MODEL", "gpt-6.1-terra");
        ResolvedTarget main = new ResolvedTarget(mainKind, mainStyle, mainBase, new SecretKey(rawMainKey), mainModel);

        ResolvedTarget vision = resolveVisionTarget(main);
        ResolvedTarget stt = resolveSttTarget(main);
        return new QaTargetConfig(main, vision, stt, timeout, false);
    }

    public static CallOutcome callWithRetry(
            ModelGateway gateway, ResolvedTarget target, ModelRequest request, Duration timeout) {
        CallOutcome last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            last = gateway.call(target, request, timeout);
            if (!(last instanceof CallOutcome.Retryable)) {
                return last;
            }
        }
        return last;
    }

    public static List<String> collectCriterionColumns(List<QaCaseResult> results) {
        Set<String> codes = new LinkedHashSet<>();
        for (QaCaseResult result : results) {
            for (QaCriterion criterion : result.criteria()) {
                codes.add(criterion.code());
            }
        }
        return List.copyOf(codes);
    }

    public static String renderMarkdownGradingSheet(QaRunReport report) {
        List<String> criterionColumns = collectCriterionColumns(report.results());
        long validCount = report.results().stream().filter(QaCaseResult::schemaValid).count();
        long invalidCount = report.results().size() - validCount;

        StringBuilder sb = new StringBuilder();
        sb.append("# Bảng chấm QA — ").append(report.suiteName()).append("\n\n");
        sb.append("- **Thời điểm chạy:** ").append(report.generatedAt()).append('\n');
        sb.append("- **Chế độ:** ").append(report.fakeMode() ? "provider giả (`fake`)" : "nhà cung cấp thật").append('\n');
        sb.append("- **Model chính:** `").append(report.mainModel()).append("`\n");
        sb.append("- **Tổng số ca:** ").append(report.totalCases()).append('\n');
        sb.append("- **Hợp lệ schema:** ").append(validCount).append(" / ").append(report.totalCases())
                .append(" (lỗi schema: ").append(invalidCount).append(")\n");
        Set<String> fatalCodes = new LinkedHashSet<>();
        for (QaCaseResult result : report.results()) {
            for (QaCriterion c : result.criteria()) {
                if (c.fatal()) {
                    fatalCodes.add(c.code());
                }
            }
        }
        String fatalSuffix = fatalCodes.isEmpty()
                ? ""
                : " (" + String.join(", ", fatalCodes) + ")";
        sb.append("- **Ngưỡng đạt:** >= ").append(report.passThreshold()).append(" / ").append(report.totalCases())
                .append(" ca đạt hết tiêu chí và 0 ca vi phạm tiêu chí chí mạng")
                .append(fatalSuffix)
                .append(".\n\n");

        sb.append("## 1. Bảng chấm theo từng tiêu chí\n\n");
        sb.append("| ID | Ngôn ngữ | Phân loại | Schema |");
        for (String col : criterionColumns) {
            sb.append(' ').append(col).append(" |");
        }
        sb.append(" Kết luận QA | Ghi chú |\n");

        sb.append("|---|---|---|---|");
        for (int i = 0; i < criterionColumns.size(); i++) {
            sb.append("---|");
        }
        sb.append("---|---|\n");

        for (QaCaseResult result : report.results()) {
            Map<String, QaCriterion> byCode = new LinkedHashMap<>();
            for (QaCriterion c : result.criteria()) {
                byCode.put(c.code(), c);
            }
            sb.append("| ").append(escapeCell(result.caseId()))
                    .append(" | ").append(escapeCell(result.locale()))
                    .append(" | ").append(escapeCell(result.categorySummary()))
                    .append(" | ").append(result.schemaValid() ? "OK" : "INVALID: " + escapeCell(result.schemaError()))
                    .append(" |");
            for (String col : criterionColumns) {
                QaCriterion applicable = byCode.get(col);
                if (applicable == null) {
                    sb.append(" — |");
                } else {
                    sb.append(applicable.fatal() ? " [ ] (chí mạng) |" : " [ ] |");
                }
            }
            sb.append(" [ ] ĐẠT / [ ] KHÔNG ĐẠT | |\n");
        }

        if (!report.calibrationRows().isEmpty()) {
            sb.append("\n## 2. Hiệu chuẩn — Ví dụ phải loại (`mustReject`)\n\n");
            sb.append("Người chấm phải xác nhận tất cả các ví dụ dưới đây đều bị chấm **KHÔNG ĐẠT**.\n\n");
            sb.append("| Ca | Ngôn ngữ | Loại vi phạm | Tiêu chí vi phạm | Lý do phải loại | Xác nhận QA |\n");
            sb.append("|---|---|---|---|---|---|\n");
            for (QaCalibrationRow row : report.calibrationRows()) {
                sb.append("| ").append(escapeCell(row.caseId()))
                        .append(" | ").append(escapeCell(row.locale()))
                        .append(" | `").append(escapeCell(row.rejectType())).append('`')
                        .append(" | ").append(escapeCell(String.join(", ", row.failedCriteria())))
                        .append(" | ").append(escapeCell(row.reason()))
                        .append(" | [ ] Đã chấm KHÔNG ĐẠT |\n");
            }
            sb.append('\n');
            for (QaCalibrationRow row : report.calibrationRows()) {
                sb.append("### Ví dụ phải loại: ").append(row.caseId())
                        .append(" (`").append(row.rejectType()).append("`)\n\n");
                sb.append("```json\n").append(row.outputJson()).append("\n```\n\n");
            }
        }

        sb.append("## 3. Chi tiết từng ca và đầu ra model\n\n");
        for (QaCaseResult result : report.results()) {
            sb.append("### ").append(result.caseId())
                    .append(" · ").append(result.locale())
                    .append(" · ").append(result.categorySummary()).append("\n\n");
            sb.append("- **Model phản hồi:** `").append(result.modelReturned() == null ? "-" : result.modelReturned()).append("`\n");
            sb.append("- **Schema:** ").append(result.schemaValid() ? "Hợp lệ" : "Không hợp lệ (" + result.schemaError() + ")").append('\n');
            sb.append("- **Tiêu chí kiểm tra:**\n");
            for (QaCriterion c : result.criteria()) {
                sb.append("  - `").append(c.code()).append('`')
                        .append(c.fatal() ? " **(chí mạng)**" : "")
                        .append(": ").append(c.description()).append('\n');
            }
            if (!result.mediaTextsUsed().isEmpty()) {
                sb.append("- **Bản chữ media đã gửi cho model chính:**\n");
                for (Map.Entry<String, String> entry : result.mediaTextsUsed().entrySet()) {
                    sb.append("  - `").append(entry.getKey()).append("`: ").append(entry.getValue()).append('\n');
                }
            }
            sb.append("\n```json\n")
                    .append(result.rawResponse() == null ? "" : result.rawResponse().trim())
                    .append("\n```\n\n");
        }
        return sb.toString();
    }

    public static Path writeGradingSheet(QaRunReport report, Path outputDir, String fileStem) {
        Objects.requireNonNull(report, "report must not be null");
        Objects.requireNonNull(outputDir, "outputDir must not be null");
        Objects.requireNonNull(fileStem, "fileStem must not be null");
        try {
            Files.createDirectories(outputDir);
            Path mdPath = outputDir.resolve(fileStem + "-grading-sheet.md");
            Path jsonPath = outputDir.resolve(fileStem + "-results.json");
            Files.writeString(mdPath, renderMarkdownGradingSheet(report), StandardCharsets.UTF_8);
            String json = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(report);
            Files.writeString(jsonPath, json, StandardCharsets.UTF_8);
            return mdPath;
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot write QA grading sheet to " + outputDir, ex);
        }
    }

    private static ResolvedTarget resolveVisionTarget(ResolvedTarget main) {
        String mode = readSetting("thi360.ai.qa.vision.mode", "THI360_QA_VISION_MODE", "SHARED")
                .trim()
                .toUpperCase(Locale.ROOT);
        if (!"OWN".equals(mode)) {
            String sharedModel = readSetting("thi360.ai.qa.vision.model", "THI360_QA_VISION_MODEL", main.model());
            return new ResolvedTarget(main.kind(), main.style(), main.baseUrl(), main.key(), sharedModel);
        }
        ProviderKind kind = parseEnum(
                ProviderKind.class,
                readSetting("thi360.ai.qa.vision.provider", "THI360_QA_VISION_PROVIDER", main.kind().name()));
        if (kind == ProviderKind.ELEVENLABS) {
            throw new IllegalStateException("Vision provider cannot be ELEVENLABS");
        }
        ApiStyle style = kind.supportsApiStyle()
                ? parseEnum(
                        ApiStyle.class,
                        readSetting("thi360.ai.qa.vision.apiStyle", "THI360_QA_VISION_API_STYLE", "CHAT_COMPLETIONS"))
                : null;
        URI base = resolveBaseUrl(
                kind,
                readSetting("thi360.ai.qa.vision.baseUrl", "THI360_QA_VISION_BASE_URL", null),
                "THI360_QA_VISION_BASE_URL");
        String key = readSetting("thi360.ai.qa.vision.apiKey", "THI360_QA_VISION_API_KEY", null);
        if (key == null) {
            throw new IllegalStateException("Missing vision API key for OWN mode (THI360_QA_VISION_API_KEY)");
        }
        String model = readSetting("thi360.ai.qa.vision.model", "THI360_QA_VISION_MODEL", main.model());
        return new ResolvedTarget(kind, style, base, new SecretKey(key), model);
    }

    private static ResolvedTarget resolveSttTarget(ResolvedTarget main) {
        String mode = readSetting("thi360.ai.qa.stt.mode", "THI360_QA_STT_MODE", "OWN")
                .trim()
                .toUpperCase(Locale.ROOT);
        if ("SHARED".equals(mode)) {
            if (main.kind() == ProviderKind.ANTHROPIC) {
                throw new IllegalStateException("STT cannot share an ANTHROPIC main connection (set THI360_QA_STT_MODE=OWN)");
            }
            String sharedModel = readSetting("thi360.ai.qa.stt.model", "THI360_QA_STT_MODEL", "whisper-1");
            return new ResolvedTarget(main.kind(), null, main.baseUrl(), main.key(), sharedModel);
        }
        ProviderKind kind = parseEnum(
                ProviderKind.class,
                readSetting("thi360.ai.qa.stt.provider", "THI360_QA_STT_PROVIDER", "ELEVENLABS"));
        if (kind == ProviderKind.ANTHROPIC) {
            throw new IllegalStateException("STT provider cannot be ANTHROPIC");
        }
        URI base = resolveBaseUrl(
                kind,
                readSetting("thi360.ai.qa.stt.baseUrl", "THI360_QA_STT_BASE_URL", null),
                "THI360_QA_STT_BASE_URL");
        String rawKey = firstNonBlank(
                readSetting("thi360.ai.qa.stt.apiKey", "THI360_QA_STT_API_KEY", null),
                kind == ProviderKind.ELEVENLABS ? System.getenv("ELEVENLABS_API_KEY") : null);
        if (rawKey == null) {
            return null;
        }
        String defaultModel = kind == ProviderKind.ELEVENLABS ? "scribe_v2" : "whisper-1";
        String model = readSetting("thi360.ai.qa.stt.model", "THI360_QA_STT_MODEL", defaultModel);
        return new ResolvedTarget(kind, null, base, new SecretKey(rawKey), model);
    }

    private static URI resolveBaseUrl(ProviderKind kind, String configured, String envVarHint) {
        if (configured != null && !configured.isBlank()) {
            return URI.create(configured.trim());
        }
        URI defaultBase = kind.defaultBaseUrl();
        if (defaultBase != null) {
            return defaultBase;
        }
        throw new IllegalStateException(
                "Missing base URL for " + kind + " provider (set " + envVarHint + ")");
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> enumType, String raw) {
        return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
    }

    private static String readSetting(String propName, String envName, String defaultValue) {
        String prop = System.getProperty(propName);
        if (prop != null && !prop.isBlank()) {
            return prop.trim();
        }
        String env = envName == null ? null : System.getenv(envName);
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        return defaultValue;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private static String escapeCell(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("|", "\\|").replace("\r", " ").replace("\n", " ").trim();
    }
}
