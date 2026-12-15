package vn.unicom.thi360.exam.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.catalog.spi.CatalogCombinationView;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.exam.api.ExamSummaryResponse;
import vn.unicom.thi360.exam.domain.ExamBlockRef;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.KnowledgeScope;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * Dựng lại {@code exam_block_ref} của bản làm việc ({@code version_no IS NULL}) từ tài liệu
 * cấu trúc — spec 4.4.1: mỗi khối câu hỏi một dòng, đủ khoá tra cứu cho BE-5a/BE-5b.
 *
 * <p>Các khoá danh mục (môn, dạng bài, kiến thức, năng lực, tổ hợp) lưu theo code trong tài
 * liệu; projector nhận resolver code → item id để điền cột uuid. Code không tra được → cột null
 * (bản nháp được phép tham chiếu lỏng; kiểm tra cấu hình sẽ bắt sau).
 */
@Component
public class ExamBlockRefProjector {

    /** Resolver code → id giá trị danh mục (theo nhóm), null khi không có. */
    public record CodeResolver(Function<String, UUID> subjectByCode,
                               Function<String, UUID> competencyByCode,
                               Function<String, UUID> tagByCode) {
    }

    /**
     * @param parts tài liệu cấu trúc đã chuẩn hóa (mọi id đã gán)
     * @param resolver tra cứu danh mục
     * @return một dòng {@link ExamBlockRef} cho mỗi {@link QuestionBlock}, theo thứ tự duyệt
     */
    public List<ExamBlockRef> project(UUID examId, List<ExamPart> parts, CodeResolver resolver) {
        List<ExamBlockRef> rows = new ArrayList<>();
        if (parts == null) {
            return rows;
        }
        Map<String, UUID> subjectCache = new HashMap<>();
        for (ExamPart part : parts) {
            if (part == null) {
                continue;
            }
            String partId = part.id();
            for (ExamSection section : part.sections()) {
                projectSections(examId, rows, resolver, subjectCache, partId, null, section);
            }
            for (ExamSection section : part.subjectPool()) {
                projectSections(examId, rows, resolver, subjectCache, partId, null, section);
            }
            for (ExamPartOption option : part.options()) {
                if (option == null) {
                    continue;
                }
                OptionCtx ctx = new OptionCtx(option.code(),
                        option.kind() == OptionKind.SUBJECT ? option.code() : null);
                for (ExamSection section : option.sections()) {
                    projectSections(examId, rows, resolver, subjectCache, partId, ctx, section);
                }
                for (QuestionBlock block : option.blocks()) {
                    projectBlock(examId, rows, resolver, subjectCache, partId, ctx, null, null, block);
                }
            }
        }
        return rows;
    }

    private record OptionCtx(String optionCode, String subjectCode) {
    }

    private void projectSections(UUID examId, List<ExamBlockRef> rows, CodeResolver resolver,
            Map<String, UUID> subjectCache, String partId, OptionCtx option, ExamSection section) {
        if (section == null) {
            return;
        }
        for (QuestionBlock block : section.blocks()) {
            projectBlock(examId, rows, resolver, subjectCache, partId, option, section.id(), section,
                    block);
        }
    }

    private void projectBlock(UUID examId, List<ExamBlockRef> rows, CodeResolver resolver,
            Map<String, UUID> subjectCache, String partId, OptionCtx option,
            String sectionId, ExamSection section, QuestionBlock block) {
        if (block == null) {
            return;
        }
        KnowledgeScope sectionScope = section == null ? null : section.knowledgeScope();
        KnowledgeScope scope = EffectiveKnowledgeScope.of(block.knowledgeScope(), sectionScope);
        boolean inherited = EffectiveKnowledgeScope.inheritsNodes(block.knowledgeScope());
        String subjectCode = section != null ? section.subjectCode()
                : option == null ? null : option.subjectCode();
        rows.add(new ExamBlockRef(
                Ids.newId(),
                examId,
                null,
                block.id() == null ? "" : block.id(),
                partId,
                option == null ? null : option.optionCode(),
                sectionId,
                resolveCached(subjectCache, resolver.subjectByCode(), subjectCode),
                block.questionType() != null ? block.questionType().name() : null,
                answerTypes(block, section),
                knowledgeItemIds(scope),
                knowledgeMode(scope),
                inherited,
                tagItemIds(block.tagCodes(), resolver),
                competencyItemIds(scope, resolver),
                block.requiredPointsPerQuestion(),
                null));
    }

    /**
     * Các dạng câu khối thật sự khóa: questionType + dạng con của bộ câu; khối chưa ghi → dạng của chỉ tiêu môn khi
     * danh sách toàn "Đúng" (danh sách có mục "Ít nhất" không khóa dạng nào, kế hoạch B1), cùng luật với bộ lọc sinh đề.
     */
    private static List<String> answerTypes(QuestionBlock block, ExamSection section) {
        Set<String> types = new LinkedHashSet<>();
        if (block.questionType() != null) {
            types.add(block.questionType().name());
        }
        if (block.childAnswerType() != null) {
            types.add(block.childAnswerType().name());
        }
        if (types.isEmpty()) {
            SolverInputBuilder.lockedAnswerTypes(section).forEach(type -> types.add(type.name()));
        }
        return List.copyOf(types);
    }

    private static List<UUID> knowledgeItemIds(KnowledgeScope scope) {
        if (scope == null || scope.nodeIds() == null || scope.nodeIds().isEmpty()) {
            return null;
        }
        return List.copyOf(new LinkedHashSet<>(scope.nodeIds()));
    }

    private static String knowledgeMode(KnowledgeScope scope) {
        return scope == null ? null : "ANY";
    }

    private static List<UUID> competencyItemIds(KnowledgeScope scope, CodeResolver resolver) {
        if (scope == null || scope.competencyCodes() == null || scope.competencyCodes().isEmpty()
                || resolver.competencyByCode() == null) {
            return null;
        }
        Set<UUID> ids = new LinkedHashSet<>();
        for (String code : scope.competencyCodes()) {
            UUID id = resolver.competencyByCode().apply(code);
            if (id != null) {
                ids.add(id);
            }
        }
        return ids.isEmpty() ? null : List.copyOf(ids);
    }

    private static List<UUID> tagItemIds(List<String> codes, CodeResolver resolver) {
        if (codes.isEmpty() || resolver.tagByCode() == null) {
            return null;
        }
        Set<UUID> ids = new LinkedHashSet<>();
        for (String code : codes) {
            UUID id = resolve(resolver.tagByCode(), code);
            if (id != null) {
                ids.add(id);
            }
        }
        return ids.isEmpty() ? null : List.copyOf(ids);
    }

    private static UUID resolveCached(Map<String, UUID> cache, Function<String, UUID> fn, String code) {
        if (code == null || code.isBlank() || fn == null) {
            return null;
        }
        return cache.computeIfAbsent(code, fn);
    }

    private static UUID resolve(Function<String, UUID> fn, String code) {
        if (code == null || code.isBlank() || fn == null) {
            return null;
        }
        return fn.apply(code);
    }

    /** Tổng hợp cột thống kê trên bảng exam (question_count, has_essay, has_english_option, combination_count). */
    public record ExamStructureSummary(int questionCount, boolean hasEssay,
            boolean hasEnglishOption, int combinationCount) {
    }

    public ExamStructureSummary summarize(List<ExamPart> parts, int combinationCount) {
        int questionCount = 0;
        boolean hasEssay = false;
        boolean hasEnglishOption = false;
        if (parts != null) {
            for (ExamPart part : parts) {
                if (part == null) {
                    continue;
                }
                if (part.questionCount() != null) {
                    questionCount += part.questionCount();
                }
                for (ExamSection s : part.sections()) {
                    hasEssay |= hasEssay(s.blocks(), s);
                    if ("ANH".equals(s.subjectCode())) {
                        hasEnglishOption = true;
                    }
                }
                for (ExamSection s : part.subjectPool()) {
                    hasEssay |= hasEssay(s.blocks(), s);
                    if ("ANH".equals(s.subjectCode())) {
                        hasEnglishOption = true;
                    }
                }
                for (ExamPartOption o : part.options()) {
                    if (o == null) {
                        continue;
                    }
                    if (o.kind() == OptionKind.SUBJECT && "ANH".equals(o.code())) {
                        hasEnglishOption = true;
                    }
                    for (ExamSection s : o.sections()) {
                        hasEssay |= hasEssay(s.blocks(), s);
                        if ("ANH".equals(s.subjectCode())) {
                            hasEnglishOption = true;
                        }
                    }
                    hasEssay |= hasEssay(o.blocks(), null);
                }
            }
        }
        return new ExamStructureSummary(questionCount, hasEssay, hasEnglishOption, combinationCount);
    }

    public record ExamListSummary(Integer totalDurationMinutes, List<ExamSummaryResponse.ChoicePart> choiceParts) {
        public ExamListSummary {
            choiceParts = choiceParts == null ? List.of() : List.copyOf(choiceParts);
        }
    }

    public ExamListSummary summarizeForList(
            String timing,
            Integer sharedDurationMinutes,
            List<ExamPart> parts,
            Map<String, CatalogItemView> subjectsByCode,
            List<CatalogCombinationView> combinations) {
        Integer totalDuration = resolveTotalDuration(timing, sharedDurationMinutes, parts);
        List<ExamSummaryResponse.ChoicePart> choiceParts = resolveChoiceParts(
                parts,
                subjectsByCode == null ? Map.of() : subjectsByCode,
                combinations == null ? List.of() : combinations);
        return new ExamListSummary(totalDuration, choiceParts);
    }

    private static Integer resolveTotalDuration(String timing, Integer sharedDurationMinutes, List<ExamPart> parts) {
        if ("SHARED".equals(timing)) {
            return sharedDurationMinutes != null && sharedDurationMinutes > 0 ? sharedDurationMinutes : null;
        }
        if (!"PER_PART".equals(timing) || parts == null || parts.isEmpty()) {
            return null;
        }
        int total = 0;
        for (ExamPart part : parts) {
            if (part == null || part.durationMinutes() == null || part.durationMinutes() <= 0) {
                return null;
            }
            total += part.durationMinutes();
        }
        return total;
    }

    private record OrderedPart(ExamPart part, int order, int index) {
    }

    private static List<ExamSummaryResponse.ChoicePart> resolveChoiceParts(
            List<ExamPart> parts,
            Map<String, CatalogItemView> subjectsByCode,
            List<CatalogCombinationView> combinations) {
        if (parts == null || parts.isEmpty()) {
            return List.of();
        }
        List<OrderedPart> ordered = new ArrayList<>(parts.size());
        for (int i = 0; i < parts.size(); i++) {
            ExamPart part = parts.get(i);
            if (part == null) {
                continue;
            }
            int partOrder = part.order() != null && part.order() > 0 ? part.order() : i + 1;
            ordered.add(new OrderedPart(part, partOrder, i));
        }
        ordered.sort(Comparator.comparingInt(OrderedPart::order).thenComparingInt(OrderedPart::index));

        List<ExamSummaryResponse.ChoicePart> result = new ArrayList<>();
        for (OrderedPart entry : ordered) {
            ExamPart part = entry.part();
            List<ExamSummaryResponse.ChoiceOption> options = new ArrayList<>();
            if (part.codeSource() != null) {
                String branch = blankToNull(part.codeSource().branch());
                int count = countCombinations(combinations, branch);
                if (count > 0) {
                    String[] branchNames = knownBranchFilterNames(branch);
                    options.add(new ExamSummaryResponse.ChoiceOption(
                            "COMBINATION", branch, branchNames[0], branchNames[1], null, count));
                }
            }
            if (part.participation() != null && part.participation().mode() == ParticipationMode.CHOICE) {
                for (ExamPartOption option : part.options()) {
                    if (option == null || option.kind() == null) {
                        continue;
                    }
                    options.add(toChoiceOption(option, subjectsByCode));
                }
            }
            if (!options.isEmpty()) {
                result.add(new ExamSummaryResponse.ChoicePart(part.id(), entry.order(), options));
            }
        }
        return result;
    }

    private static int countCombinations(List<CatalogCombinationView> combinations, String branch) {
        Set<String> codes = new LinkedHashSet<>();
        for (CatalogCombinationView combo : combinations) {
            if (combo == null || combo.itemCode() == null) {
                continue;
            }
            if (branch == null
                    || (combo.branch() != null && branch.equalsIgnoreCase(combo.branch().name()))) {
                codes.add(combo.itemCode());
            }
        }
        return codes.size();
    }

    private static ExamSummaryResponse.ChoiceOption toChoiceOption(
            ExamPartOption option,
            Map<String, CatalogItemView> subjectsByCode) {
        String code = blankToNull(option.code());
        String rawName = blankToNull(option.name());
        return switch (option.kind()) {
            case SUBJECT -> {
                CatalogItemView subject = code == null ? null : subjectsByCode.get(code.toUpperCase(Locale.ROOT));
                String nameVi = subject != null ? blankToNull(subject.nameVi()) : rawName;
                String nameEn = subject != null ? blankToNull(subject.nameEn()) : null;
                if (subject == null && code != null && isEnglishAlias(code)) {
                    if (nameVi == null) nameVi = "Tiếng Anh";
                    nameEn = "English";
                }
                yield new ExamSummaryResponse.ChoiceOption("SUBJECT", code, nameVi, nameEn, null, null);
            }
            case SUBJECT_CHOICE -> {
                String nameVi = rawName;
                String nameEn = null;
                if (code != null && ("SCIENCE".equalsIgnoreCase(code) || "KH".equalsIgnoreCase(code))
                        && (rawName == null || "Khoa học".equalsIgnoreCase(rawName))) {
                    nameVi = "Khoa học";
                    nameEn = "Science";
                }
                yield new ExamSummaryResponse.ChoiceOption(
                        "SUBJECT_CHOICE", code, nameVi, nameEn, option.chooseSubjects(), null);
            }
            case BRANCH -> {
                String nameVi = rawName;
                String nameEn = null;
                if ("CS".equalsIgnoreCase(code) && (rawName == null || "Khoa học máy tính".equalsIgnoreCase(rawName))) {
                    nameVi = "Khoa học máy tính";
                    nameEn = "Computer science";
                } else if ("ICT".equalsIgnoreCase(code)
                        && (rawName == null || "Tin học ứng dụng".equalsIgnoreCase(rawName))) {
                    nameVi = "Tin học ứng dụng";
                    nameEn = "Applied informatics";
                }
                yield new ExamSummaryResponse.ChoiceOption("BRANCH", code, nameVi, nameEn, null, null);
            }
        };
    }

    private static String[] knownBranchFilterNames(String branch) {
        if ("SCIENCE".equalsIgnoreCase(branch)) {
            return new String[]{"Khoa học", "Science"};
        }
        if ("ENGLISH".equalsIgnoreCase(branch)) {
            return new String[]{"Tiếng Anh", "English"};
        }
        return new String[]{null, null};
    }

    private static boolean isEnglishAlias(String code) {
        return "ANH".equalsIgnoreCase(code) || "ENGLISH".equalsIgnoreCase(code) || "TA".equalsIgnoreCase(code);
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }


    private static boolean hasEssay(List<QuestionBlock> blocks, ExamSection section) {
        for (QuestionBlock b : blocks) {
            if (b == null) {
                continue;
            }
            if (b.questionType() == QuestionType.ESSAY || b.childAnswerType() == QuestionType.ESSAY) {
                return true;
            }
            // Positional child types of a mixed set count by themselves, whichever quota row holds the child counts.
            if (b.childConditions().stream().anyMatch(c -> c != null && c.answerType() == QuestionType.ESSAY)) {
                return true;
            }
        }
        if (section != null && section.answerQuotas() != null) {
            return section.answerQuotas().items().stream()
                    .anyMatch(q -> q.answerType() == QuestionType.ESSAY);
        }
        return false;
    }
}
