package vn.unicom.thi360.ai.domain;

public sealed interface CallOutcome permits CallOutcome.Ok, CallOutcome.Retryable, CallOutcome.Fatal {

    record Ok(String text, String modelReturned, Usage usage) implements CallOutcome {
    }

    record Retryable(String outcome, Integer httpStatus, String providerCode, String detail)
            implements CallOutcome {
    }

    record Fatal(String outcome, Integer httpStatus, String providerCode, String detail)
            implements CallOutcome {
    }
}
