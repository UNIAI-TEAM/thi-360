package vn.unicom.thi360.attempt.correction;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@RestController
@RequestMapping("/api/v1/admin/grading/corrections")
@ConditionalOnProperty(name = "thi360.attempt.score-corrections.enabled", havingValue = "true")
public class PublishedScoreCorrectionController {
    public record Create(@NotNull UUID questionId, @Positive int issuedVersion, @Positive int ruleVersion,
                         @NotNull UUID evidenceId) {}
    @Schema(name = "ScoreCorrectionVersionRequest")
    public record Revision(@NotNull @PositiveOrZero Long version) {}
    public record Approval(@NotNull @PositiveOrZero Long version, @NotEmpty Set<@NotNull UUID> attemptIds,
                           @NotNull PublishedScoreCorrections.Decision decision) {}
    private final PublishedScoreCorrections corrections;

    public PublishedScoreCorrectionController(PublishedScoreCorrections corrections) {
        this.corrections = corrections;
    }

    @PostMapping
    @Operation(operationId = "createPublishedScoreCorrection")
    @RequirePermission(Permissions.GRADING_MODIFY)
    public PublishedScoreCorrections.View create(@Valid @RequestBody Create request) {
        return corrections.create(request.questionId(), request.issuedVersion(), request.ruleVersion(), request.evidenceId());
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getPublishedScoreCorrection")
    @RequirePermission(anyOf = {Permissions.GRADING_MODIFY, Permissions.GRADING_MANAGE})
    public PublishedScoreCorrections.View get(@PathVariable UUID id) {
        return corrections.get(id);
    }

    @PostMapping("/{id}/preview")
    @Operation(operationId = "previewPublishedScoreCorrection")
    @RequirePermission(Permissions.GRADING_MODIFY)
    public PublishedScoreCorrections.View preview(@PathVariable UUID id, @Valid @RequestBody Revision request) {
        return corrections.preview(id, request.version());
    }

    @PostMapping("/{id}/approval")
    @Operation(operationId = "decidePublishedScoreCorrection")
    @RequirePermission(Permissions.GRADING_MANAGE)
    public PublishedScoreCorrections.View decide(@PathVariable UUID id, @Valid @RequestBody Approval request) {
        return corrections.decide(id, request.version(), request.attemptIds(), request.decision());
    }

    @PostMapping("/{id}/publication")
    @Operation(operationId = "publishApprovedScoreCorrection")
    @RequirePermission(Permissions.GRADING_MODIFY)
    public PublishedScoreCorrections.View publish(@PathVariable UUID id, @Valid @RequestBody Revision request) {
        return corrections.publish(id, request.version());
    }
}
