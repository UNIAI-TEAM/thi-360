package vn.unicom.thi360.attempt.analysis.suggestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestion.Scope;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestion.Suggestions;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Combination;
import vn.unicom.thi360.exam.spi.PublishedExamPort.CombinationSubject;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Option;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Part;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PathChoice;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.exam.spi.PublishedExamPort.RequiredGroup;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Section;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPath;

class TopicEvidenceTest {

    @Test
    void topicEvidenceRequiresAllGroupNodesInsideTargetTopicSubtree() {
        UUID ch1 = UUID.randomUUID();
        UUID topicCsc = UUID.randomUUID();
        UUID leafCsc1 = UUID.randomUUID();
        UUID leafCsc2 = UUID.randomUUID();
        UUID topicOther = UUID.randomUUID();
        UUID leafOther = UUID.randomUUID();
        UUID deletedNode = UUID.randomUUID();

        KnowledgeNode chNode = new KnowledgeNode(ch1, "CH1", "Dãy số", "Sequences", (short) 1);
        KnowledgeNode cscNode = new KnowledgeNode(topicCsc, "CSC", "Cấp số cộng", "Arithmetic", (short) 2);
        KnowledgeNode leaf1Node = new KnowledgeNode(leafCsc1, "L1", "Số hạng tổng quát", "Nth term", (short) 3);
        KnowledgeNode leaf2Node = new KnowledgeNode(leafCsc2, "L2", "Tổng n số hạng", "Sum", (short) 3);
        KnowledgeNode otherNode = new KnowledgeNode(topicOther, "CSN", "Cấp số nhân", "Geometric", (short) 2);
        KnowledgeNode leafOtherNode = new KnowledgeNode(leafOther, "L3", "Công bội", "Ratio", (short) 3);

        KnowledgeAncestry ancestry = new KnowledgeAncestry(Map.of(
                ch1, List.of(chNode),
                topicCsc, List.of(chNode, cscNode),
                leafCsc1, List.of(chNode, cscNode, leaf1Node),
                leafCsc2, List.of(chNode, cscNode, leaf2Node),
                topicOther, List.of(chNode, otherNode),
                leafOther, List.of(chNode, otherNode, leafOtherNode)));

        UUID examId = UUID.randomUUID();

        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "TOAN", "G1", Set.of(topicCsc))), ancestry))
                .isTrue();
        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "TOAN", "G2", Set.of(leafCsc1, leafCsc2))), ancestry))
                .isTrue();
        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "TOAN", "G3", Set.of(topicCsc, leafCsc1))), ancestry))
                .isTrue();
        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "TOAN", "Ch", Set.of(ch1))), ancestry))
                .isFalse();
        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "TOAN", "Mix", Set.of(topicCsc, topicOther))), ancestry))
                .isFalse();
        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "TOAN", "MixLeaf", Set.of(leafCsc1, leafOther))), ancestry))
                .isFalse();
        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "TOAN", "Del", Set.of(leafCsc1, deletedNode))), ancestry))
                .isFalse();
        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "LY", "OtherSubj", Set.of(topicCsc))), ancestry))
                .isFalse();
        assertThat(TopicEvidence.hasRequiredTopicEvidence(
                topicCsc, "TOAN", List.of(new RequiredGroup(examId, 1, "TOAN", "Empty", Set.of())), ancestry))
                .isFalse();
    }

    @Test
    void servingPathIntersectionFiltersCombinationAndOptionSubjects() {
        UUID examId = UUID.randomUUID();
        Part p1 = new Part("p1", 1, "Toán", 75, 50, 50, 50, "ALL", null, BigDecimal.valueOf(50),
                List.of(), List.of(new Section("s1", "TOAN", 50, "ANY")), List.of(), List.of(), List.of(), List.of());
        Part p3 = new Part("p3", 3, "Tự chọn", 60, 50, 50, 50, "CHOICE", null, BigDecimal.valueOf(50),
                List.of(),
                List.of(),
                List.of(new Section("sp-ly", "LY", 17, "ANY"), new Section("sp-su", "SU", 17, "ANY")),
                List.of(),
                List.of(),
                List.of());

        Combination k1 = new Combination("p3", "K1", "Tổ hợp 1", null, 1,
                List.of(new CombinationSubject("SU", "Sử", 1)));
        Combination k2 = new Combination("p3", "K2", "Tổ hợp 2", null, 1,
                List.of(new CombinationSubject("LY", "Lý", 1)));

        PublishedVersion v1 = minimalVersion(examId, 1, "QDA", "FULL", List.of(p1, p3), List.of(k1, k2));
        ServingPath pathK1 = new ServingPath("p3:K1", 1,
                List.of(new PathChoice("p3", null, "COMBINATION", "K1", "Tổ hợp 1")),
                100, BigDecimal.valueOf(100), 135, List.of(), List.of(k1));
        ServingPath pathK2 = new ServingPath("p3:K2", 1,
                List.of(new PathChoice("p3", null, "COMBINATION", "K2", "Tổ hợp 2")),
                100, BigDecimal.valueOf(100), 135, List.of(), List.of(k2));

        List<ServingPath> k1Only = TopicEvidence.intersectServingPaths(List.of(pathK1, pathK2), List.of("k1"));
        assertThat(k1Only).containsExactly(pathK1);
        Map<String, Set<Integer>> subjectsK1 = TopicEvidence.servingVersionsBySubject(k1Only, Map.of(1, v1), Map.of());
        assertThat(subjectsK1.keySet()).containsExactlyInAnyOrder("TOAN", "SU");
        assertThat(subjectsK1).doesNotContainKey("LY");

        List<ServingPath> allPaths = TopicEvidence.intersectServingPaths(List.of(pathK1, pathK2), List.of());
        Map<String, Set<Integer>> subjectsAll = TopicEvidence.servingVersionsBySubject(allPaths, Map.of(1, v1), Map.of());
        assertThat(subjectsAll.keySet()).containsExactlyInAnyOrder("TOAN", "SU", "LY");

        Part hsaP3 = new Part("p3", 3, "Phần 3", 60, 50, 50, 50, "CHOICE", null, BigDecimal.valueOf(50),
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new Option("opt-sci", "SUBJECT_CHOICE", "SCIENCE", "Khoa học", 3, List.of(17, 17, 16),
                                List.of(new Section("s-ly", "LY", 17, "ANY"), new Section("s-hoa", "HOA", 17, "ANY"))),
                        new Option("opt-anh", "FIXED", "ANH", "Tiếng Anh", null, List.of(),
                                List.of(new Section("s-anh", "ANH", 50, "ANY")))),
                List.of(),
                List.of());
        PublishedVersion hsaV1 = minimalVersion(examId, 1, "HSA", "FULL", List.of(p1, hsaP3), List.of());
        ServingPath pathSci = new ServingPath("p3:SCIENCE", 1,
                List.of(new PathChoice("p3", "opt-sci", "SUBJECT_CHOICE", "SCIENCE", "Khoa học")),
                150, BigDecimal.valueOf(150), 195, List.of(), List.of());
        ServingPath pathAnh = new ServingPath("p3:ANH", 1,
                List.of(new PathChoice("p3", "opt-anh", "FIXED", "ANH", "Tiếng Anh")),
                150, BigDecimal.valueOf(150), 195, List.of(), List.of());

        List<ServingPath> anhOnly = TopicEvidence.intersectServingPaths(List.of(pathSci, pathAnh), List.of("ANH"));
        Map<String, Set<Integer>> hsaAnhSubjects =
                TopicEvidence.servingVersionsBySubject(anhOnly, Map.of(1, hsaV1), Map.of());
        assertThat(hsaAnhSubjects.keySet()).containsExactlyInAnyOrder("TOAN", "ANH");
        assertThat(hsaAnhSubjects).doesNotContainKey("LY");
    }

    @Test
    void rankerOrdersSubjectAndPartBeforeFullThenAttemptsTakenThenTitleAndCapsAtThree() {
        PracticeSuggestion fullZero = suggestion("HSA Full 01", Scope.FULL, 0);
        PracticeSuggestion subjectTwo = suggestion("HSA Toán B", Scope.SUBJECT, 2);
        PracticeSuggestion subjectOneB = suggestion("HSA Toán B-1", Scope.SUBJECT, 1);
        PracticeSuggestion partOneA = suggestion("HSA Phần A", Scope.PART, 1);
        PracticeSuggestion subjectZero = suggestion("HSA Toán Mới", Scope.SUBJECT, 0);

        Suggestions ranked = PracticeSuggestionRanker.rank(
                List.of(fullZero, subjectTwo, subjectOneB, partOneA, subjectZero), "HSA");

        assertThat(ranked).isInstanceOf(Suggestions.Exams.class);
        List<PracticeSuggestion> items = ((Suggestions.Exams) ranked).items();
        assertThat(items)
                .extracting(PracticeSuggestion::title)
                .containsExactly("HSA Toán Mới", "HSA Phần A", "HSA Toán B-1");

        Suggestions empty = PracticeSuggestionRanker.rank(List.of(), "HSA");
        assertThat(empty).isEqualTo(new Suggestions.Storefront("HSA"));
    }

    private static PracticeSuggestion suggestion(String title, Scope scope, int attemptsTaken) {
        return new PracticeSuggestion(UUID.randomUUID(), UUID.randomUUID(), title, scope, 2, null, attemptsTaken);
    }

    private static PublishedVersion minimalVersion(
            UUID examId, int versionNo, String kindCode, String scope, List<Part> parts, List<Combination> combinations) {
        return new PublishedVersion(
                examId, versionNo, "SERVING", "PUBLISHED", Instant.now(),
                "CODE-" + versionNo, "Exam " + versionNo, null, kindCode, scope, null,
                null, "STANDARD", "PER_PART", 120, BigDecimal.valueOf(100), null, "RAW",
                null, parts, combinations, List.of(), List.of("default"), List.of("default"));
    }
}
