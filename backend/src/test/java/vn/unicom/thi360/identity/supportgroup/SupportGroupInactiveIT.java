package vn.unicom.thi360.identity.supportgroup;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.PermissionCatalog;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

class SupportGroupInactiveIT extends AbstractIntegrationTest {

    private static final String DESK_TICKETS = "/api/v1/admin/support/tickets";
    private static final String DESK_INCIDENTS = "/api/v1/admin/support/incidents";

    @Autowired private SupportGroupAdministration administration;
    @Autowired private SupportGroupDirectory directory;
    @Autowired private SessionStore sessions;
    @Autowired private PermissionCatalog permissionCatalog;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private TransactionTemplate tx;

    @Value("${thi360.security.admin-origins[0]}")
    private String adminOrigin;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void suspendedGroupAllowsExistingWorkAndBlocksNewTransfersAndIncidents(boolean platformActor) throws Exception {
        UUID activeGroup = directory.intakeGroupId();
        var platform = createPlatformAdmin();
        setSecurity(platform);
        String suffix = shortSuffix();
        SupportGroupRecord paymentGroup = administration.create("Hỗ trợ thanh toán " + suffix, "Payment support " + suffix);
        SecurityContextHolder.clearContext();

        var staffP = createStaff(List.of(activeGroup, paymentGroup.id()), "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var colleague = createStaff(List.of(activeGroup, paymentGroup.id()), "SUPPORT.VIEW", "SUPPORT.MODIFY");
        ActorSession actor = platformActor ? platform : staffP;
        ActorSession assigneeInGroup = platformActor ? staffP : colleague;

        UUID learnerId = createLearnerAccount();
        UUID ticketInPayment1 = insertTicket(learnerId, paymentGroup.id());
        UUID ticketInPayment2 = insertTicket(learnerId, paymentGroup.id());
        UUID ticketInActive = insertTicket(learnerId, activeGroup);
        UUID incidentInPayment = insertIncident(paymentGroup.id(), staffP.id());

        setSecurity(platform);
        SupportGroupRecord suspended = administration.suspend(paymentGroup.id(), paymentGroup.version(), null);
        SecurityContextHolder.clearContext();

        mockMvc.perform(post(DESK_TICKETS + "/" + ticketInPayment1 + "/assignments")
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("expectedVersion", 0))))
                .andExpect(status().isOk());
        assertThat(ticketAssigneeOf(ticketInPayment1)).isEqualTo(actor.id());

        mockMvc.perform(post(DESK_TICKETS + "/" + ticketInPayment1 + "/assignments")
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "expectedVersion", 1,
                                "recipient", Map.of("realm", "APP", "id", assigneeInGroup.id())))))
                .andExpect(status().isOk());
        assertThat(ticketAssigneeOf(ticketInPayment1)).isEqualTo(assigneeInGroup.id());

        mockMvc.perform(post(DESK_TICKETS + "/" + ticketInPayment1 + "/replies")
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "expectedVersion", 2,
                                "messageKey", UUID.randomUUID().toString(),
                                "text", "Đã tiếp nhận và kiểm tra"))))
                .andExpect(status().isOk());

        mockMvc.perform(post(DESK_TICKETS + "/" + ticketInPayment1 + "/closure")
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "expectedVersion", 3,
                                "conclusion", "Hoàn tất xử lý",
                                "publicResponse", "Phiếu của bạn đã được xử lý xong"))))
                .andExpect(status().isOk());
        assertThat(ticketStateOf(ticketInPayment1)).isEqualTo("RESOLVED");

        mockMvc.perform(post(DESK_TICKETS + "/" + ticketInPayment2 + "/transfers")
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "expectedVersion", 0,
                                "destinationQueueId", activeGroup,
                                "reason", "Chuyển sang nhóm đang hoạt động"))))
                .andExpect(status().isOk());
        assertThat(ticketQueueOf(ticketInPayment2)).isEqualTo(activeGroup);

        mockMvc.perform(patch(DESK_INCIDENTS + "/" + incidentInPayment)
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "expectedRevision", 0,
                                "title", "Cập nhật sự cố cũ",
                                "scopeIds", List.of()))))
                .andExpect(status().isOk());
        assertThat(incidentTitleOf(incidentInPayment)).isEqualTo("Cập nhật sự cố cũ");

        long incidentsBeforeReject = countIncidentsInQueue(paymentGroup.id());
        long supportAuditsBeforeReject = countSupportAudits();

        mockMvc.perform(post(DESK_TICKETS + "/" + ticketInActive + "/transfers")
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "expectedVersion", 0,
                                "destinationQueueId", paymentGroup.id(),
                                "reason", "Thử chuyển vào nhóm tạm ngưng"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT_GROUP_INACTIVE"));

        mockMvc.perform(post(DESK_TICKETS + "/" + ticketInActive + "/transfers")
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "expectedVersion", 0,
                                "destinationQueueId", paymentGroup.id(),
                                "recipient", Map.of("realm", "APP", "id", staffP.id()),
                                "reason", "Thử chuyển kèm người nhận vào nhóm tạm ngưng"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT_GROUP_INACTIVE"));

        mockMvc.perform(post(DESK_INCIDENTS)
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "queueId", paymentGroup.id(),
                                "title", "Sự cố mới trong nhóm tạm ngưng"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT_GROUP_INACTIVE"));

        assertThat(ticketQueueOf(ticketInActive)).isEqualTo(activeGroup);
        assertThat(countIncidentsInQueue(paymentGroup.id())).isEqualTo(incidentsBeforeReject);
        assertThat(countSupportAudits()).isEqualTo(supportAuditsBeforeReject);

        setSecurity(platform);
        administration.reopen(paymentGroup.id(), suspended.version(), null);
        SecurityContextHolder.clearContext();

        mockMvc.perform(post(DESK_TICKETS + "/" + ticketInActive + "/transfers")
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "expectedVersion", 0,
                                "destinationQueueId", paymentGroup.id(),
                                "reason", "Nhóm đã mở lại"))))
                .andExpect(status().isOk());
        assertThat(ticketQueueOf(ticketInActive)).isEqualTo(paymentGroup.id());

        mockMvc.perform(post(DESK_INCIDENTS)
                        .with(asActor(actor))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "queueId", paymentGroup.id(),
                                "title", "Sự cố sau khi mở lại nhóm"))))
                .andExpect(status().isOk());
        assertThat(countIncidentsInQueue(paymentGroup.id())).isEqualTo(incidentsBeforeReject + 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void inFlightTransferAndNewIncidentFailWith409WhenSuspendCommitsFirst(boolean platformActor) throws Exception {
        UUID activeGroup = directory.intakeGroupId();
        var platform = createPlatformAdmin();
        setSecurity(platform);
        String suffix = shortSuffix();
        SupportGroupRecord targetGroup = administration.create("Nhóm chặn " + suffix, "Race target " + suffix);
        SecurityContextHolder.clearContext();

        var staff = createStaff(List.of(activeGroup, targetGroup.id()), "SUPPORT.VIEW", "SUPPORT.MODIFY");
        ActorSession caller = platformActor ? platform : staff;
        UUID learnerId = createLearnerAccount();
        UUID ticketId = insertTicket(learnerId, activeGroup);

        long incidentsBefore = countIncidentsInQueue(targetGroup.id());
        long supportAuditsBefore = countSupportAudits();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var transferOutcome = tx.execute(status -> {
                int leaderPid = pid();
                setSecurity(platform);
                try {
                    administration.suspend(targetGroup.id(), targetGroup.version(), null);
                } finally {
                    SecurityContextHolder.clearContext();
                }
                var peer = CompletableFuture.supplyAsync(() -> {
                    try {
                        var result = mockMvc.perform(post(DESK_TICKETS + "/" + ticketId + "/transfers")
                                        .with(asActor(caller))
                                        .header("Origin", adminOrigin)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsBytes(Map.of(
                                                "expectedVersion", 0,
                                                "destinationQueueId", targetGroup.id(),
                                                "reason", "Lệnh mở trước khi tạm ngưng"))))
                                .andReturn()
                                .getResponse();
                        return new HttpOutcome(result.getStatus(), mapper.readTree(result.getContentAsByteArray()).path("code").asText());
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }, pool);

                await().atMost(Duration.ofSeconds(12)).until(() -> hasBlockedPeer(leaderPid));
                return peer;
            });

            HttpOutcome outcome = transferOutcome.get(15, SECONDS);
            assertThat(outcome.status()).isEqualTo(409);
            assertThat(outcome.code()).isEqualTo("SUPPORT_GROUP_INACTIVE");
        }
        assertThat(ticketQueueOf(ticketId)).isEqualTo(activeGroup);
        assertThat(countSupportAudits()).isEqualTo(supportAuditsBefore);

        setSecurity(platform);
        SupportGroupRecord reopened = administration.reopen(targetGroup.id(), versionOf(targetGroup.id()), null);
        SecurityContextHolder.clearContext();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var incidentOutcome = tx.execute(status -> {
                int leaderPid = pid();
                setSecurity(platform);
                try {
                    administration.suspend(targetGroup.id(), reopened.version(), null);
                } finally {
                    SecurityContextHolder.clearContext();
                }
                var peer = CompletableFuture.supplyAsync(() -> {
                    try {
                        var result = mockMvc.perform(post(DESK_INCIDENTS)
                                        .with(asActor(caller))
                                        .header("Origin", adminOrigin)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsBytes(Map.of(
                                                "queueId", targetGroup.id(),
                                                "title", "Sự cố mở trước khi tạm ngưng"))))
                                .andReturn()
                                .getResponse();
                        return new HttpOutcome(result.getStatus(), mapper.readTree(result.getContentAsByteArray()).path("code").asText());
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }, pool);

                await().atMost(Duration.ofSeconds(12)).until(() -> hasBlockedPeer(leaderPid));
                return peer;
            });

            HttpOutcome outcome = incidentOutcome.get(15, SECONDS);
            assertThat(outcome.status()).isEqualTo(409);
            assertThat(outcome.code()).isEqualTo("SUPPORT_GROUP_INACTIVE");
        }
        assertThat(countIncidentsInQueue(targetGroup.id())).isEqualTo(incidentsBefore);
        assertThat(countSupportAudits()).isEqualTo(supportAuditsBefore);
    }

    private ActorSession createStaff(List<UUID> queues, String... permCodes) {
        UUID id = Ids.newId();
        String name = "sg.staff." + shortSuffix();
        jdbc.update("""
                INSERT INTO identity.user_account(id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'Support Staff', 1, 2)
                """, id, name, name, name);
        UUID roleId = Ids.newId();
        String roleCode = "sg.role." + shortSuffix();
        jdbc.update("INSERT INTO identity.role(id, code, code_normalized, name, access) VALUES (?, ?, ?, ?, 1)",
                roleId, roleCode, roleCode, roleCode);
        jdbc.update("INSERT INTO identity.user_role(user_id, role_id) VALUES (?, ?)", id, roleId);
        for (String code : permCodes) {
            jdbc.update("""
                    INSERT INTO identity.role_permission(role_id, permission_id)
                    SELECT ?, id FROM identity.permission WHERE code = ?
                    """, roleId, code);
        }
        for (UUID q : queues) {
            jdbc.update("""
                    INSERT INTO identity.ops_group_grant(realm, principal_id, kind, group_key)
                    VALUES ('APP', ?, 'QUEUE', ?)
                    """, id, q.toString());
        }
        String sid = "sg-staff-sid-" + UUID.randomUUID();
        sessions.createSession(sid, id, Realm.APP, LoginChannel.WEB);
        PermissionSet perms = permissionCatalog.encodeCodes(List.of(permCodes));
        return new ActorSession(id, name, Realm.APP, sid, perms);
    }

    private ActorSession createPlatformAdmin() {
        UUID id = Ids.newId();
        String name = "sg.master." + shortSuffix();
        jdbc.update("INSERT INTO identity.platform_admin(id, username, full_name) VALUES (?, ?, 'Platform Admin')",
                id, name);
        String sid = "sg-master-sid-" + UUID.randomUUID();
        sessions.createSession(sid, id, Realm.MASTER, LoginChannel.WEB);
        return new ActorSession(id, name, Realm.MASTER, sid, PermissionSet.all(permissionCatalog.allCodes()));
    }

    private UUID createLearnerAccount() {
        UUID id = Ids.newId();
        String name = "sg.owner." + shortSuffix();
        jdbc.update("""
                INSERT INTO identity.user_account(id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'Learner Owner', 1, 2)
                """, id, name, name, name);
        return id;
    }

    private UUID insertTicket(UUID ownerId, UUID queueId) {
        UUID id = Ids.newId();
        jdbc.update("""
                INSERT INTO support.ticket(id, owner_id, request_key, fingerprint, queue_id, category, channel, received_at)
                VALUES (?, ?, ?, ?, ?, 'OTHER', 'WEB', ?)
                """, id, ownerId, "rk-" + id, new byte[] {1, 2, 3}, queueId, Timestamp.from(Instant.now()));
        return id;
    }

    private UUID insertIncident(UUID queueId, UUID creatorId) {
        UUID id = Ids.newId();
        jdbc.update("""
                INSERT INTO support.incident(id, queue_id, created_by, creator_realm, created_at, title)
                VALUES (?, ?, ?, 'APP', ?, 'Sự cố có sẵn')
                """, id, queueId, creatorId, Timestamp.from(Instant.now()));
        return id;
    }

    private static RequestPostProcessor asActor(ActorSession actor) {
        var token = new CurrentUserAuthenticationToken(
                new CurrentUser(actor.id(), actor.username(), actor.realm(), Access.MANAGE, actor.permissions()),
                actor.sid(),
                LoginChannel.WEB);
        return authentication(token);
    }

    private static void setSecurity(ActorSession actor) {
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new CurrentUserAuthenticationToken(
                new CurrentUser(actor.id(), actor.username(), actor.realm(), Access.MANAGE, actor.permissions()),
                actor.sid(),
                LoginChannel.WEB));
        SecurityContextHolder.setContext(ctx);
    }

    private UUID ticketQueueOf(UUID ticketId) {
        return jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id = ?", UUID.class, ticketId);
    }

    private UUID ticketAssigneeOf(UUID ticketId) {
        return jdbc.queryForObject("SELECT assignee_id FROM support.ticket WHERE id = ?", UUID.class, ticketId);
    }

    private String ticketStateOf(UUID ticketId) {
        return jdbc.queryForObject("SELECT state FROM support.ticket WHERE id = ?", String.class, ticketId);
    }

    private String incidentTitleOf(UUID incidentId) {
        return jdbc.queryForObject("SELECT title FROM support.incident WHERE id = ?", String.class, incidentId);
    }

    private long countIncidentsInQueue(UUID queueId) {
        Long c = jdbc.queryForObject(
                "SELECT count(*) FROM support.incident WHERE queue_id = ?", Long.class, queueId);
        return c == null ? 0L : c;
    }

    private long countSupportAudits() {
        Long c = jdbc.queryForObject(
                "SELECT count(*) FROM shared.outbox_event WHERE topic = 'audit' AND payload->>'module' = 'support'",
                Long.class);
        return c == null ? 0L : c;
    }

    private int versionOf(UUID id) {
        Integer v = jdbc.queryForObject("SELECT version FROM identity.support_group WHERE id = ?", Integer.class, id);
        return v == null ? 0 : v;
    }

    private int pid() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private boolean hasBlockedPeer(int leaderPid) {
        Integer blocked = jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                Integer.class,
                leaderPid);
        return blocked != null && blocked > 0;
    }

    private static String shortSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record ActorSession(UUID id, String username, Realm realm, String sid, PermissionSet permissions) {}

    private record HttpOutcome(int status, String code) {}
}
