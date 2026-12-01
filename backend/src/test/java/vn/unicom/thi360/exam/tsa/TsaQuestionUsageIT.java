package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.ExamBlockRefProjector;
import vn.unicom.thi360.exam.application.SolverInputBuilder;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.ExamBlockRef;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.UnresolvedNode;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.PathCandidate;
import vn.unicom.thi360.exam.domain.solver.SolvePart;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.questionbank.spi.QuestionUsageProvider;

@Transactional
class TsaQuestionUsageIT extends AbstractIntegrationTest {
    private static final List<String> NINE_LEGACY_KINDS = List.of(
            "BCA", "HSA", "HSCA", "QDA", "SP2E", "SPT", "THPTQG", "VACT", "VSAT");
    private static final String GOLDEN_CLASSPATH = "exam/tsa/nine-kinds-block-refs-golden.json";
    private static final Path GOLDEN_SOURCE_PATH = Path.of("src/test/resources", GOLDEN_CLASSPATH);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private QuestionUsageProvider usageProvider;
    @Autowired private SolverInputBuilder builder;
    @Autowired private ExamBlockRefProjector projector;

    private TsaSourceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new TsaSourceFixture(jdbc, mapper, "TsaQuestionUsageIT");
    }

    @Test
    void tsaReverseLookupMatchesGenerationForMixedQuotaFreeTypeForbiddenTypeAndUnresolvedSource() throws Exception {
        UUID tsaKindId = fixture.kindId("TSA");

        // Exam 1: HOA 13 questions with open single-question block + mixed PERCENT quotas (EXACT + AT_LEAST numeric)
        UUID hoaNode = fixture.knowledgeRoot("HOA_AC12", "Hóa học AC-12");
        AnswerQuotas hoaQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50),
                        AnswerQuotaOperator.EXACT, Set.of()),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(10),
                        AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));
        QuestionBlock openBlock = new QuestionBlock(
                "hoa-open", "Câu mở", null, 5, null, null, null, null, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null);
        QuestionBlock setBlock = TsaStructureFixtures.scienceRangedSetBlock("hoa-set", "Khoa học chùm", 8);
        ExamSection hoaSection = new ExamSection(
                "tsa-hoa", "HOA", 13, null, hoaQuotas, null, null, List.of(openBlock, setBlock), List.of(), null,
                MapidMode.MATRIX,
                List.of(new MapidRule("src-hoa", MapidRuleType.SOURCE, null, List.of(hoaNode), null, null, null)));
        List<ExamPart> parts1 = List.of(TsaStructureFixtures.partOf("p-hoa", 1, "Hóa học", 20, hoaSection));

        UUID exam1Id = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 20, BigDecimal.valueOf(13));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        exam1Id, structureRevision(exam1Id), parts1)
                .andExpect(status().isOk());
        entityManager.clear();

        var sc4Valid = fixture.single("HOA").type(QuestionType.SINGLE_CHOICE).options(4)
                .points(BigDecimal.ONE).knowledge(hoaNode).insert();
        var saDecimal = fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                .points(BigDecimal.ONE).knowledge(hoaNode).insert();
        var tf4FreeType = fixture.single("HOA").type(QuestionType.TRUE_FALSE).statements(4)
                .points(BigDecimal.ONE).knowledge(hoaNode).insert();
        var sc3Invalid = fixture.single("HOA").type(QuestionType.SINGLE_CHOICE).options(3)
                .points(BigDecimal.ONE).knowledge(hoaNode).insert();
        var essayForbidden = fixture.single("HOA").type(QuestionType.ESSAY)
                .points(BigDecimal.ONE).knowledge(hoaNode).insert();
        var mcForbidden = fixture.single("HOA").type(QuestionType.MULTIPLE_CHOICE).options(4)
                .points(BigDecimal.ONE).knowledge(hoaNode).insert();
        entityManager.clear();

        Set<UUID> genOpenCandidates = candidateIds(builder.build(tsaKindId, new ExamStructureDocument(parts1)),
                "hoa-open");
        List<UsageCase> cases = List.of(
                new UsageCase("sc4Valid", sc4Valid.id(), true),
                new UsageCase("saDecimal", saDecimal.id(), true),
                new UsageCase("tf4FreeType", tf4FreeType.id(), true),
                new UsageCase("sc3Invalid", sc3Invalid.id(), false),
                new UsageCase("essayForbidden", essayForbidden.id(), false),
                new UsageCase("mcForbidden", mcForbidden.id(), false));
        for (UsageCase item : cases) {
            boolean inUsage = hasUsageInExam(item.questionId(), exam1Id);
            boolean inGen = genOpenCandidates.contains(item.questionId());
            assertThat(inUsage).as("tra ngược và sinh đề phải khớp nhau cho %s", item.label()).isEqualTo(inGen);
            assertThat(inUsage).as("kết quả kỳ vọng cho %s", item.label()).isEqualTo(item.expected());
        }

        // Exam 2: TOAN unresolved SOURCE rule (nodeIds=[], unresolved=[2D1]) -> matches nothing
        UUID toanNode = fixture.knowledgeRoot("TOAN_AC12", "Toán AC-12");
        ExamSection toanSection = TsaStructureFixtures.mathSection(
                "tsa-toan", 2, null,
                new AnswerQuotas(MatrixUnit.COUNT,
                        List.of(new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(2)))),
                MapidMode.MATRIX,
                List.of(new MapidRule("src-unresolved", MapidRuleType.SOURCE, null, List.of(), null, null, null,
                        List.of(new UnresolvedNode("2D1", "Hàm số")))),
                SectionLayout.CUSTOM,
                List.of(TsaStructureFixtures.singleBlock("toan-sc", "Toán", QuestionType.SINGLE_CHOICE, 2)));
        List<ExamPart> parts2 = List.of(TsaStructureFixtures.partOf("p-toan", 1, "Tư duy Toán học", 20, toanSection));

        UUID exam2Id = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 20, BigDecimal.valueOf(2));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        exam2Id, structureRevision(exam2Id), parts2)
                .andExpect(status().isOk());
        entityManager.clear();

        var toanSc4 = fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4)
                .points(BigDecimal.ONE).knowledge(toanNode).insert();
        entityManager.clear();

        Set<UUID> genUnresolved = candidateIds(builder.build(tsaKindId, new ExamStructureDocument(parts2)),
                "toan-sc");
        assertThat(genUnresolved).doesNotContain(toanSc4.id());
        assertThat(hasUsageInExam(toanSc4.id(), exam2Id)).isFalse();
    }

    @Test
    void nineKindsBlockRefProjectionMatchesFrameGoldenRowByRow() throws Exception {
        ExamBlockRefProjector.CodeResolver resolver = new ExamBlockRefProjector.CodeResolver(
                code -> deterministicUuid("SUBJECT", code),
                code -> deterministicUuid("COMPETENCY", code),
                code -> deterministicUuid("TAG", code));
        ExamStructureCodec codec = new ExamStructureCodec(mapper);

        Map<String, List<BlockRefSnapshot>> actual = new LinkedHashMap<>();
        for (String kind : NINE_LEGACY_KINDS) {
            JsonNode root = readClasspathJson("baseline/structures/" + kind + ".json");
            UUID examId = UUID.fromString(root.path("examId").asText());
            ObjectNode partsDoc = mapper.createObjectNode();
            partsDoc.set("parts", root.path("parts"));
            List<ExamPart> parts = codec.read(partsDoc).parts();
            List<BlockRefSnapshot> rows = projector.project(examId, parts, resolver).stream()
                    .map(BlockRefSnapshot::from)
                    .toList();
            assertThat(rows).as("dòng ExamBlockRef của kỳ thi %s không được rỗng", kind).isNotEmpty();
            actual.put(kind, rows);
        }

        if (Boolean.getBoolean("tsa.recordBlockRefGolden")) {
            Files.createDirectories(GOLDEN_SOURCE_PATH.getParent());
            String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(actual) + "\n";
            Files.writeString(GOLDEN_SOURCE_PATH, json, StandardCharsets.UTF_8);
        }

        Map<String, List<BlockRefSnapshot>> expected = loadGolden();
        assertThat(actual.keySet()).containsExactlyElementsOf(NINE_LEGACY_KINDS);
        assertThat(expected.keySet()).containsExactlyElementsOf(NINE_LEGACY_KINDS);
        for (String kind : NINE_LEGACY_KINDS) {
            assertThat(actual.get(kind))
                    .as("ExamBlockRef projection của kỳ thi %s phải khớp từng dòng với golden khung 70267e1d", kind)
                    .containsExactlyElementsOf(expected.get(kind));
        }
    }

    private boolean hasUsageInExam(UUID questionId, UUID examId) {
        return usageProvider.examUsagesOf(questionId).stream().anyMatch(ref -> examId.equals(ref.examId()));
    }

    private static Set<UUID> candidateIds(SolverInputBuilder.SolverInput input, String groupId) {
        GroupQuota target = ((SolvePart.Fixed) input.parts().getFirst()).sections().getFirst().groups().stream()
                .filter(g -> groupId.equals(g.groupId()))
                .findFirst()
                .orElseThrow();
        return input.candidates().candidatesFor(target).stream()
                .map(PathCandidate::questionId)
                .map(UUID::fromString)
                .collect(Collectors.toSet());
    }

    private long structureRevision(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private JsonNode readClasspathJson(String path) throws Exception {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return mapper.readTree(in);
        }
    }

    private Map<String, List<BlockRefSnapshot>> loadGolden() throws Exception {
        TypeReference<LinkedHashMap<String, List<BlockRefSnapshot>>> typeRef = new TypeReference<>() {};
        if (Boolean.getBoolean("tsa.recordBlockRefGolden")) {
            return mapper.readValue(Files.readString(GOLDEN_SOURCE_PATH, StandardCharsets.UTF_8), typeRef);
        }
        try (InputStream in = new ClassPathResource(GOLDEN_CLASSPATH).getInputStream()) {
            return mapper.readValue(in, typeRef);
        }
    }

    private static UUID deterministicUuid(String group, String code) {
        return UUID.nameUUIDFromBytes((group + ":" + code).getBytes(StandardCharsets.UTF_8));
    }

    private record UsageCase(String label, UUID questionId, boolean expected) {}

    private record BlockRefSnapshot(
            UUID examId,
            Integer versionNo,
            String blockId,
            String partId,
            String optionCode,
            String sectionId,
            UUID subjectItemId,
            String questionType,
            List<String> answerTypes,
            List<UUID> knowledgeItemIds,
            String knowledgeMode,
            boolean knowledgeInherited,
            List<UUID> tagItemIds,
            List<UUID> competencyItemIds,
            String requiredPoints,
            UUID combinationItemId) {

        static BlockRefSnapshot from(ExamBlockRef ref) {
            return new BlockRefSnapshot(
                    ref.getExamId(),
                    ref.getVersionNo(),
                    ref.getBlockId(),
                    ref.getPartId(),
                    ref.getOptionCode(),
                    ref.getSectionId(),
                    ref.getSubjectItemId(),
                    ref.getQuestionType(),
                    ref.getAnswerTypes(),
                    ref.getKnowledgeItemIds(),
                    ref.getKnowledgeMode(),
                    ref.isKnowledgeInherited(),
                    ref.getTagItemIds(),
                    ref.getCompetencyItemIds(),
                    ref.getRequiredPoints() == null ? null
                            : ref.getRequiredPoints().stripTrailingZeros().toPlainString(),
                    ref.getCombinationItemId());
        }
    }
}
