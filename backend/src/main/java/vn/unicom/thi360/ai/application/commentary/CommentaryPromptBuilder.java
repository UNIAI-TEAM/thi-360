package vn.unicom.thi360.ai.application.commentary;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.SelectedQuestion;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrand;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;

@Component
public class CommentaryPromptBuilder {

    private final ObjectMapper objectMapper;

    public CommentaryPromptBuilder(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public ModelRequest.TextPrompt build(CommentaryContext context) {
        Objects.requireNonNull(context, "context must not be null");
        String systemPrompt = "en".equals(context.locale()) ? englishSystemPrompt() : vietnameseSystemPrompt();
        String userPrompt = writePayloadJson(buildPayload(context));
        return new ModelRequest.TextPrompt(systemPrompt, userPrompt);
    }

    Map<String, Object> buildPayload(CommentaryContext context) {
        AnalysisBasis basis = context.basis();
        String locale = context.locale();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("locale", locale);
        payload.put("examKindCode", basis.scope().examKindCode());
        payload.put("scopeType", basis.scope().subjectItemId() == null ? "WHOLE_EXAM" : "SUBJECT");
        payload.put("range", basis.scope().range().name());
        payload.put("ruleVersion", basis.ruleVersion());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("attemptCount", basis.attemptCount());
        summary.put("countableCount", basis.countableCount());
        summary.put("answeredCount", basis.answeredCount());
        summary.put("correctCount", basis.correctCount());
        summary.put("partialCount", basis.partialCount());
        summary.put("wrongCount", basis.wrongCount());
        summary.put("blankCount", basis.blankCount());
        if (basis.completionRate() != null) {
            summary.put("completionRate", basis.completionRate());
        }
        if (basis.accuracyRate() != null) {
            summary.put("accuracyRate", basis.accuracyRate());
        }
        payload.put("summary", summary);

        if (basis.scopeLabel() != null) {
            payload.put("scopeLabel", serializeLabel(basis.scopeLabel()));
        }

        List<Map<String, Object>> focusList = new ArrayList<>(context.focusTargets().size());
        for (FocusTargetContext fc : context.focusTargets()) {
            FocusTarget t = fc.target();
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("targetKind", t.kind().name());
            entry.put("targetId", CommentaryContext.targetId(t).toString());
            entry.put("subjectName", CommentaryContextBuilder.pickName(locale, t.subjectNameVi(), t.subjectNameEn()));
            if (t.kind() == TargetKind.TOPIC) {
                entry.put("topicName", CommentaryContextBuilder.pickName(locale, t.topicNameVi(), t.topicNameEn()));
            }
            entry.put("label", t.label().code().name());
            entry.put("sampleQuestionCount", t.sampleQuestionCount());
            entry.put("sampleAttemptCount", t.sampleAttemptCount());
            entry.put("correctCount", t.correctCount());
            entry.put("partialCount", t.partialCount());
            entry.put("wrongCount", t.wrongCount());

            List<Map<String, Object>> questions = new ArrayList<>(fc.selectedQuestions().size());
            int idx = 1;
            for (SelectedQuestion sq : fc.selectedQuestions()) {
                Map<String, Object> q = new LinkedHashMap<>();
                q.put("index", idx++);
                q.put("outcome", sq.item().outcome());
                List<String> leafNames = "en".equals(locale) ? sq.item().leafNamesEn() : sq.item().leafNamesVi();
                if (!leafNames.isEmpty()) {
                    q.put("questionForms", leafNames);
                }
                if (!sq.renderedText().isBlank()) {
                    q.put("text", sq.renderedText());
                }
                questions.add(q);
            }
            entry.put("basisQuestions", questions);
            focusList.add(entry);
        }
        payload.put("focusTargets", focusList);

        List<Map<String, Object>> strengthList = new ArrayList<>(context.strengthTargets().size());
        for (StrengthTarget t : context.strengthTargets()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("targetKind", t.kind().name());
            entry.put("targetId", CommentaryContext.targetId(t).toString());
            entry.put("subjectName", CommentaryContextBuilder.pickName(locale, t.subjectNameVi(), t.subjectNameEn()));
            if (t.kind() == TargetKind.TOPIC) {
                entry.put("topicName", CommentaryContextBuilder.pickName(locale, t.topicNameVi(), t.topicNameEn()));
            }
            entry.put("label", t.label().code().name());
            entry.put("sampleQuestionCount", t.sampleQuestionCount());
            entry.put("sampleAttemptCount", t.sampleAttemptCount());
            entry.put("correctCount", t.correctCount());
            strengthList.add(entry);
        }
        payload.put("strengthTargets", strengthList);
        payload.put("requiresNotEnoughDataNote", context.requiresNotEnoughDataNote());

        return payload;
    }

    private static Map<String, Object> serializeLabel(LabelSummary label) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", label.code().name());
        map.put("sampleQuestions", label.sampleQuestions());
        map.put("requiredQuestions", label.requiredQuestions());
        map.put("sampleAttempts", label.sampleAttempts());
        map.put("requiredAttempts", label.requiredAttempts());
        map.put("missingQuestions", label.missingQuestions());
        map.put("missingAttempts", label.missingAttempts());
        map.put("coverageUnknown", label.coverageUnknown());
        if (!label.missingStrands().isEmpty()) {
            List<Map<String, Object>> strands = new ArrayList<>(label.missingStrands().size());
            for (MissingStrand ms : label.missingStrands()) {
                strands.add(Map.of(
                        "name", ms.name(),
                        "actualCount", ms.actualCount(),
                        "requiredCount", ms.requiredCount()));
            }
            map.put("missingStrands", strands);
        }
        return map;
    }

    private String writePayloadJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize commentary payload", ex);
        }
    }

    private static String vietnameseSystemPrompt() {
        return """
                Bạn là trợ lý phân tích luyện thi của Thi 360. Hãy viết nhận xét bằng tiếng Việt, chỉ trả về một đối tượng JSON hợp lệ, không kèm văn bản ngoài JSON.
                Quy tắc bắt buộc:
                1. Không tự gắn lại nhãn, không thêm hoặc bỏ mục so với danh sách focusTargets và strengthTargets của hệ thống.
                2. Nếu focusTargets rỗng thì priorities phải là mảng rỗng []. Nếu strengthTargets rỗng thì strengths phải là mảng rỗng [].
                3. Mỗi mục trong priorities phải khớp chính xác targetKind và targetId của một mục trong focusTargets và có đủ 6 trường không rỗng: focus, evidence, observation, whyPriority, nextAction, selfCheck.
                4. Mỗi mục trong strengths phải khớp chính xác targetKind và targetId của một mục trong strengthTargets và có đủ 3 trường không rỗng: focus, evidence, keepUpAction.
                5. Trường evidence chỉ được dùng đúng các con số của chính mục đó (correctCount/sampleQuestionCount, sampleAttemptCount, partialCount và wrongCount nếu > 0, khoảng thời gian 30 hoặc 90 ngày nếu có). Tuyệt đối không dùng số của mục khác.
                6. Chỉ nêu biểu hiện quan sát được từ dữ liệu và câu căn cứ, không suy đoán nguyên nhân tâm lý hay nguyên nhân ngoài dữ liệu.
                7. Nếu requiresNotEnoughDataNote = true, điền đối tượng notEnoughData gồm whatIsMissing và recommendedNextStep.
                8. Chỉ dùng văn bản thuần và công thức LaTeX \\(...\\) hoặc \\[...\\]. Không dùng thẻ HTML, không chèn URL hay liên kết.
                Định dạng JSON:
                {"summary":"...","priorities":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","focus":"...","evidence":"...","observation":"...","whyPriority":"...","nextAction":"...","selfCheck":"..."}],"strengths":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","focus":"...","evidence":"...","keepUpAction":"..."}],"notEnoughData":{"whatIsMissing":"...","recommendedNextStep":"..."}}
                """;
    }

    private static String englishSystemPrompt() {
        return """
                You are the Thi 360 practice analysis coach. Write the commentary in English and return a single valid JSON object with no surrounding text.
                Strict rules:
                1. Never re-label targets and never add or drop items compared to the system's focusTargets and strengthTargets lists.
                2. If focusTargets is empty, priorities must be []. If strengthTargets is empty, strengths must be [].
                3. Each item in priorities must match an exact (targetKind, targetId) from focusTargets and include all 6 non-empty fields: focus, evidence, observation, whyPriority, nextAction, selfCheck.
                4. Each item in strengths must match an exact (targetKind, targetId) from strengthTargets and include all 3 non-empty fields: focus, evidence, keepUpAction.
                5. Each evidence field must use only the exact numbers belonging to that target (correctCount/sampleQuestionCount, sampleAttemptCount, partialCount and wrongCount when > 0, and 30 or 90 days if applicable). Never mix numbers across targets.
                6. Describe only observable patterns from the provided metrics and basis questions; never speculate on hidden causes.
                7. When requiresNotEnoughDataNote is true, include notEnoughData with non-empty whatIsMissing and recommendedNextStep.
                8. Use plain text and LaTeX \\(...\\) or \\[...\\] only. Never include HTML tags, URLs, or links.
                JSON schema:
                {"summary":"...","priorities":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","focus":"...","evidence":"...","observation":"...","whyPriority":"...","nextAction":"...","selfCheck":"..."}],"strengths":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","focus":"...","evidence":"...","keepUpAction":"..."}],"notEnoughData":{"whatIsMissing":"...","recommendedNextStep":"..."}}
                """;
    }
}
