package vn.unicom.thi360.exam.domain.scoring;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Ảnh chụp thuần (không I/O) của bộ quy tắc mặc định theo (loại đề × dạng câu) và các mẫu quy tắc tái sử dụng
 * (UNI-1744 v2). Khi một mục mặc định hoặc ghi đè tham chiếu {@code ruleTemplateCode}, quy tắc được giải động từ mẫu
 * để sửa một chỗ cập nhật mọi nơi đang dùng.
 */
public final class ScoringCatalog {

    public static final String TEMPLATE_TF_BGD_2025 = "TF_STAIRCASE_BGD_2025";
    public static final String TEMPLATE_TF_VSAT = "TF_STAIRCASE_VSAT";
    public static final String TEMPLATE_TF_SP2E_08 = "TF_STAIRCASE_SP2E_08";

    public record TemplateEntry(String code, String name, String nameEn, QuestionType questionType, ScoringRule rule,
            ScoringStatus status, String source) {
    }

    public record DefaultEntry(String kindCode, QuestionType questionType, String ruleTemplateCode, ScoringRule rule,
            ScoringStatus status, String source) {
    }

    public record ResolvedDefault(ScoringRule rule, ScoringStatus status, String source, String ruleTemplateCode,
            String ruleTemplateName) {
    }

    private final Map<String, TemplateEntry> templates;
    private final Map<String, Map<QuestionType, DefaultEntry>> defaultsByKind;

    public ScoringCatalog(List<TemplateEntry> templateList, List<DefaultEntry> defaultList) {
        Map<String, TemplateEntry> tMap = new LinkedHashMap<>();
        if (templateList != null) {
            for (TemplateEntry entry : templateList) {
                if (entry != null && entry.code() != null) tMap.put(entry.code(), entry);
            }
        }
        this.templates = Collections.unmodifiableMap(tMap);

        Map<String, Map<QuestionType, DefaultEntry>> kMap = new LinkedHashMap<>();
        if (defaultList != null) {
            for (DefaultEntry entry : defaultList) {
                if (entry == null || entry.kindCode() == null || entry.questionType() == null) continue;
                String kind = normalizeKind(entry.kindCode());
                kMap.computeIfAbsent(kind, ignored -> new EnumMap<>(QuestionType.class))
                        .put(entry.questionType(), entry);
            }
        }
        Map<String, Map<QuestionType, DefaultEntry>> frozen = new LinkedHashMap<>();
        kMap.forEach((k, v) -> frozen.put(k, Collections.unmodifiableMap(v)));
        this.defaultsByKind = Collections.unmodifiableMap(frozen);
    }

    public static ScoringCatalog empty() {
        return new ScoringCatalog(List.of(), List.of());
    }

    public TemplateEntry template(String code) {
        return code == null ? null : templates.get(code);
    }

    public List<TemplateEntry> allTemplates() {
        return List.copyOf(templates.values());
    }

    /** Các loại đề đang dùng mẫu {@code templateCode}. */
    public List<String> kindsUsingTemplate(String templateCode) {
        if (templateCode == null) return List.of();
        List<String> kinds = new ArrayList<>();
        defaultsByKind.forEach((kind, map) -> {
            if (map.values().stream().anyMatch(entry -> templateCode.equals(entry.ruleTemplateCode()))) {
                kinds.add(kind);
            }
        });
        return List.copyOf(kinds);
    }

    /** Giải quy tắc mặc định cho cặp (loại đề × dạng câu); null khi chưa khai báo. */
    public ResolvedDefault resolve(String kindCode, QuestionType questionType) {
        if (kindCode == null || questionType == null) return null;
        Map<QuestionType, DefaultEntry> map = defaultsByKind.get(normalizeKind(kindCode));
        if (map == null) return null;
        DefaultEntry entry = map.get(questionType);
        if (entry == null) return null;
        if (entry.ruleTemplateCode() != null) {
            TemplateEntry tpl = templates.get(entry.ruleTemplateCode());
            if (tpl != null) {
                return new ResolvedDefault(tpl.rule(),
                        tpl.status() != null ? tpl.status() : entry.status(),
                        entry.source() != null && !entry.source().isBlank() ? entry.source() : tpl.source(),
                        tpl.code(), tpl.name());
            }
        }
        return new ResolvedDefault(entry.rule(), entry.status(), entry.source(), null, null);
    }

    /** Toàn bộ bộ mặc định đã giải của một loại đề, theo thứ tự dạng câu. */
    public Map<QuestionType, ResolvedDefault> defaultsForKind(String kindCode) {
        if (kindCode == null) return Map.of();
        Map<QuestionType, DefaultEntry> map = defaultsByKind.get(normalizeKind(kindCode));
        if (map == null || map.isEmpty()) return Map.of();
        Map<QuestionType, ResolvedDefault> out = new EnumMap<>(QuestionType.class);
        for (QuestionType type : map.keySet()) {
            ResolvedDefault resolved = resolve(kindCode, type);
            if (resolved != null) out.put(type, resolved);
        }
        return Collections.unmodifiableMap(out);
    }

    /** Giải quy tắc từ một mã mẫu dùng lại (dùng cho ghi đè tham chiếu mẫu). */
    public ScoringRule resolveTemplateRule(String templateCode) {
        TemplateEntry tpl = template(templateCode);
        return tpl == null ? null : tpl.rule();
    }

    public static String normalizeKind(String kindCode) {
        return kindCode == null ? "" : kindCode.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Bộ dữ liệu mặc định chuẩn của 10 loại đề và 3 mẫu dùng lại (khớp 100% với migration
     * {@code V202612081610__exam_scoring_v2_defaults.sql}), dùng cho unit test và backfill không có DB.
     */
    public static ScoringCatalog standard() {
        List<TemplateEntry> tpls = List.of(
                new TemplateEntry(TEMPLATE_TF_BGD_2025, "Đúng/Sai bậc thang BGD 2025",
                        "True/False staircase MOET 2025", QuestionType.TRUE_FALSE,
                        ScoringRule.countTable(List.of(dec("0"), dec("0.1"), dec("0.25"), dec("0.5"), dec("1"))),
                        ScoringStatus.OFFICIAL, "Bộ GD&ĐT 2025 (THPTQG, SPT)"),
                new TemplateEntry(TEMPLATE_TF_VSAT, "Đúng/Sai bậc thang V-SAT",
                        "True/False staircase V-SAT", QuestionType.TRUE_FALSE,
                        ScoringRule.countTable(List.of(dec("0"), dec("1"), dec("2"), dec("3"), dec("6"))),
                        ScoringStatus.OFFICIAL, "V-SAT (0 / 1 / 2 / 3 / 6)"),
                new TemplateEntry(TEMPLATE_TF_SP2E_08, "Đúng/Sai bậc thang SP2E (0,8 đ)",
                        "True/False staircase SP2E (0.8 pts)", QuestionType.TRUE_FALSE,
                        ScoringRule.countTable(List.of(dec("0"), dec("0.08"), dec("0.2"), dec("0.4"), dec("0.8"))),
                        ScoringStatus.OFFICIAL, "SP2E 2026 (GDKT&PL, BA chốt 08/12)"));

        List<DefaultEntry> defs = new ArrayList<>();
        // 1. THPTQG
        defs.add(def("THPTQG", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("0.25")), ScoringStatus.OFFICIAL, "Bộ GD&ĐT 2025"));
        defs.add(tplDef("THPTQG", QuestionType.TRUE_FALSE, TEMPLATE_TF_BGD_2025, ScoringStatus.OFFICIAL, "Bộ GD&ĐT 2025"));
        defs.add(def("THPTQG", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("0.25")), ScoringStatus.OFFICIAL, "Bộ GD&ĐT 2025"));
        defs.add(def("THPTQG", QuestionType.ESSAY, ScoringRule.manual(dec("1")), ScoringStatus.OFFICIAL, "Bộ GD&ĐT 2025"));

        // 2. SPT
        defs.add(def("SPT", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("0.25")), ScoringStatus.OFFICIAL, "ĐHSP Hà Nội (SPT 2025)"));
        defs.add(tplDef("SPT", QuestionType.TRUE_FALSE, TEMPLATE_TF_BGD_2025, ScoringStatus.OFFICIAL, "ĐHSP Hà Nội (SPT 2025)"));
        defs.add(def("SPT", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("0.25")), ScoringStatus.OFFICIAL, "ĐHSP Hà Nội (SPT 2025)"));
        defs.add(def("SPT", QuestionType.ESSAY, ScoringRule.manual(dec("1")), ScoringStatus.OFFICIAL, "ĐHSP Hà Nội (SPT 2025)"));

        // 3. SP2E
        defs.add(def("SP2E", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("0.2")), ScoringStatus.OFFICIAL, "ĐHSP Hà Nội 2 (SP2E)"));
        defs.add(def("SP2E", QuestionType.TRUE_FALSE, ScoringRule.perUnit(null, dec("0.25")), ScoringStatus.OFFICIAL, "SP2E Toán (0,25 đ/ý)"));
        defs.add(def("SP2E", QuestionType.MULTIPLE_CHOICE,
                ScoringRule.multiAnswer(dec("0.25"), new ScoringRule.MultiAnswerConfig(Map.of(), null, null, Boolean.TRUE)),
                ScoringStatus.UNDEFINED, "Chờ xác nhận quy tắc nhiều đáp án SP2E Toán"));
        defs.add(def("SP2E", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("0.25")), ScoringStatus.CONVENTION, "SP2E 2026"));
        defs.add(def("SP2E", QuestionType.MATCHING, ScoringRule.perUnit(null, dec("0.2")), ScoringStatus.OFFICIAL, "SP2E 2025 (0,2 đ/cặp)"));
        defs.add(def("SP2E", QuestionType.ESSAY, ScoringRule.manual(dec("1")), ScoringStatus.CONVENTION, "SP2E"));

        // 4. HSCA
        defs.add(def("HSCA", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("0.25")), ScoringStatus.CONVENTION, "Quy ước luyện tập H-SCA"));
        defs.add(def("HSCA", QuestionType.MULTIPLE_CHOICE, ScoringRule.hscaMultiAnswer(dec("0.25")), ScoringStatus.OFFICIAL, "H-SCA (BA chốt 08/12)"));
        defs.add(def("HSCA", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("0.25")), ScoringStatus.CONVENTION, "Quy ước luyện tập H-SCA"));
        defs.add(def("HSCA", QuestionType.CLOZE, ScoringRule.perUnit(null, dec("0.25")), ScoringStatus.CONVENTION, "Quy ước luyện tập H-SCA"));
        defs.add(def("HSCA", QuestionType.ESSAY, ScoringRule.manual(dec("1")), ScoringStatus.CONVENTION, "H-SCA"));

        // 5. VSAT
        defs.add(def("VSAT", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("6")), ScoringStatus.OFFICIAL, "V-SAT (6 đ/câu)"));
        defs.add(tplDef("VSAT", QuestionType.TRUE_FALSE, TEMPLATE_TF_VSAT, ScoringStatus.OFFICIAL, "V-SAT (0 / 1 / 2 / 3 / 6)"));
        defs.add(def("VSAT", QuestionType.MATCHING, ScoringRule.perUnit(null, dec("1.5")), ScoringStatus.OFFICIAL, "V-SAT (1,5 đ/cặp, tối đa 6)"));
        defs.add(def("VSAT", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("6")), ScoringStatus.OFFICIAL, "V-SAT (6 đ/câu)"));
        defs.add(def("VSAT", QuestionType.CLOZE, ScoringRule.perUnit(null, dec("6")), ScoringStatus.OFFICIAL, "V-SAT (6 đ/ô)"));
        defs.add(def("VSAT", QuestionType.ESSAY, ScoringRule.manual(dec("30")), ScoringStatus.OFFICIAL, "V-SAT Ngữ văn (30 đ)"));

        // 6. HSA
        defs.add(def("HSA", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("1")), ScoringStatus.OFFICIAL, "ĐHQG Hà Nội (HSA)"));
        defs.add(def("HSA", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("1")), ScoringStatus.OFFICIAL, "ĐHQG Hà Nội (HSA)"));
        defs.add(def("HSA", QuestionType.CLOZE, ScoringRule.perUnit(null, dec("1")), ScoringStatus.OFFICIAL, "ĐHQG Hà Nội (HSA)"));

        // 7. QDA
        defs.add(def("QDA", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("1")), ScoringStatus.OFFICIAL, "Đánh giá năng lực QDA"));
        defs.add(def("QDA", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("1")), ScoringStatus.OFFICIAL, "Đánh giá năng lực QDA"));

        // 8. BCA
        defs.add(def("BCA", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("1")), ScoringStatus.OFFICIAL, "Bộ Công an (BCA, BA chốt 08/12)"));
        defs.add(def("BCA", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("1")), ScoringStatus.OFFICIAL, "Bộ Công an (BCA, BA chốt 08/12)"));
        defs.add(def("BCA", QuestionType.ESSAY, ScoringRule.manual(dec("25")), ScoringStatus.OFFICIAL, "Bộ Công an (BCA)"));

        // 9. TSA
        defs.add(def("TSA", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("1")), ScoringStatus.CONVENTION, "Quy ước phòng luyện TSA"));
        defs.add(def("TSA", QuestionType.TRUE_FALSE, ScoringRule.allOrNothing(dec("1")), ScoringStatus.CONVENTION, "Quy ước phòng luyện TSA (đúng hết mới được điểm)"));
        defs.add(def("TSA", QuestionType.MATCHING, ScoringRule.allOrNothing(dec("1")), ScoringStatus.CONVENTION, "Quy ước phòng luyện TSA (đúng hết mới được điểm)"));
        defs.add(def("TSA", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("1")), ScoringStatus.CONVENTION, "Quy ước phòng luyện TSA"));
        defs.add(def("TSA", QuestionType.CLOZE, ScoringRule.allOrNothing(dec("1")), ScoringStatus.CONVENTION, "Quy ước phòng luyện TSA (đúng hết mới được điểm)"));
        defs.add(def("TSA", QuestionType.MULTIPLE_CHOICE, ScoringRule.allOrNothing(dec("1")), ScoringStatus.CONVENTION, "Quy ước phòng luyện TSA"));

        // 10. VACT (điểm cố định 10 điểm/câu theo thang đã có)
        defs.add(def("VACT", QuestionType.SINGLE_CHOICE, ScoringRule.fixed(dec("10")), ScoringStatus.CONVENTION, "Quy ước luyện tập V-ACT (10 đ/câu)"));
        defs.add(def("VACT", QuestionType.SHORT_ANSWER, ScoringRule.fixed(dec("10")), ScoringStatus.CONVENTION, "Quy ước luyện tập V-ACT (10 đ/câu)"));

        return new ScoringCatalog(tpls, defs);
    }

    private static DefaultEntry def(String kind, QuestionType type, ScoringRule rule, ScoringStatus status, String source) {
        return new DefaultEntry(kind, type, null, rule, status, source);
    }

    private static DefaultEntry tplDef(String kind, QuestionType type, String tpl, ScoringStatus status, String source) {
        return new DefaultEntry(kind, type, tpl, null, status, source);
    }

    private static BigDecimal dec(String s) {
        return new BigDecimal(s);
    }
}
