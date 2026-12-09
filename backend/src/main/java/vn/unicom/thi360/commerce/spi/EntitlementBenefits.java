package vn.unicom.thi360.commerce.spi;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What the grant used by an attempt carries (TM 8.5, E21): active benefit flags of
 * {@code entitlement_grant.benefits}, purchased serving options and the exam version snapshot.
 */
public record EntitlementBenefits(
        UUID grantId,
        UUID examId,
        Map<String, Object> benefits,
        List<String> optionCodes,
        int examVersionNo) {

    public EntitlementBenefits {
        benefits = benefits == null ? Map.of() : Map.copyOf(benefits);
        optionCodes = optionCodes == null ? List.of() : List.copyOf(optionCodes);
    }
}
