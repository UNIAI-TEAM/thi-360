package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.MobileContractFixturesIT;

class MobileFixtureInventoryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Pattern JWT_PATTERN = Pattern.compile("eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}");
    private static final Pattern HEX_HMAC_PATTERN = Pattern.compile("(?i)vnp_SecureHash=[0-9a-f]{64,}");
    private static final Pattern BEARER_REAL_PATTERN = Pattern.compile("Bearer\\s+eyJ[A-Za-z0-9_-]+");
    private static final Set<String> FORBIDDEN_SECRET_KEYS = Set.of(
            "password",
            "currentPassword",
            "oldPassword",
            "newPassword",
            "passwordHash",
            "secret",
            "secretKey",
            "clientSecret",
            "hashSecret",
            "otp",
            "otpCode",
            "verificationCode",
            "codeHash",
            "gradingError",
            "gradingGuide",
            "rubric",
            "sampleAnswer",
            "commonMistakes");

    private static final Map<String, String> NEW_PREFIX_TO_OPERATION = buildNewPrefixMap();

    private static final Set<String> EXPECTED_FIXTURES = buildExpectedFixtures();

    record FixtureIndexEntry(
            String file,
            String operationId,
            String method,
            String path,
            int status,
            String variant) {}

    @Test
    void expectedNamesPresent() throws IOException {
        Set<String> onDisk = listFixturesOnDisk();
        assertThat(onDisk)
                .as("committed fixtures in contracts/mobile/{api,auth} must match exact BE-1 inventory")
                .containsExactlyInAnyOrderElementsOf(EXPECTED_FIXTURES);
    }

    @Test
    void allFixturesCertifiedByItsAndFollowNamingRules() throws IOException {
        Set<String> certifiedUnion = new TreeSet<>();
        List<Set<String>> itSets = List.of(
                MobileContractFixturesIT.Fixtures.SET,
                vn.unicom.thi360.identity.SupportMobileFixtureIT.Fixtures.SET,
                vn.unicom.thi360.identity.EvidenceAdmissionIT.Fixtures.SET,
                MobileCatalogFixturesIT.Fixtures.SET,
                MobileCommerceFixturesIT.Fixtures.SET,
                MobileMyExamsFixturesIT.Fixtures.SET,
                MobileAttemptFixturesIT.Fixtures.SET,
                MobileAttemptContentFixturesIT.Fixtures.SET,
                MobileResultFixturesIT.Fixtures.SET,
                MobileNotificationFixturesIT.Fixtures.SET,
                MobilePushDeviceFixturesIT.Fixtures.SET,
                RealtimeContractFixturesIT.Fixtures.SET,
                vn.unicom.thi360.attempt.ResultViewRemovalMatrixIT.Fixtures.SET,
                MobileProfileFixturesIT.Fixtures.SET,
                MeAccountDeletionContractIT.Fixtures.SET,
                TsaMobileContractIT.Fixtures.SET,
                MobileAiFixturesIT.Fixtures.SET,
                vn.unicom.thi360.shared.appversion.AppVersionPolicyIT.Fixtures.SET);

        for (Set<String> set : itSets) {
            for (String file : set) {
                assertThat(certifiedUnion.add(file))
                        .as("duplicate fixture declared across ITs: %s", file)
                        .isTrue();
            }
        }

        Set<String> onDisk = listFixturesOnDisk();
        assertThat(onDisk)
                .as("every fixture on disk must be certified by exactly one IT")
                .containsExactlyInAnyOrderElementsOf(certifiedUnion);

        Set<String> phase1 = MobileContractFixturesIT.Fixtures.SET;
        for (String file : onDisk) {
            if (phase1.contains(file)) {
                continue;
            }
            assertThat(file).as("new fixture must live under api/: %s", file).startsWith("api/");
            assertMatchesPrefixRule(file);
        }
    }

    @Test
    void indexMatchesFolder() throws IOException {
        List<FixtureIndexEntry> entries = readIndex();
        Set<String> onDisk = listFixturesOnDisk();

        List<String> filesInOrder = entries.stream().map(FixtureIndexEntry::file).toList();
        List<String> sortedCopy = new ArrayList<>(filesInOrder);
        sortedCopy.sort(String::compareTo);
        assertThat(filesInOrder)
                .as("contracts/mobile/api/index.json must be sorted by file with no duplicates")
                .containsExactlyElementsOf(sortedCopy);

        Set<String> uniqueIndexed = new TreeSet<>(filesInOrder);
        assertThat(uniqueIndexed).hasSameSizeAs(filesInOrder);
        assertThat(uniqueIndexed)
                .as("index.json entries must match files on disk two-way")
                .containsExactlyInAnyOrderElementsOf(onDisk);
    }

    @Test
    void indexMatchesContract() throws IOException {
        List<FixtureIndexEntry> entries = readIndex();
        JsonNode spec = MAPPER.readTree(Files.readString(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"),
                StandardCharsets.UTF_8));

        Map<String, OperationMeta> opsById = new HashMap<>();
        spec.path("paths").fields().forEachRemaining(pathEntry -> {
            String path = pathEntry.getKey();
            pathEntry.getValue().fields().forEachRemaining(methodEntry -> {
                String method = methodEntry.getKey().toUpperCase(Locale.ROOT);
                if (!Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE").contains(method)) {
                    return;
                }
                JsonNode opNode = methodEntry.getValue();
                String operationId = opNode.path("operationId").asText();
                Set<Integer> statuses = new TreeSet<>();
                opNode.path("responses").fieldNames().forEachRemaining(code -> {
                    if (code.matches("\\d{3}")) {
                        statuses.add(Integer.parseInt(code));
                    }
                });
                opsById.put(operationId, new OperationMeta(operationId, method, path, statuses));
            });
        });

        Pattern statusInName = Pattern.compile("-(\\d{3})(?:-[a-z0-9-]+)?\\.json$");
        for (FixtureIndexEntry entry : entries) {
            assertThat(entry.file()).isNotBlank();
            assertThat(entry.operationId()).isNotBlank();
            assertThat(entry.method()).isNotBlank();
            assertThat(entry.path()).startsWith("/api/v1/");
            assertThat(entry.variant()).isNotNull();

            OperationMeta meta = opsById.get(entry.operationId());
            assertThat(meta)
                    .as("operationId %s in index.json for %s must exist in openapi-mobile.json", entry.operationId(), entry.file())
                    .isNotNull();
            assertThat(entry.method())
                    .as("method mismatch for %s", entry.file())
                    .isEqualTo(meta.method());
            assertThat(entry.path())
                    .as("path mismatch for %s", entry.file())
                    .isEqualTo(meta.path());
            assertThat(meta.statuses())
                    .as("status %d for %s must be declared in OpenAPI responses of %s",
                            entry.status(), entry.file(), entry.operationId())
                    .contains(entry.status());

            Matcher m = statusInName.matcher(entry.file());
            assertThat(m.find()).as("filename must carry HTTP status: %s", entry.file()).isTrue();
            assertThat(Integer.parseInt(m.group(1)))
                    .as("index.json status must equal HTTP status in filename %s", entry.file())
                    .isEqualTo(entry.status());
        }
    }

    @Test
    void noSecretsInFixtures() throws IOException {
        Path mobileDir = MobileFixtureCertifier.contractsMobileDir();
        for (String rel : listFixturesOnDisk()) {
            String raw = Files.readString(mobileDir.resolve(rel), StandardCharsets.UTF_8);
            assertThat(JWT_PATTERN.matcher(raw).find())
                    .as("%s must not contain real JWTs", rel)
                    .isFalse();
            assertThat(HEX_HMAC_PATTERN.matcher(raw).find())
                    .as("%s must not contain real 64+ hex VNPAY signatures", rel)
                    .isFalse();
            assertThat(BEARER_REAL_PATTERN.matcher(raw).find())
                    .as("%s must not contain real Bearer tokens", rel)
                    .isFalse();
            assertThat(raw)
                    .as("%s must not contain test password literal", rel)
                    .doesNotContain("Valid@1234")
                    .doesNotContain("Wrong@1234")
                    .doesNotContain("Wrong@9999");

            JsonNode root = MAPPER.readTree(raw);
            assertNoForbiddenKeys(rel, "$", root);
        }
    }

    private static void assertNoForbiddenKeys(String file, String path, JsonNode node) {
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                String key = entry.getKey();
                JsonNode val = entry.getValue();
                assertThat(FORBIDDEN_SECRET_KEYS)
                        .as("forbidden secret/internal key %s at %s.%s in %s", key, path, key, file)
                        .doesNotContain(key);
                if (("accessToken".equals(key) || "refreshToken".equals(key)) && val.isTextual()) {
                    assertThat(val.asText())
                            .as("%s.%s in %s must be a static fixture placeholder", path, key, file)
                            .startsWith("fixture-");
                }
                assertNoForbiddenKeys(file, path + "." + key, val);
            });
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoForbiddenKeys(file, path + "[" + i + "]", node.get(i));
            }
        }
    }

    private static void assertMatchesPrefixRule(String rel) {
        String stem = rel.substring("api/".length(), rel.length() - ".json".length());
        for (String prefix : NEW_PREFIX_TO_OPERATION.keySet()) {
            if (stem.startsWith(prefix + "-")) {
                String rest = stem.substring(prefix.length() + 1);
                if (rest.matches("\\d{3}(-[a-z0-9]+(-[a-z0-9]+)*)?")) {
                    return;
                }
            }
        }
        throw new AssertionError("Fixture name does not match <prefix>-<status>[-<variant>].json: " + rel);
    }

    private static List<FixtureIndexEntry> readIndex() throws IOException {
        Path indexPath = MobileFixtureCertifier.contractsMobileDir().resolve("api/index.json");
        assertThat(indexPath).as("contracts/mobile/api/index.json exists").isRegularFile();
        return MAPPER.readValue(Files.readString(indexPath, StandardCharsets.UTF_8), new TypeReference<>() {});
    }

    private static Set<String> listFixturesOnDisk() throws IOException {
        Path mobileDir = MobileFixtureCertifier.contractsMobileDir();
        Set<String> found = new TreeSet<>();
        for (String sub : List.of("api", "auth")) {
            Path dir = mobileDir.resolve(sub);
            assertThat(dir).isDirectory();
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(Files::isRegularFile)
                        .map(p -> p.getFileName().toString())
                        .filter(name -> name.endsWith(".json"))
                        .filter(name -> !("api".equals(sub) && "index.json".equals(name)))
                        .map(name -> sub + "/" + name)
                        .forEach(found::add);
            }
        }
        return found;
    }

    private record OperationMeta(String operationId, String method, String path, Set<Integer> statuses) {}

    private static Map<String, String> buildNewPrefixMap() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("evidence-putMySupportUpload", "putMySupportUpload");
        m.put("evidence-getMySupportUpload", "getMySupportUpload");
        m.put("evidence-removeMySupportUpload", "removeMySupportUpload");
        m.put("evidence-headMySupportFile", "headMySupportFile");
        m.put("evidence-getMySupportFile", "getMySupportFile");
        m.put("support-createSupportTicket", "createSupportTicket");
        m.put("support-getMySupportIntakeState", "getMySupportIntakeState");
        m.put("support-listMySupportTickets", "listMySupportTickets");
        m.put("support-getMySupportTicket", "getMySupportTicket");
        m.put("support-listMySupportReceipts", "listMySupportReceipts");
        m.put("support-getMySupportReceipt", "getMySupportReceipt");
        m.put("support-addMySupportMessage", "addMySupportMessage");
        m.put("support-listMySupportMessages", "listMySupportMessages");
        m.put("support-getMySupportMessageReceipt", "getMySupportMessageReceipt");
        m.put("support-listMySupportSources", "listMySupportSources");
        m.put("storefront-filters", "getStorefrontFilters");
        m.put("storefront-products-list", "listStorefrontProducts");
        m.put("storefront-products-detail", "getStorefrontProduct");
        m.put("exam-access-query", "queryMyExamAccess");
        m.put("orders-list", "listMyOrders");
        m.put("orders-detail", "getMyOrder");
        m.put("orders-cancel", "cancelMyOrder");
        m.put("vnpay-return", "verifyVnpayReturn");
        m.put("my-exams-list", "listMyExams");
        m.put("attempts-list", "listHistory");
        m.put("catalog-options", "getOptions");
        m.put("entitlements-prepare", "prepare");
        m.put("attempts-start", "start");
        m.put("attempts-detail", "getState");
        m.put("attempts-session", "claimSession");
        m.put("attempts-heartbeat", "heartbeat");
        m.put("attempts-answers", "saveAnswers");
        m.put("attempts-finish", "finishPart");
        m.put("attempts-submit", "submit");
        m.put("attempts-choice", "confirmPartChoice");
        m.put("attempts-retry", "retryPartGeneration");
        m.put("attempts-asset", "downloadAttemptAsset");
        m.put("attempts-solution-asset", "downloadSolutionAsset");
        m.put("audio-plays-start", "openAudioPlay");
        m.put("audio-plays-progress", "updateAudioProgress");
        m.put("audio-plays-resume", "resumeAudioPlay");
        m.put("audio-plays-end", "endAudioPlay");
        m.put("attempts-result", "getResult");
        m.put("attempts-review", "getReview");
        m.put("attempts-appeals", "submitAttemptAppeal");
        m.put("me-notifications-list", "listMyNotifications");
        m.put("me-notifications-get", "getMyNotification");
        m.put("me-notifications-unread", "getMyUnreadNotificationCount");
        m.put("me-notifications-read-all", "markAllMyNotificationsRead");
        m.put("me-notifications-read", "markMyNotificationRead");
        m.put("me-push-devices-put", "registerMyPushDevice");
        m.put("me-push-devices-delete", "unregisterMyPushDevice");
        m.put("me", "me");
        m.put("me-events", "streamMyEvents");
        m.put("me-profile-update", "updateMyProfile");
        m.put("me-profile", "getMyProfile");
        m.put("me-avatar-put", "replaceMyAvatar");
        m.put("me-avatar-focus", "updateMyAvatarFocus");
        m.put("me-avatar-source", "getMyAvatarSource");
        m.put("me-email-verification", "sendVerification");
        m.put("me-email-verify", "verify");
        m.put("me-email-change-confirm", "confirmChange");
        m.put("me-email-change", "requestChange");
        m.put("me-account-deletion-check", "checkMyAccountDeletion");
        m.put("me-account-deletion", "deleteMyAccount");
        m.put("ai-explanations", "listAttemptAiExplanations");
        m.put("ai-explanation-post", "requestAttemptItemAiExplanation");
        m.put("ai-output-view", "recordAiOutputView");
        m.put("practice-analysis", "getPracticeAnalysis");
        m.put("practice-commentary", "getCommentary");
        m.put("app-versions", "getAppVersionPolicy");
        return Map.copyOf(m);
    }

    private static Set<String> buildExpectedFixtures() {
        return Set.of(
                // Phase 1 auth (15)
                "api/evidence-getMySupportFile-404-unknown.json",
                "api/evidence-getMySupportUpload-200.json",
                "api/evidence-headMySupportFile-200.json",
                "api/evidence-putMySupportUpload-200.json",
                "api/evidence-putMySupportUpload-415-unsupported-type.json",
                "api/evidence-removeMySupportUpload-204.json",
                "api/support-addMySupportMessage-200.json",
                "api/support-createSupportTicket-200.json",
                "api/support-createSupportTicket-403-closed-channel.json",
                "api/support-createSupportTicket-409-intent-conflict.json",
                "api/support-getMySupportIntakeState-200-closed.json",
                "api/support-getMySupportIntakeState-200.json",
                "api/support-getMySupportIntakeState-401-unauthenticated.json",
                "api/support-getMySupportMessageReceipt-200-missing.json",
                "api/support-getMySupportMessageReceipt-200.json",
                "api/support-getMySupportReceipt-200-missing.json",
                "api/support-getMySupportReceipt-200.json",
                "api/support-getMySupportTicket-200.json",
                "api/support-getMySupportTicket-404-unknown.json",
                "api/support-listMySupportMessages-200-attached.json",
                "api/support-listMySupportMessages-200.json",
                "api/support-listMySupportReceipts-200.json",
                "api/support-listMySupportSources-200-owned.json",
                "api/support-listMySupportSources-200.json",
                "api/support-listMySupportTickets-200.json",
                "api/support-listMySupportTickets-400-invalid-size.json",
                "auth/login-200.json",
                "auth/login-200-must-change-password.json",
                "auth/login-400-validation-failed.json",
                "auth/login-401-invalid-credentials.json",
                "auth/login-403-account-inactive.json",
                "auth/login-403-app-student-only.json",
                "auth/login-429-login-throttled.json",
                "auth/login-429-rate-limited.json",
                "auth/refresh-200.json",
                "auth/refresh-401-session-revoked.json",
                "auth/refresh-403-app-student-only.json",
                "auth/register-verify-201.json",
                "auth/register-verify-422-email-code-expired.json",
                "auth/register-verify-422-email-code-invalid.json",
                "auth/register-verify-429-rate-limited.json",
                // Phase 1 api (19)
                "api/change-password-400-password-weak.json",
                "api/change-password-400-wrong-old-password.json",
                "api/me-200.json",
                "api/me-401-session-revoked.json",
                "api/me-401-unauthenticated.json",
                "api/me-profile-200.json",
                "api/me-profile-200-no-email.json",
                "api/password-forgot-202.json",
                "api/password-forgot-400-validation-failed.json",
                "api/password-reset-400-password-weak.json",
                "api/password-reset-422-reset-token-invalid.json",
                "api/register-200.json",
                "api/register-400-validation-failed.json",
                "api/register-409-email-taken.json",
                "api/register-409-username-taken.json",
                "api/register-429-otp-rate-limited.json",
                "api/register-resend-200.json",
                "api/register-resend-422-email-code-expired.json",
                "api/register-resend-429-rate-limited.json",
                // 6.1 Catalog & Exam Access (14)
                "api/storefront-filters-200.json",
                "api/storefront-filters-429-rate-limited.json",
                "api/storefront-products-list-200.json",
                "api/storefront-products-list-200-with-cover-focus.json",
                "api/storefront-products-list-200-empty.json",
                "api/storefront-products-list-429-rate-limited.json",
                "api/storefront-products-detail-200-exam.json",
                "api/storefront-products-detail-200-exam-with-cover-focus.json",
                "api/storefront-products-detail-200-bundle.json",
                "api/storefront-products-detail-200-bundle-with-cover-focus.json",
                "api/storefront-products-detail-404-not-found.json",
                "api/storefront-products-detail-410-product-discontinued.json",
                "api/exam-access-query-200.json",
                "api/exam-access-query-400-validation-failed.json",
                // 6.2 Commerce & Payments (24)
                "api/orders-list-200.json",
                "api/orders-list-200-empty.json",
                "api/orders-list-200-multi-line.json",
                "api/orders-detail-200-pending-payment.json",
                "api/orders-detail-200-paid.json",
                "api/orders-detail-200-fulfilled.json",
                "api/orders-detail-200-multi-line.json",
                "api/orders-detail-200-multi-line-mixed.json",
                "api/orders-detail-200-replaced.json",
                "api/orders-detail-200-expired.json",
                "api/orders-detail-200-cancelled.json",
                "api/orders-detail-200-refunded.json",
                "api/orders-detail-200-payment-failed.json",
                "api/orders-detail-200-free-voucher.json",
                "api/orders-detail-200-duplicate-payment.json",
                "api/orders-detail-404-order-not-found.json",
                "api/orders-cancel-200.json",
                "api/orders-cancel-200-multi-line.json",
                "api/orders-cancel-409-order-not-pending.json",
                "api/vnpay-return-200-succeeded.json",
                "api/vnpay-return-200-failed.json",
                "api/vnpay-return-200-pending.json",
                "api/vnpay-return-404-order-not-found.json",
                "api/vnpay-return-422-vnpay-signature-invalid.json",
                // 6.3 My Exams, History, Catalog Options (10)
                "api/my-exams-list-200.json",
                "api/my-exams-list-200-with-cover-focus.json",
                "api/my-exams-list-200-empty.json",
                "api/my-exams-list-403-forbidden.json",
                "api/attempts-list-200.json",
                "api/attempts-list-200-empty.json",
                "api/attempts-list-403-attempt-access-forbidden.json",
                "api/attempts-list-422-invalid-date-filter.json",
                "api/catalog-options-200-exam.json",
                "api/catalog-options-200-subject.json",
                // 6.4 Prepare, Start, State, Session, Heartbeat, Answers, Finish, Submit, Choice, Retry (67; BE1-Q4/Q5 omit 2)
                "api/entitlements-prepare-200-per-part.json",
                "api/entitlements-prepare-200-shared.json",
                "api/entitlements-prepare-200-free-navigation.json",
                "api/entitlements-prepare-200-exhausted-purchase.json",
                "api/entitlements-prepare-200-exhausted-compensation.json",
                "api/entitlements-prepare-200-exhausted-class.json",
                "api/entitlements-prepare-200-open-in-progress.json",
                "api/entitlements-prepare-200-open-starting.json",
                "api/entitlements-prepare-200-class.json",
                "api/entitlements-prepare-403-attempt-access-forbidden.json",
                "api/entitlements-prepare-404-not-found.json",
                "api/attempts-start-202-starting.json",
                "api/attempts-start-200-resumed.json",
                "api/attempts-start-200-aborted.json",
                "api/attempts-start-400-idempotency-key-required.json",
                "api/attempts-start-409-no-attempts-left.json",
                "api/attempts-start-409-preparation-stale.json",
                "api/attempts-start-409-no-serving-option.json",
                "api/attempts-detail-200-starting.json",
                "api/attempts-detail-200-aborted.json",
                "api/attempts-detail-200-aborted-generation-busy.json",
                "api/attempts-detail-200-in-progress-shared.json",
                "api/attempts-detail-200-in-progress-per-part.json",
                "api/attempts-detail-200-awaiting-choice.json",
                "api/attempts-detail-200-generating.json",
                "api/attempts-detail-200-generation-failed.json",
                "api/attempts-detail-200-audio-playing.json",
                "api/attempts-detail-200-closed-submitted.json",
                "api/attempts-detail-200-closed-time-up.json",
                "api/attempts-detail-200-closed-choice-timeout.json",
                "api/attempts-detail-404-attempt-not-found.json",
                "api/attempts-session-200.json",
                "api/attempts-session-409-attempt-open-elsewhere.json",
                "api/attempts-session-409-attempt-not-open.json",
                "api/attempts-session-409-time-up.json",
                "api/attempts-heartbeat-200.json",
                "api/attempts-heartbeat-409-attempt-session-revoked.json",
                "api/attempts-answers-200-saved.json",
                "api/attempts-answers-200-stale.json",
                "api/attempts-answers-200-rejected-invalid-answer.json",
                "api/attempts-answers-200-rejected-not-in-scope.json",
                "api/attempts-answers-200-rejected-time-up.json",
                "api/attempts-answers-200-rejected-part-closed.json",
                "api/attempts-answers-409-attempt-session-revoked.json",
                "api/attempts-answers-429-rate-limited.json",
                "api/attempts-finish-200.json",
                "api/attempts-finish-409-time-up.json",
                "api/attempts-finish-409-part-closed.json",
                "api/attempts-finish-409-attempt-part-is-last.json",
                "api/attempts-finish-409-part-finish-not-allowed.json",
                "api/attempts-finish-409-attempt-session-revoked.json",
                "api/attempts-submit-200.json",
                "api/attempts-submit-409-part-not-last.json",
                "api/attempts-submit-409-attempt-session-revoked.json",
                "api/attempts-choice-202.json",
                "api/attempts-choice-200-replayed.json",
                "api/attempts-choice-409-choice-window-closed.json",
                "api/attempts-choice-409-choice-locked.json",
                "api/attempts-choice-409-part-not-awaiting.json",
                "api/attempts-choice-422-choice-not-allowed.json",
                "api/attempts-choice-422-subjects-invalid.json",
                "api/attempts-retry-202.json",
                "api/attempts-retry-200-replayed.json",
                "api/attempts-retry-409-part-not-awaiting.json",
                "api/attempts-retry-409-part-generating.json",
                // 6.5 Attempt Content & Audio (15)
                "api/attempts-asset-404-not-found.json",
                "api/attempts-asset-401-unauthenticated.json",
                "api/attempts-solution-asset-404-not-found.json",
                "api/attempts-solution-asset-401-unauthenticated.json",
                "api/audio-plays-start-200.json",
                "api/audio-plays-start-409-audio-play-in-progress.json",
                "api/audio-plays-start-409-audio-plays-exhausted.json",
                "api/audio-plays-progress-200.json",
                "api/audio-plays-progress-409-audio-seek-rejected.json",
                "api/audio-plays-progress-409-audio-play-stale.json",
                "api/audio-plays-progress-409-attempt-session-revoked.json",
                "api/audio-plays-resume-200.json",
                "api/audio-plays-resume-409-part-closed.json",
                "api/audio-plays-end-200.json",
                "api/audio-plays-end-200-closed.json",
                // 6.6 Result & Review (17; BE1-Q6 omits attempts-result-200-no-scale-max)
                "api/attempts-result-200-scored.json",
                "api/attempts-result-200-pending-review.json",
                "api/attempts-result-200-preliminary.json",
                "api/attempts-result-200-appeal.json",
                "api/attempts-result-200-grading.json",
                "api/attempts-result-200-grading-error.json",
                "api/attempts-result-200-regrading.json",
                "api/attempts-result-200-vact.json",
                "api/attempts-result-200-system-fault.json",
                "api/attempts-result-200-compensated.json",
                "api/attempts-result-200-zero-score.json",
                "api/attempts-result-404-attempt-not-found.json",
                "api/attempts-result-409-attempt-not-finished.json",
                "api/attempts-review-200-full-solution.json",
                "api/attempts-review-200-legacy-score-pending-review.json",
                "api/attempts-review-200-legacy-score-regrading.json",
                "api/attempts-review-200-legacy-score-scored.json",
                "api/attempts-review-200-pending-review.json",
                "api/attempts-review-200-essay-rubric-unit.json",
                "api/attempts-review-404-attempt-not-found.json",
                "api/attempts-review-409-review-not-available.json",
                "api/attempts-appeals-200.json",
                "api/attempts-appeals-409-regrade-already-open.json",
                "api/attempts-appeals-422-appeal-window-closed.json",
                // UNI-3259 + UNI-3295 + UNI-3312 Student Notifications (12)
                "api/me-notifications-list-200.json",
                "api/me-notifications-list-200-empty.json",
                "api/me-notifications-list-200-with-announcement.json",
                "api/me-notifications-get-200-system.json",
                "api/me-notifications-get-200-announcement.json",
                "api/me-notifications-get-404-not-found.json",
                "api/me-notifications-unread-200.json",
                "api/me-notifications-unread-200-with-announcement.json",
                "api/me-notifications-read-204.json",
                "api/me-notifications-read-404-not-found.json",
                "api/me-notifications-read-all-204.json",
                "api/me-notifications-read-all-409.json",
                // UNI-3296 Push Device Registration (6)
                "api/me-push-devices-delete-204.json",
                "api/me-push-devices-put-200.json",
                "api/me-push-devices-put-400-apns-environment.json",
                "api/me-push-devices-put-400-token.json",
                "api/me-push-devices-put-403-not-student.json",
                "api/me-push-devices-put-409-stale.json",
                // UNI-3311 Realtime SSE (2)
                "api/me-events-401.json",
                "api/me-events-403.json",
                // 6.7 Profile, Avatar, Email (25)
                "api/me-200-with-avatar-source.json",
                "api/me-profile-200-avatar-pending-email.json",
                "api/me-profile-200-with-avatar-source.json",
                "api/me-profile-update-200.json",
                "api/me-profile-update-400-phone.json",
                "api/me-avatar-put-200.json",
                "api/me-avatar-put-200-with-avatar-source.json",
                "api/me-avatar-put-413-avatar-too-large.json",
                "api/me-avatar-put-413-upload-too-large.json",
                "api/me-avatar-put-422-avatar-invalid-image.json",
                "api/me-avatar-put-422-avatar-dimensions-exceeded.json",
                "api/me-avatar-focus-200.json",
                "api/me-avatar-focus-409-changed.json",
                "api/me-avatar-focus-409-missing.json",
                "api/me-avatar-focus-422.json",
                "api/me-avatar-source-404.json",
                "api/me-email-verification-429-rate-limited.json",
                "api/me-email-verify-422-email-code-invalid.json",
                "api/me-email-verify-422-email-code-expired.json",
                "api/me-email-change-400-wrong-old-password.json",
                "api/me-email-change-400-new-email.json",
                "api/me-email-change-409-email-taken.json",
                "api/me-email-change-429-rate-limited.json",
                "api/me-email-change-429-login-throttled.json",
                "api/me-email-change-confirm-422-email-code-invalid.json",
                // BE-3 Account Self-Deletion (12)
                "api/me-account-deletion-check-200.json",
                "api/me-account-deletion-check-200-unused-attempts.json",
                "api/me-account-deletion-check-200-pending-grading.json",
                "api/me-account-deletion-check-200-blocked-attempt.json",
                "api/me-account-deletion-check-200-blocked-order.json",
                "api/me-account-deletion-check-200-blocked-pending-payment.json",
                "api/me-account-deletion-check-200-blocked.json",
                "api/me-account-deletion-check-403-account-deletion-not-allowed.json",
                "api/me-account-deletion-400-wrong-old-password.json",
                "api/me-account-deletion-403-account-deletion-not-allowed.json",
                "api/me-account-deletion-409-account-deletion-blocked.json",
                "api/me-account-deletion-429-login-throttled.json",
                // A1 TSA/HSA (6)
                "api/storefront-products-list-200-tsa.json",
                "api/storefront-products-list-200-hsa.json",
                "api/attempts-detail-200-tsa.json",
                "api/attempts-detail-200-hsa.json",
                "api/attempts-result-200-tsa.json",
                "api/attempts-result-200-hsa.json",
                // UNI-3138 AI Explanations, Output View, Practice Analysis & Commentary (27)
                "api/ai-explanations-200-creatable.json",
                "api/ai-explanations-200-generating.json",
                "api/ai-explanations-200-failed.json",
                "api/ai-explanations-200-ready.json",
                "api/ai-explanations-200-paused.json",
                "api/ai-explanations-200-paused-with-output.json",
                "api/ai-explanations-200-no-benefit.json",
                "api/ai-explanations-200-media-unsupported.json",
                "api/ai-explanations-200-under-review.json",
                "api/ai-explanation-post-200.json",
                "api/ai-explanation-post-403-no-benefit.json",
                "api/ai-explanation-post-409-media.json",
                "api/ai-output-view-204.json",
                "api/practice-analysis-200-exam.json",
                "api/practice-analysis-200-subject.json",
                "api/practice-analysis-200-no-attempts.json",
                "api/practice-analysis-200-partial.json",
                "api/practice-analysis-200-not-enough.json",
                "api/practice-commentary-200-ready.json",
                "api/practice-commentary-200-generating.json",
                "api/practice-commentary-200-updating.json",
                "api/practice-commentary-200-outdated-create.json",
                "api/practice-commentary-200-outdated-none.json",
                "api/practice-commentary-200-failed.json",
                "api/practice-commentary-200-failed-with-previous.json",
                "api/practice-commentary-200-no-benefit.json",
                "api/practice-commentary-200-paused.json",
                // UNI-3361 / V2 App Version Policy (2)
                "api/app-versions-200-empty.json",
                "api/app-versions-200-configured.json");
    }
}
