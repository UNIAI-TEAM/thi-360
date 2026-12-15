package vn.unicom.thi360.audit.application.capture;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.audit.spi.AuditEvent;

public final class OperationsEvidence {
    private static final int MAX_INSTANT_LENGTH = Instant.MAX.toString().length();
    private static final Pattern REFUND_CREDIT_DOCUMENT_ID =
            Pattern.compile("^(?=.*[A-Za-z0-9])[A-Za-z0-9._/-]{1,128}$");
    private static final Set<String> REASONS = Stream.concat(
            Stream.of("GENERATION_FAILED", "GENERATION_TIMEOUT",
                    "GENERATION_BUSY", "STALE_STARTING", "AUDIO_ASSET_MISSING", "AUDIO_ASSET_INVALID",
                    "TIME_UP", "PART_CLOSED", "GRADING_FAILED", "SAVE_REJECTED", "CLASS_ASSIGNMENT_REVOKED",
                    "NOT_IN_SCOPE", "INVALID_ANSWER",
                    "VERIFIED_RECEIPT", "EXCESS_PAYMENT", "SOURCE_CORRECTION", "FAULT_CONFIRMED", "09",
                    "OPERATOR_REASON_PROVIDED"),
            Arrays.stream(AiTask.Failure.values()).map(Enum::name))
            .collect(Collectors.toUnmodifiableSet());

    private OperationsEvidence() {}

    public static String transition(AuditEvent event) {
        if (event.transitionId() != null) {
            requireCode(event.module());
            requireCode(event.action());
            requireCode(event.targetType());
            return event.action() + ":" + event.transitionId();
        }
        if ("EXAM".equals(event.module()) && "EXAM.PUBLISH".equals(event.action())) {
            if (event.after() == null || !(event.after().get("version") instanceof Integer version) || version <= 0) {
                throw new IllegalArgumentException("Publication requires a positive exam version");
            }
            return "EXAM.PUBLISH:" + version;
        }
        return null;
    }

    private static void requireCode(String code) {
        if (code == null || !code.toUpperCase(Locale.ROOT).matches("[A-Z][A-Z0-9_.]{0,63}")) {
            throw new IllegalArgumentException("Invalid operation code");
        }
    }

    public static String reason(String code) {
        return code != null && REASONS.contains(code) ? code : null;
    }

    public static Map<String, Object> project(String action, Map<String, Object> input) {
        if (input == null) {
            return null;
        }
        var output = new LinkedHashMap<String, Object>();
        for (var field : input.entrySet()) {
            String key = field.getKey();
            Object value = field.getValue();
            if (value == null) {
                continue;
            }
            boolean keep = switch (action) {
                case "LOGIN" -> key.equals("realm") && Set.of("APP", "MASTER").contains(value)
                        || key.equals("channel") && ("WEB".equals(value)
                                || "MOBILE".equals(value) && "APP".equals(input.get("realm")));
                case "EXAM.PUBLISH" -> key.equals("version") && value instanceof Integer;
                case "PAYMENT_CONFIRMED", "EXCESS_PAYMENT_CONFIRMED", "LATE_PAYMENT_DECIDED", "ORDER_PAID" ->
                        Set.of("orderId", "paymentId", "sourceResultId", "decisionId").contains(key) && isUuid(value)
                        || key.equals("amountVnd") && number(value)
                        || action.equals("LATE_PAYMENT_DECIDED") && key.equals("resolution")
                                && value instanceof String resolution
                                && Set.of("ACCEPTED", "REJECTED", "AUTO_EXCESS").contains(resolution);
                case "REFUND_CREDIT_VERIFIED" ->
                        key.equals("status") && "VERIFIED".equals(value)
                        || key.equals("version") && Integer.valueOf(1).equals(value)
                        || key.equals("verifiedAt") && storedVerificationInstant(value)
                        || key.equals("documentId") && refundCreditDocumentId(value)
                        || key.equals("effectiveDate") && isoLocalDate(value);
                case "GRANT_CREATED", "GRANT_RESTORED", "GRANT_REVOKED" ->
                        Set.of("sourcePaymentId", "orderId", "examId", "sourceResultId").contains(key) && isUuid(value)
                        || key.equals("attempts") && number(value)
                        || action.equals("GRANT_REVOKED") && (key.equals("refundId") && value instanceof UUID
                                || key.equals("revokedAttempts") && value instanceof Integer count && count >= 0);
                case "REFUND_REQUESTED", "REFUND_CONFIRMED", "REFUND_REJECTED", "REFUND_REVERSED" ->
                        Set.of("paymentId", "decisionId", "sourceResultId", "orderId").contains(key) && isUuid(value)
                        || key.equals("amountVnd") && number(value)
                        || action.equals("REFUND_REVERSED") && (key.equals("originalMoneyTransitionId") && value instanceof UUID
                                || key.equals("sourceOccurredAt") && canonicalInstant(value));
                case "ATTEMPT_FAULT_MARKED", "ATTEMPT_COMPENSATED", "ESSAY_GRADED", "ATTEMPT_REGRADED", "SCORE_CORRECTED" ->
                        Set.of("attemptId", "resultId", "versionId", "grantId", "sourceResultId").contains(key) && isUuid(value);
                case "TICKET_RECEIVED", "TICKET_SUPPLEMENTED", "TICKET_ASSIGNED", "TICKET_TRANSFERRED",
                     "TICKET_LINKED", "TICKET_RESOLVED" ->
                        Set.of("ticketId", "teamId", "sourceResultId", "referenceId").contains(key) && isUuid(value);
                case "TICKET_INVESTIGATED", "TICKET_CHANNEL_RECORDED", "TICKET_TECHNICAL_RESPONSE" ->
                        key.equals("sourceResultId") && value instanceof UUID;
                case "TICKET_CLOCK_ATTESTED" -> key.equals("sourceResultId") && value instanceof UUID;
                case "FILE_PROCESSED", "FILE_QUARANTINED", "FILE_REVOKED", "EXPORT_COMPLETED", "EXPORT_REVOKED" ->
                        Set.of("ticketId", "sourceResultId", "snapshotId").contains(key) && isUuid(value);
                case "AI_TASK_REQUESTED", "AI_TASK_RUNNING", "AI_TASK_COMPLETED", "AI_TASK_FAILED" ->
                        key.equals("version") && value instanceof Integer
                        || key.equals("feature") && value instanceof String name && aiFeature(name);
                case "QUESTION.IMPORT" -> Set.of("createdCount", "singleCount", "setCount", "setChildCount",
                        "skippedDuplicateCount", "newVersionCount", "errorRowCount", "missingKnowledgeCount")
                        .contains(key) && number(value);
                case "CATALOG_ITEM_CREATED", "CATALOG_ITEM_UPDATED", "CATALOG_ITEM_DEACTIVATED", "CATALOG_ITEM_DELETED",
                     "CATALOG_GROUP_CREATED", "CATALOG_GROUP_UPDATED", "CATALOG_GROUP_DEACTIVATED", "CATALOG_GROUP_DELETED",
                     "CATALOG_ITEM_MOVED", "CATALOG_ITEM_REORDERED", "CATALOG_ITEM_REFS_UPDATED", "COMBINATION_VERSION_CREATED" ->
                        Set.of("groupId", "parentId", "addedRefGroupId", "removedRefGroupId", "versionId",
                                "examItemId").contains(key) && isUuid(value)
                        || Set.of("itemIds", "ownRefs", "ownRefItemIds", "refGroupIds", "addedRefItemIds",
                                "subjectItemIds").contains(key)
                                && value instanceof List<?> ids && ids.stream().allMatch(OperationsEvidence::isUuid)
                        || Set.of("levels", "versionNo", "displayOrder").contains(key) && number(value)
                        || key.equals("status") && Set.of("ACTIVE", "INACTIVE").contains(value);
                case "AUTHZ_BULK_APPLIED" -> Set.of("willChange", "noChange", "skipped")
                        .contains(key) && number(value)
                        || key.equals("batchId") && isUuid(value)
                        || key.equals("skipReasons") && value instanceof Map<?, ?> reasons
                                && reasons.entrySet().stream().allMatch(entry ->
                                    Set.of("DIRECT_PERMISSION_REQUIRES_MANAGE", "USER_NOT_AVAILABLE", "ROLE_INACTIVE",
                                            "PRIVILEGE_ESCALATION", "PERMISSION_SCOPE_MISMATCH", "SELF_LOCKOUT",
                                            "PERMISSION_REQUIRES_VIEW")
                                            .contains(entry.getKey()) && number(entry.getValue()));
                case "USER_PERMISSIONS_CHANGED", "ROLE_PERMISSIONS_CHANGED", "ROLE_CREATED", "ROLE_UPDATED",
                     "ROLE_DELETED", "USER_ROLES_CHANGED" ->
                        key.equals("batchId") && isUuid(value)
                        || key.equals("permissionBits") && value instanceof List<?> bits && bits.stream()
                                .allMatch(bit -> bit instanceof Integer n && n >= 0)
                        || Set.of("roleIds", "addedRoleIds", "removedRoleIds").contains(key)
                                && value instanceof List<?> ids && ids.stream().allMatch(OperationsEvidence::isUuid)
                        || key.equals("access") && Set.of("MANAGE", "EXAM").contains(value)
                        || key.equals("status") && Set.of("ACTIVE", "INACTIVE").contains(value)
                        || key.equals("system") && value instanceof Boolean;
                case "EXAM.DUPLICATE" -> key.equals("sourceExamId") && isUuid(value);
                case "EXAM.CREATE", "EXAM.UPDATE", "EXAM.OVERVIEW_UPDATE" ->
                        Set.of("kindItemId", "subjectItemId").contains(key) && isUuid(value)
                        || action.equals("EXAM.UPDATE") && key.equals("buildMode") && Set.of("STANDARD", "REVIEW").contains(value)
                        || key.equals("nameChanged") && value instanceof Boolean
                        || Set.of("totalQuestions", "durationMinutes", "totalTimeMinutes").contains(key) && number(value);
                case "EXAM.STRUCTURE_UPDATE" -> key.equals("structureHash") && value instanceof String hash
                        && hash.matches("[a-f0-9]{64}") || key.equals("changedPartIds") && value instanceof List<?> ids
                        && ids.stream().allMatch(id -> isUuid(id) || id instanceof String name && name.matches("p[0-9]{0,4}"));
                case "EXAM.TEMPLATE_LOAD" -> Set.of("topologyReplaced", "scoringReset").contains(key)
                        && value instanceof Boolean;
                case "QUESTION.CREATE", "QUESTION.UPDATE", "QUESTION.RESTORE", "QUESTION.READY",
                     "QUESTION.RETIRE", "QUESTION.DUPLICATE", "QUESTION.DELETE" ->
                        key.equals("versionId") && isUuid(value) || key.equals("deleted") && value instanceof Boolean;
                case "BUNDLE_CREATED", "BUNDLE_UPDATED", "BUNDLE_PUBLISHED", "BUNDLE_DISCONTINUED",
                     "EXAM_LISTING_UPDATED" -> Set.of("listPriceVnd", "versionNo", "servingVersion", "attemptsGranted",
                        "attemptsPerExam", "itemCount").contains(key) && number(value)
                        || key.equals("coverFocus") && isCoverFocus(value);
                case "CLASS_GRANT_CREATED", "CLASS_GRANT_REVOKED" ->
                        Set.of("assignmentId", "entitlementId", "examId", "classId").contains(key) && isUuid(value)
                        || Set.of("attempts", "versionNo").contains(key) && number(value);
                case "CLASS_EXAM_ASSIGNED", "CLASS_EXAM_ASSIGNMENT_UPDATED", "CLASS_EXAM_ASSIGNMENT_REVOKED" ->
                        Set.of("classId", "examId").contains(key) && isUuid(value)
                        || Set.of("examVersionNo", "attemptsGranted", "grantedMembersCount", "attemptsRevoked")
                                .contains(key) && number(value)
                        || key.equals("autoGrantNewMembers") && value instanceof Boolean
                        || key.equals("status") && "REVOKED".equals(value);
                case "ATTEMPT_STARTED", "ATTEMPT_SUBMITTED", "ATTEMPT_TIME_UP", "ATTEMPT_CHOICE_TIMEOUT", "ATTEMPT_GENERATION_FAILED",
                     "ATTEMPT_SAVE_REJECTED", "ATTEMPT_GRADED", "ATTEMPT_GRADING_FAILED" ->
                        Set.of("versionNo", "seq").contains(key) && number(value)
                        || key.equals("pendingReview") && value instanceof Boolean;
                default -> false;
            };
            if (keep) {
                output.put(key, value);
            }
        }
        return Map.copyOf(output);
    }

    private static boolean canonicalInstant(Object value) {
        if (!(value instanceof String text) || text.length() > MAX_INSTANT_LENGTH) {
            return false;
        }
        try {
            return Instant.parse(text).toString().equals(text);
        } catch (DateTimeParseException ignored) {
            return false;
        }
    }

    private static boolean storedVerificationInstant(Object value) {
        if (!(value instanceof String text) || text.length() > Instant.MAX.toString().length()) {
            return false;
        }
        try {
            Instant instant = Instant.parse(text);
            return instant.getNano() % 1_000 == 0 && instant.toString().equals(text);
        } catch (DateTimeParseException ignored) {
            return false;
        }
    }

    private static boolean refundCreditDocumentId(Object value) {
        return value instanceof String text
                && text.length() <= 128
                && REFUND_CREDIT_DOCUMENT_ID.matcher(text).matches();
    }

    private static boolean isoLocalDate(Object value) {
        if (!(value instanceof String text) || text.length() != 10) {
            return false;
        }
        try {
            return LocalDate.parse(text).toString().equals(text);
        } catch (DateTimeParseException ignored) {
            return false;
        }
    }

    private static boolean number(Object value) {
        return value instanceof Integer || value instanceof Long || value instanceof BigDecimal;
    }

    private static boolean isCoverFocus(Object value) {
        if (!(value instanceof Map<?, ?> map) || map.size() != 2) {
            return false;
        }
        boolean hasX = false;
        boolean hasY = false;
        for (var entry : map.entrySet()) {
            if ("x".equals(entry.getKey())) {
                if (!unitIntervalNumber(entry.getValue())) {
                    return false;
                }
                hasX = true;
            } else if ("y".equals(entry.getKey())) {
                if (!unitIntervalNumber(entry.getValue())) {
                    return false;
                }
                hasY = true;
            } else {
                return false;
            }
        }
        return hasX && hasY;
    }

    private static boolean unitIntervalNumber(Object value) {
        if (value instanceof BigDecimal bd) {
            return bd.compareTo(BigDecimal.ZERO) >= 0 && bd.compareTo(BigDecimal.ONE) <= 0;
        }
        if (value instanceof Integer n) {
            return n >= 0 && n <= 1;
        }
        if (value instanceof Long n) {
            return n >= 0L && n <= 1L;
        }
        if (value instanceof Double d) {
            return Double.isFinite(d) && d >= 0.0 && d <= 1.0;
        }
        if (value instanceof Float f) {
            return Float.isFinite(f) && f >= 0.0f && f <= 1.0f;
        }
        return false;
    }

    private static boolean aiFeature(String name) {
        return Arrays.stream(AiTask.Feature.values()).anyMatch(feature -> feature.name().equals(name));
    }

    private static boolean isUuid(Object value) {
        if (value instanceof UUID) {
            return true;
        }
        if (!(value instanceof String text) || text.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(text).toString().equals(text);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
