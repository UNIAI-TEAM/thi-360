package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidComparator;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** AC-2: ngân sách MAPID của dòng tỷ lệ đọc từ thứ tự phần dư lớn nhất và tự đổi khi đảo thứ tự dòng. */
class PercentRowMapidTest {
    private static final UUID NODE_A = UUID.randomUUID();

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void exactFiveOnSecondFiftyPercentRowOutOfNineConflictsUntilMovedFirst() {
        QuestionBlock r1 = percentRow("r1", "50");
        QuestionBlock r2 = percentRow("r2", "50");
        MapidRule exactFiveOnR2 = new MapidRule("cap-r2", MapidRuleType.COUNT, "r2", List.of(NODE_A),
                MapidComparator.EXACT, 5, null);

        ExamSection secondOrder = section(List.of(r1, r2), exactFiveOnR2);
        assertThat(MapidRuleConflicts.find(secondOrder, Map.of()))
                .singleElement()
                .satisfies(conflict -> {
                    assertThat(conflict.kind()).isEqualTo(MapidRuleConflicts.GROUP_MINIMUM_ABOVE_GROUP_UNITS);
                    assertThat(conflict.blockId()).isEqualTo("r2");
                    assertThat(conflict.required()).isEqualTo(5);
                    assertThat(conflict.available()).isEqualTo(4);
                });
        List<ObjectNode> issues = mapidConflictsFromCheckRules(secondOrder);
        assertThat(issues).singleElement().satisfies(issue -> {
            assertThat(issue.path("conflictKind").asText()).isEqualTo("GROUP_MINIMUM_ABOVE_GROUP_UNITS");
            assertThat(issue.path("blockId").asText()).isEqualTo("r2");
            assertThat(issue.path("required").asInt()).isEqualTo(5);
            assertThat(issue.path("available").asInt()).isEqualTo(4);
        });

        ExamSection movedFirst = section(List.of(r2, r1), exactFiveOnR2);
        assertThat(MapidRuleConflicts.find(movedFirst, Map.of())).isEmpty();
        assertThat(mapidConflictsFromCheckRules(movedFirst)).isEmpty();
    }

    @Test
    void onlyInGroupUsesResolvedPercentUnitsOnSubjectMinimum() {
        QuestionBlock r1 = percentRow("r1", "50");
        QuestionBlock r2 = percentRow("r2", "50");
        MapidRule onlyR2 = new MapidRule("only-r2", MapidRuleType.ONLY_IN_GROUP, "r2", List.of(NODE_A),
                null, null, null);
        MapidRule subjectMin = new MapidRule("subj-min", MapidRuleType.COUNT, null, List.of(NODE_A),
                MapidComparator.AT_LEAST, 5, null);

        ExamSection secondOrder = section(List.of(r1, r2), onlyR2, subjectMin);
        assertThat(MapidRuleConflicts.find(secondOrder, Map.of()))
                .singleElement()
                .satisfies(conflict -> {
                    assertThat(conflict.kind()).isEqualTo(MapidRuleConflicts.SUBJECT_MINIMUM_ABOVE_ONLY_GROUP_UNITS);
                    assertThat(conflict.blockId()).isEqualTo("r2");
                    assertThat(conflict.required()).isEqualTo(5);
                    assertThat(conflict.available()).isEqualTo(4);
                });

        ExamSection movedFirst = section(List.of(r2, r1), onlyR2, subjectMin);
        assertThat(MapidRuleConflicts.find(movedFirst, Map.of())).isEmpty();
    }

    @Test
    void incompletePercentTotalsDoNotThrowDuringConflictCheck() {
        MapidRule exactFive = new MapidRule("cap-r2", MapidRuleType.COUNT, "r2", List.of(NODE_A),
                MapidComparator.EXACT, 5, null);

        ExamSection ninety = section(List.of(percentRow("r1", "50"), percentRow("r2", "40")), exactFive);
        ExamSection hundredTen = section(List.of(percentRow("r1", "60"), percentRow("r2", "50")), exactFive);

        assertThat(MapidRuleConflicts.find(ninety, Map.of())).isEmpty();
        assertThat(MapidRuleConflicts.find(hundredTen, Map.of())).isEmpty();
    }

    private List<ObjectNode> mapidConflictsFromCheckRules(ExamSection section) {
        ExamPart part = new ExamPart("p", 1, "Toán", 60, 9, 9, 9,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(9),
                List.of(section), List.of());
        Exam exam = new Exam(UUID.randomUUID(), "TSA-MAPID", "TSA Mapid", null, "SUBJECT", "PER_PART", 60,
                BigDecimal.valueOf(9), "RAW", Instant.EPOCH, UUID.randomUUID());
        exam.applyStructureSummary(9, false, false, 0);
        List<ObjectNode> found = new ArrayList<>();
        for (ObjectNode issue : new ExamCheckRules(mapper, exam, new ExamStructureDocument(List.of(part))).unrepresentable()) {
            if ("MAPID_RULE_CONFLICT".equals(issue.path("code").asText())) {
                found.add(issue);
            }
        }
        return found;
    }

    private static ExamSection section(List<QuestionBlock> blocks, MapidRule... rules) {
        return new ExamSection("s", "TOAN", 9, null, null, null, null, blocks, List.of(),
                null, MapidMode.MATRIX, List.of(rules), null, SectionLayout.CUSTOM, List.of());
    }

    private static QuestionBlock percentRow(String id, String percent) {
        return new QuestionBlock(id, id, QuestionType.SINGLE_CHOICE, null, null, null, null, null, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null,
                new BigDecimal(percent), null, null, null, null);
    }
}
