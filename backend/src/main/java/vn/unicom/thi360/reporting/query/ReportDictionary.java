package vn.unicom.thi360.reporting.query;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import static vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup.*;
import io.swagger.v3.oas.annotations.media.Schema;

/** Stable business keys, not free text supplied by source systems. Stored in each snapshot. */
public final class ReportDictionary {
    private ReportDictionary() {}
    public static final String VERSION = "v5";
    public static String versionFor(MetricGroup group) {
        return switch (group) {
            case COMMERCE -> "v9";
            case AI -> "v6";
            default -> VERSION;
        };
    }
    @Schema(name="ReportMetricDefinition")
    public record Definition(String key, MetricGroup group, String family, String unit, String distinctKey,
            String dateField, String formula, String exclusion, List<String> dimensions, String denominator,
            String ruleVersion) {}
    private static final List<String> SELLING = List.of("fromDate","toDate","platform","product","voucherId");
    private static final List<String> LEARNING = List.of("fromDate","toDate","examId","productVersionId","form","subjectId","status");
    public static List<Definition> forGroups(Set<MetricGroup> groups) {
        var out = new ArrayList<Definition>();
        for (var key : List.of("people","paidOrders","quantity","freeOrders","pendingOrders")) {
            if (key.equals("quantity")) {
                out.add(new Definition(key, COMMERCE,"PURCHASE","unit","orderLine",
                        "paidAtOrFreeConfirmedAt","sum:quantity",
                        "includeFreeExcludeUnpaidDoNotSubtractReturns",SELLING,null,versionFor(COMMERCE)));
                continue;
            }
            String date = switch(key) {case "freeOrders" -> "freeConfirmedAt"; case "pendingOrders" -> "createdAt"; default -> "paidAt";};
            out.add(new Definition(key, COMMERCE,"PURCHASE",key.equals("people") ? "person" : "order",
                    key.equals("people") ? "buyerId" : "orderId",date,"distinct:" + key,
                    "excessDoesNotCreatePurchase",SELLING,null,VERSION));
        }
        for (var key : List.of("primary","excess","gross","voucherDiscount","refund","net")) {
            if (key.equals("voucherDiscount")) {
                out.add(new Definition(key, COMMERCE,"MONEY","VND","orderId","paidAtOrFreeConfirmedAt",
                        "sum:voucherDiscount","excludeAutoPromotionAndUnpaidOrders",SELLING,null,versionFor(COMMERCE)));
                continue;
            }
            String formula = switch(key) {
                case "gross" -> "primary+excess"; case "refund" -> "refundPrimary+refundExcess";
                case "net" -> "gross-effectiveRefund"; default -> "sum:" + key; };
            out.add(new Definition(key, COMMERCE,"MONEY","VND","sourceTransition","confirmedAt",formula,
                    "excludeUnclassifiedAndBundleChildAllocation",SELLING,null,versionFor(COMMERCE)));
        }
        out.add(new Definition("issuedGrants",COMMERCE,"GRANT","grant","grantId","issuedAt","countDistinct",
                "excludeUnconfirmedIssuance",LEARNING,null,VERSION));
        for (var key : List.of("purchaseGrants","classGrants","compensationGrants","allowedAttempts","usedAttempts")) {
            boolean used=key.equals("usedAttempts"), allowed=key.equals("allowedAttempts");
            out.add(new Definition(key,COMMERCE,"GRANT",used || allowed ? "attempt" : "grant",
                    used ? "usedAttemptId" : "grantId",used ? "usedAt" : "issuedAt",
                    allowed ? "sumAllowedAttempts" : "distinct:"+key,"excludeUnconfirmedIssuanceAndReservations",
                    LEARNING,null,versionFor(COMMERCE)));
        }
        for (var key : List.of("started","completed","technicalFailure","awaitingGrade"))
            out.add(new Definition(key,EXAM_LEARNING,"ATTEMPT","attempt","attemptId",
                    switch(key) {case "started" -> "startedAt"; case "technicalFailure" -> "failedAt"; default -> "submittedAt";},
                    "distinct:"+key,"excludeTestPreviewAndRepeatedSections",LEARNING,null,VERSION));
        out.add(new Definition("scoreDistribution",EXAM_LEARNING,"SCORE","attempt","attemptId","gradedAt",
                "countByCompatibleScale","excludeUngradedAndTechnicalErrorsKeepZero",LEARNING,"gradedAttemptsOnSameScale",VERSION));
        out.add(new Definition("knowledgeRate",EXAM_LEARNING,"KNOWLEDGE","ratio","issuedQuestionObservation","observedAt",
                "publishedFR15Rule","excludeTechnicalErrorsAndDuplicateMAPID",LEARNING,"eligibleObservations","FR-15"));
        for (var key : List.of("tasks","processing","succeeded","failed"))
            out.add(new Definition(key,AI,"AI_TASK","task","serverTaskId","occurredAt","latestEffective:"+key,
                    "excludeReplay",List.of("fromDate","toDate","feature"),null,VERSION));
        out.add(new Definition("aiUsers",AI,"AI_TASK","person","sourceUserKey","occurredAt","countDistinctMeasuredUsers",
                "requireUsageForEverySelectedTask",List.of("fromDate","toDate","feature"),null,versionFor(AI)));
        out.add(new Definition("chargedUnits",AI,"AI_TASK","sourceUnit","serverTaskId","occurredAt","sumLatestMeasuredCharge",
                "requireUsageForEverySelectedTask",List.of("fromDate","toDate","feature"),null,versionFor(AI)));
        for (var key : List.of("received","resolved","incidents","firstResponseOverdue"))
            out.add(new Definition(key,SUPPORT,"SUPPORT",key.equals("incidents") ? "incident" : "ticket",
                    key.equals("incidents") ? "incidentId" : "ticketId",
                    switch(key) {case "received" -> "receivedAt"; case "resolved" -> "resolvedAt"; case "incidents" -> "incidentCreatedAt"; default -> "firstResponseDueAt";},
                    switch(key) {case "firstResponseOverdue" -> "publishedCalendarAndType"; case "incidents" -> "distinctIncidentsLinkedAtCommitCut"; default -> "countDistinct";},
                    "excludeMessagesAndFiles",List.of("fromDate","toDate"),null,VERSION));
        return out.stream().filter(d -> groups.contains(d.group())).toList();
    }
}
