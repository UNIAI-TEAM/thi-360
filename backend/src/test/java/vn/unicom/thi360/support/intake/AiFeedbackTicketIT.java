package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import vn.unicom.thi360.support.intake.spi.AiSourceReader;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;

@Import(AiFeedbackTicketIT.AiFeedbackBeans.class)
class AiFeedbackTicketIT extends SupportHttpFixture {
    private static final String DESK = "/api/v1/admin/support/tickets";

    @TestConfiguration
    static class AiFeedbackBeans {
        @Bean
        StubPublishedAiFeedback stubPublishedAiFeedback() {
            return new StubPublishedAiFeedback();
        }

        @Bean
        StubAiSourceReader stubAiSourceReader() {
            return new StubAiSourceReader();
        }
    }

    static class StubPublishedAiFeedback implements PublishedAiFeedback {
        final Map<UUID, Reference> refs = new ConcurrentHashMap<>();

        @Override
        public Optional<Reference> openForSupport(UUID owner, UUID snapshotId) {
            return Optional.ofNullable(refs.get(snapshotId))
                    .filter(r -> r.ownerId().equals(owner));
        }

        @Override
        public List<UUID> suggestedSnapshotIds(UUID owner, int limit) {
            return refs.values().stream()
                    .filter(r -> r.ownerId().equals(owner))
                    .map(Reference::snapshotId)
                    .limit(limit)
                    .toList();
        }
    }

    static class StubAiSourceReader implements AiSourceReader {
        final Map<UUID, AiSource> store = new ConcurrentHashMap<>();

        @Override
        public Optional<AiSource> read(UUID outputId) {
            return Optional.ofNullable(store.get(outputId));
        }
    }

    @Autowired StubPublishedAiFeedback feedback;
    @Autowired StubAiSourceReader aiSources;

    @Test
    void iosAndWebAiFeedbackTicketsRouteToSameQueueAndExposeAiSourceToDesk() throws Exception {
        var learnerIos = login(false, IOS);
        var learnerWeb = login(true, WEB);
        UUID ownerA = account.getId();
        UUID outputIos = UUID.randomUUID();
        UUID outputWeb = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        Instant publishedAt = Instant.parse("2026-12-09T08:15:00Z");

        feedback.refs.put(outputIos, new PublishedAiFeedback.Reference(ownerA, UUID.randomUUID(), outputIos));
        feedback.refs.put(outputWeb, new PublishedAiFeedback.Reference(ownerA, UUID.randomUUID(), outputWeb));
        aiSources.store.put(
                outputIos,
                new AiSourceReader.AiSource(
                        outputIos,
                        "EXPLANATION",
                        "vi",
                        1,
                        2,
                        publishedAt,
                        publishedAt,
                        Map.of("itemId", UUID.randomUUID().toString()),
                        Map.of("whyCorrect", "u5 = 2 + 4*3 = 14", "whyChosenWrong", "17 is u6"),
                        new AiSourceReader.QuestionContext(
                                questionId,
                                1,
                                "HSA-MATH-01",
                                "Sequence u1 = 2, d = 3. Find u5.",
                                List.of(
                                        new AiSourceReader.Option("A", "11", false, false),
                                        new AiSourceReader.Option("B", "14", true, false),
                                        new AiSourceReader.Option("C", "17", false, true),
                                        new AiSourceReader.Option("D", "20", false, false)),
                                "WRONG",
                                "C",
                                "B")));
        aiSources.store.put(
                outputWeb,
                new AiSourceReader.AiSource(
                        outputWeb,
                        "STRENGTH_WEAKNESS",
                        "en",
                        1,
                        1,
                        publishedAt,
                        publishedAt,
                        Map.of("examKind", "HSA"),
                        Map.of("summary", "Strong algebra, review sequences."),
                        null));

        UUID iosTicket = UUID.fromString(ok(send(learnerIos, IOS, TICKETS, Map.of(
                "requestKey", key(),
                "category", "AI",
                "description", "Explanation step 2 looks wrong",
                "source", Map.of("kind", "AI", "id", outputIos)))).required("ticketId").asText());

        UUID webTicket = UUID.fromString(ok(send(learnerWeb, WEB, TICKETS, Map.of(
                "requestKey", key(),
                "category", "AI",
                "description", "Commentary needs update",
                "source", Map.of("kind", "AI", "id", outputWeb)))).required("ticketId").asText());

        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var staffSession = login(true, null);

        var iosDetail = ok(read(staffSession, DESK + "/" + iosTicket));
        var webDetail = ok(read(staffSession, DESK + "/" + webTicket));
        assertThat(iosDetail.required("queueId").asText()).isEqualTo(QUEUE.toString());
        assertThat(webDetail.required("queueId").asText()).isEqualTo(QUEUE.toString());
        assertThat(iosDetail.required("channel").asText()).isEqualTo("IOS");
        assertThat(webDetail.required("channel").asText()).isEqualTo("WEB");
        assertThat(iosDetail.required("ownerId").asText()).isEqualTo(ownerA.toString());
        assertThat(iosDetail.at("/destination/kind").asText()).isEqualTo("AI_OUTPUT");
        assertThat(iosDetail.at("/destination/key").asText()).isEqualTo(outputIos.toString());
        assertThat(webDetail.at("/destination/kind").asText()).isEqualTo("AI_OUTPUT");
        assertThat(webDetail.at("/destination/key").asText()).isEqualTo(outputWeb.toString());

        var iosSource = ok(read(staffSession, DESK + "/" + iosTicket + "/ai-source"));
        assertThat(iosSource.required("outputId").asText()).isEqualTo(outputIos.toString());
        assertThat(iosSource.at("/content/whyCorrect").asText()).isEqualTo("u5 = 2 + 4*3 = 14");
        assertThat(iosSource.at("/question/stem").asText()).isEqualTo("Sequence u1 = 2, d = 3. Find u5.");
        assertThat(iosSource.at("/question/outcome").asText()).isEqualTo("WRONG");
        assertThat(iosSource.at("/question/options")).hasSize(4);

        var webSource = ok(read(staffSession, DESK + "/" + webTicket + "/ai-source"));
        assertThat(webSource.required("outputId").asText()).isEqualTo(outputWeb.toString());
        assertThat(webSource.required("feature").asText()).isEqualTo("STRENGTH_WEAKNESS");
        assertThat(webSource.path("question").isNull()).isTrue();
    }

    @Test
    void foreignLearnerCannotCreateAiFeedbackTicketForAnotherLearnersOutput() throws Exception {
        UUID ownerA = account.getId();
        UUID outputA = UUID.randomUUID();
        feedback.refs.put(outputA, new PublishedAiFeedback.Reference(ownerA, UUID.randomUUID(), outputA));

        newAccount();
        var learnerB = login(false, IOS);
        assertThat(ok(read(learnerB, ROOT + "/sources?kind=AI"))).isEmpty();

        var before = counts();
        send(learnerB, IOS, TICKETS, Map.of(
                "requestKey", key(),
                "category", "AI",
                "description", "Trying foreign AI output",
                "source", Map.of("kind", "AI", "id", outputA)))
                .andExpect(status().isNotFound());
        assertThat(counts()).isEqualTo(before);
    }
}
