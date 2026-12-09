package vn.unicom.thi360.attempt.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.ItemSpec;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.KnowledgeChain;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.TopicQuotaSpec;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Tag("perf")
@Import(AttemptTestFixtures.MutableClockConfig.class)
class PracticeAnalysisPerfIT extends AbstractIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-09T08:00:00Z");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;

    private AnalysisFixtures fixtures;

    @BeforeEach
    void setUp() {
        mutableClock.setAt(NOW);
        fixtures = new AnalysisFixtures(jdbc);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void ac8_computes200AttemptsAnd10000ItemsWithinOneSecondAndReusesAnalysisRun() throws Exception {
        UUID student = fixtures.createStudent("perf-200x50");
        List<KnowledgeChain> chains = new ArrayList<>();
        for (int c = 0; c < 5; c++) {
            chains.add(fixtures.insertKnowledgeChain("P" + c, "Chương " + c, "Bài " + c, "Lá " + c));
        }

        List<TopicQuotaSpec> quotas = new ArrayList<>();
        for (int c = 0; c < 5; c++) {
            quotas.add(new TopicQuotaSpec("Mạch " + c, "REQUIRED", Set.of(chains.get(c).chapterId())));
        }
        UUID exam = fixtures.insertPublishedExamVersion(
                AnalysisFixtures.HSA_KIND_ID, "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID, "HSA Toán Perf",
                Map.of("TOAN", quotas));

        // 200 attempts x 50 items = 10,000 answers across 80 days (within D90)
        for (int a = 0; a < 200; a++) {
            Instant finishedAt = NOW.minusSeconds((200L - a) * 3600L * 8L);
            List<ItemSpec> items = new ArrayList<>(50);
            for (int q = 0; q < 50; q++) {
                KnowledgeChain chain = chains.get(q % chains.size());
                ItemOutcome outcome = (q % 5 == 0) ? ItemOutcome.WRONG : ItemOutcome.CORRECT;
                items.add(ItemSpec.simple(
                        UUID.randomUUID(),
                        AnalysisFixtures.TOAN_ID,
                        outcome,
                        finishedAt.minusSeconds(60 - q),
                        List.of(chain.leafId())));
            }
            fixtures.insertAttempt(
                    student, exam, 1, "HSA Toán Perf", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                    AttemptState.SCORED, null, finishedAt, null, null, items);
        }

        String url = "/api/v1/me/practice-analysis?kind=HSA&subjectItemId=" + AnalysisFixtures.TOAN_ID + "&range=D90";

        // Warm up JVM classloading & JDBC statements on a 1-attempt warmup student (never touches target student).
        UUID warmup = fixtures.createStudent("perf-warmup");
        fixtures.insertAttempt(
                warmup, exam, 1, "HSA Toán Perf", "HSA", "SUBJECT", AnalysisFixtures.TOAN_ID,
                AttemptState.SCORED, null, NOW.minusSeconds(3600), null, null,
                List.of(ItemSpec.simple(UUID.randomUUID(), AnalysisFixtures.TOAN_ID, ItemOutcome.CORRECT,
                        NOW.minusSeconds(3610), List.of(chains.getFirst().leafId()))));
        mockMvc.perform(get(url).with(AttemptTestFixtures.asExamUser(warmup, "warmup")))
                .andExpect(status().isOk());

        long t0 = System.nanoTime();
        MvcResult firstRes = mockMvc.perform(get(url).with(AttemptTestFixtures.asExamUser(student, "perf")))
                .andExpect(status().isOk())
                .andReturn();
        long firstMs = (System.nanoTime() - t0) / 1_000_000L;

        JsonNode firstBody = objectMapper.readTree(firstRes.getResponse().getContentAsString());
        assertThat(firstBody.at("/summary/attemptCount").asInt()).isEqualTo(200);
        assertThat(firstBody.at("/summary/countableCount").asInt()).isEqualTo(10_000);
        assertThat(firstBody.at("/progress")).hasSize(200);
        assertThat(firstBody.at("/scopeLabel/code").asText()).isEqualTo("STRENGTH");
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(1);

        long t1 = System.nanoTime();
        MvcResult secondRes = mockMvc.perform(get(url).with(AttemptTestFixtures.asExamUser(student, "perf")))
                .andExpect(status().isOk())
                .andReturn();
        long secondMs = (System.nanoTime() - t1) / 1_000_000L;

        JsonNode secondBody = objectMapper.readTree(secondRes.getResponse().getContentAsString());
        assertThat(secondBody.path("analysisRunId").asText()).isEqualTo(firstBody.path("analysisRunId").asText());
        assertThat(fixtures.countAnalysisRuns(student)).isEqualTo(1);

        System.out.printf("PERF PracticeAnalysis 200 attempts / 10,000 items: first=%dms, second=%dms%n", firstMs, secondMs);
        assertThat(firstMs).as("first computation ms").isLessThanOrEqualTo(1_000L);
        assertThat(secondMs).as("second computation ms").isLessThanOrEqualTo(1_000L);
    }
}
