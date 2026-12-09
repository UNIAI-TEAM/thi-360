package vn.unicom.thi360.ai.domain;

import java.net.URI;

public enum ProviderKind {
    OPENAI(URI.create("https://api.openai.com/v1")),
    ANTHROPIC(URI.create("https://api.anthropic.com")),
    CUSTOM(null),
    ELEVENLABS(URI.create("https://api.elevenlabs.io"));

    private final URI defaultBaseUrl;

    ProviderKind(URI defaultBaseUrl) {
        this.defaultBaseUrl = defaultBaseUrl;
    }

    public URI defaultBaseUrl() {
        return defaultBaseUrl;
    }

    public boolean supportsApiStyle() {
        return this == OPENAI || this == CUSTOM;
    }
}
