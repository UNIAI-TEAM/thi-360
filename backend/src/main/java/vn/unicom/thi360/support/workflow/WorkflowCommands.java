package vn.unicom.thi360.support.workflow;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import vn.unicom.thi360.shared.security.Realm;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class WorkflowCommands {
    record Recipient(@NotNull Realm realm, @NotNull UUID id) {}

    sealed interface Command
            permits Assign,
                    Transfer,
                    Close,
                    Link,
                    Investigation,
                    ChannelReceipt,
                    TechnicalResponse,
                    RefundClockStamp {
        Long expectedVersion();
    }

    record Assign(@NotNull @PositiveOrZero Long expectedVersion, @Valid Recipient recipient)
            implements Command {}

    record Transfer(
            @NotNull @PositiveOrZero Long expectedVersion,
            @NotNull UUID destinationQueueId,
            @Valid Recipient recipient,
            @NotBlank @Size(max = 2000) String reason)
            implements Command {}

    record Close(
            @NotNull @PositiveOrZero Long expectedVersion,
            @NotBlank @Size(max = 2000) String conclusion,
            @NotBlank @Size(max = 8000) String publicResponse)
            implements Command {}

    enum LinkAction {
        LINK,
        UNLINK
    }

    record Link(
            @NotNull @PositiveOrZero Long expectedVersion,
            @NotNull UUID incidentId,
            @NotNull LinkAction action,
            @NotBlank @Size(max = 2000) String reason)
            implements Command {}

    record Investigation(
            @NotNull @PositiveOrZero Long expectedVersion, @NotBlank @Size(max = 2000) String basis)
            implements Command {}

    enum Channel {
        EMAIL,
        HOTLINE
    }

    record ChannelReceipt(
            @NotNull @PositiveOrZero Long expectedVersion,
            @NotNull Channel channel,
            @NotBlank @Size(max = 160) String sourceReference,
            @NotNull Instant receivedAt)
            implements Command {}

    enum IncidentStatus {
        OPEN,
        CLOSED
    }

    enum IncidentChangeAction {
        CREATED,
        UPDATED,
        PLATFORM_FAULT_CONFIRMED,
        PLATFORM_FAULT_UNCONFIRMED,
        CLOSED,
        REOPENED,
        BATCH_ASSESSED
    }

    record NewIncident(
            @NotNull UUID queueId,
            @NotBlank @Size(max = 160) String title,
            Instant lostAt,
            Instant restoredAt,
            List<@NotNull UUID> scopeIds) {}

    record UpdateIncident(
            @NotNull @PositiveOrZero Long expectedRevision,
            @NotBlank @Size(max = 160) String title,
            Instant lostAt,
            Instant restoredAt,
            @NotNull List<@NotNull UUID> scopeIds) {}

    record SetPlatformFault(
            @NotNull @PositiveOrZero Long expectedRevision,
            @NotNull Boolean confirmed,
            @Size(max = 2000) String note) {}

    record UpdateIncidentStatus(
            @NotNull @PositiveOrZero Long expectedRevision,
            @NotNull IncidentStatus status,
            @Size(max = 2000) String note) {}

    record BatchAssessIncidentOutage(@NotNull @PositiveOrZero Long expectedRevision) {}

    record TechnicalResponse(
            @NotNull @PositiveOrZero Long expectedVersion,
            @NotNull UUID receiptId,
            @NotBlank @Size(max = 160) String sourceReference,
            @NotNull Instant respondedAt)
            implements Command {}

    record Applied(UUID transitionId, long version) {}

    enum RefundClockKind {
        INCIDENT,
        EMAIL,
        SUPPLEMENT_REQUEST,
        HUMAN_RESPONSE
    }

    enum EmailField {
        ORDER_CODE,
        LOGIN_NAME,
        DESCRIPTION
    }

    record RefundClockStamp(
            @NotNull @PositiveOrZero Long expectedVersion,
            @NotNull RefundClockKind kind,
            @NotNull UUID evidenceId,
            @NotNull Instant effectiveAt,
            java.util.Set<@NotNull EmailField> emailFields,
            UUID relatedEmail)
            implements Command {}

    private WorkflowCommands() {}
}
