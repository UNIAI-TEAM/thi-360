package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTParser;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.ObjectStorage;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OpsScopeRevocationIT extends OperationsAccessFixture {

    private static final String EVIDENCE_BUCKET = "ops-revoke-ev-" + UUID.randomUUID();
    private static final String EXPORT_BUCKET = "ops-revoke-exp-" + UUID.randomUUID();
    private static final String MINIO_USER = "ops-revoke";
    private static final String MINIO_SECRET = UUID.randomUUID().toString();
    private static final GenericContainer<?> MINIO =
            new GenericContainer<>("cgr.dev/chainguard/minio:latest")
                    .withEnv("MINIO_ROOT_USER", MINIO_USER)
                    .withEnv("MINIO_ROOT_PASSWORD", MINIO_SECRET)
                    .withCommand("server", "/data")
                    .withExposedPorts(9000)
                    .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000));
    private static final String MINIO_ENDPOINT;

    static {
        MINIO.start();
        MINIO_ENDPOINT = "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000);
        try (S3Client s3 = S3Client.builder()
                .endpointOverride(URI.create(MINIO_ENDPOINT))
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(MINIO_USER, MINIO_SECRET)))
                .build()) {
            s3.createBucket(b -> b.bucket(EVIDENCE_BUCKET));
            s3.createBucket(b -> b.bucket(EXPORT_BUCKET));
        }
    }

    @DynamicPropertySource
    static void registerStorageProperties(DynamicPropertyRegistry registry) {
        registry.add("thi360.s3.endpoint", () -> MINIO_ENDPOINT);
        registry.add("thi360.s3.access-key", () -> MINIO_USER);
        registry.add("thi360.s3.secret-key", () -> MINIO_SECRET);
        registry.add("thi360.s3.bucket", () -> "ordinary-assets");
        registry.add("thi360.support.evidence.bucket", () -> EVIDENCE_BUCKET);
        registry.add("thi360.reporting.export.bucket", () -> EXPORT_BUCKET);
        registry.add("thi360.reporting.export.scheduling-enabled", () -> "true");
        registry.add("thi360.reporting.export.poll-ms", () -> "100");
    }

    @Autowired OperationsScopeAdministration scopeAdmin;
    @Autowired SupportGroupAdministration supportGroups;
    @Autowired ObjectMapper objectMapper;
    @Autowired @Qualifier("supportEvidenceStore") ObjectStorage evidenceStore;
    @Value("${thi360.security.admin-origins[0]}") String adminOrigin;

    private record StaffSession(UUID id, Cookie accessCookie, Cookie xsrfCookie) {}

    @Test
    void groupRemovalInvalidatesQueuedAndReadyExportsEvenAfterRestoration() throws Exception {
        Actor owner = actor("REPORT.VIEW", "REPORT.EXPORT");
        Actor other = actor("REPORT.VIEW", "REPORT.EXPORT");
        group(owner, "METRIC", "COMMERCE");
        group(other, "METRIC", "COMMERCE");
        UUID id = export(owner);
        probe.runJob(id);
        request(owner, "/download/" + id).andExpect(status().isOk());
        request(other, "/download/" + id).andExpect(status().isForbidden());
        jdbc.update("DELETE FROM identity.ops_group_grant WHERE realm = 'APP' AND principal_id = ?", owner.id());
        assertThatThrownBy(() -> probe.runJob(id)).isInstanceOf(ForbiddenException.class);
        request(owner, "/download/" + id).andExpect(status().isForbidden());
        group(owner, "METRIC", "COMMERCE");
        request(owner, "/download/" + id).andExpect(status().isForbidden());
        probe.runJob(export(owner));
    }

    @Test
    void jobsAndOldCookiesObservePermissionRoleAndSessionRemoval() throws Exception {
        Actor owner = actor("REPORT.VIEW", "REPORT.EXPORT");
        group(owner, "METRIC", "COMMERCE");
        UUID first = export(owner);
        jdbc.update("""
                DELETE FROM identity.role_permission WHERE role_id = ?
                AND permission_id = (SELECT id FROM identity.permission WHERE code = 'REPORT.VIEW')
                """, owner.role());
        assertThatThrownBy(() -> probe.runJob(first)).isInstanceOf(ForbiddenException.class);
        request(owner, "/download/" + first).andExpect(status().isForbidden());
        grant(owner.role(), "REPORT.VIEW");
        assertThatThrownBy(() -> probe.runJob(first)).isInstanceOf(ForbiddenException.class);
        UUID second = export(owner);
        jdbc.update("UPDATE identity.role SET status = 2 WHERE id = ?", owner.role());
        assertThatThrownBy(() -> probe.runJob(second)).isInstanceOf(ForbiddenException.class);
        jdbc.update("UPDATE identity.role SET status = 1 WHERE id = ?", owner.role());
        request(owner, "/download/" + second).andExpect(status().isForbidden());
        UUID third = export(owner);
        sessions.deleteSession(owner.session().sessionId());
        assertThatThrownBy(() -> probe.runJob(third)).isInstanceOf(ForbiddenException.class);
        request(owner, "/download/" + third).andExpect(status().isUnauthorized());
    }

    @Test
    void aReplacementPrincipalWithReusedEmailDoesNotInheritAccess() throws Exception {
        Actor old = actor("SUPPORT.VIEW");
        UUID queue = UUID.randomUUID();
        group(old, "QUEUE", queue.toString());
        String email = old.id() + "@example.test";
        jdbc.update("UPDATE identity.user_account SET email=?, email_normalized=?, deleted_at=now() WHERE id=?",
                email, email, old.id());
        Actor replacement = actor("SUPPORT.VIEW");
        jdbc.update("UPDATE identity.user_account SET email=?, email_normalized=? WHERE id=?",
                email, email, replacement.id());
        assertThat(access.queues(replacement.session(), QueueAction.VIEW)).isEmpty();
        UUID ticket = UUID.randomUUID();
        probe.route(ticket, queue);
        request(replacement, "/tickets/" + ticket).andExpect(status().isForbidden());
        request(old, "/tickets/" + ticket).andExpect(status().isForbidden());
    }

    @Test
    void learnerOwnershipChecksCanUsePrincipalHistoryWithoutStaffPermissions() throws Exception {
        Actor learner = actor();
        long before = access.scopeVersion(learner.session());
        jdbc.update("DELETE FROM identity.user_role WHERE user_id = ? AND role_id = ?", learner.id(), learner.role());
        assertThat(access.scopeVersion(learner.session())).isGreaterThan(before);
        assertThatThrownBy(() -> access.queues(learner.session(), QueueAction.VIEW))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void serviceRevocationImmediatelyBlocksNextTicketRequestAndLocksExistingExports() throws Exception {
        ActorRef platform = loginPlatform();
        UUID queue = createSupportGroup("Nhóm thu hồi", "Revoke team");
        Actor staff = actor("SUPPORT.VIEW", "REPORT.VIEW", "REPORT.EXPORT");

        assertThat(scopeAdmin.grant(platform, staff.id(), new QueueScope(queue), "Nhận ca hỗ trợ"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(scopeAdmin.grant(platform, staff.id(), new MetricScope(MetricGroup.COMMERCE), "Xuất báo cáo"))
                .isEqualTo(ScopeChange.CHANGED);

        UUID ticket = UUID.randomUUID();
        probe.route(ticket, queue);
        request(staff, "/tickets/" + ticket).andExpect(status().isOk());

        UUID exportId = export(staff);
        probe.runJob(exportId);
        request(staff, "/download/" + exportId).andExpect(status().isOk());

        assertThat(scopeAdmin.revoke(platform, staff.id(), new QueueScope(queue), "Thu hồi nhóm"))
                .isEqualTo(ScopeChange.CHANGED);
        request(staff, "/tickets/" + ticket).andExpect(status().isForbidden());
        assertThat(access.queues(staff.session(), QueueAction.VIEW)).isEmpty();

        assertThat(scopeAdmin.revoke(platform, staff.id(), new MetricScope(MetricGroup.COMMERCE), "Thu hồi báo cáo"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThatThrownBy(() -> probe.runJob(exportId)).isInstanceOf(ForbiddenException.class);
        request(staff, "/download/" + exportId).andExpect(status().isForbidden());
    }

    @Test
    void revokingScopeImmediatelyHidesRealTicketCountsFileAndExportFromSameSession() throws Exception {
        ActorRef platform = loginPlatform();
        StaffSession staff = loginStaff("SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW", "REPORT.EXPORT");

        UUID revokedQueue = createSupportGroup("Nhóm thanh toán", "Payment team");
        UUID retainedQueue = createSupportGroup("Nhóm giữ lại", "Retained team");

        assertThat(scopeAdmin.grant(platform, staff.id(), new QueueScope(revokedQueue), "Cấp nhóm thanh toán"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(scopeAdmin.grant(platform, staff.id(), new QueueScope(retainedQueue), "Cấp nhóm giữ lại"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(scopeAdmin.grant(platform, staff.id(), new MetricScope(MetricGroup.SUPPORT), "Xem báo cáo hỗ trợ"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(scopeAdmin.grant(platform, staff.id(), new MetricScope(MetricGroup.COMMERCE), "Xuất báo cáo thương mại"))
                .isEqualTo(ScopeChange.CHANGED);

        UUID learnerId = insertActiveLearner();
        String revokedMarker = "revoke-secret-" + UUID.randomUUID();
        String retainedMarker = "retain-visible-" + UUID.randomUUID();
        byte[] fileBytes = EvidenceSamples.pngWithMarker(revokedMarker);

        UUID revokedTicketId = insertRealTicketWithMessage(learnerId, revokedQueue, revokedMarker);
        UUID revokedMessageId = jdbc.queryForObject(
                "SELECT id FROM support.message WHERE ticket_id = ?", UUID.class, revokedTicketId);
        UUID fileId = insertRealEvidenceFile(learnerId, revokedMessageId, fileBytes);
        UUID retainedTicketId = insertRealTicketWithMessage(learnerId, retainedQueue, retainedMarker);

        String listBefore = mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(listBefore).contains(revokedTicketId.toString(), retainedTicketId.toString());

        String searchBefore = mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets/search")
                        .param("filterVersion", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.stateCounts.all").value(2))
                .andExpect(jsonPath("$.stateCounts.newTickets").value(2))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(searchBefore).contains(revokedTicketId.toString(), retainedTicketId.toString());

        mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets/" + revokedTicketId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticket.ticketId").value(revokedTicketId.toString()))
                .andExpect(jsonPath("$.queueId").value(revokedQueue.toString()));

        String messagesBefore = mockMvc.perform(
                        getAs(staff, "/api/v1/admin/support/tickets/" + revokedTicketId + "/messages"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(messagesBefore).contains(revokedMarker, fileId.toString());

        mockMvc.perform(getAs(staff, "/api/v1/admin/support/files/" + fileId + "/content"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(fileBytes));

        UUID supportSnapshotId = createSnapshot(
                staff,
                Map.of(
                        "group", "SUPPORT",
                        "fromDate", "2003-01-01",
                        "toDate", "2003-01-02",
                        "teamId", revokedQueue.toString()));
        mockMvc.perform(getAs(staff, "/api/v1/admin/reports/snapshots/" + supportSnapshotId))
                .andExpect(status().isOk());

        UUID commerceSnapshotId = createSnapshot(
                staff,
                Map.of(
                        "group", "COMMERCE",
                        "fromDate", "2003-01-01",
                        "toDate", "2003-01-02"));
        UUID exportJobId = createExportJob(staff, commerceSnapshotId);
        await().atMost(Duration.ofSeconds(15))
                .until(() -> "READY".equals(exportStage(exportJobId)));

        mockMvc.perform(getAs(staff, "/api/v1/admin/reports/exports/" + exportJobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("READY"));
        byte[] csvBefore = mockMvc.perform(getAs(staff, "/api/v1/admin/reports/exports/" + exportJobId + "/download"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, Matchers.containsString("report.csv")))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(csvBefore).isNotEmpty();
        String descBefore = mockMvc.perform(getAs(staff, "/api/v1/admin/reports/exports/" + exportJobId + "/download")
                        .param("format", "description"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(descBefore).contains(commerceSnapshotId.toString());

        assertThat(scopeAdmin.revoke(platform, staff.id(), new QueueScope(revokedQueue), "Thu hồi nhóm thanh toán"))
                .isEqualTo(ScopeChange.CHANGED);

        String listAfterFirstRevoke = mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(listAfterFirstRevoke)
                .contains(retainedTicketId.toString())
                .doesNotContain(revokedTicketId.toString(), revokedMarker);

        String searchAfterFirstRevoke = mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets/search")
                        .param("filterVersion", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.stateCounts.all").value(1))
                .andExpect(jsonPath("$.stateCounts.newTickets").value(1))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(searchAfterFirstRevoke)
                .contains(retainedTicketId.toString())
                .doesNotContain(revokedTicketId.toString(), revokedMarker);

        String ticketDenied = mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets/" + revokedTicketId))
                .andExpect(status().isNotFound())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(ticketDenied).doesNotContain(revokedMarker);

        String messagesDenied = mockMvc.perform(
                        getAs(staff, "/api/v1/admin/support/tickets/" + revokedTicketId + "/messages"))
                .andExpect(status().isNotFound())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(messagesDenied).doesNotContain(revokedMarker, fileId.toString());

        var fileDenied = mockMvc.perform(getAs(staff, "/api/v1/admin/support/files/" + fileId + "/content"))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andReturn()
                .getResponse();
        assertThat(fileDenied.getContentAsByteArray()).isNotEqualTo(fileBytes);
        assertThat(fileDenied.getContentAsString()).doesNotContain(revokedMarker);
        mockMvc.perform(headAs(staff, "/api/v1/admin/support/files/" + fileId + "/content"))
                .andExpect(status().isNotFound());

        mockMvc.perform(getAs(staff, "/api/v1/admin/reports/snapshots/" + supportSnapshotId))
                .andExpect(status().isForbidden());
        mockMvc.perform(postAdminAs(
                        staff,
                        "/api/v1/admin/reports/snapshots",
                        Map.of(
                                "filterVersion", 1,
                                "filter", Map.of(
                                        "group", "SUPPORT",
                                        "fromDate", "2003-01-01",
                                        "toDate", "2003-01-02",
                                        "teamId", revokedQueue.toString())),
                        null))
                .andExpect(status().isForbidden());

        mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets/" + retainedTicketId))
                .andExpect(status().isOk());

        assertThat(scopeAdmin.revoke(platform, staff.id(), new QueueScope(retainedQueue), "Thu hồi nhóm còn lại"))
                .isEqualTo(ScopeChange.CHANGED);
        mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets/search").param("filterVersion", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.stateCounts.all").value(0))
                .andExpect(jsonPath("$.stateCounts.newTickets").value(0));
        mockMvc.perform(getAs(staff, "/api/v1/admin/support/tickets/" + retainedTicketId))
                .andExpect(status().isNotFound());

        assertThat(scopeAdmin.revoke(platform, staff.id(), new MetricScope(MetricGroup.COMMERCE), "Thu hồi báo cáo"))
                .isEqualTo(ScopeChange.CHANGED);

        for (String suffix : List.of("", "/download", "/download?format=description")) {
            var getResp = mockMvc.perform(getAs(staff, "/api/v1/admin/reports/exports/" + exportJobId + suffix))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                    .andReturn()
                    .getResponse();
            assertThat(getResp.getContentAsByteArray()).isEmpty();
            var headResp = mockMvc.perform(headAs(staff, "/api/v1/admin/reports/exports/" + exportJobId + suffix))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                    .andReturn()
                    .getResponse();
            assertThat(headResp.getContentAsByteArray()).isEmpty();
        }
        assertThat(exportStage(exportJobId)).isEqualTo("REVOKED");
        mockMvc.perform(getAs(staff, "/api/v1/admin/reports/snapshots/" + commerceSnapshotId))
                .andExpect(status().isForbidden());
        mockMvc.perform(postAdminAs(
                        staff,
                        "/api/v1/admin/reports/snapshots",
                        Map.of(
                                "filterVersion", 1,
                                "filter", Map.of(
                                        "group", "COMMERCE",
                                        "fromDate", "2003-01-01",
                                        "toDate", "2003-01-02")),
                        null))
                .andExpect(status().isForbidden());
        mockMvc.perform(postAdminAs(
                        staff,
                        "/api/v1/admin/reports/exports",
                        Map.of("snapshotId", commerceSnapshotId, "detail", "TOTALS"),
                        UUID.randomUUID()))
                .andExpect(status().isForbidden());

        assertThat(scopeAdmin.grant(platform, staff.id(), new MetricScope(MetricGroup.COMMERCE), "Cấp lại sau thu hồi"))
                .isEqualTo(ScopeChange.CHANGED);
        var afterRegrant = mockMvc.perform(
                        getAs(staff, "/api/v1/admin/reports/exports/" + exportJobId + "/download"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andReturn()
                .getResponse();
        assertThat(afterRegrant.getContentAsByteArray()).isEmpty();
    }

    private StaffSession loginStaff(String... codes) throws Exception {
        String name = "ops.real." + UUID.randomUUID().toString().substring(0, 8);
        UUID id = keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(
                name, null, "Ops", "Real", "Valid@1234", true, false, true));
        jdbc.update("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?, ?, ?, ?, 'Ops Real', 1, 2)
                """, id, name, name, name);
        UUID role = UUID.randomUUID();
        String roleCode = "r." + role;
        jdbc.update(
                "INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                role, roleCode, roleCode, roleCode);
        jdbc.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", id, role);
        for (String code : codes) {
            grant(role, code);
        }
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + name + "\",\"password\":\"Valid@1234\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        Cookie at = response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        Cookie xsrf = response.getCookie(AuthCookieService.XSRF_COOKIE);
        return new StaffSession(id, at, xsrf);
    }

    private UUID createSupportGroup(String nameVi, String nameEn) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return supportGroups.create(nameVi + " " + suffix, nameEn + " " + suffix).id();
    }

    private MockHttpServletRequestBuilder getAs(StaffSession staff, String path) {
        return get(path).cookie(staff.accessCookie(), staff.xsrfCookie());
    }

    private MockHttpServletRequestBuilder headAs(StaffSession staff, String path) {
        return head(path).cookie(staff.accessCookie(), staff.xsrfCookie());
    }

    private MockHttpServletRequestBuilder postAdminAs(
            StaffSession staff, String path, Object body, UUID idempotencyKey) throws Exception {
        var req = post(path)
                .cookie(staff.accessCookie(), staff.xsrfCookie())
                .header(AuthCookieService.XSRF_HEADER, staff.xsrfCookie().getValue())
                .header("Origin", adminOrigin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(body));
        if (idempotencyKey != null) {
            req.header("Idempotency-Key", idempotencyKey.toString());
        }
        return req;
    }

    private UUID insertActiveLearner() {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 8);
        String username = "learner." + suffix;
        jdbc.update("""
                INSERT INTO identity.user_account (id, code, username, username_normalized, full_name, source, status)
                VALUES (?, ?, ?, ?, 'Learner Fixture', 1, 2)
                """, id, "L-" + suffix, username, username);
        return id;
    }

    private UUID insertRealTicketWithMessage(UUID ownerId, UUID queueId, String body) throws Exception {
        UUID ticketId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        byte[] fp = sha256(ticketId.toString().getBytes(StandardCharsets.UTF_8));
        jdbc.update("""
                INSERT INTO support.ticket (id, owner_id, request_key, fingerprint, queue_id, category, channel, state, received_at)
                VALUES (?, ?, ?, ?, ?, 'OTHER', 'WEB', 'NEW', now())
                """, ticketId, ownerId, "req-" + ticketId, fp, queueId);
        jdbc.update("""
                INSERT INTO support.message (id, ticket_id, author_id, kind, message_key, fingerprint, body, hidden, received_at)
                VALUES (?, ?, ?, 'INITIAL', ?, ?, ?, false, now())
                """, messageId, ticketId, ownerId, "msg-" + messageId, fp, body);
        return ticketId;
    }

    private UUID insertRealEvidenceFile(UUID ownerId, UUID messageId, byte[] bytes) throws Exception {
        UUID fileId = UUID.randomUUID();
        evidenceStore.put("support/" + fileId, bytes, "image/png");
        jdbc.update("""
                INSERT INTO support.evidence
                    (id, owner_id, intent_key, file_key, digest, media_type, byte_count, received_at, state, message_id)
                VALUES (?, ?, ?, ?, ?, 'image/png', ?, now(), 'READY', ?)
                """,
                fileId,
                ownerId,
                "intent-" + fileId,
                "file-" + fileId,
                sha256(bytes),
                bytes.length,
                messageId);
        jdbc.update(
                "INSERT INTO support.message_file (message_id, file_id) VALUES (?, ?)",
                messageId,
                fileId);
        return fileId;
    }

    private UUID createSnapshot(StaffSession staff, Map<String, Object> filter) throws Exception {
        String body = mockMvc.perform(postAdminAs(
                        staff,
                        "/api/v1/admin/reports/snapshots",
                        Map.of("filterVersion", 1, "filter", filter),
                        null))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode root = objectMapper.readTree(body);
        return UUID.fromString(root.required("snapshotId").asText());
    }

    private UUID createExportJob(StaffSession staff, UUID snapshotId) throws Exception {
        String body = mockMvc.perform(postAdminAs(
                        staff,
                        "/api/v1/admin/reports/exports",
                        Map.of("snapshotId", snapshotId, "detail", "TOTALS"),
                        UUID.randomUUID()))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode root = objectMapper.readTree(body);
        return UUID.fromString(root.required("jobId").asText());
    }

    private String exportStage(UUID jobId) {
        return jdbc.queryForObject("SELECT stage FROM reporting.export_job WHERE id = ?", String.class, jobId);
    }

    private static byte[] sha256(byte[] input) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(input);
    }

    private ActorRef loginPlatform() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        var claims = JWTParser.parse(response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue()).getJWTClaimsSet();
        return new ActorRef(
                Realm.MASTER,
                UUID.fromString(claims.getSubject()),
                "platform",
                claims.getStringClaim("sid"));
    }
}
