package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.scoring.ExamKindScoringDefault;
import vn.unicom.thi360.exam.domain.scoring.ExamScoring;
import vn.unicom.thi360.exam.domain.scoring.ExamScoringSheet;
import vn.unicom.thi360.exam.domain.scoring.ScoringCatalog;
import vn.unicom.thi360.exam.domain.scoring.ScoringDefaults;
import vn.unicom.thi360.exam.domain.scoring.ScoringEvaluation;
import vn.unicom.thi360.exam.domain.scoring.ScoringPositions;
import vn.unicom.thi360.exam.domain.scoring.ScoringRuleTemplate;
import vn.unicom.thi360.exam.domain.scoring.ScoringSync;
import vn.unicom.thi360.exam.infrastructure.ExamKindScoringDefaultRepository;
import vn.unicom.thi360.exam.infrastructure.ExamScoringRepository;
import vn.unicom.thi360.exam.infrastructure.ScoringRuleTemplateRepository;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringSettings;

/**
 * Đọc/ghi biểu điểm bản nháp, nạp danh mục mặc định/mẫu từ cơ sở dữ liệu và giữ biểu điểm khớp cấu trúc mỗi lần bước
 * 2 ghi cấu trúc (UNI-1744 v2). Không phụ thuộc {@link ExamService}.
 */
@Component
public class ExamScoringStore {

    /** Cấu trúc được ghi vì lý do nào: nạp mẫu (dựng lại mặc định + ghi đè của mẫu) hay sửa (đối chiếu ô cũ). */
    public enum Change { TEMPLATE, EDIT }

    private final ExamScoringRepository repository;
    private final ExamKindScoringDefaultRepository defaultRepository;
    private final ScoringRuleTemplateRepository templateRepository;
    private final ExamTemplateService templates;
    private final CatalogLookup catalog;
    private final ObjectMapper mapper;

    public ExamScoringStore(ExamScoringRepository repository,
            ExamKindScoringDefaultRepository defaultRepository,
            ScoringRuleTemplateRepository templateRepository,
            ExamTemplateService templates, CatalogLookup catalog, ObjectMapper mapper) {
        this.repository = repository;
        this.defaultRepository = defaultRepository;
        this.templateRepository = templateRepository;
        this.templates = templates;
        this.catalog = catalog;
        this.mapper = mapper;
    }

    /** Nạp bộ quy tắc mặc định theo (loại đề × dạng câu) và các mẫu dùng lại từ DB. */
    public ScoringCatalog scoringCatalog() {
        List<ScoringRuleTemplate> tpls = templateRepository.findAllByOrderByCodeAsc();
        List<ExamKindScoringDefault> defs = defaultRepository.findAll();
        if (tpls.isEmpty() && defs.isEmpty()) return ScoringCatalog.standard();
        List<ScoringCatalog.TemplateEntry> tplEntries = tpls.stream()
                .map(t -> new ScoringCatalog.TemplateEntry(t.getCode(), t.getName(), t.getNameEn(),
                        t.getQuestionType(), t.getRule(), t.getStatus(), t.getSource()))
                .toList();
        List<ScoringCatalog.DefaultEntry> defEntries = defs.stream()
                .map(d -> new ScoringCatalog.DefaultEntry(d.getKindCode(), d.getQuestionType(),
                        d.getRuleTemplateCode(), d.getRule(), d.getStatus(), d.getSource()))
                .toList();
        return new ScoringCatalog(tplEntries, defEntries);
    }

    /** Ngữ cảnh đánh giá biểu điểm cho bài thi (loại đề, chế độ, thang tối đa, bản mặc định từ mẫu). */
    public ScoringEvaluation.Context evaluationContext(Exam exam, ExamStructureDocument doc) {
        String kindCode = kindCodeOf(exam);
        ExamScoringSheet defSheet = defaultsFor(exam, doc, false);
        return new ScoringEvaluation.Context(kindCode, exam.getBuildMode(), exam.getScope(),
                exam.getMaxScore(), defSheet);
    }

    /** Biểu điểm đã lưu; bài chưa có nhận biểu điểm mặc định của mẫu/loại đề. */
    public ExamScoringSheet load(Exam exam, ExamStructureDocument storedDoc) {
        return repository.findById(exam.getId()).map(this::read)
                .orElseGet(() -> defaultsFor(exam, storedDoc, true));
    }

    public long revision(UUID examId) {
        return repository.findById(examId).map(ExamScoring::getRevision).orElse(0L);
    }

    /**
     * Cập nhật biểu điểm theo cấu trúc sắp ghi và trả cấu trúc đã phản chiếu điểm tính từ biểu điểm.
     */
    public ExamStructureDocument sync(Exam exam, ExamStructureDocument storedDoc, ExamStructureDocument doc,
            Change change, UUID actor, Instant now) {
        ScoringCatalog sc = scoringCatalog();
        ExamScoringSheet sheet;
        if (change == Change.TEMPLATE) {
            sheet = defaultsFor(exam, doc, true);
        } else {
            ExamScoringSheet current = storedDoc == null && repository.findById(exam.getId()).isEmpty()
                    ? new ExamScoringSheet(source(exam, false), reviewExamRule(exam), List.of(), List.of(),
                            ScoringSettings.defaults())
                    : load(exam, storedDoc == null ? doc : storedDoc);
            ExamScoringSheet reconciled = ScoringSync.reconcile(current, doc);
            sheet = withAddedCellOverrides(exam, storedDoc, doc, reconciled, sc);
        }
        save(exam.getId(), sheet, actor, now);
        ScoringEvaluation.Context ctx = new ScoringEvaluation.Context(kindCodeOf(exam), exam.getBuildMode(),
                exam.getScope(), exam.getMaxScore(), defaultsFor(exam, doc, change == Change.TEMPLATE));
        return ScoringSync.mirror(doc, sheet, sc, ctx);
    }

    /**
     * Nếu bước 2 thêm ô mới có gửi kèm điểm mỗi câu (vd. FTM R-17 dòng Ngữ văn mới) mà khác mặc định của loại đề,
     * sinh ghi đè cấp phần cho ô mới đó; ô đã tồn tại không đổi điểm từ bước 2.
     */
    private ExamScoringSheet withAddedCellOverrides(Exam exam, ExamStructureDocument storedDoc,
            ExamStructureDocument doc, ExamScoringSheet sheet, ScoringCatalog sc) {
        Set<String> knownCells = new HashSet<>();
        if (storedDoc != null) ScoringPositions.cells(storedDoc).forEach(c -> knownCells.add(c.cellKey()));
        sheet.overrides().forEach(o -> {
            if (o.scope() == ExamScoringSheet.OverrideScope.PART) {
                knownCells.add(ExamScoringSheet.ReviewTrack.cellKeyOf(o.partId(), o.subjectCode(), o.questionType()));
            }
        });
        ExamScoringSheet derived = ScoringDefaults.fromTemplate(source(exam, false), doc, sc);
        List<ExamScoringSheet.Override> overrides = new ArrayList<>(sheet.overrides());
        for (ExamScoringSheet.Override ov : derived.overrides()) {
            if (ov.scope() != ExamScoringSheet.OverrideScope.PART) continue;
            String cellKey = ExamScoringSheet.ReviewTrack.cellKeyOf(ov.partId(), ov.subjectCode(), ov.questionType());
            if (knownCells.add(cellKey)) overrides.add(ov);
        }
        return overrides.size() == sheet.overrides().size() ? sheet : sheet.withOverrides(overrides);
    }

    /**
     * Biểu điểm mặc định cho bài: nếu nạp từ mẫu thì lấy bộ mặc định loại đề + ghi đè riêng của mẫu (nếu có); bài ôn
     * tập thêm quy tắc dự phòng 1 điểm/câu; bài tự tạo kế thừa hoàn toàn bộ mặc định của loại đề.
     */
    public ExamScoringSheet defaultsFor(Exam exam, ExamStructureDocument doc, boolean docIsTemplate) {
        ExamScoringSheet.Source source = source(exam, false);
        ScoringCatalog sc = scoringCatalog();
        ExamStructureDocument basisDoc = doc;
        if (!docIsTemplate && exam.getTemplateCode() != null) {
            ExamStructureDocument tplDoc = templates.findRawStructure(exam.getTemplateCode());
            if (tplDoc != null) {
                // Ghép điểm gốc của mẫu vào doc hiện tại theo blockId để tái tạo đúng ghi đè mặc định của mẫu.
                java.util.Map<String, BigDecimal> tplPoints = new java.util.HashMap<>();
                java.util.Map<String, vn.unicom.thi360.exam.domain.BlockExpectedScoring> tplExpected = new java.util.HashMap<>();
                for (ScoringPositions.Position p : ScoringPositions.of(tplDoc)) {
                    if (p.block().requiredPointsPerQuestion() != null) {
                        tplPoints.putIfAbsent(p.blockId(), p.block().requiredPointsPerQuestion());
                    }
                    if (p.block().expectedScoring() != null) {
                        tplExpected.putIfAbsent(p.blockId(), p.block().expectedScoring());
                    }
                }
                if (!tplPoints.isEmpty()) {
                    basisDoc = ScoringSync.mapBlocks(doc, b -> {
                        BigDecimal pts = tplPoints.get(b.id());
                        if (pts == null && !tplExpected.containsKey(b.id())) return b;
                        var exp = tplExpected.getOrDefault(b.id(), b.expectedScoring());
                        return new vn.unicom.thi360.exam.domain.QuestionBlock(b.id(), b.name(), b.questionType(),
                                b.questionCount(), b.setCount(), b.setSize(), b.knowledgeScope(), b.matrix(),
                                b.childAnswerType(), b.templateGroupCode(), b.answerTypeLocked(),
                                pts != null ? pts : b.requiredPointsPerQuestion(), b.tagCodes(), exp,
                                b.shuffleUnits(), b.shuffleEditable(), b.slots(), b.childConditions(), b.itemShape(),
                                b.answerFormats(), b.omitted(), b.topicQuotas(), b.positionRange(),
                                b.questionPercent(), b.setCountRange(), b.setSizeRange(), b.positionRow(),
                                b.topicLabel());
                    });
                }
            }
        }
        ExamScoringSheet sheet = ScoringDefaults.fromTemplate(source, basisDoc, sc);
        ScoringRule fallback = reviewExamRule(exam);
        if (fallback != null && !Objects.equals(sheet.examRule(), fallback)) {
            return new ExamScoringSheet(sheet.source(), fallback, sheet.overrides(), sheet.tracks(), sheet.settings());
        }
        return sheet;
    }

    private static ScoringRule reviewExamRule(Exam exam) {
        return "REVIEW".equals(exam.getBuildMode()) ? ScoringRule.fixed(BigDecimal.ONE) : null;
    }

    public void save(UUID examId, ExamScoringSheet sheet, UUID actor, Instant now) {
        ExamScoring stored = repository.findById(examId).orElse(null);
        if (stored == null) {
            repository.save(new ExamScoring(examId, mapper.valueToTree(sheet), actor, now));
        } else {
            stored.replace(mapper.valueToTree(sheet), actor, now);
            repository.save(stored);
        }
    }

    /** Bản sao của bài nhận biểu điểm của bài gốc với mã phần mới. */
    public void copy(Exam source, ExamStructureDocument sourceDoc, UUID copyId, ExamStructureDocument copyDoc,
            UUID actor, Instant now) {
        ExamScoringSheet sheet = load(source, sourceDoc);
        save(copyId, ScoringSync.remap(sheet, sourceDoc, copyDoc), actor, now);
    }

    public ExamScoringSheet read(ExamScoring stored) {
        return mapper.convertValue(stored.getSheet(), ExamScoringSheet.class);
    }

    public String kindCodeOf(Exam exam) {
        if (exam.getKindItemId() == null) return null;
        return catalog.findItem(exam.getKindItemId()).map(CatalogItemView::code).orElse(null);
    }

    public String kindNameOf(Exam exam, boolean english) {
        if (exam.getKindItemId() == null) return null;
        return catalog.findItem(exam.getKindItemId())
                .map(i -> english && i.nameEn() != null && !i.nameEn().isBlank() ? i.nameEn() : i.nameVi())
                .orElse(null);
    }

    /** Bản đồ mã môn → tên hiển thị theo ngôn ngữ hiện tại (dùng cho cột trái bước 3 khi thiết lập theo môn). */
    public java.util.Map<String, String> subjectNames(boolean english) {
        java.util.Map<String, String> map = new java.util.HashMap<>();
        for (CatalogItemView item : catalog.listGroupItems("SUBJECT")) {
            if (item.code() == null) continue;
            String label = english && item.nameEn() != null && !item.nameEn().isBlank()
                    ? item.nameEn() : item.nameVi();
            if (label != null && !label.isBlank()) map.put(item.code(), label);
        }
        return map;
    }

    public ExamScoringSheet.Source source(Exam exam, boolean migrated) {
        String kindCode = kindCodeOf(exam);
        String subjectCode = exam.getSubjectItemId() == null ? null
                : catalog.findItem(exam.getSubjectItemId()).map(CatalogItemView::code).orElse(null);
        return new ExamScoringSheet.Source(exam.getTemplateCode(), kindCode, exam.getScope(), exam.getPartCode(),
                subjectCode, exam.getStructureYear(), migrated ? Boolean.TRUE : null);
    }
}
