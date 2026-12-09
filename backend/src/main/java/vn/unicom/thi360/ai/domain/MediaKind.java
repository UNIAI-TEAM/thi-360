package vn.unicom.thi360.ai.domain;

public enum MediaKind {
    IMAGE_DESCRIPTION(TaskFeature.IMAGE_DESCRIPTION, UsageFeature.IMAGE_DESCRIPTION, ConnectionRole.VISION),
    AUDIO_TRANSCRIPT(TaskFeature.AUDIO_TRANSCRIPT, UsageFeature.AUDIO_TRANSCRIPT, ConnectionRole.STT);

    private final TaskFeature taskFeature;
    private final UsageFeature usageFeature;
    private final ConnectionRole connectionRole;

    MediaKind(TaskFeature taskFeature, UsageFeature usageFeature, ConnectionRole connectionRole) {
        this.taskFeature = taskFeature;
        this.usageFeature = usageFeature;
        this.connectionRole = connectionRole;
    }

    public TaskFeature taskFeature() {
        return taskFeature;
    }

    public UsageFeature usageFeature() {
        return usageFeature;
    }

    public ConnectionRole connectionRole() {
        return connectionRole;
    }

    public static MediaKind fromTaskFeature(TaskFeature feature) {
        return switch (feature) {
            case IMAGE_DESCRIPTION -> IMAGE_DESCRIPTION;
            case AUDIO_TRANSCRIPT -> AUDIO_TRANSCRIPT;
            default -> throw new IllegalArgumentException("Not a media task feature: " + feature);
        };
    }
}
