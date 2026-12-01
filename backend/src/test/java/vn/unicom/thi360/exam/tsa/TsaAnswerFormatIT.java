package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewItem;
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewResult;
import vn.unicom.thi360.exam.api.ExamPreviewController.PreviewTarget;
import vn.unicom.thi360.exam.application.ExamCheckScope;
import vn.unicom.thi360.exam.application.ExamCheckSnapshotReader;
import vn.unicom.thi360.exam.application.ExamChecker;
import vn.unicom.thi360.exam.application.ExamPreviewService;
import vn.unicom.thi360.exam.application.SolverInputBuilder;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidComparator;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.solver.AnswerTerm;
import vn.unicom.thi360.exam.domain.solver.CountingUnit;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.GroupWitness;
import vn.unicom.thi360.exam.domain.solver.PaperSolver;
import vn.unicom.thi360.exam.domain.solver.PathCandidate;
import vn.unicom.thi360.exam.domain.solver.QuestionPick;
import vn.unicom.thi360.exam.domain.solver.SolveMode;
import vn.unicom.thi360.exam.domain.solver.SolveOutcome;
import vn.unicom.thi360.exam.domain.solver.SolvePart;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;
import vn.unicom.thi360.exam.domain.solver.SubjectWitness;
import vn.unicom.thi360.exam.spi.PaperGenerationException;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaAnswerFormatIT extends AbstractIntegrationTest {
    private static final Set<String> NUMERIC_FORMAT_NAMES = Set.of("INTEGER", "DECIMAL", "FRACTION");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private SolverInputBuilder builder;
    @Autowired private ExamChecker checker;
    @Autowired private ExamCheckSnapshotReader snapshots;
    @Autowired private ExamPreviewService previewService;
    @Autowired private PaperSolverPort paperPort;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaAnswerFormatIT");
    }

    @Test
    void chemistryNumericAnswerQuotaCountsOnlyNumericChildFormat() throws Exception {
        UUID hoaNode = fixture.knowledgeRoot("HOA_AC24", "Hóa học AC-24");
        ExamSection hoaSection = TsaStructureFixtures.scienceSection(
                "tsa-hoa", "HOA", 13,
                TsaStructureFixtures.scienceDefaultAnswerQuotas(),
                MapidMode.MATRIX,
                List.of(new MapidRule("src-hoa", MapidRuleType.SOURCE, null, List.of(hoaNode), null, null, null)),
                List.of());
        List<ExamPart> parts = List.of(TsaStructureFixtures.partOf("p-hoa", 1, "Hóa học", 20, hoaSection));
        ExamStructureDocument doc = new ExamStructureDocument(parts);

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 20, BigDecimal.valueOf(13));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        examId, structureRevision(examId), parts)
                .andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1);

        var setUnformatted = insertScienceSet(hoaNode, 4, true, null);
        var setText = insertScienceSet(hoaNode, 4, true, AnswerFormat.TEXT);
        var setFiller = insertScienceSet(hoaNode, 5, false, null);
        entityManager.clear();

        UUID tsaKindId = fixture.kindId("TSA");
        PaperSolver solver = new PaperSolver();

        // Case (a): 0 numeric SHORT_ANSWER -> must reject even with unformatted & TEXT short-answer sets
        SolverInputBuilder.SolverInput inputA = builder.build(tsaKindId, doc);
        assertThat(solver.solveAll(inputA.parts(), inputA.candidates(), SolveMode.check()).status())
                .as("0 câu trả lời ngắn dạng số không được thỏa chỉ tiêu tối thiểu dạng số")
                .isEqualTo(SolveStatus.INVALID);
        assertThatThrownBy(() -> paperPort.generate(examId, 1, List.of("p-hoa"), List.of(), 42L, Set.of()))
                .isInstanceOf(PaperGenerationException.class)
                .extracting(e -> ((PaperGenerationException) e).reason())
                .isEqualTo(PaperGenerationException.Reason.GENERATION_FAILED);

        // Case (b): add 1 DECIMAL set (keeping unformatted SHORT_ANSWER set) -> numeric count == 1
        fixture.retireQuestions(List.of(setText.id()));
        var setDecimal = insertScienceSet(hoaNode, 4, true, AnswerFormat.DECIMAL);
        entityManager.clear();

        SolverInputBuilder.SolverInput inputB = builder.build(tsaKindId, doc);
        assertThat(shortAnswerFormats(inputB)).containsExactlyInAnyOrder("DECIMAL", null);

        SolveOutcome outcomeB = solver.solveAll(inputB.parts(), inputB.candidates(), SolveMode.check());
        assertThat(outcomeB.status()).isEqualTo(SolveStatus.VALID);
        assertThat(countNumericUnitsInWitness(outcomeB, inputB)).isEqualTo(1);

        Set<UUID> expectedB = Set.of(setUnformatted.id(), setFiller.id(), setDecimal.id());
        PreviewResult previewB = previewService.generate(examId, new ExamPreviewService.Command(
                "default", 42L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(previewB.status()).isEqualTo("GENERATED");
        assertThat(pickedIdsFromPreview(previewB)).containsExactlyInAnyOrderElementsOf(expectedB);

        GeneratedPaper paperB = paperPort.generate(examId, 1, List.of("p-hoa"), List.of(), 42L, Set.of());
        assertThat(pickedIdsFromPaper(paperB)).containsExactlyInAnyOrderElementsOf(expectedB);

        // Case (c): replace filler set with INTEGER set (still keeping unformatted set) -> numeric count == 2
        fixture.retireQuestions(List.of(setFiller.id()));
        var setInteger = insertScienceSet(hoaNode, 5, true, AnswerFormat.INTEGER);
        entityManager.clear();

        SolverInputBuilder.SolverInput inputC = builder.build(tsaKindId, doc);
        SolveOutcome outcomeC = solver.solveAll(inputC.parts(), inputC.candidates(), SolveMode.check());
        assertThat(outcomeC.status()).isEqualTo(SolveStatus.VALID);
        assertThat(countNumericUnitsInWitness(outcomeC, inputC)).isEqualTo(2);

        Set<UUID> expectedC = Set.of(setUnformatted.id(), setDecimal.id(), setInteger.id());
        GeneratedPaper paperC = paperPort.generate(examId, 1, List.of("p-hoa"), List.of(), 42L, Set.of());
        assertThat(pickedIdsFromPaper(paperC)).containsExactlyInAnyOrderElementsOf(expectedC);
    }

    @Test
    void questionWithTwoMapidsCountsOnceForUnionRule() throws Exception {
        UUID n2D1 = fixture.knowledgeRoot("2D1_AC32", "Hàm số AC-32");
        UUID n2D4 = fixture.knowledgeRoot("2D4_AC32", "Mũ và logarit AC-32");
        UUID nOther = fixture.knowledgeRoot("OTHER_AC32", "Kiến thức khác AC-32");

        ExamSection mathSection = TsaStructureFixtures.mathSection(
                "tsa-toan", 2, null,
                new AnswerQuotas(MatrixUnit.COUNT,
                        List.of(new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(2)))),
                MapidMode.MATRIX,
                List.of(
                        new MapidRule("src-toan", MapidRuleType.SOURCE, null,
                                List.of(n2D1, n2D4, nOther), null, null, null),
                        new MapidRule("cnt-union", MapidRuleType.COUNT, null,
                                List.of(n2D1, n2D4), MapidComparator.EXACT, 1, null)),
                SectionLayout.CUSTOM,
                List.of(TsaStructureFixtures.singleBlock("toan-sc", "Trắc nghiệm", QuestionType.SINGLE_CHOICE, 2)));
        List<ExamPart> parts = List.of(TsaStructureFixtures.partOf("p-toan", 1, "Tư duy Toán học", 30, mathSection));

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 30, BigDecimal.valueOf(2));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        examId, structureRevision(examId), parts)
                .andExpect(status().isOk());
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1);

        var qDual = fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4)
                .knowledge(n2D1, n2D4).insert();
        var qOther = fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4)
                .knowledge(nOther).insert();
        entityManager.clear();

        Set<UUID> expected = Set.of(qDual.id(), qOther.id());
        var evaluation = checker.check(snapshots.read(examId), Instant.now().plusSeconds(30),
                Duration.ofSeconds(30), ExamCheckScope.from(null, null, null));
        assertThat(evaluation.units()).isNotEmpty();
        assertThat(evaluation.units().getFirst().witness().path("status").asText()).isEqualTo("VALID");
        assertThat(postCheck(examId).path("paths").get(0).path("result").asText()).isEqualTo("VALID");

        PreviewResult preview = previewService.generate(examId, new ExamPreviewService.Command(
                "default", 15L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(preview.status()).isEqualTo("GENERATED");
        assertThat(pickedIdsFromPreview(preview)).containsExactlyInAnyOrderElementsOf(expected);

        GeneratedPaper paper = paperPort.generate(examId, 1, List.of("p-toan"), List.of(), 15L, Set.of());
        assertThat(pickedIdsFromPaper(paper)).containsExactlyInAnyOrderElementsOf(expected);

        // Negative control: 2 dual-tagged questions cannot satisfy EXACT 1 union rule
        fixture.retireQuestions(List.of(qOther.id()));
        fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4).knowledge(n2D1, n2D4).insert();
        entityManager.clear();

        assertThat(postCheck(examId).path("paths").get(0).path("result").asText()).isEqualTo("INVALID");
        PreviewResult failedPreview = previewService.generate(examId, new ExamPreviewService.Command(
                "default", 15L, null, null, new PreviewTarget("EXAM", null, null, null, null), null, null));
        assertThat(failedPreview.status()).isEqualTo("FAILED");
        assertThatThrownBy(() -> paperPort.generate(examId, 1, List.of("p-toan"), List.of(), 15L, Set.of()))
                .isInstanceOf(PaperGenerationException.class)
                .extracting(e -> ((PaperGenerationException) e).reason())
                .isEqualTo(PaperGenerationException.Reason.GENERATION_FAILED);
    }

    private TsaSourceFixture.InsertedSet insertScienceSet(UUID node, int childCount,
            boolean includeShortAnswer, AnswerFormat shortFormat) {
        TsaSourceFixture.SetBuilder set = fixture.set("HOA").knowledge(node);
        if (includeShortAnswer) {
            set.addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(shortFormat).knowledge(node));
        } else {
            set.addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).knowledge(node));
        }
        set.addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).knowledge(node));
        set.addChild(c -> c.type(QuestionType.MATCHING).matching(3, 3).knowledge(node));
        for (int i = 3; i < childCount; i++) {
            set.addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).knowledge(node));
        }
        return set.insert();
    }

    private static List<String> shortAnswerFormats(SolverInputBuilder.SolverInput input) {
        GroupQuota group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        return input.candidates().candidatesFor(group).stream()
                .flatMap(c -> c.units().stream())
                .filter(u -> "SHORT_ANSWER".equals(u.quotaAnswerType()))
                .map(CountingUnit::answerFormat)
                .toList();
    }

    private static int countNumericUnitsInWitness(SolveOutcome outcome, SolverInputBuilder.SolverInput input) {
        GroupQuota group = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().getFirst();
        Map<String, PathCandidate> byQuestionId = new LinkedHashMap<>();
        for (PathCandidate c : input.candidates().candidatesFor(group)) {
            byQuestionId.put(c.questionId(), c);
        }
        int count = 0;
        for (SubjectWitness sw : outcome.results().getFirst().witness()) {
            for (GroupWitness gw : sw.groups()) {
                for (QuestionPick pick : gw.picks()) {
                    PathCandidate picked = byQuestionId.get(pick.questionId());
                    for (CountingUnit unit : picked.units()) {
                        if (AnswerTerm.matches("SHORT_ANSWER", NUMERIC_FORMAT_NAMES,
                                unit.quotaAnswerType(), unit.answerFormat())) {
                            count++;
                        }
                    }
                }
            }
        }
        return count;
    }

    private long structureRevision(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private JsonNode postCheck(UUID examId) throws Exception {
        String raw = mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(raw);
    }

    private static Set<UUID> pickedIdsFromPreview(PreviewResult preview) {
        Set<UUID> ids = new LinkedHashSet<>();
        preview.paper().parts().forEach(part -> part.blocks().forEach(block -> {
            for (PreviewItem item : block.items()) {
                if ("SET".equals(item.kind())) {
                    ids.add(UUID.fromString(item.setId()));
                } else if (item.question() != null) {
                    ids.add(UUID.fromString(item.question().questionId()));
                }
            }
        }));
        return ids;
    }

    private static Set<UUID> pickedIdsFromPaper(GeneratedPaper paper) {
        Set<UUID> ids = new LinkedHashSet<>();
        paper.parts().forEach(part -> part.sections().forEach(section -> section.groups()
                .forEach(group -> group.questions().forEach(q -> ids.add(q.questionId())))));
        return ids;
    }
}
