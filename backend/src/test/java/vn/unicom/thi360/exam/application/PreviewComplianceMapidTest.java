package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.exam.api.ExamPreviewController.Compliance;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.GroupWitness;
import vn.unicom.thi360.exam.domain.solver.QuestionPick;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SolvePath;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** UNI-2758: the preview shows one compliance row per MAPID rule, required against what the paper holds. */
class PreviewComplianceMapidTest {
    private static final UUID A = UUID.randomUUID();
    private static final UUID A_CHILD = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private final ExamStructureCodec codec = new ExamStructureCodec(new ObjectMapper());

    /** Section of 4 questions: g1 q1 (A) q2 (-), g2 q3 (child of A) q4 (B). */
    private List<Compliance> rows(String mode, String rules) {
        var document = codec.read("""
                {"parts":[{"id":"part","sections":[{"id":"math","subjectCode":"MATH","questionCount":4,
                  "mapidMode":%s,"mapidRules":%s,
                  "topicQuotas":[{"id":"legacy","nodeIds":["%s"],"count":1},
                    {"id":"strand","name":"Strand","nodeIds":[],"count":2,"basis":"PROMPT","enforcement":"REFERENCE"}],
                  "blocks":[{"id":"g1","questionType":"SINGLE_CHOICE","questionCount":2},
                            {"id":"g2","questionType":"SINGLE_CHOICE","questionCount":2}]}]}]}
                """.formatted(mode, rules, A));
        UUID q1 = UUID.randomUUID(), q2 = UUID.randomUUID(), q3 = UUID.randomUUID(), q4 = UUID.randomUUID();
        var section = new SectionOnPath("MATH", "math", 4, null,
                List.of(GroupQuota.single("g1", 2), GroupQuota.single("g2", 2)));
        return PreviewCompliance.evaluate(document, SolvePath.of(0, List.of(section)),
                Map.of("g1", new GroupWitness("g1", List.of(pick(q1), pick(q2))),
                        "g2", new GroupWitness("g2", List.of(pick(q3), pick(q4)))),
                Map.of(key(q1), candidate(q1, A), key(q2), candidate(q2),
                        key(q3), candidate(q3, A_CHILD), key(q4), candidate(q4, B)),
                List.of(), List.of(item(A, "/a/"), item(A_CHILD, "/a/child/"), item(B, "/b/")));
    }

    @Test
    void oneRowPerRuleWithRequiredAndActual() {
        var rows = rows("\"MATRIX\"", """
                [{"id":"present","type":"PRESENT","nodeIds":["%1$s"]},
                 {"id":"exact","type":"COUNT","groupId":"g1","comparator":"EXACT","count":1,"nodeIds":["%1$s"]},
                 {"id":"atLeast","type":"COUNT","comparator":"AT_LEAST","count":2,"nodeIds":["%1$s"]},
                 {"id":"only","type":"ONLY_IN_GROUP","groupId":"g1","nodeIds":["%1$s"]}]
                """.formatted(A));
        // The child of A counts as A, in the subject and in the group.
        assertThat(rows).contains(
                new Compliance("MAPID:present", "SECTION:math", BigDecimal.ONE, BigDecimal.valueOf(2),
                        "REQUIRED", "QUESTION", null),
                new Compliance("MAPID:exact", "BLOCK:g1", BigDecimal.ONE, BigDecimal.ONE,
                        "REQUIRED", "QUESTION", null),
                new Compliance("MAPID:atLeast", "SECTION:math", BigDecimal.valueOf(2), BigDecimal.valueOf(2),
                        "REQUIRED", "QUESTION", null),
                // ONLY_IN_GROUP: nothing may carry the node outside the group; q3 does.
                new Compliance("MAPID:only", "SECTION:math", BigDecimal.ZERO, BigDecimal.ONE,
                        "REQUIRED", "QUESTION", null));
        assertThat(rows).extracting(Compliance::criterion).filteredOn(c -> c.startsWith("MAPID:")).hasSize(4);
    }

    @Test
    void anExactZeroAndAPercentAreResolvedLikeTheCompiler() {
        var rows = rows("\"MATRIX\"", """
                [{"id":"none","type":"COUNT","comparator":"EXACT","count":0,"nodeIds":["%1$s"],"groupId":"g2"},
                 {"id":"half","type":"COUNT","comparator":"AT_LEAST","percent":50,"nodeIds":["%2$s"]}]
                """.formatted(B, A));
        assertThat(rows).contains(
                // q4 carries B in g2: an exact 0 shows its violation as the actual.
                new Compliance("MAPID:none", "BLOCK:g2", BigDecimal.ZERO, BigDecimal.ONE, "REQUIRED", "QUESTION", null),
                new Compliance("MAPID:half", "SECTION:math", BigDecimal.valueOf(2), BigDecimal.valueOf(2),
                        "REQUIRED", "QUESTION", null));
    }

    @Test
    void anOnlyInGroupRuleWithACountAddsItsCountRowOnTheGroup() {
        var rows = rows("\"MATRIX\"", """
                [{"id":"only","type":"ONLY_IN_GROUP","groupId":"g1","comparator":"EXACT","count":1,"nodeIds":["%s"]}]
                """.formatted(A));
        assertThat(rows).contains(
                new Compliance("MAPID:only", "SECTION:math", BigDecimal.ZERO, BigDecimal.ONE, "REQUIRED", "QUESTION", null),
                new Compliance("MAPID:only:COUNT", "BLOCK:g1", BigDecimal.ONE, BigDecimal.ONE,
                        "REQUIRED", "QUESTION", null));
    }

    @Test
    void theLegacyTopicRowsOfASectionWithAModeAreNotReported() {
        for (String mode : List.of("\"MATRIX\"", "\"ALL\"")) {
            var rows = rows(mode, "[{\"id\":\"present\",\"type\":\"PRESENT\",\"nodeIds\":[\"" + A + "\"]}]");
            assertThat(rows).extracting(Compliance::criterion).doesNotContain("TOPIC:legacy");
        }
    }

    /** UNI-2915 R-18: a reference quota without a MAPID is no data of the old picker, so it stays in the comparison. */
    @Test
    void anUnmappedReferenceQuotaIsReportedWithAndWithoutAMode() {
        for (String mode : List.of("null", "\"MATRIX\"", "\"ALL\"")) {
            assertThat(rows(mode, "[]")).filteredOn(row -> row.criterion().equals("TOPIC:strand"))
                    .singleElement().satisfies(row -> {
                        assertThat(row.required()).isEqualByComparingTo("2");
                        assertThat(row.enforcement()).isEqualTo("REFERENCE");
                    });
        }
    }

    @Test
    void allModeKeepsTheRulesInTheDraftAndReportsNone() {
        var rows = rows("\"ALL\"", "[{\"id\":\"present\",\"type\":\"PRESENT\",\"nodeIds\":[\"" + A + "\"]}]");
        assertThat(rows).extracting(Compliance::criterion).noneMatch(criterion -> criterion.startsWith("MAPID:"));
    }

    @Test
    void questionSetCountsAsOneUnitInMapidComplianceWhileLegacyQuotasStayPerChild() {
        var document = codec.read("""
                {"parts":[{"id":"part","sections":[{"id":"math","subjectCode":"MATH","questionCount":5,
                  "mapidMode":"MATRIX","mapidRules":[
                    {"id":"subj","type":"COUNT","comparator":"EXACT","count":2,"nodeIds":["%1$s"]},
                    {"id":"setOnly","type":"COUNT","groupId":"g2","comparator":"EXACT","count":1,"nodeIds":["%1$s"]},
                    {"id":"setKind","type":"COUNT","questionKind":"SET","comparator":"EXACT","percent":100,"nodeIds":["%1$s"]}
                  ],
                  "blocks":[{"id":"g1","questionType":"SINGLE_CHOICE","questionCount":2},
                            {"id":"g2","questionType":"QUESTION_SET","questionCount":3,"setCount":1,"setSize":3}]}]}]}
                """.formatted(A));
        UUID q1 = UUID.randomUUID(), q2 = UUID.randomUUID(), setId = UUID.randomUUID();
        var section = new SectionOnPath("MATH", "math", 5, null,
                List.of(GroupQuota.single("g1", 2), GroupQuota.set("g2", 1, 3, null)));
        var setCandidate = new QuestionSourcePort.Candidate(setId, 1, setId, List.of(
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c1", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(A), List.of(), BigDecimal.ONE),
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c2", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(A_CHILD), List.of(), BigDecimal.ONE),
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c3", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(A), List.of(), BigDecimal.ONE)),
                null);
        var compliance = PreviewCompliance.evaluate(document, SolvePath.of(0, List.of(section)),
                Map.of("g1", new GroupWitness("g1", List.of(pick(q1), pick(q2))),
                        "g2", new GroupWitness("g2", List.of(pick(setId)))),
                Map.of(key(q1), candidate(q1, A), key(q2), candidate(q2, B), key(setId), setCandidate),
                List.of(), List.of(item(A, "/a/"), item(A_CHILD, "/a/child/"), item(B, "/b/")));
        // q1 (1) + setId (1, NOT 3) = 2 for the whole subject; 1 for g2; 1 for questionKind=SET (100% of 1 set = 1).
        assertThat(compliance).contains(
                new Compliance("MAPID:subj", "SECTION:math", BigDecimal.valueOf(2), BigDecimal.valueOf(2),
                        "REQUIRED", "QUESTION", null),
                new Compliance("MAPID:setOnly", "BLOCK:g2", BigDecimal.ONE, BigDecimal.ONE,
                        "REQUIRED", "QUESTION", null),
                new Compliance("MAPID:setKind", "SECTION:math", BigDecimal.ONE, BigDecimal.ONE,
                        "REQUIRED", "QUESTION", null));
    }

    @Test
    void flexibleSetCountsByChildQuestionInMapidCompliance() {
        var document = codec.read("""
                {"parts":[{"id":"part","sections":[{"id":"math","subjectCode":"TOAN","questionCount":10,
                  "mapidMode":"MATRIX","mapidRules":[
                    {"id":"subj","type":"COUNT","comparator":"AT_LEAST","percent":30,"nodeIds":["%1$s"]},
                    {"id":"flex","type":"COUNT","groupId":"g2","comparator":"EXACT","percent":50,"nodeIds":["%1$s"]}
                  ],
                  "blocks":[{"id":"g1","questionType":"SINGLE_CHOICE","questionCount":4},
                            {"id":"g2","questionType":"QUESTION_SET","questionCount":6}]}]}]}
                """.formatted(A));
        UUID q1 = UUID.randomUUID(), q2 = UUID.randomUUID(), q3 = UUID.randomUUID(), q4 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID();
        var flexGroup = new GroupQuota("g2", GroupQuota.GroupKind.FLEXIBLE_SET, 6, null, null, null, null,
                null, List.of(), List.of(), null);
        var section = new SectionOnPath("TOAN", "math", 10, null,
                List.of(GroupQuota.single("g1", 4), flexGroup));
        var setWith3A = new QuestionSourcePort.Candidate(s1, 1, s1, List.of(
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c1", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(A), List.of(), BigDecimal.ONE),
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c2", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(A_CHILD), List.of(), BigDecimal.ONE),
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c3", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(A), List.of(), BigDecimal.ONE)),
                null);
        var setWith3B = new QuestionSourcePort.Candidate(s2, 1, s2, List.of(
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c4", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(B), List.of(), BigDecimal.ONE),
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c5", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(B), List.of(), BigDecimal.ONE),
                new QuestionSourcePort.Unit(UUID.randomUUID(), "c6", QuestionType.SINGLE_CHOICE, "G12", "EASY", List.of(B), List.of(), BigDecimal.ONE)),
                null);
        var compliance = PreviewCompliance.evaluate(document, SolvePath.of(0, List.of(section)),
                Map.of("g1", new GroupWitness("g1", List.of(pick(q1), pick(q2), pick(q3), pick(q4))),
                        "g2", new GroupWitness("g2", List.of(pick(s1), pick(s2)))),
                Map.of(key(q1), candidate(q1, A), key(q2), candidate(q2, B), key(q3), candidate(q3, B),
                        key(q4), candidate(q4, B), key(s1), setWith3A, key(s2), setWith3B),
                List.of(), List.of(item(A, "/a/"), item(A_CHILD, "/a/child/"), item(B, "/b/")));
        // 30% of 10 = 3 required; actual = 1 single + 3 flexible-set children = 4.
        // 50% of 6 = 3 required on flexible set; actual = 3 children.
        assertThat(compliance).contains(
                new Compliance("MAPID:subj", "SECTION:math", BigDecimal.valueOf(3), BigDecimal.valueOf(4),
                        "REQUIRED", "QUESTION", null),
                new Compliance("MAPID:flex", "BLOCK:g2", BigDecimal.valueOf(3), BigDecimal.valueOf(3),
                        "REQUIRED", "QUESTION", null));
    }

    private static QuestionPick pick(UUID id) {
        return new QuestionPick(id.toString(), 1);
    }

    private static QuestionSourcePort.VersionKey key(UUID id) {
        return new QuestionSourcePort.VersionKey(id, 1);
    }

    private static CatalogItemView item(UUID id, String path) {
        CatalogItemView item = mock(CatalogItemView.class);
        when(item.id()).thenReturn(id);
        when(item.path()).thenReturn(path);
        return item;
    }

    private static QuestionSourcePort.Candidate candidate(UUID id, UUID... nodes) {
        var unit = new QuestionSourcePort.Unit(id, id.toString(), QuestionType.SINGLE_CHOICE, "G12", "EASY",
                List.of(nodes), List.of(), BigDecimal.ONE);
        return new QuestionSourcePort.Candidate(id, 1, null, List.of(unit), null);
    }
}
