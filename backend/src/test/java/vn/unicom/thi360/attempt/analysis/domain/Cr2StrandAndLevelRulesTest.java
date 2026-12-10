package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.domain.ProgressCalculator.SubjectInfo;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class Cr2StrandAndLevelRulesTest {

    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final UUID VAN = UUID.fromString("00000000-0000-7000-8200-000000000202");
    private static final Instant NOW = Instant.parse("2026-12-10T09:00:00Z");

    @Test
    void ac106_math97QuestionsChapterFallbackExcludesSub10PercentChaptersAndComputesLevelAndWilsonLabel() {
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        UUID chLarge1 = registerChapter(chains, "CH-L1", "Giải tích");
        UUID chLarge2 = registerChapter(chains, "CH-L2", "Hình học");

        // 2*16 + 13*3 + 8*3 + 2 null MAPID = 97
        List<UUID> questionLeaves = new ArrayList<>(97);
        for (int i = 0; i < 16; i++) questionLeaves.add(chLarge1);
        for (int i = 0; i < 16; i++) questionLeaves.add(chLarge2);
        for (int i = 1; i <= 13; i++) {
            UUID small = registerChapter(chains, "CH-S" + i, "Chương nhỏ " + i);
            for (int k = 0; k < 3; k++) questionLeaves.add(small);
        }
        for (int i = 1; i <= 8; i++) {
            UUID extra = registerChapter(chains, "CH-E" + i, "Chương rải " + i);
            for (int k = 0; k < 3; k++) questionLeaves.add(extra);
        }
        questionLeaves.add(null);
        questionLeaves.add(null);
        assertThat(questionLeaves).hasSize(97);

        UUID examId = UUID.randomUUID();
        List<AttemptFact> attempts = splitIntoAttempts(
                examId, TOAN, questionLeaves, 78, new int[] {33, 32, 32});

        PracticeAnalysisEngine.AnalysisResult res = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                attempts,
                new KnowledgeAncestry(chains),
                List.of(),
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics")),
                Map.of());

        assertThat(res.ruleVersion()).isEqualTo(3);
        assertThat(res.scopeLevel().code()).isEqualTo("GOOD");
        assertThat(res.scopeLevel().rate()).isCloseTo(78.0 / 97.0, within(1e-12));
        assertThat(res.strandsBySubject().get(TOAN))
                .extracting(Strand::name)
                .containsExactlyInAnyOrder("Giải tích", "Hình học");
        assertThat(res.strandsBySubject().get(TOAN)).allSatisfy(s -> {
            assertThat(s.source()).isEqualTo(Strand.Source.CHAPTER);
            assertThat(s.sampleCount()).isEqualTo(16);
            assertThat(s.isCovered()).isTrue();
        });
        assertThat(res.subjectRows().getFirst().coverageUnknown()).isFalse();
        assertThat(res.scopeLabel()).isInstanceOf(Label.Strength.class);
    }

    @Test
    void ac107_subject30QuestionsChapterFallbackExcludesSub10PercentFromMissingStrands() {
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        UUID chA = registerChapter(chains, "CH-A", "Chương A");
        UUID chB = registerChapter(chains, "CH-B", "Chương B");

        // 12 + 2 + 8*2 = 30
        List<UUID> qLeaves = new ArrayList<>(30);
        for (int i = 0; i < 12; i++) qLeaves.add(chA);
        for (int i = 0; i < 2; i++) qLeaves.add(chB);
        for (int i = 1; i <= 8; i++) {
            UUID chSmall = registerChapter(chains, "CH-S" + i, "Chương nhỏ " + i);
            qLeaves.add(chSmall);
            qLeaves.add(chSmall);
        }
        assertThat(qLeaves).hasSize(30);

        UUID examId = UUID.randomUUID();
        List<AttemptFact> attempts = splitIntoAttempts(examId, TOAN, qLeaves, 21, new int[] {10, 10, 10});

        PracticeAnalysisEngine.AnalysisResult res = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                attempts,
                new KnowledgeAncestry(chains),
                List.of(),
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics")),
                Map.of());

        assertThat(res.scopeLevel().code()).isEqualTo("NOT_ENOUGH");
        assertThat(res.scopeLevel().rate()).isNull();
        assertThat(res.scopeLabel()).isInstanceOf(Label.NotEnough.class);
        Label.MissingReason missing = ((Label.NotEnough) res.scopeLabel()).missing();
        assertThat(missing.missingQuestions()).isEqualTo(15);
        assertThat(missing.missingAttempts()).isZero();
        assertThat(missing.coverageUnknown()).isFalse();
        assertThat(missing.missingStrands()).isEmpty();
        assertThat(res.strandsBySubject().get(TOAN))
                .extracting(Strand::name)
                .containsExactly("Chương A");
    }

    @Test
    void ac107a_exactTenPercentUnroundedBoundaryAndZeroSampleSafety() {
        assertChapterIncluded(3, 30, true, 2);
        assertChapterIncluded(4, 40, true, 1);
        assertChapterIncluded(4, 41, false, 0);
        assertChapterIncluded(4, 45, false, 0);
        assertChapterIncluded(5, 45, true, 0);

        // Denominator includes items without MAPID: 4 in Chapter C + 46 null MAPID = 50 -> 4/50 = 8% (< 10%), NOT 4/4 = 100%
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        UUID chC = registerChapter(chains, "CH-C", "Chương C");
        List<UUID> mixedLeaves = new ArrayList<>(50);
        for (int i = 0; i < 4; i++) mixedLeaves.add(chC);
        for (int i = 0; i < 46; i++) mixedLeaves.add(null);
        List<AttemptFact> mixedAttempts = splitIntoAttempts(UUID.randomUUID(), TOAN, mixedLeaves, 43, new int[] {20, 15, 15});
        PracticeAnalysisEngine.AnalysisResult mixedRes = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                mixedAttempts,
                new KnowledgeAncestry(chains),
                List.of(),
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics")),
                Map.of());
        assertThat(mixedRes.strandsBySubject().get(TOAN)).isEmpty();
        assertThat(mixedRes.subjectRows().getFirst().coverageUnknown()).isFalse();
        assertThat(mixedRes.scopeLabel()).isInstanceOf(Label.Strength.class);

        // Zero sample with 1 all-blank attempt: no division by zero, no level, NOT_ENOUGH
        UUID examId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        AttemptFact blankAttempt = new AttemptFact(
                attemptId, examId, 1, "Blank", "HSA", "SUBJECT", TOAN, UUID.randomUUID(),
                AttemptState.SCORED, NOW.minusSeconds(60), null, null, null, Set.of(TOAN),
                List.of(new AnswerFact(
                        UUID.randomUUID(), attemptId, UUID.randomUUID(), 1, QuestionType.SINGLE_CHOICE,
                        TOAN, ItemOutcome.BLANK, NOW.minusSeconds(90), NOW.minusSeconds(60), List.of())));
        PracticeAnalysisEngine.AnalysisResult blankRes = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                List.of(blankAttempt),
                KnowledgeAncestry.empty(),
                List.of(),
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics")),
                Map.of());
        assertThat(blankRes.scopeLevel().code()).isEqualTo("NOT_ENOUGH");
        assertThat(blankRes.scopeLabel()).isInstanceOf(Label.NotEnough.class);
        assertThat(((Label.NotEnough) blankRes.scopeLabel()).missing().sampleQuestions()).isZero();
        assertThat(((Label.NotEnough) blankRes.scopeLabel()).missing().sampleAttempts()).isZero();
    }

    @Test
    void ac107b_allChaptersBelowTenPercentIsNotCoverageUnknownWhileNoChaptersIsCoverageUnknownWithLevel() {
        // 100 questions across 20 chapters * 5 questions each (5% each < 10%) -> coverageUnknown = false, strands = [], Wilson label computed!
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        List<UUID> qLeaves = new ArrayList<>(100);
        for (int i = 1; i <= 20; i++) {
            UUID ch = registerChapter(chains, "CH-" + i, "Chương " + i);
            for (int k = 0; k < 5; k++) qLeaves.add(ch);
        }
        UUID examId = UUID.randomUUID();
        List<AttemptFact> twentyChAttempts = splitIntoAttempts(examId, TOAN, qLeaves, 80, new int[] {34, 33, 33});
        PracticeAnalysisEngine.AnalysisResult twentyChRes = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                twentyChAttempts,
                new KnowledgeAncestry(chains),
                List.of(),
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics")),
                Map.of());

        assertThat(twentyChRes.subjectRows().getFirst().coverageUnknown()).isFalse();
        assertThat(twentyChRes.strandsBySubject().get(TOAN)).isEmpty();
        assertThat(twentyChRes.scopeLevel().code()).isEqualTo("GOOD");
        assertThat(twentyChRes.scopeLabel()).isInstanceOf(Label.Strength.class);

        // 50 questions with NO chapter (null MAPID) across 3 attempts -> coverageUnknown = true, HAS level, label NOT_ENOUGH
        List<UUID> nullLeaves = new ArrayList<>(50);
        for (int i = 0; i < 50; i++) nullLeaves.add(null);
        List<AttemptFact> nullAttempts = splitIntoAttempts(examId, TOAN, nullLeaves, 35, new int[] {20, 15, 15});
        PracticeAnalysisEngine.AnalysisResult nullRes = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                nullAttempts,
                KnowledgeAncestry.empty(),
                List.of(),
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics")),
                Map.of());

        assertThat(nullRes.scopeLevel().code()).isEqualTo("FAIR");
        assertThat(nullRes.scopeLevel().rate()).isCloseTo(0.70, within(1e-12));
        assertThat(nullRes.scopeLabel()).isInstanceOf(Label.NotEnough.class);
        assertThat(((Label.NotEnough) nullRes.scopeLabel()).missing().coverageUnknown()).isTrue();
        assertThat(nullRes.subjectRows().getFirst().practiceStatus())
                .isEqualTo(PracticeAnalysisEngine.PracticeStatus.NOT_ENOUGH_SAMPLE);
    }

    @Test
    void ac108_requiredGroupShortageStillGrantsSubjectLevelWhileKeepingLabelNotEnough() {
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        UUID chAlg = registerChapter(chains, "CH-ALG", "Đại số");
        UUID chGeo = registerChapter(chains, "CH-GEO", "Hình học");

        UUID examId = UUID.randomUUID();
        List<RequiredGroupDef> required = List.of(
                new RequiredGroupDef(examId, 1, "TOAN", "Đại số", Set.of(chAlg)),
                new RequiredGroupDef(examId, 1, "TOAN", "Hình học", Set.of(chGeo)));

        List<UUID> qLeaves = new ArrayList<>(50);
        for (int i = 0; i < 47; i++) qLeaves.add(chAlg);
        for (int i = 0; i < 3; i++) qLeaves.add(chGeo);

        List<AttemptFact> attempts = splitIntoAttempts(examId, TOAN, qLeaves, 35, new int[] {20, 15, 15});

        PracticeAnalysisEngine.AnalysisResult res = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                attempts,
                new KnowledgeAncestry(chains),
                required,
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics")),
                Map.of());

        assertThat(res.scopeLevel().code()).isEqualTo("FAIR");
        assertThat(res.scopeLevel().rate()).isCloseTo(0.70, within(1e-12));
        assertThat(res.subjectRows().getFirst().level().code()).isEqualTo("FAIR");
        assertThat(res.subjectRows().getFirst().practiceStatus())
                .isEqualTo(PracticeAnalysisEngine.PracticeStatus.NOT_ENOUGH_SAMPLE);
        assertThat(res.scopeLabel()).isInstanceOf(Label.NotEnough.class);
        Label.MissingReason missing = ((Label.NotEnough) res.scopeLabel()).missing();
        assertThat(missing.missingQuestions()).isZero();
        assertThat(missing.missingAttempts()).isZero();
        assertThat(missing.coverageUnknown()).isFalse();
        assertThat(missing.missingStrands()).hasSize(1);
        assertThat(missing.missingStrands().getFirst().name()).isEqualTo("Hình học");
        assertThat(missing.missingStrands().getFirst().actualCount()).isEqualTo(3);
        assertThat(missing.missingStrands().getFirst().requiredCount()).isEqualTo(5);
    }

    @Test
    void ac108a_mixedExamVersionsWithAndWithoutRequiredGroupsUsesRequiredOnlyAndIsOrderIndependent() {
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        UUID chGeo = registerChapter(chains, "CH-GEO", "Hình học");
        UUID chBig = registerChapter(chains, "CH-BIG", "Đại số lớn");

        UUID examWithReq = UUID.randomUUID();
        UUID examWithoutReq = UUID.randomUUID();
        List<RequiredGroupDef> required = List.of(
                new RequiredGroupDef(examWithReq, 1, "TOAN", "Hình học", Set.of(chGeo)));

        List<UUID> leavesA = new ArrayList<>();
        for (int i = 0; i < 3; i++) leavesA.add(chGeo);
        for (int i = 0; i < 12; i++) leavesA.add(chBig);

        List<UUID> leavesB1 = new ArrayList<>();
        for (int i = 0; i < 20; i++) leavesB1.add(chBig);
        List<UUID> leavesB2 = new ArrayList<>();
        for (int i = 0; i < 15; i++) leavesB2.add(chBig);

        List<AttemptFact> attempts = new ArrayList<>();
        attempts.add(singleAttempt(examWithReq, TOAN, leavesA, 12, NOW.minusSeconds(7200)));
        attempts.add(singleAttempt(examWithoutReq, TOAN, leavesB1, 16, NOW.minusSeconds(3600)));
        attempts.add(singleAttempt(examWithoutReq, TOAN, leavesB2, 12, NOW.minusSeconds(1800)));

        UUID owner = UUID.randomUUID();
        AnalysisScope scope = new AnalysisScope("HSA", TOAN, AnalysisRange.D90);
        Map<UUID, SubjectInfo> dir = Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics"));

        PracticeAnalysisEngine.AnalysisResult forward = PracticeAnalysisEngine.analyze(
                owner, scope, NOW, attempts, new KnowledgeAncestry(chains), required, List.of("TOAN"), dir, Map.of());

        List<AttemptFact> reversed = new ArrayList<>(attempts);
        Collections.reverse(reversed);
        PracticeAnalysisEngine.AnalysisResult backward = PracticeAnalysisEngine.analyze(
                owner, scope, NOW, reversed, new KnowledgeAncestry(chains), required, List.of("TOAN"), dir, Map.of());

        assertThat(forward.scopeLevel().code()).isEqualTo("GOOD");
        assertThat(forward.strandsBySubject().get(TOAN)).hasSize(1);
        assertThat(forward.strandsBySubject().get(TOAN).getFirst().source()).isEqualTo(Strand.Source.REQUIRED_GROUP);
        assertThat(forward.strandsBySubject().get(TOAN).getFirst().name()).isEqualTo("Hình học");
        assertThat(forward.scopeLabel()).isInstanceOf(Label.NotEnough.class);
        Label.MissingReason missing = ((Label.NotEnough) forward.scopeLabel()).missing();
        assertThat(missing.missingStrands()).hasSize(1);
        assertThat(missing.missingStrands().getFirst().name()).isEqualTo("Hình học");
        assertThat(missing.missingStrands().getFirst().missingCount()).isEqualTo(2);

        assertThat(backward.scopeLevel()).isEqualTo(forward.scopeLevel());
        assertThat(backward.scopeLabel()).isEqualTo(forward.scopeLabel());
        assertThat(backward.strandsBySubject().get(TOAN)).isEqualTo(forward.strandsBySubject().get(TOAN));
    }

    @Test
    void ac109_wholeExamLevelFollowsSubjectLevelEligibilityIgnoringStrandGaps() {
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        UUID chAlg = registerChapter(chains, "CH-ALG", "Đại số");
        UUID chGeo = registerChapter(chains, "CH-GEO", "Hình học");
        UUID chRead = registerChapter(chains, "CH-READ", "Đọc hiểu");
        UUID chWrite = registerChapter(chains, "CH-WRITE", "Nghị luận");

        UUID examId = UUID.randomUUID();
        List<RequiredGroupDef> required = List.of(
                new RequiredGroupDef(examId, 1, "TOAN", "Đại số", Set.of(chAlg)),
                new RequiredGroupDef(examId, 1, "TOAN", "Hình học", Set.of(chGeo)),
                new RequiredGroupDef(examId, 1, "VAN", "Đọc hiểu", Set.of(chRead)),
                new RequiredGroupDef(examId, 1, "VAN", "Nghị luận", Set.of(chWrite)));
        Map<UUID, SubjectInfo> dir = Map.of(
                TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics"),
                VAN, new SubjectInfo(VAN, "VAN", "Ngữ văn", "Literature"));

        List<UUID> toanLeaves = new ArrayList<>(50);
        for (int i = 0; i < 47; i++) toanLeaves.add(chAlg);
        for (int i = 0; i < 3; i++) toanLeaves.add(chGeo);
        List<AttemptFact> toanAttempts = splitIntoAttempts(examId, TOAN, toanLeaves, 36, new int[] {15, 15, 20});

        List<UUID> van30Leaves = new ArrayList<>(30);
        for (int i = 0; i < 27; i++) van30Leaves.add(chRead);
        for (int i = 0; i < 3; i++) van30Leaves.add(chWrite);
        List<AttemptFact> van30Attempts = splitIntoAttempts(examId, VAN, van30Leaves, 20, new int[] {10, 10, 10});

        List<AttemptFact> partialExamAttempts = new ArrayList<>();
        partialExamAttempts.addAll(toanAttempts);
        partialExamAttempts.addAll(van30Attempts);

        PracticeAnalysisEngine.AnalysisResult missingVanRes = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", null, AnalysisRange.D90),
                NOW,
                partialExamAttempts,
                new KnowledgeAncestry(chains),
                required,
                List.of("TOAN", "VAN"),
                dir,
                Map.of());

        assertThat(missingVanRes.examLevel().level().code()).isEqualTo("NOT_ENOUGH");
        assertThat(missingVanRes.examLevel().missingSubjects())
                .extracting(ExamLevelCalculator.MissingSubject::nameVi)
                .containsExactly("Ngữ văn");

        // VAN reaches 45/3 still missing REQUIRED strand Nghị luận (3/5) -> exam HAS pooled level 66/95 = FAIR
        List<UUID> van45Leaves = new ArrayList<>(45);
        for (int i = 0; i < 42; i++) van45Leaves.add(chRead);
        for (int i = 0; i < 3; i++) van45Leaves.add(chWrite);
        List<AttemptFact> van45Attempts = splitIntoAttempts(examId, VAN, van45Leaves, 30, new int[] {15, 15, 15});

        List<AttemptFact> fullExamAttempts = new ArrayList<>();
        fullExamAttempts.addAll(toanAttempts);
        fullExamAttempts.addAll(van45Attempts);

        PracticeAnalysisEngine.AnalysisResult bothHaveLevelRes = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", null, AnalysisRange.D90),
                NOW,
                fullExamAttempts,
                new KnowledgeAncestry(chains),
                required,
                List.of("TOAN", "VAN"),
                dir,
                Map.of());

        assertThat(bothHaveLevelRes.examLevel().missingSubjects()).isEmpty();
        assertThat(bothHaveLevelRes.examLevel().level().code()).isEqualTo("FAIR");
        assertThat(bothHaveLevelRes.examLevel().level().rate()).isCloseTo(66.0 / 95.0, within(1e-12));

        // Empty exam (no subjects) -> NOT_ENOUGH, no rate/Wilson, empty missingSubjects
        ExamLevelCalculator.ExamLevel emptyExam = ExamLevelCalculator.compute(List.of());
        assertThat(emptyExam.level().code()).isEqualTo("NOT_ENOUGH");
        assertThat(emptyExam.level().rate()).isNull();
        assertThat(emptyExam.level().wilsonLower()).isNull();
        assertThat(emptyExam.missingSubjects()).isEmpty();

        // Mandatory subjects unpracticed -> NOT_ENOUGH with NOT_PRACTICED missing subjects
        PracticeAnalysisEngine.AnalysisResult unpracticedExam = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", null, AnalysisRange.D90),
                NOW,
                List.of(),
                KnowledgeAncestry.empty(),
                List.of(),
                List.of("TOAN", "VAN"),
                dir,
                Map.of());
        assertThat(unpracticedExam.examLevel().level().code()).isEqualTo("NOT_ENOUGH");
        assertThat(unpracticedExam.examLevel().missingSubjects())
                .extracting(ExamLevelCalculator.MissingSubject::reason)
                .containsOnly(ExamLevelCalculator.REASON_NOT_PRACTICED);
    }

    @Test
    void ac109a_progressCalculatorUsesSameChapterShareFilterForLabelMilestones() {
        // 3 attempts of 15 new questions each -> 45 total across 15 chapters * 3 questions, all CORRECT -> attempt 3 flips NOT_ENOUGH -> STRENGTH
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        List<UUID> leaves = new ArrayList<>(45);
        for (int i = 1; i <= 15; i++) {
            UUID ch = registerChapter(chains, "CH-P" + i, "Chương P" + i);
            for (int k = 0; k < 3; k++) leaves.add(ch);
        }

        UUID examId = UUID.randomUUID();
        List<AttemptFact> attempts = splitIntoAttempts(examId, TOAN, leaves, 45, new int[] {15, 15, 15});
        Map<UUID, SubjectInfo> dir = Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics"));

        PracticeAnalysisEngine.AnalysisResult res = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                attempts,
                new KnowledgeAncestry(chains),
                List.of(),
                List.of("TOAN"),
                dir,
                Map.of());

        assertThat(res.scopeLabel()).isInstanceOf(Label.Strength.class);
        assertThat(res.progressPoints()).hasSize(3);
        assertThat(res.progressPoints().get(2).milestones()).hasSize(1);
        assertThat(res.progressPoints().get(2).milestones().getFirst().fromLabel()).isEqualTo(Label.Code.NOT_ENOUGH);
        assertThat(res.progressPoints().get(2).milestones().getFirst().toLabel()).isEqualTo(Label.Code.STRENGTH);
    }

    private static void assertChapterIncluded(int targetCount, int totalSample, boolean expectedIncluded, int expectedMissing) {
        Map<UUID, List<KnowledgeNode>> chains = new LinkedHashMap<>();
        UUID targetLeaf = registerChapter(chains, "CH-TGT", "Chương biên");
        UUID fillerLeaf = registerChapter(chains, "CH-FILL", "Chương nền");
        List<UUID> leaves = new ArrayList<>(totalSample);
        for (int i = 0; i < targetCount; i++) leaves.add(targetLeaf);
        for (int i = targetCount; i < totalSample; i++) leaves.add(fillerLeaf);

        List<AttemptFact> attempts = splitIntoAttempts(
                UUID.randomUUID(), TOAN, leaves, totalSample, new int[] {totalSample / 3, totalSample / 3, totalSample - 2 * (totalSample / 3)});
        PracticeAnalysisEngine.AnalysisResult res = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                attempts,
                new KnowledgeAncestry(chains),
                List.of(),
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán học", "Mathematics")),
                Map.of());

        List<String> strandNames = res.strandsBySubject().get(TOAN).stream().map(Strand::name).toList();
        if (expectedIncluded) {
            assertThat(strandNames).as("target %d/%d should be included", targetCount, totalSample).contains("Chương biên");
            if (expectedMissing > 0) {
                Label.MissingReason reason = ((Label.NotEnough) res.scopeLabel()).missing();
                assertThat(reason.missingStrands())
                        .anySatisfy(ms -> {
                            assertThat(ms.name()).isEqualTo("Chương biên");
                            assertThat(ms.missingCount()).isEqualTo(expectedMissing);
                        });
            }
        } else {
            assertThat(strandNames).as("target %d/%d should be excluded", targetCount, totalSample).doesNotContain("Chương biên");
        }
    }

    private static UUID registerChapter(Map<UUID, List<KnowledgeNode>> chains, String code, String nameVi) {
        UUID chId = UUID.randomUUID();
        UUID leafId = UUID.randomUUID();
        KnowledgeNode chNode = new KnowledgeNode(chId, code, nameVi, nameVi, (short) 1);
        KnowledgeNode leafNode = new KnowledgeNode(leafId, code + "-L", nameVi + " lá", nameVi, (short) 3);
        chains.put(leafId, List.of(chNode, leafNode));
        return leafId;
    }

    private static List<AttemptFact> splitIntoAttempts(
            UUID examId, UUID subjectId, List<UUID> leafIds, int totalCorrect, int[] attemptSizes) {
        List<AttemptFact> out = new ArrayList<>(attemptSizes.length);
        int cursor = 0;
        for (int a = 0; a < attemptSizes.length; a++) {
            int size = attemptSizes[a];
            List<UUID> slice = leafIds.subList(cursor, cursor + size);
            int correctInSlice = Math.max(0, Math.min(size, totalCorrect - cursor));
            cursor += size;
            Instant fin = NOW.minusSeconds((long) (attemptSizes.length - a) * 3600L);
            out.add(singleAttempt(examId, subjectId, slice, correctInSlice, fin));
        }
        return out;
    }

    private static AttemptFact singleAttempt(
            UUID examId, UUID subjectId, List<UUID> leafIds, int correctCount, Instant finishedAt) {
        UUID attemptId = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>(leafIds.size());
        for (int i = 0; i < leafIds.size(); i++) {
            UUID leafId = leafIds.get(i);
            ItemOutcome outcome = i < correctCount ? ItemOutcome.CORRECT : ItemOutcome.WRONG;
            items.add(new AnswerFact(
                    UUID.randomUUID(),
                    attemptId,
                    UUID.randomUUID(),
                    1,
                    QuestionType.SINGLE_CHOICE,
                    subjectId,
                    outcome,
                    finishedAt.minusSeconds(leafIds.size() - i),
                    finishedAt,
                    leafId == null ? List.of() : List.of(leafId)));
        }
        return new AttemptFact(
                attemptId,
                examId,
                1,
                "Exam",
                "HSA",
                "SUBJECT",
                subjectId,
                UUID.randomUUID(),
                AttemptState.SCORED,
                finishedAt,
                null,
                null,
                null,
                Set.of(subjectId),
                items);
    }
}
