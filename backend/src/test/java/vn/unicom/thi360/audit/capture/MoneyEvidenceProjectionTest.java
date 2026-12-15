package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.audit.application.capture.OperationsEvidence;

class MoneyEvidenceProjectionTest {
    @Test
    void lateDecisionKeepsOnlyTerminalSourceValues() {
        for (String value : List.of("ACCEPTED", "REJECTED", "AUTO_EXCESS")) {
            assertThat(OperationsEvidence.project("LATE_PAYMENT_DECIDED", Map.of("resolution", value)))
                    .containsExactlyEntriesOf(Map.of("resolution", value));
        }
        for (Object value : List.of("PENDING", "accepted", "bank reference", List.of("ACCEPTED"), 1)) {
            assertThat(OperationsEvidence.project("LATE_PAYMENT_DECIDED", Map.of("resolution", value))).isEmpty();
        }
    }

    @Test
    void revocationKeepsOnlyTheRefundUuidAndNonnegativeSourceCount() {
        UUID refund = UUID.randomUUID();
        for (int n : List.of(0, 2)) {
            var input = Map.<String, Object>of("refundId", refund, "revokedAttempts", n);
            assertThat(OperationsEvidence.project("GRANT_REVOKED", input)).isEqualTo(input);
        }
        for (Object count : List.of(-1, 2L, BigDecimal.ONE, "2", false)) {
            assertThat(OperationsEvidence.project("GRANT_REVOKED",
                    Map.of("refundId", refund.toString(), "revokedAttempts", count))).isEmpty();
        }
    }

    @Test
    void reversalPreservesSourcePrecisionAndRejectsUnrecognizedRepresentations() {
        UUID original = UUID.randomUUID();
        for (String at : List.of("2026-10-01T00:00:00Z", "2026-10-01T00:00:00.120Z",
                "2026-10-01T00:00:00.123456Z", "2026-10-01T00:00:00.123456789Z")) {
            var input = Map.<String, Object>of("originalMoneyTransitionId", original, "sourceOccurredAt", at);
            assertThat(OperationsEvidence.project("REFUND_REVERSED", input)).isEqualTo(input);
        }
        for (Object at : List.of("2026-10-01T07:00:00+07:00", "2026-02-30T00:00:00Z",
                "2026-10-01T00:00:00Z bank note", Instant.EPOCH, 1234567L, Map.of("at", "private"))) {
            assertThat(OperationsEvidence.project("REFUND_REVERSED",
                    Map.of("originalMoneyTransitionId", original.toString(), "sourceOccurredAt", at))).isEmpty();
        }
    }

    @Test
    void fieldsDoNotCrossActionBoundariesOrCarryBankDetails() {
        var fields = Map.<String, Object>of("resolution", "REJECTED", "refundId", UUID.randomUUID(),
                "revokedAttempts", 3, "originalMoneyTransitionId", UUID.randomUUID(), "sourceOccurredAt", Instant.EPOCH.toString(),
                "bankEvidence", Map.of("note", "private"), "gatewayResponse", "private");
        assertThat(OperationsEvidence.project("LATE_PAYMENT_DECIDED", fields)).containsOnlyKeys("resolution");
        assertThat(OperationsEvidence.project("GRANT_REVOKED", fields)).containsOnlyKeys("refundId", "revokedAttempts");
        assertThat(OperationsEvidence.project("REFUND_REVERSED", fields)).containsOnlyKeys("originalMoneyTransitionId", "sourceOccurredAt");
        for (String action : List.of("PAYMENT_CONFIRMED", "EXCESS_PAYMENT_CONFIRMED", "ORDER_PAID", "GRANT_CREATED",
                "GRANT_RESTORED", "CLASS_GRANT_REVOKED", "REFUND_REQUESTED", "REFUND_CONFIRMED", "REFUND_REJECTED", "UNKNOWN")) {
            assertThat(OperationsEvidence.project(action, fields)).as(action).isEmpty();
        }
    }

    @Test
    void coverFocusKeepsOnlyValidUnitCoordinatesOnBundleAndListingActions() {
        List<String> allowedActions = List.of("BUNDLE_CREATED", "BUNDLE_UPDATED", "BUNDLE_PUBLISHED",
                "BUNDLE_DISCONTINUED", "EXAM_LISTING_UPDATED");
        List<Map<String, Object>> validFocuses = List.of(
                Map.of("x", new BigDecimal("0.000"), "y", new BigDecimal("1.000")),
                Map.of("x", new BigDecimal("0.250"), "y", new BigDecimal("0.750")),
                Map.of("x", 0, "y", 1),
                Map.of("x", 0L, "y", 1L),
                Map.of("x", 0.0, "y", 1.0),
                Map.of("x", 0.25f, "y", 0.75f));

        for (String action : allowedActions) {
            for (var focus : validFocuses) {
                var projected = OperationsEvidence.project(action,
                        Map.of("coverFocus", focus, "summary", "private-copy", "listPriceVnd", 100_000L));
                assertThat(projected).as(action + " " + focus)
                        .containsExactlyInAnyOrderEntriesOf(Map.of("coverFocus", focus, "listPriceVnd", 100_000L));
            }
        }

        var nullY = new HashMap<String, Object>();
        nullY.put("x", new BigDecimal("0.500"));
        nullY.put("y", null);
        var nullKey = new HashMap<Object, Object>();
        nullKey.put("x", new BigDecimal("0.500"));
        nullKey.put(null, new BigDecimal("0.500"));

        List<Object> invalidFocuses = List.of(
                "0.5,0.5",
                List.of(0.5, 0.5),
                0.5,
                true,
                Map.of(),
                Map.of("x", 0.5),
                Map.of("x", 0.5, "z", 0.5),
                Map.of("x", 0.5, "y", 0.5, "note", "private"),
                Map.of("x", new BigDecimal("-0.001"), "y", new BigDecimal("0.500")),
                Map.of("x", new BigDecimal("1.001"), "y", new BigDecimal("0.500")),
                Map.of("x", new BigDecimal("0.500"), "y", new BigDecimal("-0.1")),
                Map.of("x", new BigDecimal("0.500"), "y", new BigDecimal("1.5")),
                Map.of("x", -1, "y", 0),
                Map.of("x", 0, "y", 2),
                Map.of("x", -1L, "y", 0L),
                Map.of("x", Double.NaN, "y", 0.5),
                Map.of("x", Double.POSITIVE_INFINITY, "y", 0.5),
                Map.of("x", Double.NEGATIVE_INFINITY, "y", 0.5),
                Map.of("x", Float.NaN, "y", 0.5f),
                Map.of("x", Float.POSITIVE_INFINITY, "y", 0.5f),
                Map.of("x", "0.5", "y", "0.5"),
                Map.of("x", true, "y", false),
                Map.of("x", Map.of("v", 0.5), "y", 0.5),
                nullY,
                nullKey);

        for (String action : allowedActions) {
            for (Object invalid : invalidFocuses) {
                assertThat(OperationsEvidence.project(action, Map.of("coverFocus", invalid)))
                        .as(action + " invalid=" + invalid)
                        .isEmpty();
            }
        }

        var valid = Map.of("x", new BigDecimal("0.250"), "y", new BigDecimal("0.750"));
        for (String otherAction : List.of("EXAM.UPDATE", "ORDER_PAID", "ATTEMPT_STARTED", "UNKNOWN")) {
            assertThat(OperationsEvidence.project(otherAction, Map.of("coverFocus", valid)))
                    .as(otherAction)
                    .isEmpty();
        }
    }

    @Test
    void refundCreditVerifiedKeepsValidDocumentIdAndEffectiveDateOnly() {
        var valid = Map.<String, Object>of(
                "status", "VERIFIED",
                "version", 1,
                "documentId", "VCB-20261215/001_A.2",
                "effectiveDate", "2026-12-15",
                "verifiedAt", "2026-12-15T08:00:00.123456Z",
                "note", "free text should be stripped",
                "bankAccount", "0123456789");
        assertThat(OperationsEvidence.project("REFUND_CREDIT_VERIFIED", valid))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "status", "VERIFIED",
                        "version", 1,
                        "documentId", "VCB-20261215/001_A.2",
                        "effectiveDate", "2026-12-15",
                        "verifiedAt", "2026-12-15T08:00:00.123456Z"));

        for (Object badDoc : List.of("", "   ", "VCB 123", "VCB\n123", "---", "A".repeat(129), 12345)) {
            assertThat(OperationsEvidence.project("REFUND_CREDIT_VERIFIED", Map.of("documentId", badDoc)))
                    .as("badDoc=" + badDoc)
                    .isEmpty();
        }
        for (Object badDate : List.of("2026-02-30", "15/12/2026", "2026-12-15T00:00:00Z", "2026-12-15 note", 20261215)) {
            assertThat(OperationsEvidence.project("REFUND_CREDIT_VERIFIED", Map.of("effectiveDate", badDate)))
                    .as("badDate=" + badDate)
                    .isEmpty();
        }
        assertThat(OperationsEvidence.project("ORDER_PAID",
                Map.of("documentId", "VCB-20261215/001", "effectiveDate", "2026-12-15"))).isEmpty();
    }
}
