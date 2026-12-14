package vn.unicom.thi360.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.shared.api.NotFoundException;

@ExtendWith(OutputCaptureExtension.class)
@Import(TraceIdFilterTests.TraceProbeController.class)
class TraceIdFilterTests extends AbstractIntegrationTest {

    static final AtomicReference<String> OBSERVED_MDC_TRACE_ID = new AtomicReference<>();

    @RestController
    @RequestMapping("/api/v1/trace-probe")
    static class TraceProbeController {

        @GetMapping("/ok")
        String ok() {
            OBSERVED_MDC_TRACE_ID.set(MDC.get(TraceIdFilter.MDC_TRACE_ID));
            return "ok";
        }

        @GetMapping("/fail")
        String fail() {
            OBSERVED_MDC_TRACE_ID.set(MDC.get(TraceIdFilter.MDC_TRACE_ID));
            throw new NotFoundException("Không tìm thấy");
        }

        @GetMapping(value = "/sse", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        SseEmitter sse() throws IOException {
            SseEmitter emitter = new SseEmitter(5_000L);
            emitter.send(SseEmitter.event().name("ready").data("{}", MediaType.TEXT_PLAIN));
            emitter.complete();
            return emitter;
        }
    }

    @Test
    void reusesIncomingRequestId_propagatesToMdcHeaderAndApiError_clearsMdc_andLogsAccessWithoutQuery(
            CapturedOutput output) throws Exception {
        OBSERVED_MDC_TRACE_ID.set(null);

        mockMvc.perform(get("/api/v1/trace-probe/fail?secret=123")
                        .with(asStudent())
                        .header(TraceIdFilter.REQUEST_ID_HEADER, "incoming-trace-42"))
                .andExpect(status().isNotFound())
                .andExpect(header().string(TraceIdFilter.REQUEST_ID_HEADER, "incoming-trace-42"))
                .andExpect(jsonPath("$.traceId").value("incoming-trace-42"));

        assertThat(OBSERVED_MDC_TRACE_ID.get()).isEqualTo("incoming-trace-42");
        assertThat(MDC.get(TraceIdFilter.MDC_TRACE_ID)).isNull();

        String accessLine = output.getOut().lines()
                .filter(l -> l.contains("thi360.access") && l.contains("trace=incoming-trace-42"))
                .findFirst()
                .orElseThrow();

        assertThat(accessLine)
                .contains("GET /api/v1/trace-probe/fail")
                .doesNotContain("secret=123")
                .contains("method=\"GET\"")
                .contains("path=\"/api/v1/trace-probe/fail\"")
                .contains("status=\"404\"")
                .contains("durationMs=\"");
    }

    @Test
    void generatesRequestIdWhenAbsent_andSkipsAccessLogForActuator(CapturedOutput output) throws Exception {
        OBSERVED_MDC_TRACE_ID.set(null);

        var pingResult = mockMvc.perform(get("/api/v1/trace-probe/ok").with(asStudent()))
                .andExpect(status().isOk())
                .andReturn();

        String generatedId = pingResult.getResponse().getHeader(TraceIdFilter.REQUEST_ID_HEADER);
        assertThat(generatedId).isNotBlank();
        assertThat(OBSERVED_MDC_TRACE_ID.get()).isEqualTo(generatedId);
        assertThat(MDC.get(TraceIdFilter.MDC_TRACE_ID)).isNull();

        mockMvc.perform(get("/actuator/health")
                        .header(TraceIdFilter.REQUEST_ID_HEADER, "actuator-trace-99"))
                .andExpect(status().isOk())
                .andExpect(header().string(TraceIdFilter.REQUEST_ID_HEADER, "actuator-trace-99"));

        assertThat(output.getOut())
                .doesNotContain("GET /actuator/health")
                .doesNotContain("trace=actuator-trace-99");
    }

    @Test
    void rejectsInvalidOrOversizedRequestId_andGeneratesSafeReplacement() throws Exception {
        for (String invalidHeader : new String[] {
            "bad id with spaces",
            "-starts-with-dash",
            "   ",
            "a".repeat(129)
        }) {
            OBSERVED_MDC_TRACE_ID.set(null);
            var res = mockMvc.perform(get("/api/v1/trace-probe/fail")
                            .with(asStudent())
                            .header(TraceIdFilter.REQUEST_ID_HEADER, invalidHeader))
                    .andExpect(status().isNotFound())
                    .andReturn();

            String generated = res.getResponse().getHeader(TraceIdFilter.REQUEST_ID_HEADER);
            assertThat(generated)
                    .isNotBlank()
                    .isNotEqualTo(invalidHeader.trim())
                    .hasSizeLessThanOrEqualTo(128);
            assertThat(OBSERVED_MDC_TRACE_ID.get()).isEqualTo(generated);
            assertThat(res.getResponse().getContentAsString()).contains("\"traceId\":\"" + generated + "\"");
        }

        String maxValidId = "a".repeat(128);
        mockMvc.perform(get("/api/v1/trace-probe/ok")
                        .with(asStudent())
                        .header(TraceIdFilter.REQUEST_ID_HEADER, maxValidId))
                .andExpect(status().isOk())
                .andExpect(header().string(TraceIdFilter.REQUEST_ID_HEADER, maxValidId));
    }

    @Test
    void logsSingleAccessLineForAsyncSseOpenWithoutTokenOrSid(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/api/v1/trace-probe/sse?token=secret-query-token")
                        .with(asStudent())
                        .header(TraceIdFilter.REQUEST_ID_HEADER, "sse-open-trace-1"))
                .andExpect(request().asyncStarted())
                .andExpect(status().isOk());

        List<String> okLines = output.getOut().lines()
                .filter(l -> l.contains("thi360.access") && l.contains("trace=sse-open-trace-1"))
                .toList();

        assertThat(okLines).hasSize(1);
        assertThat(okLines.getFirst())
                .contains("GET /api/v1/trace-probe/sse")
                .contains("status=\"200\"")
                .doesNotContain("secret-query-token")
                .doesNotContain("test-sid");

        mockMvc.perform(get("/api/v1/trace-probe/sse")
                        .header(TraceIdFilter.REQUEST_ID_HEADER, "sse-denied-trace-1")
                        .header("Authorization", "Bearer secret-jwt-token-value"))
                .andExpect(status().isUnauthorized());

        List<String> deniedLines = output.getOut().lines()
                .filter(l -> l.contains("thi360.access") && l.contains("trace=sse-denied-trace-1"))
                .toList();

        assertThat(deniedLines).hasSize(1);
        assertThat(deniedLines.getFirst())
                .contains("GET /api/v1/trace-probe/sse")
                .contains("status=\"401\"")
                .doesNotContain("secret-jwt-token-value");
    }
}
