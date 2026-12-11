package vn.unicom.thi360.ai.application.commentary;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.DifficultyInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.ExamLevelInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.LevelInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.MissingStrandInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.MissingSubjectInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.PracticePlanInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.PreliminaryTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.QuestionTypeInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.QuestionTypeRef;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.SelectedQuestion;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.StabilityInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.TrendInfo;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisMode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrand;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingUnit;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PreliminaryTarget;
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
        payload.put("mode", basis.mode().name());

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

        LevelInfo scopeLevel = context.scopeLevel();
        if (scopeLevel != null) {
            payload.put("scopeLevel", serializeLevel(scopeLevel));
        }

        ExamLevelInfo examLevel = context.examLevel();
        if (examLevel != null) {
            payload.put("examLevel", serializeExamLevel(examLevel));
        }

        List<QuestionTypeInfo> questionTypeStats = context.questionTypeStats();
        if (questionTypeStats != null && !questionTypeStats.isEmpty()) {
            List<Map<String, Object>> rows = new ArrayList<>(questionTypeStats.size());
            for (QuestionTypeInfo row : questionTypeStats) {
                rows.add(serializeQuestionType(row));
            }
            payload.put("questionTypeStats", rows);
        }

        List<DifficultyInfo> difficultyStats = context.difficultyStats();
        if (difficultyStats != null && !difficultyStats.isEmpty()) {
            List<Map<String, Object>> rows = new ArrayList<>(difficultyStats.size());
            for (DifficultyInfo row : difficultyStats) {
                rows.add(serializeDifficulty(row));
            }
            payload.put("difficultyStats", rows);
        }

        StabilityInfo stability = context.stability();
        if (stability != null) {
            payload.put("stability", serializeStability(stability));
        }

        TrendInfo trend = context.trend();
        if (trend != null) {
            payload.put("trend", serializeTrend(trend));
        }

        PracticePlanInfo scopePracticePlan = context.scopePracticePlan();
        if (scopePracticePlan != null) {
            payload.put("scopePracticePlan", serializePracticePlan(scopePracticePlan));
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
            LevelInfo targetLevel = context.levelOf(t);
            if (targetLevel != null) {
                entry.put("level", serializeLevel(targetLevel));
            }
            PracticePlanInfo targetPlan = context.practicePlanOf(t);
            if (targetPlan != null) {
                entry.put("practicePlan", serializePracticePlan(targetPlan));
            }
            entry.put("sampleQuestionCount", t.sampleQuestionCount());
            entry.put("sampleAttemptCount", t.sampleAttemptCount());
            entry.put("correctCount", t.correctCount());
            entry.put("partialCount", t.partialCount());
            entry.put("wrongCount", t.wrongCount());

            entry.put("basisQuestions", serializeBasisQuestions(fc.selectedQuestions(), locale));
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
            LevelInfo targetLevel = context.levelOf(t);
            if (targetLevel != null) {
                entry.put("level", serializeLevel(targetLevel));
            }
            entry.put("sampleQuestionCount", t.sampleQuestionCount());
            entry.put("sampleAttemptCount", t.sampleAttemptCount());
            entry.put("correctCount", t.correctCount());
            strengthList.add(entry);
        }
        payload.put("strengthTargets", strengthList);

        List<Map<String, Object>> preliminaryList = new ArrayList<>(context.preliminaryTargets().size());
        for (PreliminaryTargetContext pc : context.preliminaryTargets()) {
            PreliminaryTarget t = pc.target();
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("targetKind", t.kind().name());
            entry.put("targetId", CommentaryContext.targetId(t).toString());
            entry.put("subjectName", CommentaryContextBuilder.pickName(locale, t.subjectNameVi(), t.subjectNameEn()));
            if (t.kind() == TargetKind.TOPIC) {
                entry.put("topicName", CommentaryContextBuilder.pickName(locale, t.topicNameVi(), t.topicNameEn()));
            }
            entry.put("group", t.group().name());
            entry.put("sampleQuestionCount", t.sampleQuestionCount());
            entry.put("sampleAttemptCount", t.sampleAttemptCount());
            entry.put("correctCount", t.correctCount());
            entry.put("partialCount", t.partialCount());
            entry.put("wrongCount", t.wrongCount());
            entry.put("basisQuestions", serializeBasisQuestions(pc.selectedQuestions(), locale));
            preliminaryList.add(entry);
        }
        payload.put("preliminaryTargets", preliminaryList);

        if (basis.mode() == AnalysisMode.PRELIMINARY && !basis.missingUnits().isEmpty()) {
            List<Map<String, Object>> missingList = new ArrayList<>(basis.missingUnits().size());
            for (MissingUnit mu : basis.missingUnits()) {
                missingList.add(serializeMissingUnit(mu, locale));
            }
            payload.put("missingUnits", missingList);
        }

        payload.put("requiresNotEnoughDataNote", context.requiresNotEnoughDataNote());
        payload.put("requiresTrend", context.requiresTrend());

        return payload;
    }

    private static List<Map<String, Object>> serializeBasisQuestions(
            List<SelectedQuestion> selectedQuestions, String locale) {
        List<Map<String, Object>> questions = new ArrayList<>(selectedQuestions.size());
        int idx = 1;
        for (SelectedQuestion sq : selectedQuestions) {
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
        return questions;
    }

    private static Map<String, Object> serializeMissingUnit(MissingUnit mu, String locale) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("targetKind", mu.kind().name());
        map.put("targetId", mu.targetId().toString());
        map.put("name", CommentaryContextBuilder.pickName(locale, mu.nameVi(), mu.nameEn()));
        map.put("practiceStatus", mu.practiceStatus());
        if (mu.label() != null) {
            LabelSummary l = mu.label();
            map.put("sampleQuestions", l.sampleQuestions());
            map.put("requiredQuestions", l.requiredQuestions());
            map.put("sampleAttempts", l.sampleAttempts());
            map.put("requiredAttempts", l.requiredAttempts());
            map.put("missingQuestions", l.missingQuestions());
            map.put("missingAttempts", l.missingAttempts());
            if (l.coverageUnknown()) {
                map.put("coverageUnknown", true);
            }
            if (!l.missingStrands().isEmpty()) {
                List<Map<String, Object>> strands = new ArrayList<>(l.missingStrands().size());
                for (MissingStrand ms : l.missingStrands()) {
                    strands.add(Map.of(
                            "name", ms.name(),
                            "actualCount", ms.actualCount(),
                            "requiredCount", ms.requiredCount(),
                            "missingCount", Math.max(0, ms.requiredCount() - ms.actualCount())));
                }
                map.put("missingStrands", strands);
            }
        }
        return map;
    }

    private static Map<String, Object> serializeLevel(LevelInfo level) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", level.code());
        map.put("displayName", level.displayName());
        if (level.rate() != null) {
            map.put("rate", level.rate());
        }
        if (level.wilsonLower() != null) {
            map.put("wilsonLower", level.wilsonLower());
        }
        if (level.wilsonUpper() != null) {
            map.put("wilsonUpper", level.wilsonUpper());
        }
        return map;
    }

    private static Map<String, Object> serializeExamLevel(ExamLevelInfo examLevel) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (examLevel.level() != null) {
            map.put("level", serializeLevel(examLevel.level()));
        }
        if (!examLevel.missingSubjects().isEmpty()) {
            List<Map<String, Object>> subjects = new ArrayList<>(examLevel.missingSubjects().size());
            for (MissingSubjectInfo ms : examLevel.missingSubjects()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("code", ms.code());
                entry.put("name", ms.displayName());
                entry.put("reason", ms.reason());
                subjects.add(entry);
            }
            map.put("missingSubjects", subjects);
        }
        return map;
    }

    private static Map<String, Object> serializeQuestionType(QuestionTypeInfo row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("questionType", row.questionType());
        map.put("name", row.displayName());
        map.put("sampleQuestions", row.sampleQuestions());
        map.put("correct", row.correct());
        map.put("partial", row.partial());
        map.put("wrong", row.wrong());
        if (row.rate() != null) {
            map.put("rate", row.rate());
        }
        if (row.level() != null) {
            map.put("level", serializeLevel(row.level()));
        }
        if (row.label() != null) {
            map.put("label", row.label().code().name());
        }
        map.put("missingQuestions", row.missingQuestions());
        return map;
    }

    private static Map<String, Object> serializeDifficulty(DifficultyInfo row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("levelCode", row.levelCode());
        map.put("name", row.displayName());
        map.put("sampleQuestions", row.sampleQuestions());
        map.put("correct", row.correct());
        map.put("rate", row.rate());
        if (row.level() != null) {
            map.put("level", serializeLevel(row.level()));
        }
        return map;
    }

    private static Map<String, Object> serializeStability(StabilityInfo stability) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", stability.code());
        map.put("displayName", stability.displayName());
        if (stability.stdDevPoints() != null) {
            map.put("stdDevPoints", stability.stdDevPoints());
        }
        map.put("attemptCount", stability.attemptCount());
        return map;
    }

    private static Map<String, Object> serializeTrend(TrendInfo trend) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", trend.code());
        map.put("displayName", trend.displayName());
        if (trend.deltaPoints() != null) {
            map.put("deltaPoints", trend.deltaPoints());
        }
        map.put("attemptCount", trend.attemptCount());
        return map;
    }

    private static Map<String, Object> serializePracticePlan(PracticePlanInfo plan) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("kind", plan.kind());
        if (plan.questionCount() != null) {
            map.put("questionCount", plan.questionCount());
        }
        if (plan.levelCode() != null) {
            map.put("levelCode", plan.levelCode());
            map.put("levelName", plan.levelDisplayName());
        }
        if (plan.questionTypes() != null && !plan.questionTypes().isEmpty()) {
            List<Map<String, Object>> types = new ArrayList<>(plan.questionTypes().size());
            for (QuestionTypeRef qt : plan.questionTypes()) {
                types.add(Map.of("code", qt.code(), "name", qt.displayName()));
            }
            map.put("questionTypes", types);
        }
        if (plan.missingQuestions() != null) {
            map.put("missingQuestions", plan.missingQuestions());
        }
        if (plan.missingAttempts() != null) {
            map.put("missingAttempts", plan.missingAttempts());
        }
        if (plan.missingStrands() != null && !plan.missingStrands().isEmpty()) {
            List<Map<String, Object>> strands = new ArrayList<>(plan.missingStrands().size());
            for (MissingStrandInfo ms : plan.missingStrands()) {
                strands.add(Map.of("name", ms.name(), "missingCount", ms.missingCount()));
            }
            map.put("missingStrands", strands);
        }
        if (plan.coverageUnknown()) {
            map.put("coverageUnknown", true);
        }
        return map;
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
                Bạn là trợ lý phân tích luyện thi của Thi360. Hãy viết nhận xét bằng tiếng Việt, chỉ trả về một đối tượng JSON hợp lệ, không kèm văn bản ngoài JSON.
                Quy tắc bắt buộc:
                1. Không tự gắn lại nhãn, không thêm hoặc bỏ mục so với danh sách focusTargets, strengthTargets và preliminaryTargets của hệ thống. Luôn dùng cụm "lượt làm" khi nhắc đến số lượt.
                2. Nếu focusTargets rỗng thì priorities phải là mảng rỗng []. Nếu strengthTargets rỗng thì strengths phải là mảng rỗng []. Nếu preliminaryTargets rỗng thì preliminaryNotes phải là mảng rỗng [] (hoặc bỏ qua).
                3. Trường summary:
                   - Khi mode = PRELIMINARY: mở đầu bằng ý "Nhận xét sơ bộ dựa trên N lượt làm" (N = summary.attemptCount), rồi nhận xét kết quả thật bằng số có trong payload: tỷ lệ đúng và tỷ lệ hoàn thành chỉ khi trường đó có mặt (nếu accuracyRate vắng thì nói chưa có câu đã trả lời, tuyệt đối không viết 0%), số câu bỏ trống nếu > 0, dạng câu và mức độ khó nếu có.
                   - Khi phạm vi đang xem có mức năng lực đã đánh giá (scopeLevel.code khác NOT_ENOUGH ở trang môn, hoặc examLevel.level.code khác NOT_ENOUGH ở toàn kỳ thi), phải nêu đúng tên mức (displayName) đó, kể cả khi nhãn (scopeLabel.code) đang là NOT_ENOUGH hoặc mode = PRELIMINARY; nếu nhãn chưa đủ thì vẫn nêu phần dữ liệu còn thiếu và không kết luận nhãn điểm mạnh hay cần củng cố. Chỉ không nêu mức năng lực khi chính trường mức bị vắng hoặc có mã NOT_ENOUGH.
                4. Mỗi mục trong priorities phải khớp chính xác targetKind và targetId của một mục trong focusTargets và có đủ 7 trường không rỗng: focus, evidence, observation, whyPriority, nextAction, selfCheck, practicePlan.
                5. Trường practicePlan của mỗi mục trong priorities chỉ diễn giải ngắn gọn đúng practicePlan của chính mục đó trong payload: dùng đúng số câu (questionCount), chỉ nêu mức độ khó (levelName/levelCode) nếu có trong practicePlan, chỉ nêu các dạng câu (questionTypes) có trong practicePlan. Không tự đặt thêm số, không nhắc tên/mã mức độ khó hoặc dạng câu ngoài practicePlan của mục đó.
                6. Mỗi mục trong strengths phải khớp chính xác targetKind và targetId của một mục trong strengthTargets và có đủ 3 trường không rỗng: focus, evidence, keepUpAction.
                7. Trường evidence của priorities và strengths chỉ được dùng đúng các con số của chính mục đó (correctCount/sampleQuestionCount, sampleAttemptCount, partialCount và wrongCount nếu > 0, khoảng thời gian 30 hoặc 90 ngày nếu có). Tuyệt đối không dùng số của mục khác.
                8. Trường preliminaryNotes (áp dụng ở cả chế độ PRELIMINARY và STANDARD khi preliminaryTargets không rỗng):
                   - Đúng một mục cho mỗi phần tử trong preliminaryTargets, chép nguyên văn targetKind, targetId và group (LOWER hoặc HIGHER) từ chính phần tử đó, giữ đúng thứ tự. Không viết mục cho môn hay chủ đề nào khác (kể cả các đơn vị trong missingUnits hoặc chủ đề của câu căn cứ).
                   - Viết đủ 3 trường không rỗng: focus (câu mở nêu rõ đây là kết quả bước đầu), observation (biểu hiện quan sát được từ câu căn cứ của mục đó), nextAction. Máy chủ sẽ tự gắn targetName, evidence và preliminary.
                   - Tuyệt đối không gắn nhãn "Thế mạnh", "Cần củng cố", điểm mạnh hay điểm yếu cho đơn vị chưa đủ nhãn; không tự suy ra mức năng lực ngoài kết quả hệ thống; không đảo đúng/sai.
                   - Mọi con số trong observation và nextAction chỉ được lấy từ số thống kê của chính mục đó (correctCount, sampleQuestionCount, sampleAttemptCount, partialCount/wrongCount nếu > 0, tỷ lệ % làm tròn số nguyên, 30 khi D30, 90 khi D90), số thứ tự câu căn cứ, hoặc số xuất hiện trong chính các câu căn cứ (basisQuestions) của mục đó. Tuyệt đối không dùng số của mục khác.
                9. Trường trend (một đoạn ngắn về độ ổn định và xu hướng của phạm vi đang xem):
                   - Nếu requiresTrend = true (ít nhất một trong stability.code hoặc trend.code khác NOT_ENOUGH), bắt buộc có trường trend không rỗng.
                   - Nếu cả hai đều là NOT_ENOUGH (requiresTrend = false), hãy bỏ qua trường trend; nếu có thì chỉ viết rằng chưa đủ lượt làm, không nhận xét ổn định hay xu hướng.
                   - Tuyệt đối không nói ngược mã hệ thống (DECLINING không được viết là tiến bộ, IMPROVING không được viết là đi xuống, FLAT không được viết là tiến bộ hay đi xuống).
                   - Chỉ được dùng các số stdDevPoints, deltaPoints, attemptCount của chính phạm vi đang xem (không dùng số của mục hay môn khác). Giữ đúng dấu + hoặc − của deltaPoints, làm tròn tối đa 1 chữ số thập phân (sai lệch <= 0,5), dùng đơn vị "điểm %".
                10. Chỉ nêu biểu hiện quan sát được từ dữ liệu và câu căn cứ, không suy đoán nguyên nhân tâm lý hay nguyên nhân ngoài dữ liệu.
                11. Nếu requiresNotEnoughDataNote = true (mode = PRELIMINARY), bắt buộc điền đối tượng notEnoughData gồm whatIsMissing (chỉ dựa trên missingUnits, scopeLabel và scopePracticePlan trong payload) và recommendedNextStep (dùng "lượt làm").
                12. Chỉ dùng văn bản thuần và công thức LaTeX \\(...\\) hoặc \\[...\\]. Không dùng thẻ HTML, không chèn URL hay liên kết.
                Định dạng JSON:
                {"summary":"...","priorities":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","focus":"...","evidence":"...","observation":"...","whyPriority":"...","nextAction":"...","selfCheck":"...","practicePlan":"..."}],"strengths":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","focus":"...","evidence":"...","keepUpAction":"..."}],"preliminaryNotes":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","group":"LOWER|HIGHER","focus":"...","observation":"...","nextAction":"..."}],"notEnoughData":{"whatIsMissing":"...","recommendedNextStep":"..."},"trend":"..."}
                """;
    }

    private static String englishSystemPrompt() {
        return """
                You are the Thi360 practice analysis coach. Write the commentary in English and return a single valid JSON object with no surrounding text.
                Strict rules:
                1. Never re-label targets and never add or drop items compared to the system's focusTargets, strengthTargets, and preliminaryTargets lists. Always use "attempts" when referring to attempt counts.
                2. If focusTargets is empty, priorities must be []. If strengthTargets is empty, strengths must be []. If preliminaryTargets is empty, preliminaryNotes must be [] (or omitted).
                3. Summary:
                   - When mode is PRELIMINARY: begin with "Preliminary feedback based on N attempt(s)" (N = summary.attemptCount), then summarize actual results using payload metrics: accuracyRate and completionRate only when present (when accuracyRate is absent, state there are no answered questions yet and never write 0%), blankCount when > 0, and questionTypeStats/difficultyStats if present.
                   - When the current scope has an evaluated competency level (scopeLevel.code != NOT_ENOUGH for subject scope, or examLevel.level.code != NOT_ENOUGH for whole-exam scope), state that exact level (displayName) in summary, even if scopeLabel.code is NOT_ENOUGH or mode is PRELIMINARY; if the label is NOT_ENOUGH, still describe what data is missing and never state a strength/needs-work label when the label is NOT_ENOUGH. Omit the competency level only when the level field itself is absent or NOT_ENOUGH.
                4. Each item in priorities must match an exact (targetKind, targetId) from focusTargets and include all 7 non-empty fields: focus, evidence, observation, whyPriority, nextAction, selfCheck, practicePlan.
                5. Each priority's practicePlan must concisely interpret only that target's practicePlan from the payload: use the exact questionCount, mention levelName/levelCode only if present, and mention only the questionTypes listed. Never invent extra numbers, difficulty levels, or question types outside that target's practicePlan.
                6. Each item in strengths must match an exact (targetKind, targetId) from strengthTargets and include all 3 non-empty fields: focus, evidence, keepUpAction.
                7. Each evidence field in priorities and strengths must use only the exact numbers belonging to that target (correctCount/sampleQuestionCount, sampleAttemptCount, partialCount and wrongCount when > 0, and 30 or 90 days if applicable). Never mix numbers across targets.
                8. Top-level preliminaryNotes (applies in both PRELIMINARY and STANDARD modes whenever preliminaryTargets is non-empty):
                   - Include exactly one note per item in preliminaryTargets, copying targetKind, targetId, and group (LOWER or HIGHER) verbatim from that item, in the same order. Never write notes for any other subject or topic (including units in missingUnits or topics of basis questions).
                   - Write 3 non-empty fields: focus (opening sentence noting this is an initial result), observation (observable pattern from that target's basisQuestions), and nextAction. The server attaches targetName, evidence, and preliminary.
                   - Never assign Strength, Needs work, strong, or weak labels to unevaluated units, never invent a competency level outside system outputs, and never invert correct/wrong counts.
                   - Every number in observation and nextAction must come only from that target's own statistics (correctCount, sampleQuestionCount, sampleAttemptCount, partialCount/wrongCount when > 0, rounded integer percentage, 30 for D30, 90 for D90), basis question indices, or numbers appearing in that target's own basisQuestions. Never use numbers from another target.
                9. Top-level trend field (one short paragraph on stability and trend for the current scope):
                   - When requiresTrend is true (at least one of stability.code or trend.code is not NOT_ENOUGH), trend is REQUIRED and must be non-empty.
                   - When both are NOT_ENOUGH (requiresTrend is false), omit trend; if included, state only that there are not enough attempts yet.
                   - Never contradict system codes (never describe DECLINING as improving, IMPROVING as declining, or FLAT as improving/declining).
                   - Use only stdDevPoints, deltaPoints, and attemptCount of the current scope (never numbers from other targets or subjects). Preserve the exact + or - sign of deltaPoints, round to an integer or 1 decimal place (tolerance <= 0.5), and use "percentage points" as the unit.
                10. Describe only observable patterns from the provided metrics and basis questions; never speculate on hidden causes.
                11. When requiresNotEnoughDataNote is true (mode is PRELIMINARY), include notEnoughData with non-empty whatIsMissing (based only on missingUnits, scopeLabel, and scopePracticePlan in the payload) and recommendedNextStep.
                12. Use plain text and LaTeX \\(...\\) or \\[...\\] only. Never include HTML tags, URLs, or links.
                JSON schema:
                {"summary":"...","priorities":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","focus":"...","evidence":"...","observation":"...","whyPriority":"...","nextAction":"...","selfCheck":"...","practicePlan":"..."}],"strengths":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","focus":"...","evidence":"...","keepUpAction":"..."}],"preliminaryNotes":[{"targetKind":"TOPIC|SUBJECT","targetId":"uuid","group":"LOWER|HIGHER","focus":"...","observation":"...","nextAction":"..."}],"notEnoughData":{"whatIsMissing":"...","recommendedNextStep":"..."},"trend":"..."}
                """;
    }
}
