package vn.unicom.thi360.exam.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.exam.application.ExamScoringService;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

/** Bước 3 "Thiết lập điểm" của trình soạn bài thi (UNI-1744 v2). */
@Tag(name = "Exam scoring", description = "Biểu điểm của bản nháp bài thi: mặc định loại đề, ghi đè môn/phần, chấm thử")
@RestController
@RequestMapping("/api/v1/admin/exams")
public class ExamScoringController {

    private final ExamScoringService scoring;

    public ExamScoringController(ExamScoringService scoring) {
        this.scoring = scoring;
    }

    @GetMapping("/{examId}/scoring")
    @RequirePermission(Permissions.EXAM_VIEW)
    @Operation(operationId = "getExamScoring",
            summary = "Biểu điểm bước 3: bộ mặc định loại đề, danh sách môn/phần, bảng điểm theo phần × dạng câu, kiểm tra tự động")
    public ExamScoringApi.Response get(@PathVariable UUID examId) {
        return scoring.get(examId);
    }

    @PutMapping("/{examId}/scoring")
    @RequirePermission(Permissions.EXAM_MODIFY)
    @Operation(operationId = "updateExamScoring",
            summary = "Lưu ghi đè biểu điểm của bài (theo phần của môn và dạng câu)",
            description = "Lỗi định dạng trả 422 EXAM_SCORING_INVALID. Sai revision trả 412.")
    public ExamScoringApi.Response update(@PathVariable UUID examId,
            @Valid @RequestBody ExamScoringApi.UpdateRequest request) {
        return scoring.update(examId, request);
    }

    @PostMapping("/{examId}/scoring/restore")
    @RequirePermission(Permissions.EXAM_MODIFY)
    @Operation(operationId = "restoreExamScoringDefaults",
            summary = "Khôi phục mặc định cho toàn bài (EXAM), một môn/phần (UNIT) hoặc một dòng (CELL)",
            description = "apply=false chỉ trả các dòng sẽ đổi để xác nhận; apply=true ghi.")
    public ExamScoringApi.RestoreResponse restore(@PathVariable UUID examId,
            @Valid @RequestBody ExamScoringApi.RestoreRequest request) {
        return scoring.restore(examId, request);
    }

    @PostMapping("/{examId}/scoring/copy-unit")
    @RequirePermission(Permissions.EXAM_MODIFY)
    @Operation(operationId = "copyExamScoringUnit",
            summary = "Sao chép quy tắc ghi đè từ một môn/phần sang nhiều môn/phần khác trong cùng bài")
    public ExamScoringApi.Response copyUnit(@PathVariable UUID examId,
            @Valid @RequestBody ExamScoringApi.CopyUnitRequest request) {
        return scoring.copyUnit(examId, request);
    }

    @PostMapping("/{examId}/scoring/trial")
    @RequirePermission(Permissions.EXAM_VIEW)
    @Operation(operationId = "trialExamScoring",
            summary = "Chấm thử quy tắc trực tiếp hoặc theo biểu điểm đang soạn/đã lưu; dùng cùng bộ chấm với bài làm thật")
    public ExamScoringApi.TrialResponse trial(@PathVariable UUID examId,
            @Valid @RequestBody ExamScoringApi.TrialRequest request) {
        return scoring.trial(examId, request);
    }

    @PutMapping("/scoring-defaults/{kindCode}/{questionType}")
    @RequirePermission(Permissions.EXAM_MODIFY)
    @Operation(operationId = "updateExamKindScoringDefault",
            summary = "Cập nhật quy tắc mặc định cho cặp (loại đề × dạng câu) hoặc cập nhật mẫu quy tắc dùng chung")
    public ExamScoringApi.KindDefault updateKindDefault(
            @PathVariable String kindCode,
            @PathVariable String questionType,
            @Valid @RequestBody ExamScoringApi.UpdateKindDefaultRequest request) {
        return scoring.updateKindDefault(kindCode, questionType, request);
    }
}
