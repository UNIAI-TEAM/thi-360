package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

import java.net.URI;
import java.net.http.*;
import java.util.UUID;
import java.util.Set;
import vn.unicom.thi360.support.evidence.spi.CurrentFileDestinations;
import vn.unicom.thi360.support.evidence.spi.CurrentFileDestinations.Binding;
import vn.unicom.thi360.support.evidence.spi.CurrentFileDestinations.Surface;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.security.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.shared.storage.ObjectStorage;

@org.junit.jupiter.api.extension.ExtendWith(
        org.springframework.boot.test.system.OutputCaptureExtension.class)
class EvidenceReadRevocationIT extends EvidenceHttpFixture {
    @Autowired CurrentFileDestinations destinations;
    @Autowired SessionAuthzResolver authz;
    @Autowired SessionStore sessions;
    @MockitoSpyBean(name = "supportEvidenceStore") ObjectStorage evidenceStore;
    @MockitoSpyBean java.time.Clock clock;

    private Set<Binding> links(Session session, UUID user, Surface surface, Set<UUID> ids,
            OperationsAccess.Session supplied) {
        var snapshot = authz.resolve(user, Realm.APP);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new CurrentUserAuthenticationToken(new CurrentUser(user, "fixture",
                Realm.APP, snapshot.access(), snapshot.permissions()), session.sid()));
        SecurityContextHolder.setContext(context);
        try {
            return destinations.resolve(supplied, surface, ids);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void exactFileDestinationsRequireCurrentGrantAndLiveCaller() throws Exception {
        UUID owner = account.getId();
        var learner = login(false, ANDROID);
        var own = new OperationsAccess.Session(owner, Realm.APP, learner.sid());
        String intent = key();
        UUID file = accepted(upload(learner, ANDROID, intent, key(), "image/png", PNG));
        UUID second = accepted(upload(learner, ANDROID, intent, key(), "image/png", PNG));
        var ids = Set.of(file, UUID.randomUUID());
        assertThat(links(learner, owner, Surface.LEARNER, ids, own)).isEmpty();
        UUID ticket = bind(learner, ANDROID, intent, "posted", file, second);
        UUID message = jdbc.queryForObject("SELECT id FROM support.message WHERE ticket_id=?", UUID.class, ticket);
        UUID queue = jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id=?", UUID.class, ticket);
        var binding = new Binding(ticket, message, file);
        newAccount();
        UUID staffId = account.getId();
        var staff = deskLogin(queue);
        var desk = new OperationsAccess.Session(staffId, Realm.APP, staff.sid());
        org.mockito.Mockito.clearInvocations(evidenceStore);
        assertThat(links(learner, owner, Surface.LEARNER, ids, own)).containsExactly(binding);
        assertThat(links(learner, owner, Surface.LEARNER, Set.of(file, second), own))
                .containsExactlyInAnyOrder(binding, new Binding(ticket, message, second));
        assertThat(links(staff, staffId, Surface.LEARNER, ids, desk)).isEmpty();
        assertThat(links(staff, staffId, Surface.DESK, ids, desk)).containsExactly(binding);
        assertThat(links(learner, owner, Surface.DESK, ids, own)).isEmpty();
        assertThat(links(learner, owner, Surface.LEARNER, ids, desk)).isEmpty();
        assertThat(links(learner, owner, Surface.LEARNER, Set.of(), own)).isEmpty();
        var oversized = new java.util.HashSet<>(ids);
        while (oversized.size() <= CurrentFileDestinations.MAX_FILES) oversized.add(UUID.randomUUID());
        assertThat(links(learner, owner, Surface.LEARNER, oversized, own)).isEmpty();
        jdbc.update("UPDATE support.message SET kind='NOTE' WHERE id=?", message);
        assertThat(links(learner, owner, Surface.LEARNER, ids, own)).isEmpty();
        assertThat(links(staff, staffId, Surface.DESK, ids, desk)).containsExactly(binding);
        jdbc.update("UPDATE support.ticket SET queue_id=? WHERE id=?", UUID.randomUUID(), ticket);
        assertThat(links(staff, staffId, Surface.DESK, ids, desk)).isEmpty();
        jdbc.update("UPDATE support.ticket SET queue_id=? WHERE id=?", queue, ticket);
        jdbc.update("DELETE FROM identity.ops_group_grant WHERE principal_id=? AND kind='QUEUE'", staffId);
        assertThat(links(staff, staffId, Surface.DESK, ids, desk)).isEmpty();
        jdbc.update("UPDATE support.message SET kind='INITIAL' WHERE id=?", message);
        assertThat(links(learner, owner, Surface.LEARNER, ids, own)).containsExactly(binding);
        sessions.deleteSession(learner.sid());
        assertThat(links(learner, owner, Surface.LEARNER, ids, own)).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(evidenceStore);
    }

    @Test
    void exactFileDestinationsSuppressUnavailableOrDetachedItemsWithoutStorage() throws Exception {
        var learner = login(false, ANDROID);
        UUID owner = account.getId();
        var own = new OperationsAccess.Session(owner, Realm.APP, learner.sid());
        String intent = key();
        UUID file = accepted(upload(learner, ANDROID, intent, key(), "image/png", PNG));
        UUID ticket = bind(learner, ANDROID, intent, "posted", file);
        UUID message = jdbc.queryForObject("SELECT id FROM support.message WHERE ticket_id=?", UUID.class, ticket);
        var binding = new Binding(ticket, message, file);
        java.util.function.Supplier<Set<Binding>> read = () -> links(learner, owner, Surface.LEARNER, Set.of(file), own);
        org.mockito.Mockito.clearInvocations(evidenceStore);
        assertThat(read.get()).containsExactly(binding);
        jdbc.update("INSERT INTO support.evidence_hold VALUES(?,?,'DISPUTE',?,now())", file, UUID.randomUUID(), owner);
        assertThat(read.get()).isEmpty();
        jdbc.update("DELETE FROM support.evidence_hold WHERE file_id=?", file);
        for (String state : Set.of("PENDING", "QUARANTINED", "REJECTED", "REVOKED")) {
            jdbc.update("UPDATE support.evidence SET state=? WHERE id=?", state, file);
            assertThat(read.get()).isEmpty();
        }
        // FILE compares against its Java Clock. PostgreSQL now() on the container is not that clock.
        var due = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var received = java.sql.Timestamp.from(due.minus(java.time.Duration.ofDays(90)));
        var fresh = java.sql.Timestamp.from(due);
        jdbc.update("UPDATE support.evidence SET state='READY',received_at=? WHERE id=?", received, file);
        org.mockito.Mockito.doReturn(due.minusNanos(1000)).when(clock).instant();
        mockMvc.perform(learner.authorize(head(file(file)))).andExpect(status().isOk());
        assertThat(read.get()).containsExactly(binding);
        org.mockito.Mockito.doReturn(due).when(clock).instant();
        mockMvc.perform(learner.authorize(head(file(file)))).andExpect(status().isNotFound());
        assertThat(read.get()).isEmpty();
        jdbc.update("UPDATE support.evidence SET received_at=? WHERE id=?", fresh, file);
        jdbc.update("UPDATE support.message SET received_at=? WHERE id=?", received, message);
        org.mockito.Mockito.doReturn(due.minusNanos(1000)).when(clock).instant();
        mockMvc.perform(learner.authorize(head(file(file)))).andExpect(status().isOk());
        assertThat(read.get()).containsExactly(binding);
        org.mockito.Mockito.doReturn(due).when(clock).instant();
        mockMvc.perform(learner.authorize(head(file(file)))).andExpect(status().isNotFound());
        assertThat(read.get()).isEmpty();
        jdbc.update("UPDATE support.message SET received_at=?,hidden=true WHERE id=?", fresh, message);
        assertThat(read.get()).isEmpty();
        jdbc.update("UPDATE support.message SET hidden=false,body=null WHERE id=?", message);
        assertThat(read.get()).isEmpty();
        jdbc.update("UPDATE support.message SET body='posted' WHERE id=?", message);
        jdbc.update("DELETE FROM support.message_file WHERE file_id=?", file);
        assertThat(read.get()).isEmpty();
        jdbc.update("INSERT INTO support.message_file(message_id,file_id) VALUES(?,?)", message, file);
        assertThat(read.get()).containsExactly(binding);
        jdbc.update("INSERT INTO support.evidence_erasure(file_id) VALUES(?)", file);
        assertThat(read.get()).isEmpty();
        jdbc.update("DELETE FROM support.evidence_erasure WHERE file_id=?", file);
        newAccount();
        var staff = deskLogin(jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id=?", UUID.class, ticket));
        var desk = new OperationsAccess.Session(account.getId(), Realm.APP, staff.sid());
        assertThat(links(staff, account.getId(), Surface.DESK, Set.of(file), desk)).containsExactly(binding);
        jdbc.update("UPDATE identity.user_account SET deleted_at=now() WHERE id=?", owner);
        assertThat(links(staff, account.getId(), Surface.DESK, Set.of(file), desk)).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(evidenceStore);
    }
    @Value("${thi360.security.admin-origins[0]}")
    String adminOrigin;

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.transaction.support.TransactionTemplate tx;

    @Test
    void readsWaitForBindingHoldReleaseQuarantineAndExpiryToCommit() throws Exception {
        var learner = login(false, ANDROID);
        String intent = key();
        UUID id = accepted(upload(learner, ANDROID, intent, key(), "image/png", PNG));
        UUID expired =
                accepted(
                        upload(
                                learner,
                                ANDROID,
                                intent,
                                key(),
                                "application/pdf",
                                EvidenceSamples.pdf()));
        var tid = new java.util.concurrent.atomic.AtomicReference<UUID>();
        java.util.concurrent.Callable<Integer> read =
                () ->
                        mockMvc.perform(learner.authorize(get(file(id))))
                                .andReturn()
                                .getResponse()
                                .getStatus();
        assertThat(read.call()).isEqualTo(404);
        readAfterCommit(
                () -> tid.set(bind(learner, ANDROID, intent, "serialize", id, expired)), read, 200);
        UUID ticket = tid.get(),
                message =
                        jdbc.queryForObject(
                                "SELECT id FROM support.message WHERE ticket_id=?",
                                UUID.class,
                                ticket);
        newAccount();
        var staff =
                deskLogin(
                        jdbc.queryForObject(
                                "SELECT queue_id FROM support.ticket WHERE id=?",
                                UUID.class,
                                ticket));
        UUID caseId = UUID.randomUUID();
        String holds = "/api/v1/admin/support/files/" + id + "/holds";
        String command =
                mapper.writeValueAsString(
                        java.util.Map.of(
                                "caseId",
                                caseId,
                                "basis",
                                "DISPUTE",
                                "reviewAt",
                                java.time.Instant.now().plusSeconds(3600).toString()));
        readAfterCommit(
                () ->
                        mockMvc.perform(
                                        staff.authorize(post(holds))
                                                .header("Origin", adminOrigin)
                                                .contentType("application/json")
                                                .content(command))
                                .andExpect(status().isNoContent()),
                read,
                404);
        readAfterCommit(
                () ->
                        mockMvc.perform(
                                        staff.authorize(delete(holds + "/" + caseId))
                                                .header("Origin", adminOrigin))
                                .andExpect(status().isNoContent()),
                read,
                200);
        jdbc.update(
                "UPDATE support.evidence SET received_at=received_at-interval '91 days' WHERE id=?",
                expired);
        readAfterCommit(
                cleanup::sweep,
                () ->
                        mockMvc.perform(learner.authorize(get(file(expired))))
                                .andReturn()
                                .getResponse()
                                .getStatus(),
                404);
        assertThat(exists(expired)).isFalse();
        readAfterCommit(
                () ->
                        mockMvc.perform(
                                        staff.authorize(
                                                        post(
                                                                "/api/v1/admin/support/tickets/"
                                                                        + ticket
                                                                        + "/messages/"
                                                                        + message
                                                                        + "/quarantine"))
                                                .header("Origin", adminOrigin))
                                .andExpect(status().isNoContent()),
                read,
                404);
    }

    @FunctionalInterface
    private interface Change {
        void apply() throws Exception;
    }

    private void readAfterCommit(
            Change change, java.util.concurrent.Callable<Integer> read, int expected)
            throws Exception {
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var pending =
                    tx.execute(
                            status -> {
                                int pid =
                                        jdbc.queryForObject(
                                                "SELECT pg_backend_pid()", Integer.class);
                                try {
                                    change.apply();
                                } catch (Exception e) {
                                    throw new IllegalStateException(e);
                                }
                                var result = executor.submit(read);
                                org.awaitility.Awaitility.await()
                                        .atMost(java.time.Duration.ofSeconds(10))
                                        .until(
                                                () ->
                                                        Boolean.TRUE.equals(
                                                                jdbc.queryForObject(
                                                                        "SELECT exists(SELECT 1"
                                                                            + " FROM"
                                                                            + " pg_stat_activity"
                                                                            + " WHERE"
                                                                            + " ?=ANY(pg_blocking_pids(pid)))",
                                                                        Boolean.class,
                                                                        pid)));
                                return result;
                            });
            assertThat(pending.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(expected);
        }
    }

    @Test
    void internalNoteAttachmentStaysVisibleOnlyToItsCurrentQueue() throws Exception {
        var learner = login(false, ANDROID);
        UUID ticket = bind(learner, ANDROID, key(), "ordinary ticket");
        UUID team =
                jdbc.queryForObject(
                        "SELECT queue_id FROM support.ticket WHERE id=?", UUID.class, ticket);
        newAccount();
        var staff = deskLogin(team);
        String intent = key(),
                note = "internal-" + key(),
                ticketPath = "/api/v1/admin/support/tickets/" + ticket;
        UUID fileId = accepted(upload(staff, WEB, intent, key(), "image/png", PNG));
        mockMvc.perform(
                        staff.authorize(post(ticketPath + "/notes"))
                                .header("Origin", adminOrigin)
                                .contentType("application/json")
                                .content(
                                        mapper.writeValueAsBytes(
                                                java.util.Map.of(
                                                        "messageKey",
                                                        intent,
                                                        "text",
                                                        note,
                                                        "expectedVersion",
                                                        0,
                                                        "fileIds",
                                                        java.util.List.of(fileId)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileIds[0]").value(fileId.toString()));
        mockMvc.perform(staff.authorize(get("/api/v1/admin/support/files/" + fileId + "/content")))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PNG));
        assertThat(
                        mockMvc.perform(staff.authorize(get(ticketPath + "/messages")))
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .contains(note, fileId.toString());
        for (var request :
                java.util.List.of(
                        get(file(fileId)),
                        head(file(fileId)),
                        get(file(fileId)).header("Range", "bytes=0-7")))
            mockMvc.perform(learner.authorize(request)).andExpect(status().isNotFound());
        for (String path :
                java.util.List.of(
                        BASE + "/tickets/" + ticket + "/messages",
                        BASE + "/tickets/" + ticket + "/receipts/" + intent))
            assertThat(
                            mockMvc.perform(learner.authorize(get(path)))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString())
                    .doesNotContain(note, fileId.toString());
    }

    @Test
    void applicationReturnsBytesThenQuarantineRevokesTheSameLinkAndMessage(
            org.springframework.boot.test.system.CapturedOutput logs) throws Exception {
        var s = login(false, ANDROID);
        String intent = key(), marker = "synthetic-sensitive-" + key();
        byte[] marked = EvidenceSamples.pngWithMarker(marker);
        UUID id = accepted(upload(s, ANDROID, intent, key(), "image/png", marked, marker + ".png"));
        UUID duplicate = accepted(upload(s, ANDROID, key(), key(), "image/png", marked));
        UUID ticket = bind(s, ANDROID, intent, marker, id);
        UUID message =
                jdbc.queryForObject(
                        "SELECT id FROM support.message WHERE ticket_id=?", UUID.class, ticket);
        mockMvc.perform(s.authorize(get(file(id))))
                .andExpect(status().isOk())
                .andExpect(content().bytes(marked))
                .andExpect(
                        header().string(
                                        "Cache-Control",
                                        org.hamcrest.Matchers.containsString("no-store")));
        var anonymous =
                HttpClient.newHttpClient()
                        .send(
                                HttpRequest.newBuilder(
                                                URI.create(
                                                        endpoint + "/" + BUCKET + "/support/" + id))
                                        .build(),
                                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(anonymous.statusCode()).isEqualTo(403);
        newAccount();
        var other = login(false, IOS);
        mockMvc.perform(other.authorize(get(file(id)))).andExpect(status().isNotFound());
        newAccount();
        UUID team =
                jdbc.queryForObject(
                        "SELECT queue_id FROM support.ticket WHERE id=?", UUID.class, ticket);
        var staff = deskLogin(team);
        String desk = "/api/v1/admin/support/files/" + id + "/content";
        mockMvc.perform(staff.authorize(get(desk)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(marked));
        jdbc.update(
                "DELETE FROM identity.ops_group_grant WHERE principal_id=? AND group_key=?",
                account.getId(),
                team.toString());
        mockMvc.perform(staff.authorize(get(desk))).andExpect(status().isNotFound());
        jdbc.update(
                "INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key)"
                        + " VALUES('APP',?,'QUEUE',?)",
                account.getId(),
                team.toString());
        mockMvc.perform(
                        staff.authorize(
                                        post(
                                                "/api/v1/admin/support/tickets/"
                                                        + ticket
                                                        + "/messages/"
                                                        + message
                                                        + "/quarantine"))
                                .header("Origin", adminOrigin))
                .andExpect(status().isNoContent());
        mockMvc.perform(staff.authorize(get(desk))).andExpect(status().isNotFound());
        mockMvc.perform(s.authorize(get(file(id))).header("Range", "bytes=0-3"))
                .andExpect(status().isNotFound());
        mockMvc.perform(s.authorize(head(file(id)))).andExpect(status().isNotFound());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT state FROM support.evidence WHERE id=?",
                                String.class,
                                duplicate))
                .isEqualTo("QUARANTINED");
        cleanup.sweep();
        assertThat(exists(id)).isFalse();
        assertThat(exists(duplicate)).isFalse();
        mockMvc.perform(s.authorize(get(BASE + "/tickets/" + ticket + "/messages")))
                .andExpect(jsonPath("$.items").isEmpty());
        for (var route :
                java.util.List.of(
                        "/api/v1/admin/support/tickets/" + ticket + "/messages",
                        BASE + "/tickets/" + ticket + "/receipts/" + intent)) {
            var session = route.contains("/admin/") ? staff : s;
            assertThat(
                            mockMvc.perform(session.authorize(get(route)))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString())
                    .doesNotContain(marker, id.toString());
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.evidence e WHERE"
                                    + " strpos(to_jsonb(e)::text,?)>0",
                                Long.class,
                                marker))
                .isZero();
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(20))
                .until(
                        () -> {
                            relay.relayBatch();
                            return jdbc.queryForObject(
                                            "SELECT count(*) FROM audit.audit_event WHERE"
                                                    + " action='FILE_QUARANTINED' AND target_id IN (?,?)",
                                            Long.class,
                                            id.toString(),
                                            duplicate.toString())
                                    == 2L;
                        });
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM audit.audit_event a WHERE"
                                    + " strpos(to_jsonb(a)::text,?)>0",
                                Long.class,
                                marker))
                .isZero();
        assertThat(logs.getAll()).doesNotContain(marker);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT body FROM support.message WHERE id=?",
                                String.class,
                                message))
                .isNull();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM shared.outbox_event WHERE"
                                        + " strpos(payload::text,?)>0",
                                Long.class,
                                marker))
                .isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void supportScopeIsRequiredAndReleaseErasesIfExpiredOrOwnerDeleted(boolean deleteOwner)
            throws Exception {
        var registrations = new SelfRegistrationSupport(mockMvc, jdbc, keycloak, redis, mapper);
        String username = "file." + SelfRegistrationSupport.suffix(),
                email = username + "@fixture.invalid";
        if (deleteOwner) {
            var registration = registrations.body(username, email);
            registration.put("password", PASSWORD);
            registrations
                    .register(registration, SelfRegistrationSupport.freshIp())
                    .andExpect(status().isCreated());
            account = accounts.findById(registrations.accountId(username)).orElseThrow();
        }
        var learner = login(false, ANDROID);
        var originalOwner = account;
        String intent = key();
        UUID id = accepted(upload(learner, ANDROID, intent, key(), "image/png", PNG));
        UUID ordinary =
                accepted(
                        upload(
                                learner,
                                ANDROID,
                                intent,
                                key(),
                                "application/pdf",
                                EvidenceSamples.pdf()));
        UUID ticket = bind(learner, ANDROID, intent, "hold fixture", id, ordinary);
        UUID team =
                jdbc.queryForObject(
                        "SELECT queue_id FROM support.ticket WHERE id=?", UUID.class, ticket);
        newAccount();
        var staff = deskLogin(team);
        UUID caseId = UUID.randomUUID();
        String holds = "/api/v1/admin/support/files/" + id + "/holds",
                sealed = holds + "/" + caseId + "/content";
        String command =
                mapper.writeValueAsString(
                        java.util.Map.of(
                                "caseId",
                                caseId,
                                "basis",
                                "DISPUTE",
                                "reviewAt",
                                java.time.Instant.now().plusSeconds(86400).toString()));
        var hold =
                staff.authorize(post(holds))
                        .header("Origin", adminOrigin)
                        .contentType("application/json")
                        .content(command);
        mockMvc.perform(staff.authorize(delete(holds + "/" + caseId)).header("Origin", adminOrigin))
                .andExpect(status().isNotFound());
        mockMvc.perform(hold).andExpect(status().isNoContent());
        newAccount();
        var viewOnly = deskLoginWithPermissions(team, "SUPPORT.VIEW");
        mockMvc.perform(
                        viewOnly
                                .authorize(delete(holds + "/" + caseId))
                                .header("Origin", adminOrigin))
                .andExpect(status().isForbidden());
        mockMvc.perform(viewOnly.authorize(get(sealed)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PNG));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.evidence_hold WHERE file_id=?",
                                Long.class,
                                id))
                .isOne();
        mockMvc.perform(learner.authorize(get(file(id)))).andExpect(status().isNotFound());
        mockMvc.perform(staff.authorize(get(sealed)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PNG));
        mockMvc.perform(staff.authorize(get(holds + "/" + UUID.randomUUID() + "/content")))
                .andExpect(status().isNotFound());
        jdbc.update(
                "DELETE FROM identity.ops_group_grant WHERE realm='APP' AND principal_id=? AND kind='QUEUE'",
                account.getId());
        mockMvc.perform(viewOnly.authorize(get(sealed))).andExpect(status().isForbidden());
        if (deleteOwner) {
            String desk = "/api/v1/admin/support/files/" + ordinary + "/content";
            mockMvc.perform(staff.authorize(get(desk)))
                    .andExpect(status().isOk())
                    .andExpect(content().bytes(EvidenceSamples.pdf()));
            vn.unicom.thi360.identity.spi.UserDeleted persisted;
            try (var gate = jdbc.getDataSource().getConnection()) {
                gate.setAutoCommit(false);
                try (var fence =
                        gate.prepareStatement(
                                "SELECT id FROM support.ticket WHERE id=? FOR UPDATE")) {
                    fence.setObject(1, ticket);
                    fence.executeQuery().close();
                }
                try {
                    mockMvc.perform(
                                    learner.authorize(post("/api/v1/me/account/deletion"))
                                            .contentType("application/json")
                                            .content(
                                                    mapper.writeValueAsBytes(
                                                            java.util.Map.of(
                                                                    "currentPassword", PASSWORD))))
                            .andExpect(status().isNoContent());
                    assertThat(
                                    jdbc.queryForObject(
                                            "SELECT state FROM support.ticket WHERE id=?",
                                            String.class,
                                            ticket))
                            .isEqualTo("NEW");
                    mockMvc.perform(staff.authorize(get(desk))).andExpect(status().isNotFound());
                    mockMvc.perform(learner.authorize(get(file(ordinary))))
                            .andExpect(status().isUnauthorized());
                    String payload =
                            jdbc.queryForObject(
                                    "SELECT payload::text FROM shared.outbox_event WHERE topic=?"
                                        + " AND payload->>'userId'=?",
                                    String.class,
                                    vn.unicom.thi360.identity.spi.UserDeleted.OUTBOX_TOPIC,
                                    originalOwner.getId().toString());
                    persisted =
                            mapper.readValue(
                                    payload, vn.unicom.thi360.identity.spi.UserDeleted.class);
                } finally {
                    gate.rollback();
                }
            }
            relay.relayBatch();
            events.publishEvent(persisted);
            events.publishEvent(persisted);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT state FROM support.ticket WHERE id=?",
                                    String.class,
                                    ticket))
                    .isEqualTo("RESOLVED");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT body FROM support.message WHERE ticket_id=?",
                                    String.class,
                                    ticket))
                    .isNull();
            var registeredAgain =
                    registrations
                            .register(
                                    registrations.body(username, email),
                                    SelfRegistrationSupport.freshIp())
                            .andExpect(status().isCreated())
                            .andReturn()
                            .getResponse();
            assertThat(registrations.accountId(username)).isNotEqualTo(originalOwner.getId());
            var fresh =
                    registeredAgain.getCookie(
                            vn.unicom.thi360.shared.security.AuthCookieService.ACCESS_TOKEN_COOKIE);
            mockMvc.perform(get(file(ordinary)).cookie(fresh)).andExpect(status().isNotFound());
            mockMvc.perform(get(BASE + "/tickets/" + ticket).cookie(fresh))
                    .andExpect(status().isNotFound());
        } else {
            jdbc.update(
                    "UPDATE support.evidence SET received_at=received_at-interval '90 days' WHERE"
                            + " id=?",
                    id);
        }
        cleanup.sweep();
        assertThat(exists(id)).isTrue();
        assertThat(exists(ordinary)).isEqualTo(!deleteOwner);
        mockMvc.perform(staff.authorize(delete(holds + "/" + caseId)).header("Origin", adminOrigin))
                .andExpect(status().isNoContent());
        mockMvc.perform(staff.authorize(get(sealed))).andExpect(status().isNotFound());
        cleanup.sweep();
        assertThat(exists(id)).isFalse();
    }

    @org.springframework.beans.factory.annotation.Autowired
    vn.unicom.thi360.support.evidence.EvidenceRetention cleanup;

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.context.ApplicationEventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.data.redis.core.StringRedisTemplate redis;

    @org.springframework.beans.factory.annotation.Autowired
    vn.unicom.thi360.shared.outbox.OutboxRelay relay;

    @Test
    void supportGroupMembersManageAndReadHeldEvidenceWithoutDelegation() throws Exception {
        var learner = login(false, ANDROID);
        String intent = key();
        UUID id = accepted(upload(learner, ANDROID, intent, key(), "image/png", PNG));
        UUID ticket = bind(learner, ANDROID, intent, "group-scope-hold", id);
        UUID team = jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id=?", UUID.class, ticket);

        UUID otherTeam = UUID.randomUUID();
        String otherShort = otherTeam.toString().substring(0, 8);
        jdbc.update(
                """
                INSERT INTO identity.support_group(id,name_vi,name_en,name_vi_norm,name_en_norm,status,intake)
                VALUES (?,?,?,?,?,'ACTIVE',false)
                """,
                otherTeam,
                "Nhóm khác " + otherShort,
                "Other team " + otherShort,
                ("nhóm khác " + otherShort).toLowerCase(java.util.Locale.ROOT),
                ("other team " + otherShort).toLowerCase(java.util.Locale.ROOT));

        newAccount();
        var inGroupEditor = deskLoginWithPermissions(team, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        newAccount();
        var inGroupViewer = deskLoginWithPermissions(team, "SUPPORT.VIEW");
        newAccount();
        var outOfGroupStaff = deskLoginWithPermissions(otherTeam, "SUPPORT.VIEW", "SUPPORT.MODIFY");

        UUID caseId = UUID.randomUUID();
        String holds = "/api/v1/admin/support/files/" + id + "/holds";
        String sealed = holds + "/" + caseId + "/content";
        String command = mapper.writeValueAsString(java.util.Map.of(
                "caseId", caseId,
                "basis", "DISPUTE",
                "reviewAt", java.time.Instant.now().plusSeconds(86400).toString()));

        mockMvc.perform(inGroupViewer.authorize(post(holds)).header("Origin", adminOrigin)
                        .contentType("application/json").content(command))
                .andExpect(status().isForbidden());
        mockMvc.perform(outOfGroupStaff.authorize(post(holds)).header("Origin", adminOrigin)
                        .contentType("application/json").content(command))
                .andExpect(status().isForbidden());

        mockMvc.perform(inGroupEditor.authorize(post(holds)).header("Origin", adminOrigin)
                        .contentType("application/json").content(command))
                .andExpect(status().isNoContent());

        mockMvc.perform(inGroupViewer.authorize(get(sealed)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PNG));
        mockMvc.perform(inGroupViewer.authorize(delete(holds + "/" + caseId)).header("Origin", adminOrigin))
                .andExpect(status().isForbidden());
        mockMvc.perform(outOfGroupStaff.authorize(get(sealed))).andExpect(status().isForbidden());
        mockMvc.perform(outOfGroupStaff.authorize(delete(holds + "/" + caseId)).header("Origin", adminOrigin))
                .andExpect(status().isForbidden());

        var platformLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .header(vn.unicom.thi360.shared.security.ClientIpResolver.X_FORWARDED_FOR,
                                SelfRegistrationSupport.freshIp())
                        .contentType("application/json")
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        var platformCookie = platformLogin.getCookie(vn.unicom.thi360.shared.security.AuthCookieService.ACCESS_TOKEN_COOKIE);
        var platformXsrf = platformLogin.getCookie(vn.unicom.thi360.shared.security.AuthCookieService.XSRF_COOKIE);
        mockMvc.perform(get(sealed).cookie(platformCookie))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PNG));
        mockMvc.perform(delete(holds + "/" + caseId)
                        .cookie(platformCookie, platformXsrf)
                        .header(vn.unicom.thi360.shared.security.AuthCookieService.XSRF_HEADER, platformXsrf.getValue())
                        .header("Origin", adminOrigin))
                .andExpect(status().isNoContent());
        mockMvc.perform(inGroupViewer.authorize(get(sealed))).andExpect(status().isNotFound());
    }

    @Test
    void unauthorizedHoldAndReadReturnUniformForbiddenWithoutLockingOwnerAccount() throws Exception {
        var learner = login(false, ANDROID);
        UUID ownerId = account.getId();
        String intent = key();
        UUID id = accepted(upload(learner, ANDROID, intent, key(), "image/png", PNG));
        UUID expiredId = accepted(upload(learner, ANDROID, intent, key(), "image/png", PNG));
        UUID ticket = bind(learner, ANDROID, intent, "uniform-403-hold", id, expiredId);
        UUID team = jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id=?", UUID.class, ticket);

        UUID otherTeam = UUID.randomUUID();
        String otherShort = otherTeam.toString().substring(0, 8);
        jdbc.update(
                """
                INSERT INTO identity.support_group(id,name_vi,name_en,name_vi_norm,name_en_norm,status,intake)
                VALUES (?,?,?,?,?,'ACTIVE',false)
                """,
                otherTeam,
                "Nhóm khác " + otherShort,
                "Other team " + otherShort,
                ("nhóm khác " + otherShort).toLowerCase(java.util.Locale.ROOT),
                ("other team " + otherShort).toLowerCase(java.util.Locale.ROOT));

        newAccount();
        var inGroupEditor = deskLoginWithPermissions(team, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        newAccount();
        var inGroupViewer = deskLoginWithPermissions(team, "SUPPORT.VIEW");
        newAccount();
        var outOfGroupStaff = deskLoginWithPermissions(otherTeam, "SUPPORT.VIEW", "SUPPORT.MODIFY");

        UUID caseId = UUID.randomUUID();
        UUID wrongCaseId = UUID.randomUUID();
        String holds = "/api/v1/admin/support/files/" + id + "/holds";
        String command = mapper.writeValueAsString(java.util.Map.of(
                "caseId", caseId,
                "basis", "DISPUTE",
                "reviewAt", java.time.Instant.now().plusSeconds(86400).toString()));

        mockMvc.perform(outOfGroupStaff.authorize(get(holds + "/" + caseId + "/content")))
                .andExpect(status().isForbidden());
        mockMvc.perform(outOfGroupStaff.authorize(delete(holds + "/" + caseId)).header("Origin", adminOrigin))
                .andExpect(status().isForbidden());
        mockMvc.perform(inGroupViewer.authorize(delete(holds + "/" + caseId)).header("Origin", adminOrigin))
                .andExpect(status().isForbidden());

        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var gate = jdbc.getDataSource().getConnection()) {
            gate.setAutoCommit(false);
            try (var lockStmt = gate.prepareStatement("SELECT id FROM identity.user_account WHERE id=? FOR UPDATE")) {
                lockStmt.setObject(1, ownerId);
                lockStmt.executeQuery().close();
            }
            var done = new java.util.concurrent.CountDownLatch(1);
            var status = new java.util.concurrent.atomic.AtomicInteger();
            var pending = pool.submit(() -> {
                try {
                    status.set(mockMvc.perform(outOfGroupStaff.authorize(post(holds))
                                    .header("Origin", adminOrigin)
                                    .contentType("application/json")
                                    .content(command))
                            .andReturn().getResponse().getStatus());
                } finally {
                    done.countDown();
                }
                return null;
            });
            boolean finishedWhileAccountLocked;
            try {
                finishedWhileAccountLocked = done.await(2, java.util.concurrent.TimeUnit.SECONDS);
            } finally {
                gate.rollback();
            }
            pending.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(finishedWhileAccountLocked)
                    .as("out-of-group hold must not wait on owner user_account lock")
                    .isTrue();
            assertThat(status.get()).isEqualTo(403);
        } finally {
            pool.shutdownNow();
        }

        mockMvc.perform(inGroupEditor.authorize(post(holds)).header("Origin", adminOrigin)
                        .contentType("application/json").content(command))
                .andExpect(status().isNoContent());

        mockMvc.perform(outOfGroupStaff.authorize(post(holds)).header("Origin", adminOrigin)
                        .contentType("application/json").content(command))
                .andExpect(status().isForbidden());
        mockMvc.perform(inGroupViewer.authorize(post(holds)).header("Origin", adminOrigin)
                        .contentType("application/json").content(command))
                .andExpect(status().isForbidden());
        mockMvc.perform(outOfGroupStaff.authorize(get(holds + "/" + wrongCaseId + "/content")))
                .andExpect(status().isForbidden());
        mockMvc.perform(outOfGroupStaff.authorize(delete(holds + "/" + wrongCaseId)).header("Origin", adminOrigin))
                .andExpect(status().isForbidden());
        mockMvc.perform(inGroupViewer.authorize(delete(holds + "/" + wrongCaseId)).header("Origin", adminOrigin))
                .andExpect(status().isForbidden());
        mockMvc.perform(inGroupEditor.authorize(get(holds + "/" + wrongCaseId + "/content")))
                .andExpect(status().isNotFound());
        mockMvc.perform(inGroupEditor.authorize(delete(holds + "/" + wrongCaseId)).header("Origin", adminOrigin))
                .andExpect(status().isNotFound());

        jdbc.update("UPDATE support.evidence SET received_at=received_at-interval '90 days' WHERE id=?", expiredId);
        String expiredHolds = "/api/v1/admin/support/files/" + expiredId + "/holds";
        mockMvc.perform(outOfGroupStaff.authorize(post(expiredHolds)).header("Origin", adminOrigin)
                        .contentType("application/json").content(command))
                .andExpect(status().isForbidden());
        mockMvc.perform(inGroupEditor.authorize(post(expiredHolds)).header("Origin", adminOrigin)
                        .contentType("application/json").content(command))
                .andExpect(status().isNotFound());
    }

    private Session deskLoginWithPermissions(UUID team, String... permissions) throws Exception {
        UUID role = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES(?,?,?,?,1)",
                role, role.toString(), role.toString(), "File fixture");
        jdbc.update(
                "INSERT INTO identity.user_role(user_id,role_id) VALUES(?,?)",
                account.getId(), role);
        for (String code : permissions) {
            jdbc.update(
                    "INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission WHERE code=?",
                    role, code);
        }
        jdbc.update(
                "INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES('APP',?,'QUEUE',?)",
                account.getId(), team.toString());
        return login(true, WEB);
    }

    private Session deskLogin(UUID team) throws Exception {
        UUID role = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES(?,?,?,?,1)",
                role,
                role.toString(),
                role.toString(),
                "File fixture");
        jdbc.update(
                "INSERT INTO identity.user_role(user_id,role_id) VALUES(?,?)",
                account.getId(),
                role);
        jdbc.update(
                "INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM"
                        + " identity.permission WHERE code IN ('SUPPORT.VIEW','SUPPORT.MODIFY')",
                role);
        jdbc.update(
                "INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key)"
                        + " VALUES('APP',?,'QUEUE',?)",
                account.getId(),
                team.toString());
        return login(true, WEB);
    }
}
