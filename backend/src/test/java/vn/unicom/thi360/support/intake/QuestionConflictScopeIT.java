package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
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
import org.springframework.http.MediaType;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.support.intake.spi.AiSourceReader;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake.QuestionConflict;

@Import(QuestionConflictScopeIT.AiSources.class)
class QuestionConflictScopeIT extends SupportHttpFixture {
    private static final String DESK = "/api/v1/admin/support/tickets";

    @TestConfiguration
    static class AiSources {
        @Bean
        StubAiSourceReader stubAiSourceReader() {
            return new StubAiSourceReader();
        }
    }

    static class StubAiSourceReader implements AiSourceReader {
        final Map<UUID, AiSource> store = new ConcurrentHashMap<>();

        @Override
        public Optional<AiSource> read(UUID outputId) {
            return Optional.ofNullable(store.get(outputId));
        }
    }

    @Autowired QuestionConflictIntake conflicts;
    @Autowired StubAiSourceReader aiSources;

    @Test
    void enforcesSupportViewQueueScopeAndPlatformAdminBypassOnDetailAndAiSource() throws Exception {
        UUID questionId = UUID.randomUUID();
        UUID outputId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T09:15:00Z");
        aiSources.store.put(
                outputId,
                new AiSourceReader.AiSource(
                        outputId,
                        "EXPLANATION",
                        "vi",
                        1,
                        1,
                        now,
                        now,
                        Map.of("questionId", questionId.toString()),
                        Map.of("whyCorrect", "Sum of 4 terms is 26."),
                        new AiSourceReader.QuestionContext(
                                questionId,
                                3,
                                "HSA-Q104",
                                "Find the sum of the first 4 terms.",
                                List.of(
                                        new AiSourceReader.Option("A", "20", false, false),
                                        new AiSourceReader.Option("B", "26", true, false)),
                                "WRONG",
                                "A",
                                "B")));

        UUID outputId2 = UUID.randomUUID();
        aiSources.store.put(
                outputId2,
                new AiSourceReader.AiSource(
                        outputId2,
                        "EXPLANATION",
                        "vi",
                        1,
                        1,
                        now,
                        now,
                        Map.of("questionId", questionId.toString()),
                        Map.of("whyCorrect", "Sum of 4 terms is 26."),
                        null));

        UUID ticketInIntake = conflicts.report(new QuestionConflict(questionId, 3, "Note disagrees with stem", outputId));
        UUID ticketInOtherQueue = conflicts.report(new QuestionConflict(UUID.randomUUID(), 2, "Other queue conflict", outputId2));
        UUID ungrantedQueue = UUID.randomUUID();
        jdbc.update("UPDATE support.ticket SET queue_id = ? WHERE id = ?", ungrantedQueue, ticketInOtherQueue);

        var learner = login(true, WEB);
        UUID otherTicket = create(learner, WEB);

        newAccount();
        staff(QUEUE, "USER.VIEW");
        var noSupportView = login(true, null);
        read(noSupportView, DESK + "/" + ticketInIntake).andExpect(status().isForbidden());
        read(noSupportView, DESK + "/" + ticketInIntake + "/ai-source").andExpect(status().isForbidden());

        newAccount();
        staff(UUID.randomUUID(), "SUPPORT.VIEW");
        var wrongQueueStaff = login(true, null);
        read(wrongQueueStaff, DESK + "/" + ticketInIntake).andExpect(status().isNotFound());
        read(wrongQueueStaff, DESK + "/" + ticketInIntake + "/ai-source").andExpect(status().isNotFound());
        assertThat(ok(read(wrongQueueStaff, DESK + "/search?filterVersion=1&category=QUESTION")).required("items")).isEmpty();

        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var grantedStaff = login(true, null);
        var detail = ok(read(grantedStaff, DESK + "/" + ticketInIntake));
        assertThat(detail.at("/ticket/ticketId").asText()).isEqualTo(ticketInIntake.toString());
        assertThat(detail.at("/destination/kind").asText()).isEqualTo("AI_OUTPUT");
        assertThat(detail.at("/destination/key").asText()).isEqualTo(outputId.toString());

        var source = ok(read(grantedStaff, DESK + "/" + ticketInIntake + "/ai-source"));
        assertThat(source.required("outputId").asText()).isEqualTo(outputId.toString());
        assertThat(source.required("feature").asText()).isEqualTo("EXPLANATION");
        assertThat(source.at("/question/questionId").asText()).isEqualTo(questionId.toString());
        assertThat(source.at("/question/versionNo").asInt()).isEqualTo(3);

        read(grantedStaff, DESK + "/" + ticketInOtherQueue).andExpect(status().isNotFound());
        read(grantedStaff, DESK + "/" + ticketInOtherQueue + "/ai-source").andExpect(status().isNotFound());
        read(grantedStaff, DESK + "/" + otherTicket + "/ai-source").andExpect(status().isNotFound());

        Cookie platformCookie = platformAdminCookie();
        var platformDetailRes = mockMvc.perform(get(DESK + "/" + ticketInOtherQueue).cookie(platformCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var platformDetail = mapper.readTree(platformDetailRes.getContentAsByteArray());
        assertThat(platformDetail.at("/ticket/ticketId").asText()).isEqualTo(ticketInOtherQueue.toString());
        assertThat(platformDetail.required("queueId").asText()).isEqualTo(ungrantedQueue.toString());
        assertThat(platformDetail.required("channel").asText()).isEqualTo("SYSTEM");

        var platformSourceRes = mockMvc.perform(get(DESK + "/" + ticketInOtherQueue + "/ai-source").cookie(platformCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var platformSource = mapper.readTree(platformSourceRes.getContentAsByteArray());
        assertThat(platformSource.required("outputId").asText()).isEqualTo(outputId2.toString());
        assertThat(platformSource.at("/content/whyCorrect").asText()).isEqualTo("Sum of 4 terms is 26.");

        var platformSearchRes = mockMvc.perform(get(DESK + "/search?filterVersion=1&category=QUESTION").cookie(platformCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var platformSearch = mapper.readTree(platformSearchRes.getContentAsByteArray());
        assertThat(platformSearch.required("items"))
                .extracting(n -> n.required("ticketId").asText())
                .contains(ticketInIntake.toString(), ticketInOtherQueue.toString());

        var platformHistoryRes = mockMvc.perform(get(DESK + "/" + ticketInOtherQueue + "/history").cookie(platformCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var platformHistory = mapper.readTree(platformHistoryRes.getContentAsByteArray());
        assertThat(platformHistory.required("items")).isEmpty();
    }

    private Cookie platformAdminCookie() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        return response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
    }
}
