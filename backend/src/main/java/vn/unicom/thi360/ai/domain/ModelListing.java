package vn.unicom.thi360.ai.domain;

import java.util.List;

public record ModelListing(List<String> models, boolean fallback) {
    public ModelListing {
        models = models == null ? List.of() : List.copyOf(models);
    }
}
