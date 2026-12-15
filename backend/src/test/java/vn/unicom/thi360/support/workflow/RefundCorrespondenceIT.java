package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.time.LocalDate;
import java.util.*;

class RefundCorrespondenceIT extends SupportHttpFixture {
    static final List<String> COMPLETE = List.of("ORDER_CODE", "LOGIN_NAME", "DESCRIPTION");

    @BeforeEach
    void seedBusinessCalendar() {
        jdbc.update("DELETE FROM support.business_calendar_year WHERE year IN (2019, 2020)");
        jdbc.update(
                "INSERT INTO support.business_calendar_year(id, year, source, version) VALUES (?, 2020, 'test-calendar', 1)",
                UUID.randomUUID());
        jdbc.update(
                "INSERT INTO support.business_calendar_holiday(id, calendar_year, holiday_date) VALUES (?, 2020, ?)",
                UUID.randomUUID(),
                Date.valueOf(LocalDate.of(2020, 1, 1)));
    }

    @AfterEach
    void cleanupBusinessCalendar() {
        jdbc.update("DELETE FROM support.business_calendar_year WHERE year IN (2019, 2020)");
    }

    @Test
    void emailCompletenessAndHumanReplyUseTheirOwnEvidenceAndFrozenCalendar() throws Exception {
        var student = login(false, ANDROID);
        UUID ticket = create(student, ANDROID);
        var original = ok(read(student, TICKETS + "/" + ticket)).required("receivedAt");
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var desk = login(true, null);
        String ticketPath = "/api/v1/admin/support/tickets/" + ticket;
        String path = ticketPath + "/refund-clock", write = path + "/evidence";
        ok(
                send(
                        desk,
                        null,
                        ticketPath + "/channel-receipts",
                        Map.of(
                                "expectedVersion",
                                0,
                                "channel",
                                "EMAIL",
                                "sourceReference",
                                "technical-fixture-" + key(),
                                "receivedAt",
                                "2020-12-10T01:00:00Z")));
        var blank = ok(read(desk, path));
        assertThat(blank.required("validEmail").isNull()).isTrue();
        assertThat(blank.required("window").asText()).isEqualTo("UNKNOWN");
        var incident = stamp(1, "INCIDENT", "2020-12-10T02:00:00Z", null, null);
        ok(send(desk, null, write, incident));
        var incomplete = stamp(2, "EMAIL", "2020-12-10T02:30:00Z", List.of("LOGIN_NAME"), null);
        String incompleteChange =
                ok(send(desk, null, write, incomplete)).required("transitionId").asText();
        ok(
                send(
                        desk,
                        null,
                        write,
                        stamp(
                                3,
                                "SUPPLEMENT_REQUEST",
                                "2020-12-10T02:45:00Z",
                                null,
                                incompleteChange)));
        var pending = ok(read(desk, path));
        assertThat(pending.required("response").asText()).isEqualTo("UNKNOWN");
        assertThat(pending.required("firstEmail").required("evidenceId").asText())
                .isEqualTo(incomplete.get("evidenceId").toString());
        var valid = stamp(4, "EMAIL", "2020-12-10T03:00:00Z", COMPLETE, null);
        String validChange = ok(send(desk, null, write, valid)).required("transitionId").asText();
        send(
                        desk,
                        null,
                        write,
                        stamp(5, "HUMAN_RESPONSE", "2020-12-10T02:59:00Z", null, validChange))
                .andExpect(status().isBadRequest());
        var missed = ok(read(desk, path));
        assertThat(missed.required("response").asText()).isEqualTo("DUE_UNANSWERED");
        assertThat(missed.required("responseDueAt").asText()).isEqualTo("2020-12-15T10:30:00Z");
        var reply = stamp(5, "HUMAN_RESPONSE", "2020-12-15T10:30:00Z", null, validChange);
        ok(send(desk, null, write, reply));
        var result = ok(read(desk, path));
        assertThat(result.required("window").asText()).isEqualTo("WITHIN_WINDOW");
        assertThat(result.required("response").asText()).isEqualTo("ON_TIME");
        assertThat(result.required("ruleVersion").asText()).isEqualTo("VALID_EMAIL_3D_V1");
        assertThat(result.required("calendars").required("2020").required("version").asText())
                .isEqualTo("v1");
        assertThat(result.required("validEmail").required("effectiveAt"))
                .isNotEqualTo(result.required("validEmail").required("recordedAt"));
        String after =
                jdbc.queryForObject(
                        "SELECT (payload->'after')::text FROM shared.outbox_event WHERE"
                            + " payload->>'action'='TICKET_CLOCK_ATTESTED' AND"
                            + " payload->'after'->>'sourceResultId'=?",
                        String.class,
                        validChange);
        assertThat(mapper.readTree(after))
                .isEqualTo(mapper.valueToTree(Map.of("sourceResultId", validChange)));
        assertThat(ok(read(student, TICKETS + "/" + ticket)).required("receivedAt"))
                .isEqualTo(original);
        newAccount();
        staff(UUID.randomUUID(), "SUPPORT.VIEW", "SUPPORT.MODIFY");
        read(login(true, null), path).andExpect(status().isNotFound());
    }

    @Test
    void localDaySevenIsInclusiveAndMissingAnnualCoverageIsNotADeadline() throws Exception {
        var student = login(false, ANDROID);
        UUID first = create(student, ANDROID), second = create(student, ANDROID);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var agent = login(true, null);
        for (boolean late : List.of(false, true)) {
            String p = "/api/v1/admin/support/tickets/" + (late ? second : first) + "/refund-clock";
            var email =
                    stamp(
                            0,
                            "EMAIL",
                            late ? "2019-12-17T17:00:00Z" : "2019-12-17T16:59:59Z",
                            COMPLETE,
                            null);
            ok(send(agent, null, p + "/evidence", email));
            ok(
                    send(
                            agent,
                            null,
                            p + "/evidence",
                            stamp(1, "INCIDENT", "2019-12-10T01:00:00Z", null, null)));
            var result = ok(read(agent, p));
            assertThat(result.required("submissionClosesExclusive").asText())
                    .isEqualTo("2019-12-17T17:00:00Z");
            assertThat(result.required("window").asText())
                    .isEqualTo(late ? "OUTSIDE_WINDOW" : "WITHIN_WINDOW");
            assertThat(result.required("response").asText()).isEqualTo("UNKNOWN");
            assertThat(result.required("responseDueAt").isNull()).isTrue();
            assertThat(result.required("missingCalendarYear").asInt()).isEqualTo(2019);
            email.put("expectedVersion", 2);
            send(agent, null, p + "/evidence", email).andExpect(status().isConflict());
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT version FROM support.ticket WHERE id=?",
                                    Long.class,
                                    late ? second : first))
                    .isEqualTo(2L);
        }
    }

    private static Map<String, Object> stamp(
            int version, String kind, String at, List<String> fields, String related) {
        Map<String, Object> values =
                new HashMap<>(
                        Map.of(
                                "expectedVersion",
                                version,
                                "kind",
                                kind,
                                "effectiveAt",
                                at,
                                "evidenceId",
                                UUID.randomUUID()));
        if (fields != null) values.put("emailFields", fields);
        if (related != null) values.put("relatedEmail", related);
        return values;
    }
}
