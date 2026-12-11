package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.domain.FocusList.TargetKind;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.domain.PracticeAnalysisEngine.AnalysisResult;
import vn.unicom.thi360.attempt.analysis.domain.PracticeAnalysisEngine.PracticeStatus;
import vn.unicom.thi360.attempt.analysis.domain.PreliminarySelection.Group;
import vn.unicom.thi360.attempt.analysis.domain.PreliminarySelection.MissingUnit;
import vn.unicom.thi360.attempt.analysis.domain.PreliminarySelection.Mode;
import vn.unicom.thi360.attempt.analysis.domain.PreliminarySelection.Target;
import vn.unicom.thi360.attempt.analysis.domain.ProgressCalculator.SubjectInfo;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class PreliminarySelectionTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, VN).toInstant();
    private static final UUID OWNER = UUID.fromString("00000000-0000-7000-8000-000000000001");
    private static final UUID EXAM_ID = UUID.fromString("00000000-0000-7000-8100-000000000001");
    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final UUID TIENGANH = UUID.fromString("00000000-0000-7000-8200-000000000202");
    private static final UUID VAN = UUID.fromString("00000000-0000-7000-8200-000000000203");
    private static final UUID LY = UUID.fromString("00000000-0000-7000-8200-000000000204");
    private static final UUID HOA = UUID.fromString("00000000-0000-7000-8200-000000000205");

    @Test
    void ac111_subjectNotEnoughSelectsFourTargetsInLowerThenHigherOrderAndBoundarySevenTenVsSixNine() {
        UUID t2 = uuid("00000000-0000-7000-8300-000000000001");
        UUID t3 = uuid("00000000-0000-7000-8300-000000000002");
        UUID t4 = uuid("00000000-0000-7000-8300-000000000003");
        UUID t6 = uuid("00000000-0000-7000-8300-000000000004");
        UUID t8 = uuid("00000000-0000-7000-8300-000000000005");

        Map<UUID, List<KnowledgeNode>> ancestryMap = new HashMap<>();
        UUID l2 = registerTopic(ancestryMap, "CH1", t2, "T2", "Chủ đề 2 câu");
        UUID l3 = registerTopic(ancestryMap, "CH1", t3, "T3", "Chủ đề 3 câu");
        UUID l4 = registerTopic(ancestryMap, "CH1", t4, "T4", "Chủ đề 4 câu");
        UUID l6 = registerTopic(ancestryMap, "CH1", t6, "T6", "Chủ đề 6 câu");
        UUID l8 = registerTopic(ancestryMap, "CH1", t8, "T8", "Chủ đề 8 câu");

        List<AnswerFact> items = new ArrayList<>();
        addAnswers(items, TOAN, l2, 0, 2, NOW.minusSeconds(1000));
        addAnswers(items, TOAN, l3, 1, 2, NOW.minusSeconds(900));
        addAnswers(items, TOAN, l4, 4, 0, NOW.minusSeconds(800));
        addAnswers(items, TOAN, l6, 5, 1, NOW.minusSeconds(700));
        addAnswers(items, TOAN, l8, 4, 4, NOW.minusSeconds(600));

        AttemptFact attempt = attempt(TOAN, "SUBJECT", NOW.minusSeconds(60), items);
        AnalysisScope scope = new AnalysisScope("HSA", TOAN, AnalysisRange.D90);

        AnalysisResult r1 = PracticeAnalysisEngine.analyze(
                OWNER, scope, NOW, List.of(attempt),
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());

        assertThat(r1.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(r1.preliminary().targets())
                .extracting(Target::targetId, Target::group, Target::sampleCorrectCount, Target::sampleQuestionCount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(t3, Group.LOWER, 1, 3),
                        org.assertj.core.groups.Tuple.tuple(t8, Group.LOWER, 4, 8),
                        org.assertj.core.groups.Tuple.tuple(t4, Group.HIGHER, 4, 4),
                        org.assertj.core.groups.Tuple.tuple(t6, Group.HIGHER, 5, 6));
        assertThat(r1.preliminary().targets()).noneMatch(t -> t2.equals(t.targetId()));

        List<AnswerFact> shuffled = new ArrayList<>(items);
        Collections.shuffle(shuffled, new Random(17L));
        AnalysisResult r2 = PracticeAnalysisEngine.analyze(
                OWNER, scope, NOW, List.of(attempt(TOAN, "SUBJECT", NOW.minusSeconds(60), shuffled)),
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());
        assertThat(r2.preliminary().targets())
                .extracting(Target::targetId, Target::group)
                .containsExactlyElementsOf(r1.preliminary().targets().stream()
                        .map(t -> org.assertj.core.groups.Tuple.tuple(t.targetId(), t.group()))
                        .toList());

        assertThat(PreliminarySelection.isLowerGroup(7, 10)).isFalse();
        assertThat(PreliminarySelection.isLowerGroup(6, 9)).isTrue();
    }

    @Test
    void ac111a_tieBreaksByLargerSampleThenSmallerTargetIdAndCapsLowerAtThreeHigherAtTwo() {
        UUID t2of4 = uuid("00000000-0000-7000-8300-000000000010");
        UUID t4of8 = uuid("00000000-0000-7000-8300-000000000020");
        UUID tSameLowId = uuid("00000000-0000-7000-8300-000000000030");
        UUID tSameHighId = uuid("00000000-0000-7000-8300-000000000040");
        UUID tLowExtra = uuid("00000000-0000-7000-8300-000000000050");

        Map<UUID, List<KnowledgeNode>> ancestryMap = new HashMap<>();
        UUID l1 = registerTopic(ancestryMap, "CH1", t2of4, "T1", "Chủ đề 2/4");
        UUID l2 = registerTopic(ancestryMap, "CH1", t4of8, "T2", "Chủ đề 4/8");
        UUID l3 = registerTopic(ancestryMap, "CH1", tSameLowId, "T3", "Chủ đề 1/4 A");
        UUID l4 = registerTopic(ancestryMap, "CH1", tSameHighId, "T4", "Chủ đề 1/4 B");
        UUID l5 = registerTopic(ancestryMap, "CH1", tLowExtra, "T5", "Chủ đề 3/5");

        List<AnswerFact> items = new ArrayList<>();
        addAnswers(items, TOAN, l1, 2, 2, NOW.minusSeconds(1000));
        addAnswers(items, TOAN, l2, 4, 4, NOW.minusSeconds(900));
        addAnswers(items, TOAN, l3, 1, 3, NOW.minusSeconds(800));
        addAnswers(items, TOAN, l4, 1, 3, NOW.minusSeconds(700));
        addAnswers(items, TOAN, l5, 3, 2, NOW.minusSeconds(600));

        AnalysisResult res = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", TOAN, AnalysisRange.D90), NOW,
                List.of(attempt(TOAN, "SUBJECT", NOW.minusSeconds(60), items)),
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());

        assertThat(res.preliminary().targets())
                .extracting(Target::targetId, Target::group)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(tSameLowId, Group.LOWER),
                        org.assertj.core.groups.Tuple.tuple(tSameHighId, Group.LOWER),
                        org.assertj.core.groups.Tuple.tuple(t4of8, Group.LOWER));
    }

    @Test
    void ac111b_neutralEvaluatedSubjectIsStandardModeAndStillIncludesNotEnoughTopicNotes() {
        UUID tMain = uuid("00000000-0000-7000-8300-000000000101");
        UUID tSmall = uuid("00000000-0000-7000-8300-000000000102");
        Map<UUID, List<KnowledgeNode>> ancestryMap = new HashMap<>();
        UUID lMain = registerTopic(ancestryMap, "CH1", tMain, "MAIN", "Chủ đề chính");
        UUID lSmall = registerTopic(ancestryMap, "CH1", tSmall, "SMALL", "Chủ đề nhỏ");

        List<AttemptFact> attempts = new ArrayList<>();
        List<AnswerFact> a1 = new ArrayList<>();
        addAnswers(a1, TOAN, lMain, 11, 4, NOW.minusSeconds(5000));
        attempts.add(attempt(TOAN, "SUBJECT", NOW.minusSeconds(4000), a1));

        List<AnswerFact> a2 = new ArrayList<>();
        addAnswers(a2, TOAN, lMain, 11, 4, NOW.minusSeconds(3000));
        attempts.add(attempt(TOAN, "SUBJECT", NOW.minusSeconds(2000), a2));

        List<AnswerFact> a3 = new ArrayList<>();
        addAnswers(a3, TOAN, lMain, 9, 2, NOW.minusSeconds(1000));
        addAnswers(a3, TOAN, lSmall, 2, 2, NOW.minusSeconds(800));
        attempts.add(attempt(TOAN, "SUBJECT", NOW.minusSeconds(500), a3));

        AnalysisResult res = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", TOAN, AnalysisRange.D90), NOW, attempts,
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());

        assertThat(res.scopeLabel().code()).isEqualTo(Label.Code.NEUTRAL);
        assertThat(res.focusItems()).isEmpty();
        assertThat(res.strengthItems()).isEmpty();
        assertThat(res.preliminary().mode()).isEqualTo(Mode.STANDARD);
        assertThat(res.preliminary().missingUnits()).isEmpty();
        assertThat(res.preliminary().targets())
                .extracting(Target::targetId, Target::group, Target::sampleCorrectCount, Target::sampleQuestionCount)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(tSmall, Group.LOWER, 2, 4));
    }

    @Test
    void ac113_wholeExamAllSubjectsNotEnoughSelectsOrderedTargetsAndMissingUnitsIncludingMandatoryUnpracticed() {
        Map<UUID, List<KnowledgeNode>> ancestryMap = new HashMap<>();
        UUID lToan = registerTopic(ancestryMap, "CH_T", uuid("00000000-0000-7000-8300-000000000201"), "T", "Toán T1");
        UUID lAnh = registerTopic(ancestryMap, "CH_E", uuid("00000000-0000-7000-8300-000000000202"), "E", "Anh T1");
        UUID lVan = registerTopic(ancestryMap, "CH_V", uuid("00000000-0000-7000-8300-000000000203"), "V", "Văn T1");

        List<AnswerFact> items = new ArrayList<>();
        addAnswers(items, TOAN, lToan, 8, 12, NOW.minusSeconds(1000));
        addAnswers(items, TIENGANH, lAnh, 15, 0, NOW.minusSeconds(800));
        addAnswers(items, VAN, lVan, 9, 1, NOW.minusSeconds(600));

        AttemptFact full = fullAttempt("HSA Full", NOW.minusSeconds(60), Set.of(TOAN, TIENGANH, VAN), items);

        AnalysisResult res = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", null, AnalysisRange.D90), NOW, List.of(full),
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN", "VAN", "LY"),
                subjectDirectory(), Map.of());

        assertThat(res.scopeLabel()).isNull();
        assertThat(res.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(res.preliminary().targets())
                .extracting(Target::kind, Target::targetId, Target::group)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(TargetKind.SUBJECT, TOAN, Group.LOWER),
                        org.assertj.core.groups.Tuple.tuple(TargetKind.SUBJECT, TIENGANH, Group.HIGHER),
                        org.assertj.core.groups.Tuple.tuple(TargetKind.SUBJECT, VAN, Group.HIGHER));

        assertThat(res.preliminary().missingUnits()).hasSize(4);
        assertThat(res.preliminary().missingUnits())
                .extracting(
                        MissingUnit::targetId,
                        MissingUnit::practiceStatus,
                        u -> u.notEnough() == null ? null : u.notEnough().missing().missingQuestions(),
                        u -> u.notEnough() == null ? null : u.notEnough().missing().missingAttempts())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(TOAN, PracticeStatus.NOT_ENOUGH_SAMPLE, 25, 2),
                        org.assertj.core.groups.Tuple.tuple(TIENGANH, PracticeStatus.NOT_ENOUGH_SAMPLE, 30, 2),
                        org.assertj.core.groups.Tuple.tuple(VAN, PracticeStatus.NOT_ENOUGH_SAMPLE, 35, 2),
                        org.assertj.core.groups.Tuple.tuple(LY, PracticeStatus.UNPRACTICED, null, null));
        assertThat(res.preliminary().missingUnits()).noneMatch(u -> HOA.equals(u.targetId()));
    }

    @Test
    void ac113a_wholeExamMixedEvaluatedSubjectAndNotEnoughSubjectIsStandardWithPreliminaryNote() {
        Map<UUID, List<KnowledgeNode>> ancestryMap = new HashMap<>();
        UUID lToan = registerTopic(ancestryMap, "CH_T", uuid("00000000-0000-7000-8300-000000000301"), "T", "Toán T1");
        UUID lAnh = registerTopic(ancestryMap, "CH_E", uuid("00000000-0000-7000-8300-000000000302"), "E", "Anh T1");

        List<AttemptFact> attempts = new ArrayList<>();
        for (int a = 0; a < 3; a++) {
            List<AnswerFact> items = new ArrayList<>();
            addAnswers(items, TOAN, lToan, 15, 1, NOW.minusSeconds(5000L - a * 1000L));
            if (a == 2) {
                addAnswers(items, TIENGANH, lAnh, 4, 6, NOW.minusSeconds(1000L));
            }
            attempts.add(fullAttempt(
                    "HSA " + a,
                    NOW.minusSeconds(4000L - a * 1000L),
                    a == 2 ? Set.of(TOAN, TIENGANH) : Set.of(TOAN),
                    items));
        }

        AnalysisResult res = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", null, AnalysisRange.D90), NOW, attempts,
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());

        assertThat(res.preliminary().mode()).isEqualTo(Mode.STANDARD);
        assertThat(res.strengthItems()).hasSize(1);
        assertThat(res.strengthItems().getFirst().item().subjectItemId()).isEqualTo(TOAN);
        assertThat(res.preliminary().missingUnits()).isEmpty();
        assertThat(res.preliminary().targets())
                .extracting(Target::kind, Target::targetId, Target::group, Target::sampleCorrectCount, Target::sampleQuestionCount)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(TargetKind.SUBJECT, TIENGANH, Group.LOWER, 4, 10));
    }

    @Test
    void ac113b_and_ac113e_singleSubjectAndWholeExamWithEvaluatedTopicUnderNotEnoughSubject() {
        UUID tWeak = uuid("00000000-0000-7000-8300-000000000401");
        UUID tStrong = uuid("00000000-0000-7000-8300-000000000402");
        Map<UUID, List<KnowledgeNode>> ancestryMap = new HashMap<>();
        UUID lWeak = registerTopic(ancestryMap, "CH1", tWeak, "W", "Chủ đề yếu");
        UUID lStrong = registerTopic(ancestryMap, "CH2", tStrong, "S", "Chủ đề mạnh");

        List<AnswerFact> a1Weak = new ArrayList<>();
        addAnswers(a1Weak, TOAN, lWeak, 0, 13, NOW.minusSeconds(2000));
        List<AnswerFact> a2Weak = new ArrayList<>();
        addAnswers(a2Weak, TOAN, lWeak, 0, 12, NOW.minusSeconds(1000));
        List<AttemptFact> weakAttempts = List.of(
                attempt(TOAN, "SUBJECT", NOW.minusSeconds(1500), a1Weak),
                attempt(TOAN, "SUBJECT", NOW.minusSeconds(500), a2Weak));

        AnalysisResult wholeWeak = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", null, AnalysisRange.D90), NOW, weakAttempts,
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());
        assertThat(wholeWeak.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(wholeWeak.focusItems()).isEmpty();

        AnalysisResult subjectWeak = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", TOAN, AnalysisRange.D90), NOW, weakAttempts,
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());
        assertThat(subjectWeak.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(subjectWeak.focusItems()).hasSize(1);
        assertThat(subjectWeak.focusItems().getFirst().item().topicItemId()).isEqualTo(tWeak);
        assertThat(subjectWeak.preliminary().targets()).noneMatch(t -> tWeak.equals(t.targetId()));

        List<AnswerFact> a1Strong = new ArrayList<>();
        addAnswers(a1Strong, TOAN, lStrong, 13, 0, NOW.minusSeconds(2000));
        List<AnswerFact> a2Strong = new ArrayList<>();
        addAnswers(a2Strong, TOAN, lStrong, 12, 0, NOW.minusSeconds(1000));
        List<AttemptFact> strongAttempts = List.of(
                attempt(TOAN, "SUBJECT", NOW.minusSeconds(1500), a1Strong),
                attempt(TOAN, "SUBJECT", NOW.minusSeconds(500), a2Strong));

        AnalysisResult subjectStrong = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", TOAN, AnalysisRange.D90), NOW, strongAttempts,
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());
        assertThat(subjectStrong.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(subjectStrong.strengthItems()).hasSize(1);
        assertThat(subjectStrong.strengthItems().getFirst().item().topicItemId()).isEqualTo(tStrong);
        assertThat(subjectStrong.preliminary().targets()).noneMatch(t -> tStrong.equals(t.targetId()));

        AnalysisResult wholeStrong = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", null, AnalysisRange.D90), NOW, strongAttempts,
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());
        assertThat(wholeStrong.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(wholeStrong.strengthItems()).hasSize(1);
        assertThat(wholeStrong.strengthItems().getFirst().item().topicItemId()).isEqualTo(tStrong);
    }

    @Test
    void ac113c_and_ac113d_allBlankAttemptAndRepeatBlankAndFirstAttemptOutsideD30() {
        UUID t1 = uuid("00000000-0000-7000-8300-000000000501");
        Map<UUID, List<KnowledgeNode>> ancestryMap = new HashMap<>();
        UUID l1 = registerTopic(ancestryMap, "CH1", t1, "T1", "Chủ đề 1");

        List<AnswerFact> blankItems = List.of(
                blankAnswer(UUID.randomUUID(), TOAN, l1, NOW.minusSeconds(200)),
                blankAnswer(UUID.randomUUID(), TOAN, l1, NOW.minusSeconds(190)),
                blankAnswer(UUID.randomUUID(), TOAN, l1, NOW.minusSeconds(180)));
        AnalysisResult allBlank = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", TOAN, AnalysisRange.D90), NOW,
                List.of(attempt(TOAN, "SUBJECT", NOW.minusSeconds(60), blankItems)),
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());
        assertThat(allBlank.summary().attemptCount()).isEqualTo(1);
        assertThat(allBlank.summary().accuracyRate()).isNull();
        assertThat(allBlank.summary().blankCount()).isEqualTo(3);
        assertThat(allBlank.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(allBlank.preliminary().targets()).isEmpty();

        UUID q1 = UUID.randomUUID();
        UUID q2 = UUID.randomUUID();
        UUID q3 = UUID.randomUUID();
        List<AnswerFact> firstRun = List.of(
                answer(q1, TOAN, l1, ItemOutcome.CORRECT, NOW.minusSeconds(5000)),
                answer(q2, TOAN, l1, ItemOutcome.CORRECT, NOW.minusSeconds(4990)),
                answer(q3, TOAN, l1, ItemOutcome.CORRECT, NOW.minusSeconds(4980)));
        List<AnswerFact> repeatBlank = List.of(
                blankAnswer(q1, TOAN, l1, NOW.minusSeconds(200)),
                blankAnswer(q2, TOAN, l1, NOW.minusSeconds(190)),
                blankAnswer(q3, TOAN, l1, NOW.minusSeconds(180)));
        AnalysisResult repeatRes = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", TOAN, AnalysisRange.D90), NOW,
                List.of(
                        attempt(TOAN, "SUBJECT", NOW.minusSeconds(4000), firstRun),
                        attempt(TOAN, "SUBJECT", NOW.minusSeconds(100), repeatBlank)),
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());
        assertThat(repeatRes.summary().blankCount()).isEqualTo(3);
        assertThat(repeatRes.preliminary().targets()).hasSize(1);
        Target target = repeatRes.preliminary().targets().getFirst();
        assertThat(target.sampleQuestionCount()).isEqualTo(3);
        assertThat(target.sampleCorrectCount()).isEqualTo(3);
        assertThat(target.sampleWrongCount()).isZero();
        assertThat(target.samplePartialCount()).isZero();

        Instant fortyDaysAgo = NOW.minusSeconds(40L * 86400L);
        List<AnswerFact> oldFirstRun = List.of(
                answer(q1, TOAN, l1, ItemOutcome.CORRECT, fortyDaysAgo),
                answer(q2, TOAN, l1, ItemOutcome.CORRECT, fortyDaysAgo.plusSeconds(10)),
                answer(q3, TOAN, l1, ItemOutcome.CORRECT, fortyDaysAgo.plusSeconds(20)));
        List<AnswerFact> recentRepeat = List.of(
                answer(q1, TOAN, l1, ItemOutcome.WRONG, NOW.minusSeconds(200)),
                answer(q2, TOAN, l1, ItemOutcome.WRONG, NOW.minusSeconds(190)),
                answer(q3, TOAN, l1, ItemOutcome.WRONG, NOW.minusSeconds(180)));
        AnalysisResult d30Res = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", TOAN, AnalysisRange.D30), NOW,
                List.of(
                        attempt(TOAN, "SUBJECT", fortyDaysAgo.plusSeconds(60), oldFirstRun),
                        attempt(TOAN, "SUBJECT", NOW.minusSeconds(100), recentRepeat)),
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());
        assertThat(d30Res.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(d30Res.preliminary().targets()).isEmpty();
    }

    @Test
    void subjectMissingUnitsCapAtTenSortedBySampleQuestionsDescendingThenTargetId() {
        Map<UUID, List<KnowledgeNode>> ancestryMap = new HashMap<>();
        List<AnswerFact> items = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            UUID topicId = UUID.fromString(String.format("00000000-0000-7000-8300-0000000010%02d", i));
            UUID leafId = registerTopic(ancestryMap, "CH1", topicId, "T" + i, "Chủ đề " + i);
            int count = i <= 6 ? i : 1;
            addAnswers(items, TOAN, leafId, count, 0, NOW.minusSeconds(2000L - i * 100L));
        }

        AnalysisResult res = PracticeAnalysisEngine.analyze(
                OWNER, new AnalysisScope("HSA", TOAN, AnalysisRange.D90), NOW,
                List.of(attempt(TOAN, "SUBJECT", NOW.minusSeconds(60), items)),
                new KnowledgeAncestry(ancestryMap), List.of(), List.of("TOAN"), subjectDirectory(), Map.of());

        assertThat(res.preliminary().mode()).isEqualTo(Mode.PRELIMINARY);
        assertThat(res.preliminary().missingUnits()).hasSize(10);
        assertThat(res.preliminary().missingUnits().getFirst().notEnough().missing().sampleQuestions()).isEqualTo(6);
        assertThat(res.preliminary().missingUnits().get(5).notEnough().missing().sampleQuestions()).isEqualTo(1);
    }

    private static UUID uuid(String s) {
        return UUID.fromString(s);
    }

    private static Map<UUID, SubjectInfo> subjectDirectory() {
        return Map.of(
                TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics"),
                TIENGANH, new SubjectInfo(TIENGANH, "TIENGANH", "Tiếng Anh", "English"),
                VAN, new SubjectInfo(VAN, "VAN", "Ngữ văn", "Literature"),
                LY, new SubjectInfo(LY, "LY", "Vật lí", "Physics"),
                HOA, new SubjectInfo(HOA, "HOA", "Hoá học", "Chemistry"));
    }

    private static UUID registerTopic(
            Map<UUID, List<KnowledgeNode>> map, String chapterCode, UUID topicId, String topicCode, String topicName) {
        UUID chapterId = UUID.nameUUIDFromBytes(("ch:" + chapterCode).getBytes());
        UUID leafId = UUID.nameUUIDFromBytes(("leaf:" + topicId).getBytes());
        map.put(leafId, List.of(
                new KnowledgeNode(chapterId, chapterCode, "Chương " + chapterCode, "Chapter " + chapterCode, (short) 1),
                new KnowledgeNode(topicId, topicCode, topicName, topicName, (short) 2),
                new KnowledgeNode(leafId, topicCode + "_L", "Dạng " + topicName, "Form " + topicName, (short) 3)));
        return leafId;
    }

    private static void addAnswers(
            List<AnswerFact> sink, UUID subjectId, UUID leafId, int correct, int wrong, Instant baseTime) {
        int seq = 0;
        for (int i = 0; i < correct; i++) {
            sink.add(answer(UUID.randomUUID(), subjectId, leafId, ItemOutcome.CORRECT, baseTime.plusSeconds(seq++)));
        }
        for (int i = 0; i < wrong; i++) {
            sink.add(answer(UUID.randomUUID(), subjectId, leafId, ItemOutcome.WRONG, baseTime.plusSeconds(seq++)));
        }
    }

    private static AnswerFact answer(
            UUID questionId, UUID subjectId, UUID leafId, ItemOutcome outcome, Instant answeredAt) {
        return new AnswerFact(
                UUID.randomUUID(),
                UUID.randomUUID(),
                questionId,
                1,
                QuestionType.SINGLE_CHOICE,
                subjectId,
                outcome,
                answeredAt,
                answeredAt.plusSeconds(30),
                List.of(leafId));
    }

    private static AnswerFact blankAnswer(UUID questionId, UUID subjectId, UUID leafId, Instant finishedAt) {
        return new AnswerFact(
                UUID.randomUUID(),
                UUID.randomUUID(),
                questionId,
                1,
                QuestionType.SINGLE_CHOICE,
                subjectId,
                ItemOutcome.BLANK,
                null,
                finishedAt,
                List.of(leafId));
    }

    private static AttemptFact attempt(UUID subjectId, String scope, Instant finishedAt, List<AnswerFact> rawItems) {
        UUID attemptId = UUID.randomUUID();
        List<AnswerFact> items = rawItems.stream()
                .map(i -> new AnswerFact(
                        i.itemId(), attemptId, i.questionId(), i.questionVersionNo(), i.questionType(),
                        i.subjectItemId(), i.outcome(), i.answerReceivedAt(), finishedAt, i.issuedMapidIds()))
                .toList();
        return new AttemptFact(
                attemptId, EXAM_ID, 1, "HSA Test", "HSA", scope, subjectId, UUID.randomUUID(),
                AttemptState.SCORED, finishedAt, BigDecimal.ZERO, BigDecimal.valueOf(items.size()),
                BigDecimal.valueOf(items.size()), Set.of(subjectId), items);
    }

    private static AttemptFact fullAttempt(
            String name, Instant finishedAt, Set<UUID> subjects, List<AnswerFact> rawItems) {
        UUID attemptId = UUID.randomUUID();
        List<AnswerFact> items = rawItems.stream()
                .map(i -> new AnswerFact(
                        i.itemId(), attemptId, i.questionId(), i.questionVersionNo(), i.questionType(),
                        i.subjectItemId(), i.outcome(), i.answerReceivedAt(), finishedAt, i.issuedMapidIds()))
                .toList();
        return new AttemptFact(
                attemptId, EXAM_ID, 1, name, "HSA", "FULL", null, UUID.randomUUID(),
                AttemptState.SCORED, finishedAt, BigDecimal.ZERO, BigDecimal.valueOf(items.size()),
                BigDecimal.valueOf(items.size()), subjects, items);
    }
}
