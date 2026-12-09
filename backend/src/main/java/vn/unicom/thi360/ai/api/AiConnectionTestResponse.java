package vn.unicom.thi360.ai.api;

public record AiConnectionTestResponse(
        boolean ok,
        String modelReturned,
        Long latencyMs,
        Integer httpStatus,
        String providerCode,
        String message) {
}
