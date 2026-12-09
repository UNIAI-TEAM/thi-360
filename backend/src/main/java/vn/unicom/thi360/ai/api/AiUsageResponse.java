package vn.unicom.thi360.ai.api;

import java.util.List;
import vn.unicom.thi360.ai.domain.UsagePeriod;

public record AiUsageResponse(UsagePeriod period, List<UsageRowResponse> rows) {
}
