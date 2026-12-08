package vn.unicom.thi360.commerce.classassignment;

import vn.unicom.thi360.audit.TracePathHttp;
import org.junit.jupiter.api.extension.RegisterExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.storefront.FakePublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Listing;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Part;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PartPath;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Section;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPath;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPathPart;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;

@Import(ClassAssignmentTraceIT.FakeExamPortConfig.class)
class ClassAssignmentTraceIT extends AbstractIntegrationTest {

    @TestConfiguration
    static class FakeExamPortConfig {
        @Bean
        @Primary
        FakePublishedExamPort fakePublishedExamPort() {
            return new FakePublishedExamPort();
        }
    }

    @Autowired private FakePublishedExamPort examPort;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalog;

    private final List<UUID> createdClassIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdExamIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID classId : createdClassIds) {
            jdbc.update(
                    """
                    DELETE FROM commerce.entitlement_usage
                    WHERE grant_id IN (
                        SELECT id FROM commerce.entitlement_grant
                        WHERE class_assignment_id IN (
                            SELECT id FROM commerce.class_exam_assignment WHERE class_id = ?
                        )
                    )
                    """,
                    classId);
            jdbc.update(
                    """
                    DELETE FROM commerce.entitlement_grant
                    WHERE class_assignment_id IN (
                        SELECT id FROM commerce.class_exam_assignment WHERE class_id = ?
                    )
                    """,
                    classId);
            jdbc.update(
                    "DELETE FROM commerce.entitlement WHERE source = 'CLASS' AND source_ref = ?",
                    classId);
            jdbc.update("DELETE FROM commerce.class_exam_assignment WHERE class_id = ?", classId);
            jdbc.update(
                    "DELETE FROM classroom.class_member_history WHERE class_id = ? OR related_class_id = ?",
                    classId,
                    classId);
            jdbc.update("DELETE FROM classroom.class_member WHERE class_id = ?", classId);
            jdbc.update("DELETE FROM classroom.class_room WHERE id = ?", classId);
        }
        createdClassIds.clear();

        for (UUID userId : createdUserIds) {
            jdbc.update(
                    """
                    DELETE FROM commerce.entitlement_usage
                    WHERE grant_id IN (
                        SELECT id FROM commerce.entitlement_grant
                        WHERE entitlement_id IN (SELECT id FROM commerce.entitlement WHERE user_id = ?)
                    )
                    """,
                    userId);
            jdbc.update(
                    """
                    DELETE FROM commerce.entitlement_grant
                    WHERE entitlement_id IN (SELECT id FROM commerce.entitlement WHERE user_id = ?)
                    """,
                    userId);
            jdbc.update("DELETE FROM commerce.entitlement WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM classroom.class_member_history WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM classroom.class_member WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        createdUserIds.clear();

        for (UUID examId : createdExamIds) {
            examPort.withdraw(examId);
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        }
        createdExamIds.clear();
    }

    @RegisterExtension final TracePathHttp trace = new TracePathHttp("AUDIT.VIEW","ORDER.VIEW","CLASS.VIEW","ATTEMPT.VIEW");
    @Autowired vn.unicom.thi360.shared.outbox.OutboxRelay relay;
    @Test void pagedMembersFollowTheAssignmentAndStopAfterClassPermissionLoss() throws Exception {
        String tag=suffix();
        UUID room=createClass("TRACE-"+tag,"Trace "+tag);
        addMembers(room,List.of(createStudent("tra."+tag),createStudent("trb."+tag)));
        UUID exam=serveExam("TE-"+tag,"Trace exam","PUBLISHED",false);
        var response=assignExams(room,List.of(exam),2,"SCORE_AND_ANSWERS",true,"Trace");
        UUID assignment=UUID.fromString(response.at("/assignments/0/id").asText());
        while(relay.relayBatch()>0) {}
        UUID event=jdbc.queryForObject("select event_id from audit.operation_transition where transition_key=?",UUID.class,"CLASS_EXAM_ASSIGNED:"+assignment);
        UUID created=jdbc.queryForObject("select id from audit.audit_event where action='CLASS_CREATED' and target_id=?",UUID.class,room.toString());
        TracePathHttp.edge(trace.chain(mockMvc,created,"FORWARD","ASSIGNMENT",null),assignment);
        TracePathHttp.edge(trace.chain(mockMvc,event,"REVERSE","CLASS",null),room);
        var grants=jdbc.queryForList("select id from commerce.entitlement_grant where class_assignment_id=?",UUID.class,assignment);
        var one=trace.chain(mockMvc,event,"FORWARD","GRANT",null);
        UUID cursor=UUID.fromString(one.required("nextAfter").asText());
        var two=trace.chain(mockMvc,event,"FORWARD","GRANT",cursor);
        for(var page:List.of(one,two)) {
            UUID grant=UUID.fromString(page.at("/targets/0/id").asText());
            assertThat(grants).contains(grant);
            UUID issuance=UUID.fromString(page.at("/edges/0/evidenceId").asText());
            String step=TracePathHttp.edge(trace.chain(mockMvc,issuance,"REVERSE","ASSIGNMENT",null),assignment);
            TracePathHttp.edge(trace.chain(mockMvc,issuance,"REVERSE","CLASS",null,step),room);
            assertThat(trace.chain(mockMvc,issuance,"REVERSE","ORDER",null).toString()).isEqualTo("{\"state\":\"NOT_APPLICABLE\"}");
        }
        assertThat(two.at("/targets/0/id")).isNotEqualTo(one.at("/targets/0/id"));
        trace.remove("CLASS.VIEW");
        assertThat(trace.chain(mockMvc,event,"FORWARD","GRANT",cursor).toString()).isEqualTo("{\"state\":\"RESTRICTED\"}");
    }
    private UUID createClass(String code, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/admin/classes")
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"%s\",\"name\":\"%s\"}".formatted(code, name)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(mapper.readTree(result.getResponse().getContentAsString()).path("id").asText());
        createdClassIds.add(id);
        return id;
    }

    private void addMembers(UUID classId, List<UUID> userIds) throws Exception {
        String idsJson = String.join(",", userIds.stream().map(id -> "\"" + id + "\"").toList());
        mockMvc.perform(post("/api/v1/admin/classes/{id}/members", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[%s]}".formatted(idsJson)))
                .andExpect(status().isOk());
    }

    private JsonNode assignExams(
            UUID classId,
            List<UUID> examIds,
            int attemptsGranted,
            String resultView,
            boolean autoGrant,
            String note)
            throws Exception {
        String idsJson = String.join(",", examIds.stream().map(id -> "\"" + id + "\"").toList());
        MvcResult res = mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments", classId)
                        .with(asUser(Permissions.CLASS_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "examIds": [%s],
                                  "attemptsGranted": %d,
                                  "resultView": "%s",
                                  "autoGrantNewMembers": %s,
                                  "note": "%s"
                                }
                                """.formatted(idsJson, attemptsGranted, resultView, autoGrant, note)))
                .andExpect(status().isCreated())
                .andReturn();
        return mapper.readTree(res.getResponse().getContentAsString());
    }

    private UUID createStudent(String username) {
        UUID userId = Ids.newId();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId,
                String.format("U%06d", seq),
                username,
                username.toLowerCase(),
                "Học viên " + username,
                username + "@test.local",
                username.toLowerCase() + "@test.local",
                now,
                userId,
                now,
                userId);
        createdUserIds.add(userId);
        return userId;
    }

    private UUID serveExam(String code, String name, String status, boolean withListing) {
        UUID examId = Ids.newId();
        UUID kindItemId = catalog.listGroupItems("EXAM").stream()
                .filter(i -> "HSA".equalsIgnoreCase(i.code()))
                .findFirst()
                .orElseThrow()
                .id();
        Listing listing = withListing
                ? new Listing(
                        "Tóm tắt " + name,
                        null,
                        null,
                        50_000L,
                        2,
                        true,
                        true,
                        false,
                        null,
                        "SCORE_AND_ANSWERS",
                        "Mô tả",
                        null)
                : null;
        Part part = new Part(
                "part-1",
                1,
                "Định lượng",
                45,
                30,
                30,
                30,
                "ALL",
                null,
                BigDecimal.valueOf(50),
                List.of(),
                List.of(new Section("sec-1", "TOAN", 30, "FORBIDDEN")),
                List.of(),
                List.of(),
                List.of(new PartPath("path-1", 30, BigDecimal.valueOf(50), 45)),
                List.of());
        PublishedVersion version = new PublishedVersion(
                examId,
                1,
                "PUBLISHED",
                status,
                Instant.now(),
                code,
                name,
                kindItemId,
                "HSA",
                "PART",
                "P1",
                null,
                "STANDARD",
                "PER_PART",
                45,
                BigDecimal.valueOf(50),
                null,
                null,
                listing,
                List.of(part),
                List.of(),
                List.of(),
                List.of("path-1"),
                List.of("path-1"),
                "Làm bài nghiêm túc.");
        ServingPath servingPath = new ServingPath(
                "path-1",
                1,
                List.of(),
                30,
                BigDecimal.valueOf(50),
                45,
                List.of(new ServingPathPart("part-1", "Định lượng", 30, BigDecimal.valueOf(50), 45)),
                List.of());
        examPort.serve(new ServingExam(examId, status, version, List.of(servingPath)));
        createdExamIds.add(examId);
        return examId;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 6);
    }
}
