package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.catalog.spi.CatalogStatus;
import vn.unicom.thi360.exam.domain.ExamKindProfile;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamQuota;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.infrastructure.ExamKindProfileRepository;

class ExamCheckUnitFingerprintTests {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ExamCheckUnitFingerprint fingerprint = new ExamCheckUnitFingerprint(mapper, new ExamCheckFingerprint(mapper));
    private final ExamCheckUnitCatalogSlice catalog = new ExamCheckUnitCatalogSlice(mock(CatalogLookup.class), mapper);
    private final ExamCheckFingerprint.Config config = new ExamCheckFingerprint.Config(null, "SUBJECT", null, null,
            null, null, null, null, false, null, null, null, null, null);

    @Test
    void sectionsAreOrderIndependentAndDisplayNamesDoNotInvalidate() throws Exception {
        var first = section("a", "Original", 2);
        var renamed = section("a", "Renamed", 2);
        var second = section("b", "Second", 3);
        var before = fingerprint.calculate("TOAN", List.of(first, second), List.of(), config, 1L, catalog, List.of());
        var reordered = fingerprint.calculate("TOAN", List.of(second, renamed), List.of(), config, 1L, catalog, List.of());
        assertThat(reordered).isEqualTo(before);
        assertThat(before.sectionIds()).containsExactly("a", "b");
        var changed = fingerprint.calculate("TOAN", List.of(section("a", "Original", 4), second),
                List.of(), config, 1L, catalog, List.of());
        assertThat(changed.key()).isEqualTo(before.key());
        assertThat(changed.fingerprint()).isNotEqualTo(before.fingerprint());
    }

    @Test
    void onlyRequiredQuotasForTheSubjectChangeItsFingerprint() throws Exception {
        var section = section("a", "A", 2);
        var empty = fingerprint.calculate("TOAN", List.of(section), List.of(), config, 1L, catalog, List.of());
        var other = quota("LY", "REQUIRED");
        var reference = quota("TOAN", "REFERENCE");
        assertThat(fingerprint.calculate("TOAN", List.of(section), List.of(other, reference), config, 1L, catalog, List.of()))
                .isEqualTo(empty);
        var required = fingerprint.calculate("TOAN", List.of(section), List.of(quota("TOAN", "REQUIRED")), config, 1L, catalog, List.of());
        assertThat(required.key()).isEqualTo(empty.key());
        assertThat(required.fingerprint()).isNotEqualTo(empty.fingerprint());
    }

    @Test
    void subjectChoiceResolvedCountChangesItsFingerprint() {
        var section = new ExamSection("science", "TOAN", null, null, null, null, null, List.of());
        var seventeen = new vn.unicom.thi360.exam.domain.solver.SectionOnPath("TOAN", "science", 17, null, List.of());
        var eighteen = new vn.unicom.thi360.exam.domain.solver.SectionOnPath("TOAN", "science", 18, null, List.of());
        var before = fingerprint.calculate("TOAN", List.of(section), List.of(), config, 1L, catalog, List.of(seventeen));
        var after = fingerprint.calculate("TOAN", List.of(section), List.of(), config, 1L, catalog, List.of(eighteen));
        assertThat(after.key()).isEqualTo(before.key());
        assertThat(after.fingerprint()).isNotEqualTo(before.fingerprint());
    }

    @Test
    void mapidRuleDescendantChangeInvalidatesOnlyAffectedUnit() throws Exception {
        UUID groupId = UUID.randomUUID();
        UUID nodeId = UUID.randomUUID();
        UUID childId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        CatalogItemView root = knowledgeItem(groupId, nodeId, "N1", null, (short) 0, "/N1/");
        CatalogItemView child = knowledgeItem(groupId, childId, "N1_1", nodeId, (short) 1, "/N1/N1_1/");
        CatalogItemView other = knowledgeItem(groupId, otherId, "N2", null, (short) 0, "/N2/");

        CatalogLookup lookup = mock(CatalogLookup.class);
        when(lookup.listActiveGroupItems("KNOWLEDGE")).thenReturn(List.of(root, other), List.of(root, child, other));

        ExamSection affected = sectionWithMapidRule("sec-a", "TOAN", nodeId);
        ExamSection unrelated = sectionWithMapidRule("sec-b", "LY", otherId);

        var beforeSlice = new ExamCheckUnitCatalogSlice(lookup, mapper);
        var beforeAffected = fingerprint.calculate("TOAN", List.of(affected), List.of(), config, 1L, beforeSlice, List.of());
        var beforeUnrelated = fingerprint.calculate("LY", List.of(unrelated), List.of(), config, 1L, beforeSlice, List.of());

        var afterSlice = new ExamCheckUnitCatalogSlice(lookup, mapper);
        var afterAffected = fingerprint.calculate("TOAN", List.of(affected), List.of(), config, 1L, afterSlice, List.of());
        var afterUnrelated = fingerprint.calculate("LY", List.of(unrelated), List.of(), config, 1L, afterSlice, List.of());

        assertThat(afterAffected.key()).isEqualTo(beforeAffected.key());
        assertThat(afterAffected.fingerprint()).isNotEqualTo(beforeAffected.fingerprint());
        assertThat(afterUnrelated).isEqualTo(beforeUnrelated);
    }

    @Test
    void questionTagChangeInvalidatesOnlyReferencingSubjectUnit() throws Exception {
        UUID groupId = UUID.randomUUID();
        CatalogItemView tagAActive = tagItem(groupId, UUID.randomUUID(), "TAG_A", CatalogStatus.ACTIVE);
        CatalogItemView tagAInactive = tagItem(groupId, tagAActive.id(), "TAG_A", CatalogStatus.INACTIVE);
        CatalogItemView tagBActive = tagItem(groupId, UUID.randomUUID(), "TAG_B", CatalogStatus.ACTIVE);

        CatalogLookup lookup = mock(CatalogLookup.class);
        when(lookup.listGroupItems("QUESTION_TAG"))
                .thenReturn(List.of(tagAActive, tagBActive), List.of(tagAInactive, tagBActive));

        ExamSection affected = sectionWithTag("sec-a", "TOAN", "TAG_A");
        ExamSection unrelated = sectionWithTag("sec-b", "LY", "TAG_B");

        var beforeSlice = new ExamCheckUnitCatalogSlice(lookup, mapper);
        var beforeAffected = fingerprint.calculate("TOAN", List.of(affected), List.of(), config, 1L, beforeSlice, List.of());
        var beforeUnrelated = fingerprint.calculate("LY", List.of(unrelated), List.of(), config, 1L, beforeSlice, List.of());

        var afterSlice = new ExamCheckUnitCatalogSlice(lookup, mapper);
        var afterAffected = fingerprint.calculate("TOAN", List.of(affected), List.of(), config, 1L, afterSlice, List.of());
        var afterUnrelated = fingerprint.calculate("LY", List.of(unrelated), List.of(), config, 1L, afterSlice, List.of());

        assertThat(afterAffected.key()).isEqualTo(beforeAffected.key());
        assertThat(afterAffected.fingerprint()).isNotEqualTo(beforeAffected.fingerprint());
        assertThat(afterUnrelated).isEqualTo(beforeUnrelated);
    }

    private CatalogItemView tagItem(UUID groupId, UUID id, String code, CatalogStatus status) {
        return new CatalogItemView(id, groupId, "QUESTION_TAG", code, code.toLowerCase(java.util.Locale.ROOT), 0,
                code, code, status, status, false, null, (short) 0, "/" + code + "/");
    }

    private ExamSection sectionWithTag(String id, String subject, String tagCode) throws Exception {
        return mapper.readValue("""
                {"id":"%s","subjectCode":"%s","questionCount":2,
                 "blocks":[{"id":"block-%s","name":"B","questionType":"SINGLE_CHOICE","questionCount":2,"tagCodes":["%s"]}]}
                """.formatted(id, subject, id, tagCode), ExamSection.class);
    }

    private CatalogItemView knowledgeItem(UUID groupId, UUID id, String code, UUID parentId, short depth, String path) {
        return new CatalogItemView(id, groupId, "KNOWLEDGE", code, code.toLowerCase(java.util.Locale.ROOT), 0,
                code, code, CatalogStatus.ACTIVE, CatalogStatus.ACTIVE, false, parentId, depth, path);
    }

    private ExamSection sectionWithMapidRule(String id, String subject, UUID nodeId) throws Exception {
        return mapper.readValue("""
                {"id":"%s","subjectCode":"%s","questionCount":2,"mapidMode":"MATRIX",
                 "mapidRules":[{"id":"r1","type":"COUNT","nodeIds":["%s"],"comparator":"EXACT","count":1}],
                 "blocks":[{"id":"block-%s","name":"B","questionType":"SINGLE_CHOICE","questionCount":2}]}
                """.formatted(id, subject, nodeId, id), ExamSection.class);
    }

    private ExamSection section(String id, String name, int count) throws Exception {
        return mapper.readValue("""
                {"id":"%s","subjectCode":"TOAN","questionCount":%d,"blocks":[
                  {"id":"block-%s","name":"%s","questionType":"SINGLE_CHOICE","questionCount":%d}]}
                """.formatted(id, count, id, name, count), ExamSection.class);
    }

    private ExamQuota quota(String subject, String enforcement) throws Exception {
        return mapper.readValue("""
                {"id":"q","name":"Quota","dimension":"GRADE","buckets":[{"codes":["G12"],"count":1}],
                 "basis":"QUESTION","enforcement":"%s","subjectCodes":["%s"]}
                """.formatted(enforcement, subject), ExamQuota.class);
    }

    @Test
    void topicMatrixCellChangeInvalidatesFingerprint() throws Exception {
        UUID nodeId = UUID.fromString("20000000-0000-7000-8000-000000000001");
        ExamSection initial = sectionWithTopicMatrix("sec-ly", "LY", "Cơ học", nodeId, 2, QuotaEnforcement.REQUIRED);
        ExamSection cellChanged = sectionWithTopicMatrix("sec-ly", "LY", "Cơ học", nodeId, 3, QuotaEnforcement.REQUIRED);
        ExamSection enforcementChanged = sectionWithTopicMatrix(
                "sec-ly", "LY", "Cơ học", nodeId, 2, QuotaEnforcement.REFERENCE);
        ExamSection renamedRow = sectionWithTopicMatrix("sec-ly", "LY", "Cơ học đổi tên", nodeId, 2, QuotaEnforcement.REQUIRED);

        var before = fingerprint.calculate("LY", List.of(initial), List.of(), config, 1L, catalog, List.of());
        var afterCell = fingerprint.calculate("LY", List.of(cellChanged), List.of(), config, 1L, catalog, List.of());
        var afterEnforcement = fingerprint.calculate(
                "LY", List.of(enforcementChanged), List.of(), config, 1L, catalog, List.of());
        var afterRename = fingerprint.calculate("LY", List.of(renamedRow), List.of(), config, 1L, catalog, List.of());

        assertThat(afterCell.key()).isEqualTo(before.key());
        assertThat(afterCell.fingerprint()).isNotEqualTo(before.fingerprint());
        assertThat(afterEnforcement.key()).isEqualTo(before.key());
        assertThat(afterEnforcement.fingerprint()).isNotEqualTo(before.fingerprint());
        assertThat(afterRename).isEqualTo(before);
    }

    @Test
    void profileRevisionChangeInvalidatesFingerprint() throws Exception {
        var sec = section("sec-toan", "Toán", 10);
        var rev1 = fingerprint.calculate("TOAN", List.of(sec), List.of(), config, 1L, catalog, List.of());
        var rev2 = fingerprint.calculate("TOAN", List.of(sec), List.of(), config, 2L, catalog, List.of());

        assertThat(rev2.key()).isEqualTo(rev1.key());
        assertThat(rev2.fingerprint()).isNotEqualTo(rev1.fingerprint());
    }

    @Test
    void legacyNineKindSectionFingerprintMatchesBaseline() throws Exception {
        var answerQuotas = new vn.unicom.thi360.exam.domain.AnswerQuotas(
                vn.unicom.thi360.exam.domain.MatrixUnit.COUNT,
                List.of(new vn.unicom.thi360.exam.domain.AnswerQuota(
                                vn.unicom.thi360.questionbank.spi.QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(35)),
                        new vn.unicom.thi360.exam.domain.AnswerQuota(
                                vn.unicom.thi360.questionbank.spi.QuestionType.SHORT_ANSWER, BigDecimal.valueOf(15))));
        var matrix = new vn.unicom.thi360.exam.domain.BlockMatrix(
                vn.unicom.thi360.exam.domain.MatrixMode.SEPARATE,
                vn.unicom.thi360.exam.domain.MatrixUnit.COUNT,
                List.of(),
                List.of(new vn.unicom.thi360.exam.domain.MatrixDimensionValue("G10", BigDecimal.valueOf(10)),
                        new vn.unicom.thi360.exam.domain.MatrixDimensionValue("G11", BigDecimal.valueOf(20)),
                        new vn.unicom.thi360.exam.domain.MatrixDimensionValue("G12", BigDecimal.valueOf(20))),
                List.of(new vn.unicom.thi360.exam.domain.MatrixDimensionValue("NB", BigDecimal.valueOf(15)),
                        new vn.unicom.thi360.exam.domain.MatrixDimensionValue("TH", BigDecimal.valueOf(20)),
                        new vn.unicom.thi360.exam.domain.MatrixDimensionValue("VD", BigDecimal.valueOf(10)),
                        new vn.unicom.thi360.exam.domain.MatrixDimensionValue("VDC", BigDecimal.valueOf(5))),
                List.of());
        var block = new vn.unicom.thi360.exam.domain.QuestionBlock(
                "blk-1", "Câu đơn", vn.unicom.thi360.questionbank.spi.QuestionType.SINGLE_CHOICE,
                50, null, null, null, null, null, null, false, BigDecimal.ONE, List.of(), null,
                true, false, List.of(), List.of(), null, List.of(), List.of(), null);
        var legacySection = new ExamSection("sec-hsa-toan", "TOAN", 50, null, answerQuotas, matrix, null,
                List.of(block));
        var tree = mapper.valueToTree(legacySection);
        assertThat(tree.has("topicMatrix")).isFalse();
        assertThat(tree.has("layoutMode")).isFalse();
        tree.path("answerQuotas").path("items").forEach(item -> {
            assertThat(item.has("operator")).isFalse();
            assertThat(item.has("answerFormats")).isFalse();
        });
        var blockNode = tree.path("blocks").get(0);
        assertThat(blockNode.has("questionPercent")).isFalse();
        assertThat(blockNode.has("setCountRange")).isFalse();
        assertThat(blockNode.has("setSizeRange")).isFalse();
        assertThat(blockNode.has("positionRow")).isFalse();
        assertThat(blockNode.has("topicLabel")).isFalse();

        var fixedConfig = new ExamCheckFingerprint.Config(
                UUID.fromString("00000000-0000-7000-8100-000000000010"),
                "FULL", null, null, null, "HSA_FULL", 2026, 2026, true, "PER_PART", 60,
                BigDecimal.valueOf(50), null, "RAW");
        var emptyCatalog = new ExamCheckUnitCatalogSlice(mock(CatalogLookup.class), mapper);
        var identity = fingerprint.calculate(
                "TOAN", List.of(legacySection), List.of(), fixedConfig, 1L, emptyCatalog, List.of());
        assertThat(identity.fingerprint())
                .isEqualTo("7975c519ea5024734ea68de43268e7efe2804e32f8c02803f9781bccc6eb5848");
    }

    private ExamSection sectionWithTopicMatrix(String id, String subject, String rowName, UUID nodeId,
            int nbCount, QuotaEnforcement enforcement) throws Exception {
        var base = section(id, "Lý", 5);
        var row = new TopicMatrixRow("tm-1", rowName, "G11", List.of(nodeId), List.of(),
                List.of(new TopicMatrixRow.Cell("NB", nbCount), new TopicMatrixRow.Cell("TH", 1)),
                enforcement);
        return new ExamSection(base.id(), subject, base.questionCount(), base.knowledgeScope(),
                base.answerQuotas(), base.matrix(), base.choiceGroup(), base.blocks(), base.topicQuotas(),
                base.audioRequirement(), base.mapidMode(), base.mapidRules(), base.mixBlocks(),
                base.layoutMode(), List.of(row));
    }

    private static final UUID TSA_KIND = UUID.fromString("00000000-0000-7000-8100-0000000000a1");
    private static final String TSA_RULES = """
            {"maxBlocksPerPart":60,"topicMatrixMaxRows":20,"pointsPerQuestion":1,
             "answerTypes":["SINGLE_CHOICE","TRUE_FALSE","SHORT_ANSWER","MATCHING"],
             "unitShapes":{"SINGLE_CHOICE":{"options":[4]},"TRUE_FALSE":{"statements":[3,4]}},
             "childDifficultyFullCoverage":true,"rowDifficultyGateOnSave":true,
             "positionRowSubjects":["TOAN"],"rowPercentSubjects":["TOAN"],"mapidUnresolvedAllowed":true,
             "sections":{"LY":{"sets":[2,3],"setSize":[3,5],"numericAnswerMin":1},
                         "HOA":{"sets":[2,3],"setSize":[3,5],"numericAnswerMin":1}}}
            """;

    @Test
    void structureRulesChangeInvalidatesFingerprintAtTheSameProfileRevision() throws Exception {
        var sec = section("sec-ly", "Lý", 14);
        var tsaConfig = kindConfig(TSA_KIND);
        var rules = mapper.readValue(TSA_RULES, ExamKindStructureRules.class);
        var widened = mapper.readValue(TSA_RULES.replace("\"options\":[4]", "\"options\":[3,4]"),
                ExamKindStructureRules.class);

        var before = withRules(rules).calculate("LY", List.of(sec), List.of(), tsaConfig, 1L, catalog, List.of());
        var after = withRules(widened).calculate("LY", List.of(sec), List.of(), tsaConfig, 1L, catalog, List.of());

        assertThat(after.key()).isEqualTo(before.key());
        assertThat(after.fingerprint()).isNotEqualTo(before.fingerprint());
    }

    @Test
    void kindWithoutStructureRulesKeepsTheBaseFingerprint() throws Exception {
        var sec = section("sec-toan", "Toán", 10);
        var legacyConfig = kindConfig(UUID.fromString("00000000-0000-7000-8100-000000000010"));

        var read = withRules(null).calculate("TOAN", List.of(sec), List.of(), legacyConfig, 1L, catalog, List.of());

        assertThat(read).isEqualTo(fingerprint.calculate("TOAN", List.of(sec), List.of(), legacyConfig, 1L, catalog,
                List.of()));
        assertThat(read.fingerprint()).isEqualTo(BASE_TOAN_FINGERPRINT);
    }

    @Test
    void structureRulesKeyOrderDoesNotChangeTheFingerprint() throws Exception {
        var sec = section("sec-ly", "Lý", 14);
        var tsaConfig = kindConfig(TSA_KIND);
        var reordered = mapper.readValue("""
                {"sections":{"HOA":{"setSize":[3,5],"sets":[2,3],"numericAnswerMin":1},
                             "LY":{"numericAnswerMin":1,"setSize":[3,5],"sets":[2,3]}},
                 "mapidUnresolvedAllowed":true,"rowPercentSubjects":["TOAN"],"positionRowSubjects":["TOAN"],
                 "rowDifficultyGateOnSave":true,"childDifficultyFullCoverage":true,
                 "unitShapes":{"TRUE_FALSE":{"statements":[3,4]},"SINGLE_CHOICE":{"options":[4]}},
                 "answerTypes":["SINGLE_CHOICE","TRUE_FALSE","SHORT_ANSWER","MATCHING"],
                 "pointsPerQuestion":1,"topicMatrixMaxRows":20,"maxBlocksPerPart":60}
                """, ExamKindStructureRules.class);

        assertThat(withRules(reordered).calculate("LY", List.of(sec), List.of(), tsaConfig, 1L, catalog, List.of()))
                .isEqualTo(withRules(mapper.readValue(TSA_RULES, ExamKindStructureRules.class))
                        .calculate("LY", List.of(sec), List.of(), tsaConfig, 1L, catalog, List.of()));
    }

    /** The unit fingerprint of {@code section("sec-toan", "Toán", 10)} for a kind without rules (UNI-3254: QuestionBlock without omitted). */
    private static final String BASE_TOAN_FINGERPRINT =
            "182b74a939b5d01996594b5166fcdedefc8baa58f5f7990b7539b247a8383030";

    private ExamCheckUnitFingerprint withRules(ExamKindStructureRules rules) {
        ExamKindProfileRepository profiles = mock(ExamKindProfileRepository.class);
        ExamKindProfile profile = mock(ExamKindProfile.class);
        when(profile.getStructureRules()).thenReturn(rules);
        when(profiles.findById(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Optional.of(profile));
        return new ExamCheckUnitFingerprint(mapper, new ExamCheckFingerprint(mapper), profiles);
    }

    private static ExamCheckFingerprint.Config kindConfig(UUID kind) {
        return new ExamCheckFingerprint.Config(kind, "SUBJECT", null, null, null, null, null, null, false, null, null, null,
                null, null);
    }
}
