package vn.unicom.thi360.support.intake;

import jakarta.validation.constraints.*;

import vn.unicom.thi360.support.intake.spi.SupportFileAccess.VisibleFile;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SupportIntake {
    private SupportIntake() {}

    public enum Category {
        ORDER,
        ATTEMPT,
        RESULT,
        AI,
        OTHER
    }

    public enum DeskCategory {
        ORDER,
        ATTEMPT,
        RESULT,
        AI,
        OTHER,
        QUESTION;

        public Category toLearnerCategory() {
            return switch (this) {
                case ORDER -> Category.ORDER;
                case ATTEMPT -> Category.ATTEMPT;
                case RESULT -> Category.RESULT;
                case AI -> Category.AI;
                case OTHER -> Category.OTHER;
                case QUESTION -> throw new IllegalStateException("Internal QUESTION ticket has no learner category");
            };
        }
    }

    public enum DeskChannel {
        WEB,
        ANDROID,
        IOS,
        SYSTEM
    }

    public enum State {
        NEW,
        IN_PROGRESS,
        RESOLVED
    }

    public enum Author {
        LEARNER,
        STAFF
    }

    public enum Lookup {
        RECORDED,
        NOT_RECORDED
    }

    public enum MessageKind {
        INITIAL,
        SUPPLEMENT,
        REPLY,
        NOTE,
        CONCLUSION
    }

    public record SourceRef(
            @NotNull Category kind,
            @NotNull UUID id,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            @io.swagger.v3.oas.annotations.media.Schema(nullable = true)
            String label) {
        public SourceRef(Category kind, UUID id) {
            this(kind, id, null);
        }
    }

    public record SupportIntakeState(@NotNull boolean intakeAllowed) {}

    public record CreateTicket(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{1,128}") String requestKey,
            @NotNull Category category,
            @NotBlank @Size(max = 8000) String description,
            @Size(max = 80) String appVersion,
            @jakarta.validation.Valid SourceRef source,
            UUID relatedTicketId,
            @Size(max = 3) List<@NotNull UUID> fileIds) {}

    public record AddMessage(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{1,128}") String messageKey,
            @NotBlank @Size(max = 8000) String text,
            @Size(max = 3) List<@NotNull UUID> fileIds) {}

    public record StaffMessage(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{1,128}") String messageKey,
            @NotNull @PositiveOrZero Long expectedVersion,
            @NotBlank @Size(max = 8000) String text,
            @Size(max = 3) List<@NotNull UUID> fileIds) {}

    public record TicketReceipt(
            @NotNull Lookup result,
            @NotNull String requestKey,
            UUID ticketId,
            Instant receivedAt,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String code) {
        public TicketReceipt(Lookup result, String requestKey, UUID ticketId, Instant receivedAt) {
            this(result, requestKey, ticketId, receivedAt, null);
        }
    }

    public record MessageReceipt(
            @NotNull Lookup result,
            @NotNull String messageKey,
            @NotNull UUID ticketId,
            UUID messageId,
            Instant receivedAt,
            @NotNull List<UUID> fileIds) {}

    public record TicketView(
            @NotNull UUID ticketId,
            @NotNull Category category,
            @NotNull State state,
            @NotNull Instant receivedAt,
            UUID relatedTicketId,
            SourceRef source,
            Instant latestVisibleAt,
            @io.swagger.v3.oas.annotations.media.Schema(types = {"string", "null"}, format = "date-time")
            Instant publicDeadlineAt,
            @io.swagger.v3.oas.annotations.media.Schema(maxLength = 80, description = "Excerpt of the visible opening message, absent when unavailable.")
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String shortTitle,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String code) {}

    public enum DeskDestinationKind { ORDER, ATTEMPT, AI_OUTPUT }
    public record DeskDestination(@NotNull DeskDestinationKind kind, @NotNull String key,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            vn.unicom.thi360.support.intake.spi.PurchaseGrantClock grantClock,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String label) {
        public DeskDestination(DeskDestinationKind kind, String key,
                vn.unicom.thi360.support.intake.spi.PurchaseGrantClock grantClock) {
            this(kind, key, grantClock, null);
        }
    }
    public record DeskAssignee(
            @NotNull vn.unicom.thi360.shared.security.Realm realm,
            @NotNull UUID id,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String displayName,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String username) {}
    public record DeskIncidentSummary(
            @NotNull UUID incidentId,
            @NotNull String code,
            @NotNull String title) {}
    public record DeskTicketView(
            @NotNull UUID ticketId,
            @NotNull DeskCategory category,
            @NotNull State state,
            @NotNull Instant receivedAt,
            UUID relatedTicketId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String code) {}
    public record QuestionConflictInfo(
            @NotNull UUID questionId,
            int versionNo,
            @NotNull String description,
            int reportCount,
            @NotNull UUID outputId) {}
    public record DeskTicket(
            DeskTicketView ticket,
            UUID queueId,
            UUID ownerId,
            long version,
            DeskChannel channel,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            DeskDestination destination,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            QuestionConflictInfo questionConflict,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String ownerName,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String ownerUsername,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String ownerEmailMasked,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            DeskAssignee assignee,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String summary,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Instant responseDueAt,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            DeskIncidentSummary incident,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String queueCode,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Boolean defaultIntakeQueue,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String queueNameVi,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String queueNameEn) {}

    public record PublicMessage(
            @NotNull UUID messageId,
            @NotNull Author author,
            @NotNull Instant receivedAt,
            @NotNull String text,
            @NotNull List<VisibleFile> files) {}

    public record DeskMessage(
            UUID messageId,
            MessageKind kind,
            Instant receivedAt,
            String text,
            List<VisibleFile> files) {}

    public record Page<T>(@NotNull List<T> items, String nextCursor) {}
}
