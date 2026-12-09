package vn.unicom.thi360.exam.domain.scoring;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.QuestionBlock;

/**
 * Giữ biểu điểm khớp với cấu trúc (UNI-1744 v2):
 * <ul>
 *   <li>{@link #reconcile}: đối chiếu các ô {@code (phần, môn, dạng câu)} sau khi bước 2 sửa cấu trúc; ô bị đổi số
 *       câu hoặc số ý mang "Cần kiểm tra lại" kèm cấu trúc cũ; quay lại như cũ thì bỏ nhãn; ghi đè của phần/môn bị
 *       xóa được loại bỏ, các ghi đè hợp lệ còn lại giữ nguyên.</li>
 *   <li>{@link #mirror}: phản chiếu điểm tối đa mỗi câu hiệu lực sang {@code requiredPointsPerQuestion} của cấu trúc.</li>
 *   <li>{@link #remap}: ánh xạ mã phần khi nhân bản bài thi.</li>
 * </ul>
 */
public final class ScoringSync {

    private ScoringSync() {
    }

    public static ExamScoringSheet reconcile(ExamScoringSheet sheet, ExamStructureDocument doc) {
        ExamScoringSheet current = sheet == null ? ExamScoringSheet.empty() : sheet;
        List<ScoringPositions.Cell> cells = ScoringPositions.cells(doc);
        Map<String, ScoringPositions.Cell> cellByKey = new LinkedHashMap<>();
        for (ScoringPositions.Cell cell : cells) {
            cellByKey.putIfAbsent(cell.cellKey(), cell);
        }

        Map<String, ExamScoringSheet.ReviewTrack> existingTracks = new HashMap<>();
        current.tracks().forEach(t -> existingTracks.put(t.cellKey(), t));

        List<ExamScoringSheet.ReviewTrack> nextTracks = new ArrayList<>();
        for (ScoringPositions.Cell cell : cellByKey.values()) {
            ExamScoringSheet.Fingerprint now = cell.fingerprint();
            ExamScoringSheet.ReviewTrack prev = existingTracks.get(cell.cellKey());
            if (prev == null || prev.fingerprint() == null) {
                nextTracks.add(new ExamScoringSheet.ReviewTrack(cell.partId(), cell.subjectCode(), cell.questionType(),
                        null, now, null));
            } else if (!prev.fingerprint().equals(now)) {
                ExamScoringSheet.Fingerprint before = prev.isNeedsReview() && prev.previous() != null
                        ? prev.previous() : prev.fingerprint();
                nextTracks.add(before.equals(now) ? prev.clearReview(now) : prev.withReview(now, before));
            } else {
                nextTracks.add(prev);
            }
        }

        List<ExamScoringSheet.Override> nextOverrides = current.overrides().stream()
                .filter(ov -> {
                    if (ov.scope() == ExamScoringSheet.OverrideScope.PART) {
                        return cells.stream().anyMatch(c -> !c.omitted()
                                && Objects.equals(c.partId(), ov.partId())
                                && (ov.subjectCode() == null || Objects.equals(c.subjectCode(), ov.subjectCode()))
                                && c.questionType() == ov.questionType());
                    }
                    return ov.subjectCode() != null && cells.stream().anyMatch(c -> !c.omitted()
                            && Objects.equals(c.subjectCode(), ov.subjectCode())
                            && c.questionType() == ov.questionType());
                })
                .toList();

        return new ExamScoringSheet(current.source(), current.examRule(), nextOverrides, nextTracks, current.settings());
    }

    /** Phản chiếu điểm mỗi câu từ biểu điểm vào {@code requiredPointsPerQuestion} của cấu trúc. */
    public static ExamStructureDocument mirror(ExamStructureDocument doc, ExamScoringSheet sheet,
            ScoringCatalog catalog, ScoringEvaluation.Context ctx) {
        Map<String, BigDecimal> points = ScoringEvaluation.evaluate(doc, sheet, catalog, ctx).pointsByBlock();
        return mapBlocks(doc, block -> Boolean.TRUE.equals(block.omitted())
                ? block : withPoints(block, points.get(block.id())));
    }

    public static ExamStructureDocument mirror(ExamStructureDocument doc, ExamScoringSheet sheet) {
        String kindCode = sheet != null && sheet.source() != null ? sheet.source().kindCode() : null;
        return mirror(doc, sheet, ScoringCatalog.standard(), ScoringEvaluation.Context.minimal(kindCode));
    }

    public static QuestionBlock withPoints(QuestionBlock b, BigDecimal value) {
        BigDecimal points = value == null ? null : plain(value);
        if (Objects.equals(b.requiredPointsPerQuestion(), points)) return b;
        return new QuestionBlock(b.id(), b.name(), b.questionType(), b.questionCount(), b.setCount(), b.setSize(),
                b.knowledgeScope(), b.matrix(), b.childAnswerType(), b.templateGroupCode(), b.answerTypeLocked(),
                points, b.tagCodes(), b.expectedScoring(), b.shuffleUnits(), b.shuffleEditable(), b.slots(),
                b.childConditions(), b.itemShape(), b.answerFormats(), b.omitted(), b.topicQuotas(),
                b.positionRange(), b.questionPercent(), b.setCountRange(), b.setSizeRange(), b.positionRow(),
                b.topicLabel());
    }

    private static BigDecimal plain(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    public static ExamStructureDocument mapBlocks(ExamStructureDocument doc, UnaryOperator<QuestionBlock> fn) {
        if (doc == null) return null;
        List<ExamPart> parts = new ArrayList<>();
        for (ExamPart part : doc.parts()) {
            if (part == null) {
                parts.add(null);
                continue;
            }
            List<ExamPartOption> options = new ArrayList<>();
            for (ExamPartOption o : part.options()) {
                options.add(o == null ? null : new ExamPartOption(o.id(), o.kind(), o.code(), o.name(),
                        o.chooseSubjects(), o.countsByPick(), sections(o.sections(), fn), blocks(o.blocks(), fn),
                        o.expertConfirmed()));
            }
            parts.add(new ExamPart(part.id(), part.order(), part.name(), part.durationMinutes(), part.questionCount(),
                    part.questionCountOnPaper(), part.questionCountRequired(), part.participation(),
                    part.maxPoints(), sections(part.sections(), fn), options, sections(part.subjectPool(), fn),
                    part.codeSource(), part.displaySegments()));
        }
        return new ExamStructureDocument(parts, doc.examQuotas());
    }

    private static List<ExamSection> sections(List<ExamSection> sections, UnaryOperator<QuestionBlock> fn) {
        List<ExamSection> out = new ArrayList<>();
        for (ExamSection s : sections) {
            out.add(s == null ? null : new ExamSection(s.id(), s.subjectCode(), s.questionCount(), s.knowledgeScope(),
                    s.answerQuotas(), s.matrix(), s.choiceGroup(), blocks(s.blocks(), fn), s.topicQuotas(),
                    s.audioRequirement(), s.mapidMode(), s.mapidRules(), s.mixBlocks(), s.layoutMode(),
                    s.topicMatrix()));
        }
        return out;
    }

    private static List<QuestionBlock> blocks(List<QuestionBlock> blocks, UnaryOperator<QuestionBlock> fn) {
        List<QuestionBlock> out = new ArrayList<>();
        for (QuestionBlock b : blocks) out.add(b == null ? null : fn.apply(b));
        return out;
    }

    /** Biểu điểm của bản sao khi nhân bản bài: ánh xạ mã phần cũ → mới. */
    public static ExamScoringSheet remap(ExamScoringSheet sheet, ExamStructureDocument before,
            ExamStructureDocument after) {
        if (sheet == null) return null;
        Map<String, String> partIds = new HashMap<>();
        List<ExamPart> oldParts = before.parts();
        List<ExamPart> newParts = after.parts();
        for (int i = 0; i < Math.min(oldParts.size(), newParts.size()); i++) {
            ExamPart o = oldParts.get(i);
            ExamPart n = newParts.get(i);
            if (o != null && n != null) partIds.put(o.id(), n.id());
        }
        List<ExamScoringSheet.Override> overrides = sheet.overrides().stream()
                .filter(ov -> ov.scope() == ExamScoringSheet.OverrideScope.SUBJECT || partIds.containsKey(ov.partId()))
                .map(ov -> new ExamScoringSheet.Override(ov.scope(),
                        ov.partId() == null ? null : partIds.get(ov.partId()),
                        ov.subjectCode(), ov.questionType(), ov.rule(), ov.ruleTemplateCode(),
                        ov.inputMode(), ov.partTotal(), ov.status(), ov.source()))
                .toList();
        List<ExamScoringSheet.ReviewTrack> tracks = sheet.tracks().stream()
                .filter(tr -> partIds.containsKey(tr.partId()))
                .map(tr -> new ExamScoringSheet.ReviewTrack(partIds.get(tr.partId()), tr.subjectCode(),
                        tr.questionType(), tr.needsReview(), tr.fingerprint(), tr.previous()))
                .toList();
        return new ExamScoringSheet(sheet.source(), sheet.examRule(), overrides, tracks, sheet.settings());
    }
}
