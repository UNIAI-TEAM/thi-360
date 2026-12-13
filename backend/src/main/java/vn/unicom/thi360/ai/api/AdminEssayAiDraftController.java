package vn.unicom.thi360.ai.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.ai.application.essay.EssayDraftRunService;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ApiError;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Admin Grading", description = "AI chấm nháp tự luận")
@RestController
@RequestMapping(value = "/api/v1/admin/grading/items", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminEssayAiDraftController {

    private final EssayDraftRunService essayDraftRunService;

    public AdminEssayAiDraftController(EssayDraftRunService essayDraftRunService) {
        this.essayDraftRunService = Objects.requireNonNull(essayDraftRunService);
    }

    @Operation(operationId = "runEssayAiDraft", summary = "Chạy AI chấm nháp cho một câu tự luận")
    @ApiResponse(responseCode = "202", description = "Đã tiếp nhận tác vụ AI chấm nháp",
            content = @Content(schema = @Schema(implementation = EssayAiDraftRunResponse.class)))
    @ApiResponse(responseCode = "409", description = "AI_DRAFT_NOT_RUNNABLE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.ACCEPTED)
    @RequirePermission(Permissions.GRADING_MODIFY)
    @PostMapping("/{itemId}/ai-draft/run")
    public EssayAiDraftRunResponse run(@PathVariable UUID itemId) {
        return essayDraftRunService.run(itemId);
    }
}
