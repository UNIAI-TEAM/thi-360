package vn.unicom.thi360.questionbank.devdata;

import static vn.unicom.thi360.questionbank.spi.AnswerFormat.DECIMAL;
import static vn.unicom.thi360.questionbank.spi.AnswerFormat.FRACTION;
import static vn.unicom.thi360.questionbank.spi.AnswerFormat.INTEGER;
import static vn.unicom.thi360.questionbank.spi.AnswerFormat.TEXT;
import static vn.unicom.thi360.questionbank.spi.QuestionType.MATCHING;
import static vn.unicom.thi360.questionbank.spi.QuestionType.QUESTION_SET;
import static vn.unicom.thi360.questionbank.spi.QuestionType.SHORT_ANSWER;
import static vn.unicom.thi360.questionbank.spi.QuestionType.SINGLE_CHOICE;
import static vn.unicom.thi360.questionbank.spi.QuestionType.TRUE_FALSE;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.questionbank.api.KnowledgeRef;
import vn.unicom.thi360.questionbank.api.SaveQuestionRequest;
import vn.unicom.thi360.questionbank.domain.QuestionBody;
import vn.unicom.thi360.questionbank.domain.QuestionBody.ChildQuestion;
import vn.unicom.thi360.questionbank.domain.QuestionBody.ChoiceOption;
import vn.unicom.thi360.questionbank.domain.QuestionBody.MatchingPair;
import vn.unicom.thi360.questionbank.domain.QuestionBody.MatchingSide;
import vn.unicom.thi360.questionbank.domain.QuestionBody.TrueFalseScoringMethod;
import vn.unicom.thi360.questionbank.domain.QuestionBody.TrueFalseStatement;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * TSA dev question source built through {@code QuestionService}: covers Appendix A (Math 40 positions),
 * the {@code DS-TSA-HAM-SO} branch and decoys (AC-7 / TSA AC 13), Reading sets (Appendix B / R-4), and
 * Science sets for LY, HOA, SINH (Appendix B / R-5, plus HOA AC-8 format/quota variants).
 */
final class TsaQuestionPool {

    static final String PREFIX = PublishedQuestionPoolBuilder.CODE_PREFIX + "TSA-";

    private static final String[] GRADES = {"G10", "G11", "G12"};
    private static final String[] LEVELS = {"NB", "TH", "VD", "VDC"};
    private static final AnswerFormat[] NUMERIC_FORMATS = {INTEGER, DECIMAL, FRACTION};

    private static final Map<String, UUID> GRADE_IDS = Map.of(
            "G10", id("301"),
            "G11", id("302"),
            "G12", id("303"));
    private static final Map<String, UUID> LEVEL_IDS = Map.of(
            "NB", id("401"),
            "TH", id("402"),
            "VD", id("403"),
            "VDC", id("404"));

    record TsaChild(
            QuestionType type,
            String grade,
            String level,
            String knowledgeCode,
            AnswerFormat answerFormat,
            int trueFalseStatements) { }

    record TsaQuestion(
            String code,
            String subject,
            QuestionType type,
            String grade,
            String level,
            String knowledgeCode,
            AnswerFormat answerFormat,
            int trueFalseStatements,
            List<TsaChild> children) { }

    private record MathPos(String grade, String typeCode, String level, List<String> mapids) { }

    private record ScienceCell(String grade, String level, String[] mapids) {
        String mapid(int variant) {
            return mapids[variant % mapids.length];
        }
    }

    private TsaQuestionPool() {
    }

    static List<TsaQuestion> all() {
        List<TsaQuestion> all = new ArrayList<>(205);
        addMathAppendixA(all);
        addMathHamSo(all);
        addMathHamSoDecoys(all);
        addReadingSets(all);
        addPhysicsSets(all);
        addChemistrySets(all);
        addBiologySets(all);
        return List.copyOf(all);
    }

    static SaveQuestionRequest toRequest(TsaQuestion q, Map<String, UUID> knowledgeIdsByNormalizedCode) {
        UUID rootNode = requireKnowledgeId(q.knowledgeCode(), knowledgeIdsByNormalizedCode);
        QuestionBody body = q.type() == QUESTION_SET
                ? setBody(q, knowledgeIdsByNormalizedCode)
                : leafBody(q.type(), q.answerFormat(), q.trueFalseStatements());
        BigDecimal points = q.type() == QUESTION_SET ? null : BigDecimal.ONE;
        return new SaveQuestionRequest(
                q.type(),
                q.subject(),
                q.grade(),
                q.level(),
                null,
                null,
                points,
                List.of(new KnowledgeRef(rootNode, null, null, true)),
                List.of(),
                "<p>" + q.code() + " question</p>",
                "<p>" + q.code() + " solution</p>",
                List.of(),
                List.of(),
                body,
                q.code());
    }

    private static final List<MathPos> MATH_POSITIONS = List.of(
            pos("G10", "SINGLE_CHOICE", "NB", "0D1-1-1"),
            pos("G10", "SINGLE_CHOICE", "TH", "0D7"),
            pos("G10", "SHORT_ANSWER", "VD", "0H4"),
            pos("G10", "SINGLE_CHOICE", "TH", "0H5"),
            pos("G10", "TRUE_FALSE", "VD", "0H9"),
            pos("G10", "SHORT_ANSWER", "TH", "0D8"),
            pos("G11", "SINGLE_CHOICE", "NB", "1D1"),
            pos("G11", "SINGLE_CHOICE", "TH", "1D1"),
            pos("G11", "SHORT_ANSWER", "VD", "1D1"),
            pos("G11", "SHORT_ANSWER", "TH", "1D2"),
            pos("G11", "SINGLE_CHOICE", "TH", "1D2"),
            pos("G11", "SINGLE_CHOICE", "TH", "1D3"),
            pos("G11", "TRUE_FALSE", "TH", "1D3"),
            pos("G11", "SINGLE_CHOICE", "NB", "1D6"),
            pos("G11", "SINGLE_CHOICE", "TH", "1D6"),
            pos("G11", "SHORT_ANSWER", "VD", "1D6"),
            pos("G11", "SHORT_ANSWER", "VD", "1D7"),
            pos("G11", "SINGLE_CHOICE", "TH", "1H8"),
            pos("G11", "SINGLE_CHOICE", "VD", "1H8"),
            pos("G11", "TRUE_FALSE", "TH", "1D5"),
            pos("G11", "SHORT_ANSWER", "VD", "1D9"),
            pos("G12", "SINGLE_CHOICE", "TH", "2D1"),
            pos("G12", "TRUE_FALSE", "TH", "2D1"),
            pos("G12", "SHORT_ANSWER", "VD", "2D1"),
            pos("G12", "SINGLE_CHOICE", "NB", "2D1"),
            pos("G12", "MATCHING", "TH", "2D1"),
            pos("G12", "SINGLE_CHOICE", "VDC", "2D1"),
            pos("G12", "SINGLE_CHOICE", "TH", "2D4"),
            pos("G12", "TRUE_FALSE", "VD", "2D4"),
            pos("G12", "SHORT_ANSWER", "VD", "2D4"),
            pos("G12", "SINGLE_CHOICE", "VD", "2D4"),
            pos("G12", "SINGLE_CHOICE", "TH", "2H2"),
            pos("G12", "TRUE_FALSE", "VD", "2H5"),
            pos("G12", "SINGLE_CHOICE", "VD", "2H5"),
            pos("G12", "SHORT_ANSWER", "VDC", "2H2", "2H5"),
            pos("G12", "SINGLE_CHOICE", "TH", "2D3"),
            pos("G12", "TRUE_FALSE", "VD", "TOAN12-152"),
            pos("G12", "MATCHING", "VDC", "TOAN12-152"),
            pos("G12", "SHORT_ANSWER", "VDC", "TOAN12-213", "TOAN12-13145"),
            pos("G12", "SINGLE_CHOICE", "VDC", "TOAN12-204"));

    private static MathPos pos(String grade, String typeCode, String level, String... mapids) {
        return new MathPos(grade, typeCode, level, List.of(mapids));
    }

    private static void addMathAppendixA(List<TsaQuestion> out) {
        for (int p = 0; p < MATH_POSITIONS.size(); p++) {
            MathPos pos = MATH_POSITIONS.get(p);
            QuestionType type = QuestionType.valueOf(pos.typeCode());
            for (int copy = 1; copy <= 3; copy++) {
                String code = String.format(Locale.ROOT, "%sTOAN-P%02d-%03d", PREFIX, p + 1, copy);
                String knowledge = pos.mapids().get((copy - 1) % pos.mapids().size());
                AnswerFormat format = type == SHORT_ANSWER ? NUMERIC_FORMATS[(copy - 1) % NUMERIC_FORMATS.length] : null;
                int statements = type == TRUE_FALSE ? 4 : 0;
                out.add(new TsaQuestion(code, "TOAN", type, pos.grade(), pos.level(), knowledge, format, statements,
                        List.of()));
            }
        }
    }

    private static final String[] HAM_SO_TF_LEVELS = {"TH", "VD", "TH"};

    private static void addMathHamSo(List<TsaQuestion> out) {
        int n = 1;
        int saIdx = 0;
        for (int g = 0; g < GRADES.length; g++) {
            String grade = GRADES[g];
            String branchNode = "DS-TSA-HAM-SO-" + (10 + g);
            for (String level : LEVELS) {
                int scCount = ("TH".equals(level) || "VD".equals(level)) ? 2 : 1;
                for (int sc = 0; sc < scCount; sc++) {
                    out.add(new TsaQuestion(code("HAMSO", n++), "TOAN", SINGLE_CHOICE, grade, level, branchNode,
                            null, 0, List.of()));
                }
                AnswerFormat format = NUMERIC_FORMATS[saIdx++ % NUMERIC_FORMATS.length];
                out.add(new TsaQuestion(code("HAMSO", n++), "TOAN", SHORT_ANSWER, grade, level, branchNode,
                        format, 0, List.of()));
            }
            out.add(new TsaQuestion(code("HAMSO", n++), "TOAN", TRUE_FALSE, grade, HAM_SO_TF_LEVELS[g], branchNode,
                    null, 4, List.of()));
        }
    }

    private static void addMathHamSoDecoys(List<TsaQuestion> out) {
        // 0D2-1-1 sits outside DS-TSA-HAM-SO and outside all Appendix A nodes.
        QuestionType[] types = {SINGLE_CHOICE, SHORT_ANSWER, TRUE_FALSE};
        int n = 1;
        int saIdx = 0;
        for (int g = 0; g < GRADES.length; g++) {
            for (int k = 0; k < 2; k++) {
                int idx = g * 2 + k;
                QuestionType type = types[idx % types.length];
                String level = LEVELS[idx % LEVELS.length];
                AnswerFormat format = type == SHORT_ANSWER ? NUMERIC_FORMATS[saIdx++ % NUMERIC_FORMATS.length] : null;
                int statements = type == TRUE_FALSE ? 4 : 0;
                out.add(new TsaQuestion(code("HAMSO-BAY", n++), "TOAN", type, GRADES[g], level, "0D2-1-1",
                        format, statements, List.of()));
            }
        }
    }

    private static final List<String> READING_CHILD_NODES = List.of("VAN12-13283", "VAN12-13284", "VAN12-13285");

    private static final List<String[]> READING_POSITIONS = List.of(
            new String[] {"SINGLE_CHOICE", "TH"},
            new String[] {"SINGLE_CHOICE", "NB"},
            new String[] {"TRUE_FALSE", "TH"},
            new String[] {"SINGLE_CHOICE", "NB"},
            new String[] {"SINGLE_CHOICE", "TH"},
            new String[] {"SINGLE_CHOICE", "VD"},
            new String[] {"SINGLE_CHOICE", "VD"},
            new String[] {"TRUE_FALSE", "VD"},
            new String[] {"SINGLE_CHOICE", "TH"},
            new String[] {"MATCHING", "VD"});

    private static void addReadingSets(List<TsaQuestion> out) {
        for (int i = 0; i < 6; i++) {
            String branch = READING_CHILD_NODES.get(i % READING_CHILD_NODES.size());
            int statements = (i % 2 == 0) ? 4 : 3;
            List<TsaChild> children = new ArrayList<>(READING_POSITIONS.size());
            for (String[] pos : READING_POSITIONS) {
                QuestionType type = QuestionType.valueOf(pos[0]);
                children.add(new TsaChild(type, "G12", pos[1], branch, null, type == TRUE_FALSE ? statements : 0));
            }
            out.add(new TsaQuestion(code("VAN", i + 1), "VAN", QUESTION_SET, "G12", "TH", branch, null, 0, children));
        }
    }

    private static final List<List<ScienceCell>> PHYSICS_SLOTS = List.of(
            List.of(
                    cell("G10", "NB", "LY10-3994"),
                    cell("G10", "TH", "LY10-3994"),
                    cell("G10", "TH", "LY10-4040"),
                    cell("G10", "VD", "LY10-4086"),
                    cell("G10", "VD", "LY10-4104")),
            List.of(
                    cell("G11", "TH", "LY11-2342"),
                    cell("G11", "NB", "LY11-2381"),
                    cell("G11", "VD", "LY11-2413"),
                    cell("G11", "TH", "LY11-2449"),
                    cell("G11", "VD", "LY11-2449")),
            List.of(
                    cell("G12", "NB", "LY12-834"),
                    cell("G12", "VD", "LY12-851"),
                    cell("G12", "VD", "LY12-868"),
                    cell("G12", "TH", "LY12-895")));

    private static final List<List<ScienceCell>> CHEMISTRY_SLOTS = List.of(
            List.of(
                    cell("G10", "NB", "HOA10-12911", "HOA10-12923"),
                    cell("G10", "TH", "HOA10-12959"),
                    cell("G10", "VD", "HOA10-12965"),
                    cell("G11", "TH", "HOA11-2483")),
            List.of(
                    cell("G11", "NB", "HOA11-2496"),
                    cell("G11", "TH", "HOA11-2534", "HOA11-2552"),
                    cell("G11", "VD", "HOA11-2576"),
                    cell("G11", "TH", "HOA11-2595")),
            List.of(
                    cell("G12", "VD", "HOA12-943"),
                    cell("G12", "NB", "HOA12-961"),
                    cell("G12", "TH", "HOA12-980", "HOA12-1003"),
                    cell("G12", "VD", "HOA12-1024", "HOA12-1033"),
                    cell("G12", "TH", "HOA12-1040")));

    private static final List<List<ScienceCell>> BIOLOGY_SLOTS = List.of(
            List.of(
                    cell("G10", "NB", "SINH10-4223"),
                    cell("G10", "TH", "SINH10-4237"),
                    cell("G10", "VD", "SINH10-4256"),
                    cell("G11", "TH", "SINH11-12819")),
            List.of(
                    cell("G11", "TH", "SINH11-12819"),
                    cell("G11", "NB", "SINH11-12866", "SINH11-12882"),
                    cell("G12", "NB", "SINH12-1144"),
                    cell("G12", "TH", "SINH12-1144")),
            List.of(
                    cell("G12", "TH", "SINH12-1164"),
                    cell("G12", "VD", "SINH12-1164"),
                    cell("G12", "VD", "SINH12-1197"),
                    cell("G12", "TH", "SINH12-1203"),
                    cell("G12", "VD", "SINH12-1225", "SINH12-1239")));

    private static ScienceCell cell(String grade, String level, String... mapids) {
        return new ScienceCell(grade, level, mapids);
    }

    private static void addPhysicsSets(List<TsaQuestion> out) {
        addUniformScienceBundles(out, "LY", PHYSICS_SLOTS, 3);
    }

    private static void addBiologySets(List<TsaQuestion> out) {
        addUniformScienceBundles(out, "SINH", BIOLOGY_SLOTS, 3);
    }

    private static void addUniformScienceBundles(
            List<TsaQuestion> out, String subject, List<List<ScienceCell>> slots, int bundleCopies) {
        QuestionType[] nonShort = {SINGLE_CHOICE, TRUE_FALSE, MATCHING};
        int seq = 1;
        for (int copy = 0; copy < bundleCopies; copy++) {
            for (int s = 0; s < slots.size(); s++) {
                List<ScienceCell> cells = slots.get(s);
                List<TsaChild> children = new ArrayList<>(cells.size());
                for (int idx = 0; idx < cells.size(); idx++) {
                    ScienceCell cell = cells.get(idx);
                    if (idx == 0) {
                        children.add(new TsaChild(SHORT_ANSWER, cell.grade(), cell.level(), cell.mapid(copy),
                                NUMERIC_FORMATS[(s + copy) % NUMERIC_FORMATS.length], 0));
                    } else {
                        QuestionType type = nonShort[(idx - 1 + s) % nonShort.length];
                        int statements = type == TRUE_FALSE ? ((idx + copy) % 2 == 0 ? 4 : 3) : 0;
                        children.add(new TsaChild(type, cell.grade(), cell.level(), cell.mapid(copy), null, statements));
                    }
                }
                ScienceCell first = cells.getFirst();
                out.add(new TsaQuestion(code(subject, seq++), subject, QUESTION_SET, first.grade(), first.level(),
                        first.mapid(copy), null, 0, children));
            }
        }
    }

    private record HoaSlotUnit(QuestionType type, AnswerFormat format, int tfStatements) { }

    private static HoaSlotUnit sc() {
        return new HoaSlotUnit(SINGLE_CHOICE, null, 0);
    }

    private static HoaSlotUnit tf(int statements) {
        return new HoaSlotUnit(TRUE_FALSE, null, statements);
    }

    private static HoaSlotUnit sa(AnswerFormat format) {
        return new HoaSlotUnit(SHORT_ANSWER, format, 0);
    }

    private static HoaSlotUnit match() {
        return new HoaSlotUnit(MATCHING, null, 0);
    }

    private static final List<List<List<HoaSlotUnit>>> CHEMISTRY_VARIANTS = List.of(
            // v0: SC=7 (2+2+3), numSA=3, plus TEXT SA, null SA, and MATCHING
            List.of(
                    List.of(sc(), sc(), sa(INTEGER), sa(TEXT)),
                    List.of(sc(), sc(), sa(DECIMAL), sa(null)),
                    List.of(sc(), sc(), sc(), sa(FRACTION), match())),
            // v1: SC=10 (3+3+4), numSA=3
            List.of(
                    List.of(sc(), sc(), sc(), sa(DECIMAL)),
                    List.of(sc(), sc(), sc(), sa(FRACTION)),
                    List.of(sc(), sc(), sc(), sc(), sa(INTEGER))),
            // v2: SC=10 (3+3+4), numSA=3
            List.of(
                    List.of(sc(), sc(), sc(), sa(FRACTION)),
                    List.of(sc(), sc(), sc(), sa(INTEGER)),
                    List.of(sc(), sc(), sc(), sc(), sa(DECIMAL))),
            // v3: A3(1 SC, 2 TF, 1 numSA), B3(1 SC, 2 TF, 1 numSA), C3(3 SC, 1 numSA, 1 TEXT SA)
            List.of(
                    List.of(sc(), tf(4), tf(3), sa(INTEGER)),
                    List.of(sc(), tf(4), tf(3), sa(DECIMAL)),
                    List.of(sc(), sc(), sc(), sa(FRACTION), sa(TEXT))),
            // v4: A4(1 SC, 2 TF, 1 numSA), B4(3 TF, 1 numSA), C4(3 SC, 1 numSA, 1 null SA)
            List.of(
                    List.of(sc(), tf(3), tf(4), sa(DECIMAL)),
                    List.of(tf(4), tf(3), tf(4), sa(FRACTION)),
                    List.of(sc(), sc(), sc(), sa(INTEGER), sa(null))),
            // v5: A5(2 SC, 1 TF, 1 numSA), B5(1 SC, 1 TF, 1 numSA, 1 TEXT SA), C5(2 SC, 2 TF, 1 numSA)
            List.of(
                    List.of(sc(), sc(), tf(4), sa(FRACTION)),
                    List.of(sc(), tf(3), sa(INTEGER), sa(TEXT)),
                    List.of(sc(), sc(), tf(4), tf(3), sa(DECIMAL))));

    private static void addChemistrySets(List<TsaQuestion> out) {
        int seq = 1;
        for (int v = 0; v < CHEMISTRY_VARIANTS.size(); v++) {
            List<List<HoaSlotUnit>> variant = CHEMISTRY_VARIANTS.get(v);
            for (int s = 0; s < CHEMISTRY_SLOTS.size(); s++) {
                List<ScienceCell> cells = CHEMISTRY_SLOTS.get(s);
                List<HoaSlotUnit> units = variant.get(s);
                List<TsaChild> children = new ArrayList<>(cells.size());
                for (int idx = 0; idx < cells.size(); idx++) {
                    ScienceCell cell = cells.get(idx);
                    HoaSlotUnit u = units.get(idx);
                    children.add(new TsaChild(u.type(), cell.grade(), cell.level(), cell.mapid(v),
                            u.format(), u.tfStatements()));
                }
                ScienceCell first = cells.getFirst();
                out.add(new TsaQuestion(code("HOA", seq++), "HOA", QUESTION_SET, first.grade(), first.level(),
                        first.mapid(v), null, 0, children));
            }
        }
    }

    private static QuestionBody setBody(TsaQuestion q, Map<String, UUID> knowledgeIdsByNormalizedCode) {
        List<ChildQuestion> children = new ArrayList<>(q.children().size());
        for (int i = 0; i < q.children().size(); i++) {
            TsaChild child = q.children().get(i);
            UUID childNode = requireKnowledgeId(child.knowledgeCode(), knowledgeIdsByNormalizedCode);
            QuestionBody childBody = leafBody(child.type(), child.answerFormat(), child.trueFalseStatements());
            children.add(new ChildQuestion(
                    child.type(),
                    "<p>" + q.code() + " child " + (i + 1) + "</p>",
                    childBody,
                    null,
                    BigDecimal.ONE,
                    requireLookup(GRADE_IDS, child.grade()),
                    requireLookup(LEVEL_IDS, child.level()),
                    List.of(childNode),
                    null));
        }
        return new QuestionBody.QuestionSetBody(QUESTION_SET, "<p>" + q.code() + " passage</p>", null, children);
    }

    private static QuestionBody leafBody(QuestionType type, AnswerFormat format, int tfStatements) {
        return switch (type) {
            case SINGLE_CHOICE -> new QuestionBody.SingleChoiceBody(SINGLE_CHOICE, options4(), true);
            case TRUE_FALSE -> trueFalseBody(tfStatements);
            case SHORT_ANSWER -> shortAnswerBody(format);
            case MATCHING -> matching4Body();
            default -> throw new IllegalArgumentException("Unsupported TSA question type: " + type);
        };
    }

    private static List<ChoiceOption> options4() {
        return List.of(
                new ChoiceOption("a", "<p>Option a</p>", true),
                new ChoiceOption("b", "<p>Option b</p>", false),
                new ChoiceOption("c", "<p>Option c</p>", false),
                new ChoiceOption("d", "<p>Option d</p>", false));
    }

    private static QuestionBody trueFalseBody(int statementCount) {
        if (statementCount != 3 && statementCount != 4) {
            throw new IllegalArgumentException("TSA TRUE_FALSE requires 3 or 4 statements, got " + statementCount);
        }
        List<TrueFalseStatement> statements = new ArrayList<>(statementCount);
        for (int i = 0; i < statementCount; i++) {
            String id = String.valueOf((char) ('a' + i));
            statements.add(new TrueFalseStatement(id, "<p>Statement " + id + "</p>", i % 2 == 0, null));
        }
        List<BigDecimal> table = statementCount == 3
                ? List.of(new BigDecimal("0.1"), new BigDecimal("0.25"), BigDecimal.ONE)
                : List.of(new BigDecimal("0.1"), new BigDecimal("0.25"), new BigDecimal("0.5"), BigDecimal.ONE);
        return new QuestionBody.TrueFalseBody(TRUE_FALSE, statements, TrueFalseScoringMethod.COUNT_TABLE, table);
    }

    private static QuestionBody shortAnswerBody(AnswerFormat format) {
        String answer;
        if (format == null) {
            answer = "acid";
        } else {
            answer = switch (format) {
                case INTEGER -> "42";
                case DECIMAL -> "1.5";
                case FRACTION -> "3/4";
                case TEXT -> "ester";
                default -> throw new IllegalArgumentException("Unsupported TSA short answer format: " + format);
            };
        }
        return new QuestionBody.ShortAnswerBody(SHORT_ANSWER, List.of(answer), "", format);
    }

    private static QuestionBody matching4Body() {
        // Four 0.25-point pairs sum to 1.00 exactly (3-pair thirds fail SCORE_TOLERANCE on 1 point).
        BigDecimal each = new BigDecimal("0.25");
        List<MatchingSide> left = new ArrayList<>(4);
        List<MatchingSide> right = new ArrayList<>(4);
        List<MatchingPair> pairs = new ArrayList<>(4);
        for (int i = 1; i <= 4; i++) {
            left.add(new MatchingSide("l" + i, "<p>Left " + i + "</p>"));
            right.add(new MatchingSide("r" + i, "<p>Right " + i + "</p>"));
            pairs.add(new MatchingPair("l" + i, "r" + i, each));
        }
        return new QuestionBody.MatchingBody(MATCHING, left, right, pairs, false);
    }

    private static String code(String family, int n) {
        return PREFIX + family + "-" + String.format(Locale.ROOT, "%03d", n);
    }

    private static UUID requireKnowledgeId(String code, Map<String, UUID> byNormalized) {
        UUID found = byNormalized.get(code.toLowerCase(Locale.ROOT));
        if (found == null) {
            throw new IllegalStateException("Missing TSA KNOWLEDGE node in catalog: " + code);
        }
        return found;
    }

    private static UUID requireLookup(Map<String, UUID> map, String key) {
        UUID value = map.get(key);
        if (value == null) {
            throw new IllegalStateException("Missing TSA catalog id for key: " + key);
        }
        return value;
    }

    private static UUID id(String suffix) {
        return UUID.fromString("00000000-0000-7000-8200-000000000" + suffix);
    }
}
