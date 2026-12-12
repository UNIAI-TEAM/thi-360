package vn.unicom.thi360.commerce.entitlement.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.commerce.entitlement.domain.GrantBenefits;

/**
 * One exam of an order as {@link EntitlementGrantService#grantForOrder} receives it: the snapshot
 * the order took (E21, E25), normalized to active benefit keys when creating the grant.
 */
public record GrantLine(
        UUID orderLineId,
        UUID examId,
        int examVersionNo,
        int attempts,
        List<String> optionCodes,
        Map<String, Object> benefits) {

    public GrantLine {
        if (orderLineId == null) {
            throw new IllegalArgumentException("orderLineId must not be null");
        }
        if (examId == null) {
            throw new IllegalArgumentException("examId must not be null");
        }
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts must be at least 1");
        }
        optionCodes = optionCodes == null ? List.of() : List.copyOf(optionCodes);
        benefits = GrantBenefits.fromSource(benefits).toMap();
    }
}
