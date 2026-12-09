package vn.unicom.thi360.questionbank.devdata;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.questionbank.spi.AnswerFormat.DECIMAL;
import static vn.unicom.thi360.questionbank.spi.AnswerFormat.FRACTION;
import static vn.unicom.thi360.questionbank.spi.AnswerFormat.INTEGER;
import static vn.unicom.thi360.questionbank.spi.AnswerFormat.TEXT;
import static vn.unicom.thi360.questionbank.spi.QuestionType.QUESTION_SET;
import static vn.unicom.thi360.questionbank.spi.QuestionType.SHORT_ANSWER;
import static vn.unicom.thi360.questionbank.spi.QuestionType.SINGLE_CHOICE;
import static vn.unicom.thi360.questionbank.spi.QuestionType.TRUE_FALSE;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import vn.unicom.thi360.exam.devdata.PublishedExamSetDefinition;
import vn.unicom.thi360.questionbank.api.SaveQuestionRequest;
import vn.unicom.thi360.questionbank.domain.QuestionBody;
import vn.unicom.thi360.questionbank.domain.QuestionBodyValidator;
import vn.unicom.thi360.questionbank.domain.QuestionInput;
import vn.unicom.thi360.questionbank.devdata.TsaQuestionPool.TsaChild;
import vn.unicom.thi360.questionbank.devdata.TsaQuestionPool.TsaQuestion;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class TsaQuestionPoolTest {

    private static final EnumSet<AnswerFormat> NUMERIC_FORMATS = EnumSet.of(INTEGER, DECIMAL, FRACTION);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void allCodesAreUniqueAsciiAndValidateReady() {
        List<TsaQuestion> all = TsaQuestionPool.all();
        Map<String, UUID> knowledgeByCode = dummyKnowledgeIds(all);
        Set<String> seenCodes = new HashSet<>();
        for (TsaQuestion q : all) {
            assertThat(q.code()).matches("^DS-Q-TSA-[A-Z0-9-]+$");
            assertThat(seenCodes.add(q.code())).as("duplicate code %s", q.code()).isTrue();
            SaveQuestionRequest req = TsaQuestionPool.toRequest(q, knowledgeByCode);
            BigDecimal points = q.type() == QUESTION_SET
                    ? BigDecimal.valueOf(q.children().size())
                    : req.points();
            QuestionInput input = new QuestionInput(
                    req.type(), req.body(), points, req.content(), req.solution(), req.commonMistakes(), List.of());
            var readiness = QuestionBodyValidator.validateReady(
                    input, new QuestionBodyValidator.ClassificationRequirement(true, true, true), true, null);
            assertThat(readiness.errors()).as("readiness errors of %s", q.code()).isEmpty();
            if (q.type() == QUESTION_SET) {
                assertThat(q.children()).allSatisfy(child -> assertValidUnitShape(q.code(), child.type(),
                        child.trueFalseStatements(), null));
            } else {
                assertValidUnitShape(q.code(), q.type(), q.trueFalseStatements(), req.body());
            }
        }
    }

    @Test
    void mathAppendixACoversAll40PositionsForThreeDisjointAttempts() throws Exception {
        JsonNode positions = readJson("tsa/appendix-a.json").path("positions");
        assertThat(positions).hasSize(40);
        List<TsaQuestion> mathPos = TsaQuestionPool.all().stream()
                .filter(q -> q.code().startsWith("DS-Q-TSA-TOAN-P"))
                .toList();
        assertThat(mathPos).hasSize(120);
        for (int i = 0; i < positions.size(); i++) {
            JsonNode pos = positions.get(i);
            String grade = "G" + pos.path("grade").asInt();
            QuestionType type = QuestionType.valueOf(pos.path("answerType").asText());
            String level = pos.path("difficulty").asText();
            Set<String> allowedNodes = new HashSet<>();
            pos.path("mapid").forEach(m -> allowedNodes.add(m.asText().toLowerCase(Locale.ROOT)));
            long matches = mathPos.stream()
                    .filter(q -> q.grade().equals(grade) && q.type() == type && q.level().equals(level)
                            && allowedNodes.contains(normalizeRoot(q.knowledgeCode())))
                    .count();
            assertThat(matches).as("position %d (%s/%s/%s)", i + 1, grade, type, level)
                    .isGreaterThanOrEqualTo(3);
        }
    }

    @Test
    void functionBranchAndDecoysSupportTwentyDistinctPapers() throws Exception {
        List<TsaQuestion> hamSo = TsaQuestionPool.all().stream()
                .filter(q -> q.code().startsWith("DS-Q-TSA-HAMSO-") && !q.code().contains("-BAY-"))
                .toList();
        List<TsaQuestion> decoys = TsaQuestionPool.all().stream()
                .filter(q -> q.code().startsWith("DS-Q-TSA-HAMSO-BAY-"))
                .toList();
        assertThat(hamSo).hasSize(33);
        assertThat(decoys).hasSize(6);
        assertThat(hamSo).allSatisfy(q -> assertThat(q.knowledgeCode()).startsWith("DS-TSA-HAM-SO-"));
        Set<String> appendixAMapids = new HashSet<>();
        readJson("tsa/appendix-a.json").path("positions")
                .forEach(p -> p.path("mapid").forEach(m -> appendixAMapids.add(m.asText())));
        assertThat(decoys).allSatisfy(q -> {
            assertThat(q.knowledgeCode()).doesNotStartWith("DS-TSA-HAM-SO");
            assertThat(appendixAMapids).doesNotContain(q.knowledgeCode());
            if (q.type() == SHORT_ANSWER) {
                assertThat(q.answerFormat()).isIn(NUMERIC_FORMATS);
            }
        });
        assertThat(decoys).extracting(TsaQuestion::grade)
                .containsExactlyInAnyOrder("G10", "G10", "G11", "G11", "G12", "G12");
        assertThat(decoys).extracting(TsaQuestion::type)
                .contains(SINGLE_CHOICE, SHORT_ANSWER, TRUE_FALSE);
        assertThat(decoys).extracting(TsaQuestion::level)
                .contains("NB", "TH", "VD", "VDC");

        for (String grade : List.of("G10", "G11", "G12")) {
            for (String level : List.of("NB", "TH", "VD", "VDC")) {
                for (QuestionType type : List.of(SINGLE_CHOICE, SHORT_ANSWER)) {
                    assertThat(hamSo.stream()
                            .filter(q -> q.grade().equals(grade) && q.level().equals(level) && q.type() == type)
                            .toList())
                            .as("%s/%s/%s", grade, level, type)
                            .isNotEmpty()
                            .allSatisfy(q -> {
                                if (type == SHORT_ANSWER) {
                                    assertThat(q.answerFormat()).isIn(NUMERIC_FORMATS);
                                }
                            });
                }
            }
        }
        List<TsaQuestion> hamSoTf = hamSo.stream().filter(q -> q.type() == TRUE_FALSE).toList();
        assertThat(hamSoTf).hasSize(3);
        assertThat(hamSoTf).extracting(TsaQuestion::grade).containsExactlyInAnyOrder("G10", "G11", "G12");
        assertThat(countValidHamSoPapers(hamSo, 25)).isGreaterThan(20);
    }

    @Test
    void subjectsAreScheduledHeaviestFirst() throws Exception {
        Map<String, PublishedQuestionPoolBuilder.SubjectWork> bySubject = new LinkedHashMap<>();
        for (PoolSpec spec : PublishedQuestionPool.SPECS) {
            addSubjectChunks(bySubject, spec.subject, spec.count);
        }
        int chemCount = readJson(PublishedExamSetDefinition.RESOURCE).path("hscaChemistry").path("answers").size();
        addSubjectChunks(bySubject, "HOA", chemCount);
        Map<String, Integer> tsaCounts = new LinkedHashMap<>();
        for (TsaQuestion q : TsaQuestionPool.all()) {
            tsaCounts.merge(q.subject(), 1, Integer::sum);
        }
        tsaCounts.forEach((subject, count) -> addSubjectChunks(bySubject, subject, count));

        List<PublishedQuestionPoolBuilder.SubjectWork> ordered = PublishedQuestionPoolBuilder.orderByWorkload(
                bySubject.values());
        assertThat(ordered).extracting(w -> w.subject)
                .containsExactly("TOAN", "ANH", "HOA", "VAN", "VIETNAMESE", "SCIENTIFIC_THINKING",
                        "INFORMATICS", "LY", "SINH");
        assertThat(ordered).extracting(w -> w.questions)
                .containsExactly(373, 207, 94, 92, 70, 34, 10, 9, 9);
    }

    private static void addSubjectChunks(
            Map<String, PublishedQuestionPoolBuilder.SubjectWork> bySubject, String subject, int count) {
        Runnable noop = () -> { };
        var work = bySubject.computeIfAbsent(subject, PublishedQuestionPoolBuilder.SubjectWork::new);
        for (int from = 0; from < count; from += 20) {
            work.add(Math.min(20, count - from), noop);
        }
    }

    @Test
    void readingSetsSupportThreeDisjointAttemptsAcrossBothExams() throws Exception {
        JsonNode appendixB = readJson("tsa/appendix-b.json");
        JsonNode positions = readJson("tsa/reading-positions.json").path("positions");
        assertThat(positions).hasSize(10);
        Set<String> childBranches = new LinkedHashSet<>();
        appendixB.path("readingSourceChildren").forEach(n -> childBranches.add(n.path("code").asText()));
        assertThat(childBranches).containsExactlyInAnyOrder("VAN12-13283", "VAN12-13284", "VAN12-13285");

        List<TsaQuestion> readingSets = TsaQuestionPool.all().stream()
                .filter(q -> "VAN".equals(q.subject()) && q.type() == QUESTION_SET)
                .toList();
        assertThat(readingSets).hasSizeGreaterThanOrEqualTo(6);
        Set<String> coveredBranches = new HashSet<>();
        for (TsaQuestion set : readingSets) {
            assertThat(childBranches).contains(set.knowledgeCode());
            coveredBranches.add(set.knowledgeCode());
            assertThat(set.children()).hasSize(10);
            for (int i = 0; i < 10; i++) {
                JsonNode pos = positions.get(i);
                TsaChild child = set.children().get(i);
                assertThat(child.type()).isEqualTo(QuestionType.valueOf(pos.path("answerType").asText()));
                assertThat(child.level()).isEqualTo(pos.path("difficulty").asText());
                assertThat(child.knowledgeCode()).isEqualTo(set.knowledgeCode());
            }
        }
        assertThat(coveredBranches).containsAll(childBranches);
    }

    @Test
    void scienceBundlesMatchAppendixBAndChemistryMixedQuotas() throws Exception {
        JsonNode rows = readJson("tsa/appendix-b.json").path("rows");

        Map<String, List<TsaQuestion>> setsBySubject = new LinkedHashMap<>();
        for (TsaQuestion q : TsaQuestionPool.all()) {
            if (List.of("LY", "HOA", "SINH").contains(q.subject())) {
                setsBySubject.computeIfAbsent(q.subject(), ignored -> new ArrayList<>()).add(q);
                assertThat(q.type()).isEqualTo(QUESTION_SET);
                assertThat(q.children()).hasSizeBetween(4, 5);
                long numericCount = q.children().stream()
                        .filter(c -> c.type() == SHORT_ANSWER && c.answerFormat() != null
                                && NUMERIC_FORMATS.contains(c.answerFormat()))
                        .count();
                assertThat(numericCount).as("numeric SA in %s", q.code()).isGreaterThanOrEqualTo(1);
                // BA 5: a SOURCE rule counts a set only when all its children carry one code of the rule.
                assertThat(q.children()).as("children of %s share the set code", q.code())
                        .allSatisfy(child -> assertThat(child.knowledgeCode()).isEqualTo(q.knowledgeCode()));
                assertThat(subjectMapids(rows, q.subject())).as("code of %s", q.code()).contains(q.knowledgeCode());
            }
        }

        for (String subject : List.of("HOA", "SINH")) {
            assertThat(setsBySubject.get(subject))
                    .as("%s includes cross-grade cluster", subject)
                    .anySatisfy(q -> assertThat(q.children().stream().map(TsaChild::grade).distinct().count())
                            .isGreaterThan(1));
        }

        assertSubjectHasBundles(setsBySubject.get("LY"), 3, rows, "LY");
        assertSubjectHasBundles(setsBySubject.get("SINH"), 3, rows, "SINH");
        assertSubjectHasBundles(setsBySubject.get("HOA"), 6, rows, "HOA");

        List<TsaQuestion> hoaSets = setsBySubject.get("HOA");
        assertThat(hoaSets.stream().flatMap(s -> s.children().stream())
                .filter(c -> c.type() == SHORT_ANSWER && c.answerFormat() == TEXT)).isNotEmpty();
        assertThat(hoaSets.stream().flatMap(s -> s.children().stream())
                .filter(c -> c.type() == SHORT_ANSWER && c.answerFormat() == null)).isNotEmpty();

        List<List<TsaQuestion>> validHoaTriples = findMatchingTriples(hoaSets, rows, "HOA");
        assertThat(validHoaTriples).isNotEmpty();
        assertThat(validHoaTriples).anySatisfy(triple -> {
            assertThat(countType(triple, SINGLE_CHOICE)).isEqualTo(7);
            assertThat(countNumericSa(triple)).isGreaterThanOrEqualTo(2);
            assertThat(triple.stream().flatMap(s -> s.children().stream())
                    .anyMatch(c -> c.type() != SINGLE_CHOICE && !(c.type() == SHORT_ANSWER
                            && c.answerFormat() != null && NUMERIC_FORMATS.contains(c.answerFormat()))))
                    .isTrue();
        });
        assertThat(validHoaTriples).anySatisfy(triple -> {
            assertThat(countType(triple, SINGLE_CHOICE)).isEqualTo(5);
            assertThat(countType(triple, TRUE_FALSE)).isEqualTo(4);
            assertThat(countNumericSa(triple)).isGreaterThanOrEqualTo(2);
        });
        assertThat(validHoaTriples).anySatisfy(triple -> {
            assertThat(countType(triple, SINGLE_CHOICE)).isEqualTo(4);
            assertThat(countType(triple, TRUE_FALSE)).isEqualTo(5);
            assertThat(countNumericSa(triple)).isGreaterThanOrEqualTo(2);
        });
        assertThat(validHoaTriples).anySatisfy(triple -> {
            assertThat(countType(triple, SINGLE_CHOICE)).isEqualTo(10);
            assertThat(countNumericSa(triple)).isGreaterThanOrEqualTo(1);
        });
    }

    @Test
    void standaloneMathTrueFalseQuestionsHaveFourStatementsAndSetsKeepThreeAndFour() {
        List<TsaQuestion> all = TsaQuestionPool.all();
        Map<String, UUID> knowledgeByCode = dummyKnowledgeIds(all);
        List<TsaQuestion> mathTrueFalse = all.stream()
                .filter(q -> "TOAN".equals(q.subject()) && q.type() == TRUE_FALSE)
                .toList();
        assertThat(mathTrueFalse).isNotEmpty();
        assertThat(mathTrueFalse).allSatisfy(q -> {
            assertThat(q.trueFalseStatements()).as(q.code()).isEqualTo(4);
            QuestionBody body = TsaQuestionPool.toRequest(q, knowledgeByCode).body();
            assertThat(body).isInstanceOf(QuestionBody.TrueFalseBody.class);
            assertThat(((QuestionBody.TrueFalseBody) body).statements()).as(q.code()).hasSize(4);
        });

        Set<Integer> clusterTrueFalseCounts = new HashSet<>();
        for (TsaQuestion q : all) {
            if (q.type() == QUESTION_SET) {
                for (TsaChild child : q.children()) {
                    if (child.type() == TRUE_FALSE) {
                        clusterTrueFalseCounts.add(child.trueFalseStatements());
                    }
                }
            }
        }
        assertThat(clusterTrueFalseCounts).containsExactlyInAnyOrder(3, 4);
    }

    @Test
    void knowledgeSeederCoversAllRequiredMapidNodesWithUniqueIdsAndSubjectRefs() throws Exception {
        String catalogSql = readText("db/devdata/R__seed_catalog_dev_data.sql");
        Set<String> allNodes = new HashSet<>(extractCatalogCodes(catalogSql));

        Set<UUID> seenIds = new HashSet<>();
        Set<String> rootCodes = new HashSet<>();
        Set<String> validSubjects = Set.of("TOAN", "VAN", "LY", "HOA", "SINH");
        for (TsaKnowledgeSeeder.RootNode root : TsaKnowledgeSeeder.roots()) {
            assertThat(seenIds.add(root.id())).as("duplicate root id %s", root.id()).isTrue();
            String normCode = root.code().toLowerCase(Locale.ROOT);
            assertThat(allNodes.add(normCode)).as("duplicate root code %s", root.code()).isTrue();
            assertThat(rootCodes.add(normCode)).isTrue();
            assertThat(validSubjects).as("subject for %s", root.code()).contains(root.subjectCode());
            assertThat(root.nameVi()).isNotBlank();
            assertThat(root.nameEn()).isNotBlank();
        }
        for (TsaKnowledgeSeeder.ChildNode child : TsaKnowledgeSeeder.children()) {
            assertThat(seenIds.add(child.id())).as("duplicate child id %s", child.id()).isTrue();
            String normCode = child.code().toLowerCase(Locale.ROOT);
            assertThat(allNodes.add(normCode)).as("duplicate child code %s", child.code()).isTrue();
            assertThat(rootCodes).as("parent for %s", child.code())
                    .contains(child.parentCode().toLowerCase(Locale.ROOT));
            assertThat(child.nameVi()).isNotBlank();
            assertThat(child.nameEn()).isNotBlank();
        }

        Set<String> required = new LinkedHashSet<>();
        required.add("DS-TSA-HAM-SO");
        required.add(readJson("tsa/appendix-b.json").path("readingSource").asText());
        readJson("tsa/appendix-b.json").path("readingSourceChildren")
                .forEach(c -> required.add(c.path("code").asText()));
        readJson("tsa/appendix-a.json").path("positions")
                .forEach(p -> p.path("mapid").forEach(m -> required.add(m.asText())));
        readJson("tsa/appendix-b.json").path("rows")
                .forEach(r -> r.path("mapid").forEach(m -> required.add(m.asText())));
        for (TsaQuestion q : TsaQuestionPool.all()) {
            required.add(q.knowledgeCode());
            q.children().forEach(c -> required.add(c.knowledgeCode()));
        }
        for (String code : required) {
            assertThat(allNodes).as("MAPID code %s in catalog/TSA seeds", code)
                    .contains(code.toLowerCase(Locale.ROOT));
        }
    }

    @Test
    void publishedExamSetJsonContainsTsaContractAndThreeExams() throws Exception {
        JsonNode root = readJson(PublishedExamSetDefinition.RESOURCE);
        JsonNode tsa = root.path("tsa");
        assertThat(tsa.path("fullExam").asText()).isEqualTo("DS-TSA-FULL");
        assertThat(tsa.path("readingExam").asText()).isEqualTo("DS-TSA-PART-READING");
        assertThat(tsa.path("hoaExam").asText()).isEqualTo("DS-TSA-SUBJECT-HOA");
        assertThat(tsa.path("functionBranch").asText()).isEqualTo("DS-TSA-HAM-SO");
        assertThat(tsa.path("questionPrefix").asText()).isEqualTo("DS-Q-TSA-");

        PublishedExamSetDefinition def = PublishedExamSetDefinition.load(MAPPER);
        Map<String, PublishedExamSetDefinition.Exam> byCode = new HashMap<>();
        def.exams().forEach(e -> byCode.put(e.code(), e));

        for (String code : List.of("DS-TSA-FULL", "DS-TSA-PART-READING", "DS-TSA-SUBJECT-HOA")) {
            PublishedExamSetDefinition.Exam exam = byCode.get(code);
            assertThat(exam).as(code).isNotNull();
            assertThat(exam.kind()).isEqualTo("TSA");
            assertThat(exam.size()).isEqualTo("FULL");
            assertThat(exam.purpose()).isEqualTo("MAIN");
            assertThat(exam.miniCode()).isNull();
            assertThat(exam.listing().priceVnd()).isGreaterThanOrEqualTo(10_000L);
            assertThat(exam.listing().attemptsGranted()).isEqualTo(3);
        }
        assertThat(byCode.get("DS-TSA-FULL").scope()).isEqualTo("FULL");
        assertThat(byCode.get("DS-TSA-FULL").template()).isEqualTo("TSA_FULL");
        assertThat(byCode.get("DS-TSA-PART-READING").scope()).isEqualTo("PART");
        assertThat(byCode.get("DS-TSA-PART-READING").partCode()).isEqualTo("READING");
        assertThat(byCode.get("DS-TSA-PART-READING").template()).isEqualTo("TSA_PART_READING");
        assertThat(byCode.get("DS-TSA-SUBJECT-HOA").scope()).isEqualTo("SUBJECT");
        assertThat(byCode.get("DS-TSA-SUBJECT-HOA").subjectCode()).isEqualTo("HOA");
        assertThat(byCode.get("DS-TSA-SUBJECT-HOA").template()).isEqualTo("TSA_SUBJECT_HOA");
        assertThat(byCode.get("DS-TSA-SUBJECT-HOA").durationMinutes()).isPositive();
    }

    private static void assertSubjectHasBundles(
            List<TsaQuestion> sets, int bundleCount, JsonNode rows, String subject) {
        int groupSize = 3;
        assertThat(sets).hasSize(bundleCount * groupSize);
        for (int b = 0; b < bundleCount; b++) {
            List<TsaQuestion> triple = sets.subList(b * groupSize, (b + 1) * groupSize);
            assertThat(matchesAppendixBRows(triple, rows, subject))
                    .as("%s bundle #%d matches Appendix B rows", subject, b)
                    .isTrue();
        }
    }

    private static List<List<TsaQuestion>> findMatchingTriples(
            List<TsaQuestion> sets, JsonNode rows, String subject) {
        List<List<TsaQuestion>> slotSets = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (int i = 0; i < sets.size(); i++) {
            slotSets.get(i % 3).add(sets.get(i));
        }
        List<List<TsaQuestion>> result = new ArrayList<>();
        for (TsaQuestion a : slotSets.get(0)) {
            for (TsaQuestion b : slotSets.get(1)) {
                for (TsaQuestion c : slotSets.get(2)) {
                    List<TsaQuestion> triple = List.of(a, b, c);
                    if (matchesAppendixBRows(triple, rows, subject)) {
                        result.add(triple);
                    }
                }
            }
        }
        return result;
    }

    private static Set<String> subjectMapids(JsonNode rows, String subject) {
        Set<String> mapids = new HashSet<>();
        for (JsonNode row : rows) {
            if (subject.equals(row.path("subject").asText())) {
                row.path("mapid").forEach(m -> mapids.add(m.asText()));
            }
        }
        return mapids;
    }

    /** The children of a bundle fill the grade × level counts of the subject's Appendix B rows. */
    private static boolean matchesAppendixBRows(List<TsaQuestion> triple, JsonNode rows, String subject) {
        List<TsaChild> children = triple.stream().flatMap(s -> s.children().stream()).toList();
        List<List<String>> expectedSlots = new ArrayList<>();
        for (JsonNode row : rows) {
            if (!subject.equals(row.path("subject").asText())) {
                continue;
            }
            String grade = "G" + row.path("grade").asInt();
            for (String level : List.of("NB", "TH", "VD")) {
                int count = row.path(level).asInt(0);
                for (int k = 0; k < count; k++) {
                    expectedSlots.add(List.of(grade, level));
                }
            }
        }
        if (children.size() != expectedSlots.size()) {
            return false;
        }
        boolean[] used = new boolean[children.size()];
        return matchSlot(children, expectedSlots, 0, used);
    }

    private static boolean matchSlot(
            List<TsaChild> children, List<List<String>> slots, int idx, boolean[] used) {
        if (idx == slots.size()) {
            return true;
        }
        List<String> slot = slots.get(idx);
        for (int i = 0; i < children.size(); i++) {
            if (used[i]) {
                continue;
            }
            TsaChild c = children.get(i);
            if (c.grade().equals(slot.get(0)) && c.level().equals(slot.get(1))) {
                used[i] = true;
                if (matchSlot(children, slots, idx + 1, used)) {
                    return true;
                }
                used[i] = false;
            }
        }
        return false;
    }

    private static int countValidHamSoPapers(List<TsaQuestion> pool, int stopAfter) {
        return backtrackHamSo(pool, 0, 0, 2, 3, 5, 1, 4, 4, 1, 6, 3, 1, stopAfter);
    }

    private static int backtrackHamSo(
            List<TsaQuestion> pool, int idx, int picked,
            int g10, int g11, int g12,
            int nb, int th, int vd, int vdc,
            int sc, int sa, int tf,
            int stopAfter) {
        if (picked == 10) {
            return (g10 | g11 | g12 | nb | th | vd | vdc | sc | sa | tf) == 0 ? 1 : 0;
        }
        if (idx == pool.size() || pool.size() - idx < 10 - picked) {
            return 0;
        }
        int found = 0;
        TsaQuestion q = pool.get(idx);
        int ng10 = g10 - ("G10".equals(q.grade()) ? 1 : 0);
        int ng11 = g11 - ("G11".equals(q.grade()) ? 1 : 0);
        int ng12 = g12 - ("G12".equals(q.grade()) ? 1 : 0);
        int nnb = nb - ("NB".equals(q.level()) ? 1 : 0);
        int nth = th - ("TH".equals(q.level()) ? 1 : 0);
        int nvd = vd - ("VD".equals(q.level()) ? 1 : 0);
        int nvdc = vdc - ("VDC".equals(q.level()) ? 1 : 0);
        int nsc = sc - (q.type() == SINGLE_CHOICE ? 1 : 0);
        int nsa = sa - (q.type() == SHORT_ANSWER ? 1 : 0);
        int ntf = tf - (q.type() == TRUE_FALSE ? 1 : 0);
        if (ng10 >= 0 && ng11 >= 0 && ng12 >= 0 && nnb >= 0 && nth >= 0 && nvd >= 0 && nvdc >= 0
                && nsc >= 0 && nsa >= 0 && ntf >= 0) {
            found += backtrackHamSo(pool, idx + 1, picked + 1, ng10, ng11, ng12, nnb, nth, nvd, nvdc,
                    nsc, nsa, ntf, stopAfter);
        }
        if (found < stopAfter) {
            found += backtrackHamSo(pool, idx + 1, picked, g10, g11, g12, nb, th, vd, vdc,
                    sc, sa, tf, stopAfter - found);
        }
        return found;
    }

    private static long countType(List<TsaQuestion> triple, QuestionType type) {
        return triple.stream().flatMap(s -> s.children().stream()).filter(c -> c.type() == type).count();
    }

    private static long countNumericSa(List<TsaQuestion> triple) {
        return triple.stream().flatMap(s -> s.children().stream())
                .filter(c -> c.type() == SHORT_ANSWER && c.answerFormat() != null
                        && NUMERIC_FORMATS.contains(c.answerFormat()))
                .count();
    }

    private static void assertValidUnitShape(String code, QuestionType type, int tfStatements, QuestionBody body) {
        if (type == TRUE_FALSE) {
            assertThat(tfStatements).as(code).isIn(3, 4);
        }
        if (body instanceof QuestionBody.SingleChoiceBody sc) {
            assertThat(sc.options()).as(code).hasSize(4);
        }
    }

    private static String normalizeRoot(String code) {
        int dash = code.indexOf('-');
        return code.startsWith("TOAN12-") ? code.toLowerCase(Locale.ROOT)
                : (dash > 0 ? code.substring(0, dash) : code).toLowerCase(Locale.ROOT);
    }

    private static Map<String, UUID> dummyKnowledgeIds(List<TsaQuestion> all) {
        Map<String, UUID> map = new HashMap<>();
        int seq = 1;
        for (TsaQuestion q : all) {
            map.computeIfAbsent(q.knowledgeCode().toLowerCase(Locale.ROOT),
                    k -> new UUID(0L, map.size() + seq));
            for (TsaChild c : q.children()) {
                map.computeIfAbsent(c.knowledgeCode().toLowerCase(Locale.ROOT),
                        k -> new UUID(0L, map.size() + seq));
            }
        }
        return map;
    }

    private static Set<String> extractCatalogCodes(String sql) {
        Set<String> codes = new HashSet<>();
        Matcher m = Pattern.compile("'00000000-0000-7000-8100-000000000009'\\s*,\\s*'([^']+)'").matcher(sql);
        while (m.find()) {
            codes.add(m.group(1).toLowerCase(Locale.ROOT));
        }
        Matcher m2 = Pattern.compile("'(0D[123]-[0-9](?:-[0-9])?)'").matcher(sql);
        while (m2.find()) {
            codes.add(m2.group(1).toLowerCase(Locale.ROOT));
        }
        return codes;
    }

    private static JsonNode readJson(String classpath) throws IOException {
        try (InputStream in = new ClassPathResource(classpath).getInputStream()) {
            return MAPPER.readTree(in);
        }
    }

    private static String readText(String classpath) throws IOException {
        try (InputStream in = new ClassPathResource(classpath).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
