package vn.unicom.thi360.ai.api;

import java.util.Map;
import vn.unicom.thi360.ai.domain.ConnectionRole;

public record AiProbeRequest(
        ConnectionRole role,
        Map<ConnectionRole, ConnectionInputDto> connections) {
}
