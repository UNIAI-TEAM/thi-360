package vn.unicom.thi360.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.ResultActions;

import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.support.intake.spi.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Import(SupportHttpFixture.Ports.class)
abstract class SupportHttpFixture extends IntakeSessionFixture {
    static final String ROOT = "/api/v1/me/support";
    static final String TICKETS = ROOT + "/tickets";
    @Autowired SupportGroupDirectory supportGroups;
    UUID QUEUE;
    @Autowired FileFixture uploads;

    @BeforeEach
    void loadIntakeQueue() {
        QUEUE = supportGroups.intakeGroupId();
    }
    @TestBean(name = "examResultReferenceSource", methodName = "supportResultFixture", enforceOverride = true)
    SupportReferenceSource resultSource;

    @Autowired ResultFixture results;

    static ResultFixture supportResultFixture() {
        return new ResultFixture();
    }

    @TestConfiguration
    static class Ports {
        @Bean
        FileFixture supportFileFixture() {
            return new FileFixture();
        }

    }

    static class FileFixture implements SupportFileAccess {
        record Upload(UUID actor, String key, String name) {}

        final Map<UUID, Upload> available = new ConcurrentHashMap<>();

        UUID upload(UUID actor, String key, String name) {
            UUID id = UUID.randomUUID();
            available.put(id, new Upload(actor, key, name));
            return id;
        }

        public void bind(Context c, UUID message, UUID file) {
            var upload = available.get(file);
            if (upload == null
                    || !c.authorId().equals(upload.actor())
                    || !c.messageKey().equals(upload.key())) throw new NotFoundException(null);
        }

        public Optional<VisibleFile> read(UUID viewer, UUID ticket, UUID message, UUID file) {
            return Optional.ofNullable(available.get(file))
                    .map(u -> new VisibleFile(file, u.name()));
        }
    }

    static class ResultFixture implements SupportReferenceSource {
        final Map<UUID, UUID> scoreOnlyOwners = new ConcurrentHashMap<>();
        final Map<UUID, String> labels = new ConcurrentHashMap<>();

        public Kind kind() {
            return Kind.RESULT;
        }

        public boolean visibleTo(UUID owner, UUID id) {
            return owner.equals(scoreOnlyOwners.get(id));
        }

        @Override
        public Optional<String> deskLabel(UUID owner, UUID id) {
            return visibleTo(owner, id) ? Optional.ofNullable(labels.get(id)) : Optional.empty();
        }

        public List<UUID> suggestions(UUID owner, int limit) {
            return scoreOnlyOwners.keySet().stream()
                    .filter(id -> visibleTo(owner, id))
                    .limit(limit)
                    .toList();
        }
    }

    static String key() {
        return UUID.randomUUID().toString();
    }

    static Map<String, Object> createBody(String key) {
        return Map.of("requestKey", key, "category", "OTHER", "description", "Fixture description");
    }

    ResultActions send(Session session, VerifiedIntakeChannel platform, String path, Object body)
            throws Exception {
        var req =
                session.authorize(post(path))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(body));
        if (path.startsWith("/api/v1/admin/")) req.header("Origin", adminOrigin);
        attach(req, platform);
        return mockMvc.perform(req);
    }

    @org.springframework.beans.factory.annotation.Value("${thi360.security.admin-origins[0]}")
    String adminOrigin;

    ResultActions read(Session session, String path) throws Exception {
        return mockMvc.perform(session.authorize(get(path)));
    }

    ResultActions intakeState(Session session, VerifiedIntakeChannel platform) throws Exception {
        String path = ROOT + "/intake-state";
        var request = session.authorize(get(path));
        attach(request, platform);
        return mockMvc.perform(request);
    }

    JsonNode ok(ResultActions result) throws Exception {
        var response = result.andReturn().getResponse();
        org.assertj.core.api.Assertions.assertThat(response.getStatus())
                .as("HTTP response: %s", response.getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(response.getContentAsByteArray());
    }

    UUID create(Session session, VerifiedIntakeChannel platform) throws Exception {
        return UUID.fromString(
                ok(send(session, platform, TICKETS, createBody(key()))).required("ticketId").asText());
    }

    List<Long> counts() {
        return jdbc.queryForList(
                """
SELECT n FROM (VALUES (1,(SELECT count(*) FROM support.ticket)),
    (2,(SELECT count(*) FROM support.message)),(3,(SELECT count(*) FROM support.message_file)),
    (4,(SELECT count(*) FROM shared.outbox_event WHERE payload->>'module'='support'))) rows(i,n)
ORDER BY i
""",
                Long.class);
    }

    void staff(UUID group, String... codes) {
        UUID role = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                role,
                role.toString(),
                role.toString(),
                "SUP fixture");
        jdbc.update(
                "INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)",
                account.getId(),
                role);
        for (String code : codes)
            jdbc.update(
                    """
INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission WHERE code=?
""",
                    role,
                    code);
        String shortId = group.toString().substring(0, 8);
        String nameVi = "Nhóm fixture " + shortId;
        String nameEn = "Fixture team " + shortId;
        jdbc.update(
                """
INSERT INTO identity.support_group(id,name_vi,name_en,name_vi_norm,name_en_norm,status,intake)
VALUES (?,?,?,?,?,'ACTIVE',false) ON CONFLICT (id) DO NOTHING
""",
                group,
                nameVi,
                nameEn,
                nameVi.toLowerCase(Locale.ROOT),
                nameEn.toLowerCase(Locale.ROOT));
        jdbc.update(
                "INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES"
                        + " ('APP',?,'QUEUE',?)",
                account.getId(),
                group.toString());
    }
}
