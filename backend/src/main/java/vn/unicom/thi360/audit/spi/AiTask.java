package vn.unicom.thi360.audit.spi;

/** Typed AI task transition vocabulary: one definition for the audit receiver and its consumers. */
public final class AiTask {
    private AiTask() {}

    public enum Feature { EXPLANATION, PRACTICE, STRENGTH_WEAKNESS }

    public enum State { REQUESTED, RUNNING, COMPLETED, FAILED }

    public enum Failure { TIMEOUT, PROVIDER_UNAVAILABLE, INVALID_RESULT, SOURCE_UNAVAILABLE }
}
