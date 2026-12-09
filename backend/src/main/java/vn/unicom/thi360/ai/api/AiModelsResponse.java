package vn.unicom.thi360.ai.api;

import java.util.List;

public record AiModelsResponse(List<String> models, boolean fallback) {
}
