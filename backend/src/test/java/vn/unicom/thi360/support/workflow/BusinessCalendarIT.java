package vn.unicom.thi360.support.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.support.workflow.WorkflowCommands.EmailField;
import vn.unicom.thi360.support.workflow.WorkflowCommands.RefundClockKind;
import vn.unicom.thi360.support.workflow.WorkflowCommands.RefundClockStamp;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.CalendarRef;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.Known;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.Milestone;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.MissingYear;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.Rule;

class BusinessCalendarIT extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/admin/support/holidays";
    private static final UUID PLATFORM_ADMIN_ID =
            UUID.fromString("00000000-0000-7000-8000-0000000000ff");

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private BusinessCalendarReader calendarReader;
    @Autowired private BusinessDeadlines deadlines;
    @Autowired private RefundCorrespondence refundCorrespondence;
    @Autowired private SupportGroupDirectory supportGroups;
    @Autowired private TransactionTemplate tx;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private SessionStore sessionStore;

    @Value("${thi360.security.admin-origins[0]}")
    private String adminOrigin;

    private final List<Integer> createdYears = new ArrayList<>();
    private final List<UUID> createdTickets = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID ticketId : createdTickets) {
            jdbc.update("DELETE FROM support.refund_clock_evidence WHERE ticket_id = ?", ticketId);
            jdbc.update("DELETE FROM support.workflow_change WHERE ticket_id = ?", ticketId);
            jdbc.update("DELETE FROM support.ticket WHERE id = ?", ticketId);
        }
        createdTickets.clear();
        if (!createdYears.isEmpty() && tableExists()) {
            for (Integer year : createdYears) {
                jdbc.update("DELETE FROM support.business_calendar_year WHERE year = ?", year);
            }
        }
        createdYears.clear();
    }

    private boolean tableExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'support' AND table_name = 'business_calendar_year'
                )
                """,
                Boolean.class));
    }

    @Test
    void red_saveCalendarAppliesImmediatelyAndMissingYearStaysMissing() throws Exception {
        int configuredYear = 2022;
        int missingYear = 2023;
        createdYears.add(configuredYear);

        mockMvc.perform(get(BASE + "/" + missingYear).with(asUser("SUPPORT.VIEW")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.year").value(missingYear))
                .andExpect(jsonPath("$.configured").value(false))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.holidays").isEmpty());

        var missingOrigin = new Milestone(UUID.randomUUID(), Instant.parse("2023-07-10T03:00:00Z"));
        assertThat(deadlines.calculate(Rule.VALID_EMAIL_3D_V1, missingOrigin))
                .isEqualTo(new MissingYear(Rule.VALID_EMAIL_3D_V1, missingOrigin, missingYear));

        mockMvc.perform(put(BASE + "/" + configuredYear)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2022/01",
                                "holidays", List.of("2022-06-14"),
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.source").value("TB-SYNTH-2022/01"))
                .andExpect(jsonPath("$.holidays[0]").value("2022-06-14"));

        var origin = new Milestone(UUID.randomUUID(), Instant.parse("2022-06-13T03:00:00Z"));
        var result = deadlines.calculate(Rule.VALID_EMAIL_3D_V1, origin);
        assertThat(result).isInstanceOf(Known.class);
        var known = (Known) result;
        assertThat(known.dueAt()).isEqualTo(Instant.parse("2022-06-17T10:30:00Z"));
        assertThat(known.calendars()).containsEntry(
                configuredYear, new CalendarRef("v1", "TB-SYNTH-2022/01"));

        mockMvc.perform(put(BASE + "/" + configuredYear)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2022/02",
                                "holidays", List.of("2022-06-14", "2022-06-15"),
                                "version", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        var updated = (Known) deadlines.calculate(Rule.VALID_EMAIL_3D_V1, origin);
        assertThat(updated.dueAt()).isEqualTo(Instant.parse("2022-06-20T10:30:00Z"));
        assertThat(updated.calendars()).containsEntry(
                configuredYear, new CalendarRef("v2", "TB-SYNTH-2022/02"));
    }

    @Test
    void red_rejectsBlankSourceOutOfYearAndDuplicateDatesAndReturns409OnVersionConflict() throws Exception {
        int year = 2024;
        createdYears.add(year);

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "   ",
                                "holidays", List.of("2024-08-14"),
                                "version", 0))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("source"));

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2024/01",
                                "holidays", List.of("2025-08-14"),
                                "version", 0))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("holidays"));

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2024/01",
                                "holidays", List.of("2024-08-14", "2024-08-14"),
                                "version", 0))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("holidays"));

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2024/WRONG-VERSION",
                                "holidays", List.of("2024-08-14"),
                                "version", 1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2024/01",
                                "holidays", List.of("2024-08-14"),
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2024/STALE",
                                "holidays", List.of("2024-08-15"),
                                "version", 0))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        mockMvc.perform(get(BASE + "/" + year).with(asUser("SUPPORT.VIEW")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.source").value("TB-SYNTH-2024/01"))
                .andExpect(jsonPath("$.holidays[0]").value("2024-08-14"));
    }

    @Test
    void red_enforcesViewAndManagePermissionsAndAllowsPlatformAdmin() throws Exception {
        int year = 2025;
        createdYears.add(year);

        mockMvc.perform(get(BASE).with(asUser("ORDER.VIEW")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE + "/" + year).with(asUser("ORDER.VIEW")))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("ORDER.VIEW"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-NO-PERM",
                                "holidays", List.of(),
                                "version", 0))))
                .andExpect(status().isForbidden());

        int currentVnYear = Year.now(SupportSlaCalendar.ZONE).getValue();
        mockMvc.perform(get(BASE).with(asUser("SUPPORT.VIEW")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentYear").value(currentVnYear))
                .andExpect(jsonPath("$.nextYear").value(currentVnYear + 1))
                .andExpect(jsonPath("$.currentYearConfigured").isBoolean())
                .andExpect(jsonPath("$.nextYearConfigured").isBoolean())
                .andExpect(jsonPath("$.years").isArray());
        mockMvc.perform(get(BASE + "/" + year).with(asUser("SUPPORT.VIEW")))
                .andExpect(status().isOk());
        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.VIEW"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-VIEW-ONLY",
                                "holidays", List.of(),
                                "version", 0))))
                .andExpect(status().isForbidden());

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asPlatformAdmin())
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-PLATFORM-2025",
                                "holidays", List.of("2025-11-12"),
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(get(BASE + "/" + year).with(asUser("SUPPORT.VIEW")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.source").value("TB-PLATFORM-2025"))
                .andExpect(jsonPath("$.holidays[0]").value("2025-11-12"));

        byte[] overviewBytes = mockMvc.perform(get(BASE).with(asUser("SUPPORT.VIEW")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentYear").value(currentVnYear))
                .andExpect(jsonPath("$.nextYear").value(currentVnYear + 1))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        JsonNode overview = mapper.readTree(overviewBytes);
        JsonNode savedSummary = null;
        for (JsonNode item : overview.required("years")) {
            if (item.required("year").asInt() == year) {
                savedSummary = item;
                break;
            }
        }
        assertThat(savedSummary).isNotNull();
        assertThat(savedSummary.required("source").asText()).isEqualTo("TB-PLATFORM-2025");
        assertThat(savedSummary.required("holidayCount").asInt()).isEqualTo(1);
        assertThat(savedSummary.required("version").asInt()).isEqualTo(1);
        assertThat(savedSummary.required("updatedAt").asText()).isNotBlank();
    }

    @Test
    void red_recordsAuditWithAddedRemovedDatesAndVisibleOnAuditApi() throws Exception {
        int year = 2029;
        createdYears.add(year);
        UUID editorId = Ids.newId();
        String editorUsername = "holiday.editor." + editorId.toString().substring(0, 8);

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser(editorId, editorUsername, "SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2029/01",
                                "holidays", List.of("2029-06-11", "2029-06-12"),
                                "version", 0))))
                .andExpect(status().isOk());

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser(editorId, editorUsername, "SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2029/02",
                                "holidays", List.of("2029-06-12", "2029-06-15"),
                                "version", 1))))
                .andExpect(status().isOk());

        while (outboxRelay.relayBatch(500) > 0) {}

        jdbc.update(
                """
                INSERT INTO identity.platform_admin (id, username)
                VALUES (?, 'platform')
                ON CONFLICT (id) DO NOTHING
                """,
                PLATFORM_ADMIN_ID);
        sessionStore.createSession("test-sid", PLATFORM_ADMIN_ID, Realm.MASTER);
        byte[] auditBytes = mockMvc.perform(get("/api/v1/admin/audit-events")
                        .param("targetType", "BUSINESS_CALENDAR")
                        .param("targetId", String.valueOf(year))
                        .param("action", "BUSINESS_CALENDAR_UPDATED")
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        JsonNode items = mapper.readTree(auditBytes).required("items");
        assertThat(items).hasSize(2);

        JsonNode latest = items.get(0);
        assertThat(latest.required("actorId").asText()).isEqualTo(editorId.toString());
        assertThat(latest.required("actorUsername").asText()).isEqualTo(editorUsername);
        assertThat(latest.required("module").asText()).isEqualTo("support");
        assertThat(latest.required("targetLabel").asText()).isEqualTo(String.valueOf(year));
        assertThat(latest.required("after").required("year").asInt()).isEqualTo(year);
        assertThat(latest.required("after").required("source").asText()).isEqualTo("TB-SYNTH-2029/02");
        assertThat(latest.required("after").required("addedDates"))
                .containsExactly(mapper.getNodeFactory().textNode("2029-06-15"));
        assertThat(latest.required("after").required("removedDates"))
                .containsExactly(mapper.getNodeFactory().textNode("2029-06-11"));
    }

    @Test
    void red_updatingCalendarDoesNotChangeAlreadyFrozenDeadline() throws Exception {
        int year = 2022;
        createdYears.add(year);

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2022/V1",
                                "holidays", List.of(),
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        UUID ticketId = insertStubTicket();
        UUID changeId = insertWorkflowChange(ticketId);
        Instant effectiveAt = Instant.parse("2022-06-13T03:00:00Z");
        Instant now = Instant.parse("2022-06-13T04:00:00Z");
        tx.executeWithoutResult(status -> refundCorrespondence.record(
                ticketId,
                changeId,
                new RefundClockStamp(
                        0L,
                        RefundClockKind.EMAIL,
                        UUID.randomUUID(),
                        effectiveAt,
                        Set.of(
                                EmailField.ORDER_CODE,
                                EmailField.LOGIN_NAME,
                                EmailField.DESCRIPTION),
                        null),
                now));

        Timestamp frozenBefore = jdbc.queryForObject(
                "SELECT due_at FROM support.refund_clock_evidence WHERE change_id = ?",
                Timestamp.class,
                changeId);
        assertThat(frozenBefore).isNotNull();
        assertThat(frozenBefore.toInstant()).isEqualTo(Instant.parse("2022-06-16T10:30:00Z"));

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2022/V2",
                                "holidays", List.of("2022-06-14"),
                                "version", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        Timestamp frozenAfter = jdbc.queryForObject(
                "SELECT due_at FROM support.refund_clock_evidence WHERE change_id = ?",
                Timestamp.class,
                changeId);
        assertThat(frozenAfter).isNotNull();
        assertThat(frozenAfter.toInstant()).isEqualTo(Instant.parse("2022-06-16T10:30:00Z"));

        var newResult = (Known) deadlines.calculate(
                Rule.VALID_EMAIL_3D_V1, new Milestone(UUID.randomUUID(), effectiveAt));
        assertThat(newResult.dueAt()).isEqualTo(Instant.parse("2022-06-17T10:30:00Z"));
        assertThat(newResult.calendars()).containsEntry(
                year, new CalendarRef("v2", "TB-SYNTH-2022/V2"));
    }

    @Test
    void databaseConstraintsRejectOutOfYearAndDuplicateHolidaysAndMigrationSeedsNothing() {
        int year = 2028;
        createdYears.add(year);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM support.business_calendar_year WHERE year = ?",
                        Integer.class,
                        year))
                .isZero();

        jdbc.update(
                "INSERT INTO support.business_calendar_year(id, year, source, version) VALUES (?, ?, 'DB-CHECK', 1)",
                Ids.newId(),
                year);
        jdbc.update(
                "INSERT INTO support.business_calendar_holiday(id, calendar_year, holiday_date) VALUES (?, ?, ?)",
                Ids.newId(),
                year,
                LocalDate.of(year, 7, 11));

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO support.business_calendar_holiday(id, calendar_year, holiday_date) VALUES (?, ?, ?)",
                        Ids.newId(),
                        year,
                        LocalDate.of(year, 7, 11)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO support.business_calendar_holiday(id, calendar_year, holiday_date) VALUES (?, ?, ?)",
                        Ids.newId(),
                        year,
                        LocalDate.of(year + 1, 7, 11)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void singleQueryReadHandlesEmptyAndMultipleSortedHolidaysAndConcurrentFirstCreateReturns409() throws Exception {
        int emptyYear = 2030;
        int multiYear = 2032;
        int raceYear = 2033;
        createdYears.addAll(List.of(emptyYear, multiYear, raceYear));

        mockMvc.perform(put(BASE + "/" + emptyYear)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2030/EMPTY",
                                "holidays", List.of(),
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.holidays").isEmpty());

        mockMvc.perform(get(BASE + "/" + emptyYear).with(asUser("SUPPORT.VIEW")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.holidays").isEmpty());
        assertThat(calendarReader.findYear(emptyYear))
                .isPresent()
                .get()
                .satisfies(cal -> {
                    assertThat(cal.source()).isEqualTo("TB-SYNTH-2030/EMPTY");
                    assertThat(cal.holidays()).isEmpty();
                });

        mockMvc.perform(put(BASE + "/" + multiYear)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2032/MULTI",
                                "holidays", List.of("2032-11-18", "2032-03-10", "2032-07-22"),
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.holidays[0]").value("2032-03-10"))
                .andExpect(jsonPath("$.holidays[1]").value("2032-07-22"))
                .andExpect(jsonPath("$.holidays[2]").value("2032-11-18"));

        mockMvc.perform(get(BASE + "/" + multiYear).with(asUser("SUPPORT.VIEW")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.holidays[0]").value("2032-03-10"))
                .andExpect(jsonPath("$.holidays[1]").value("2032-07-22"))
                .andExpect(jsonPath("$.holidays[2]").value("2032-11-18"));
        assertThat(calendarReader.findYear(multiYear))
                .isPresent()
                .get()
                .satisfies(cal -> assertThat(cal.holidays()).containsExactlyInAnyOrder(
                        LocalDate.of(2032, 3, 10),
                        LocalDate.of(2032, 7, 22),
                        LocalDate.of(2032, 11, 18)));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        byte[] bodyA = mapper.writeValueAsBytes(Map.of(
                "source", "TB-SYNTH-2033/A", "holidays", List.of("2033-06-15"), "version", 0));
        byte[] bodyB = mapper.writeValueAsBytes(Map.of(
                "source", "TB-SYNTH-2033/B", "holidays", List.of("2033-06-16"), "version", 0));
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> first = pool.submit(() -> {
                ready.countDown();
                go.await();
                return mockMvc.perform(put(BASE + "/" + raceYear)
                                .with(asUser("SUPPORT.MANAGE"))
                                .header("Origin", adminOrigin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyA))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            });
            Future<Integer> second = pool.submit(() -> {
                ready.countDown();
                go.await();
                return mockMvc.perform(put(BASE + "/" + raceYear)
                                .with(asUser("SUPPORT.MANAGE"))
                                .header("Origin", adminOrigin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bodyB))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            });
            ready.await();
            go.countDown();
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
    }

    @Test
    void red_findYearAndDeadlinesReadConsistentSnapshotWhenUpdatedConcurrently() throws Exception {
        int year = 2031;
        createdYears.add(year);

        mockMvc.perform(put(BASE + "/" + year)
                        .with(asUser("SUPPORT.MANAGE"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "source", "TB-SYNTH-2031/V1",
                                "holidays", List.of("2031-06-10"),
                                "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        AtomicInteger queryCount = new AtomicInteger();
        AtomicBoolean committedV2 = new AtomicBoolean();
        DataSource interleavingDataSource = new DelegatingDataSource(dataSource) {
            @Override
            public Connection getConnection() throws java.sql.SQLException {
                Connection raw = super.getConnection();
                return (Connection) Proxy.newProxyInstance(
                        Connection.class.getClassLoader(),
                        new Class<?>[] {Connection.class},
                        (proxy, method, args) -> {
                            Object result = method.invoke(raw, args);
                            if (result instanceof PreparedStatement ps) {
                                return Proxy.newProxyInstance(
                                        PreparedStatement.class.getClassLoader(),
                                        new Class<?>[] {PreparedStatement.class},
                                        (psProxy, psMethod, psArgs) -> {
                                            Object psResult = psMethod.invoke(ps, psArgs);
                                            if ("executeQuery".equals(psMethod.getName())) {
                                                queryCount.incrementAndGet();
                                                if (committedV2.compareAndSet(false, true)) {
                                                    tx.executeWithoutResult(status -> {
                                                        jdbc.update(
                                                                "UPDATE support.business_calendar_year SET source = ?, version = 2 WHERE year = ?",
                                                                "TB-SYNTH-2031/V2",
                                                                year);
                                                        jdbc.update(
                                                                "DELETE FROM support.business_calendar_holiday WHERE calendar_year = ?",
                                                                year);
                                                        jdbc.update(
                                                                "INSERT INTO support.business_calendar_holiday(id, calendar_year, holiday_date) VALUES (?, ?, ?)",
                                                                Ids.newId(),
                                                                year,
                                                                LocalDate.of(year, 6, 11));
                                                        jdbc.update(
                                                                "INSERT INTO support.business_calendar_holiday(id, calendar_year, holiday_date) VALUES (?, ?, ?)",
                                                                Ids.newId(),
                                                                year,
                                                                LocalDate.of(year, 6, 12));
                                                    });
                                                }
                                            }
                                            return psResult;
                                        });
                            }
                            return result;
                        });
            }
        };

        var interleavingRepo = new JdbcBusinessCalendarRepository(JdbcClient.create(interleavingDataSource));
        var origin = new Milestone(UUID.randomUUID(), Instant.parse("2031-06-09T03:00:00Z"));
        var calculated = (Known) new ConfiguredBusinessDeadlines(interleavingRepo)
                .calculate(Rule.VALID_EMAIL_3D_V1, origin);

        assertThat(calculated.calendars()).containsEntry(year, new CalendarRef("v1", "TB-SYNTH-2031/V1"));
        assertThat(calculated.dueAt()).isEqualTo(Instant.parse("2031-06-13T10:30:00Z"));
        assertThat(queryCount.get()).isEqualTo(1);
    }

    private UUID insertStubTicket() {
        UUID ticketId = Ids.newId();
        UUID ownerId = Ids.newId();
        UUID queueId = supportGroups.intakeGroupId();
        jdbc.update(
                """
                INSERT INTO support.ticket(
                    id, owner_id, request_key, fingerprint, queue_id, category, channel, state, version, received_at)
                VALUES (?, ?, ?, decode('01','hex'), ?, 'ORDER', 'WEB', 'IN_PROGRESS', 1, ?)
                """,
                ticketId,
                ownerId,
                "cal-it-" + ticketId,
                queueId,
                Timestamp.from(Instant.parse("2022-06-13T02:00:00Z")));
        createdTickets.add(ticketId);
        return ticketId;
    }

    private UUID insertWorkflowChange(UUID ticketId) {
        UUID changeId = Ids.newId();
        UUID queueId = supportGroups.intakeGroupId();
        jdbc.update(
                """
                INSERT INTO support.workflow_change(
                    id, ticket_id, ticket_version, scope_version, action, occurred_at, actor_id, actor_realm, queue_id)
                VALUES (?, ?, 1, 0, 'REFUND_CLOCK', ?, ?, 'MASTER', ?)
                """,
                changeId,
                ticketId,
                Timestamp.from(Instant.parse("2022-06-13T04:00:00Z")),
                PLATFORM_ADMIN_ID,
                queueId);
        return changeId;
    }
}
