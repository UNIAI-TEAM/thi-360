package vn.unicom.thi360.identity.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.identity.domain.IdentityProvider;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.domain.UserIdentity;
import vn.unicom.thi360.identity.domain.UserSource;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient.CreateUserCommand;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.infrastructure.UserIdentityRepository;
import vn.unicom.thi360.identity.push.domain.PushDeviceTokens;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

public final class PushDeviceTestSupport {

    public static final String DEFAULT_PASSWORD = "Valid@1234";

    private PushDeviceTestSupport() {}

    public record TestStudent(UUID id, String username, String email) {}

    public record DeviceRow(
            UUID id,
            UUID installationId,
            UUID userId,
            String sessionId,
            String platform,
            String token,
            byte[] tokenDigest,
            String apnsEnvironment,
            String appLocale,
            String appVersion,
            int registrationVersion,
            long clientSequence,
            boolean active,
            String inactiveReason,
            Instant createdAt,
            Instant lastSeenAt,
            Instant updatedAt
    ) {}

    public static String mockToken() {
        return "test-token-" + UUID.randomUUID();
    }

    public static TestStudent createStudentInDb(JdbcTemplate jdbc, String prefix) {
        return createStudentInDb(jdbc, prefix, "vi");
    }

    public static TestStudent createStudentInDb(JdbcTemplate jdbc, String prefix, String preferredLocale) {
        UUID id = Ids.newId();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = prefix + "." + suffix;
        String code = "ST" + suffix.toUpperCase();
        String email = username + "@thi360.test";
        Instant now = Instant.now();
        jdbc.update(
                """
                INSERT INTO identity.user_account (
                    id, code, username, username_normalized, full_name,
                    email, email_normalized, source, status, must_change_password,
                    preferred_locale, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """,
                id,
                code,
                username,
                username.toLowerCase(),
                "Student " + suffix,
                email,
                email.toLowerCase(),
                UserSource.SELF_REGISTERED.code(),
                UserStatus.ACTIVE.code(),
                false,
                preferredLocale == null ? "vi" : preferredLocale,
                Timestamp.from(now),
                Timestamp.from(now));
        assignStudentRole(jdbc, id, now);
        return new TestStudent(id, username, email);
    }

    public static TestStudent createStudentWithKeycloak(
            KeycloakIdentityClient keycloakClient,
            UserAccountRepository userAccountRepository,
            UserIdentityRepository userIdentityRepository,
            RoleRepository roleRepository,
            JdbcTemplate jdbc,
            String prefix,
            String preferredLocale) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String username = prefix + "." + suffix;
        String email = username + "@thi360.test";
        UUID id = keycloakClient.createUser(new CreateUserCommand(
                username, email, "Student", suffix, DEFAULT_PASSWORD, true, false, true));
        Instant now = Instant.now();
        UserAccount account = new UserAccount(
                id,
                "SK" + suffix.toUpperCase(),
                username,
                "Student " + suffix,
                email,
                null,
                UserSource.ADMIN_CREATED,
                UserStatus.ACTIVE,
                false,
                now,
                null);
        account.changePreferredLocale(preferredLocale == null ? "vi" : preferredLocale);
        userAccountRepository.saveAndFlush(account);
        userIdentityRepository.saveAndFlush(new UserIdentity(
                Ids.newId(), id, IdentityProvider.LOCAL, id.toString(), email, now));
        assignStudentRole(jdbc, id, now);
        return new TestStudent(id, username, email);
    }

    private static void assignStudentRole(JdbcTemplate jdbc, UUID userId, Instant now) {
        List<UUID> roleIds = jdbc.queryForList(
                "SELECT id FROM identity.role WHERE code_normalized = 'student' LIMIT 1",
                UUID.class);
        if (!roleIds.isEmpty()) {
            jdbc.update(
                    """
                    INSERT INTO identity.user_role (user_id, role_id, assigned_at)
                    VALUES (?, ?, ?)
                    ON CONFLICT DO NOTHING
                    """,
                    userId,
                    roleIds.getFirst(),
                    Timestamp.from(now));
        }
    }

    public static String createMobileSession(SessionStore sessionStore, UUID userId) {
        String sid = "mob-sid-" + UUID.randomUUID();
        sessionStore.createSession(sid, userId, Realm.APP, LoginChannel.MOBILE);
        return sid;
    }

    public static String createWebSession(SessionStore sessionStore, UUID userId) {
        String sid = "web-sid-" + UUID.randomUUID();
        sessionStore.createSession(sid, userId, Realm.APP, LoginChannel.WEB);
        return sid;
    }

    public static RequestPostProcessor asMobileStudent(UUID userId, String username, String sessionId) {
        CurrentUser user = new CurrentUser(userId, username, Realm.APP, Access.EXAM, PermissionSet.empty());
        return SecurityMockMvcRequestPostProcessors.authentication(
                new CurrentUserAuthenticationToken(user, sessionId, LoginChannel.MOBILE));
    }

    public static RequestPostProcessor asWebStudent(UUID userId, String username, String sessionId) {
        CurrentUser user = new CurrentUser(userId, username, Realm.APP, Access.EXAM, PermissionSet.empty());
        return SecurityMockMvcRequestPostProcessors.authentication(
                new CurrentUserAuthenticationToken(user, sessionId, LoginChannel.WEB));
    }

    public static UUID insertDeviceRow(
            JdbcTemplate jdbc,
            UUID installationId,
            UUID userId,
            String sessionId,
            String platform,
            String token,
            String apnsEnvironment,
            String appLocale,
            String appVersion,
            int registrationVersion,
            long clientSequence,
            boolean active,
            String inactiveReason,
            Instant timestamp) {
        UUID id = Ids.newId();
        Timestamp ts = Timestamp.from(timestamp);
        jdbc.update(
                """
                INSERT INTO identity.push_device (
                    id, installation_id, user_id, session_id, platform, token, token_digest,
                    apns_environment, app_locale, app_version, registration_version, client_sequence,
                    active, inactive_reason, created_at, last_seen_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                installationId,
                userId,
                sessionId,
                platform,
                token,
                PushDeviceTokens.sha256(token),
                apnsEnvironment,
                appLocale,
                appVersion,
                registrationVersion,
                clientSequence,
                active,
                inactiveReason,
                ts,
                ts,
                ts);
        return id;
    }

    public static Optional<DeviceRow> findByInstallationId(JdbcTemplate jdbc, UUID installationId) {
        List<DeviceRow> rows = jdbc.query(
                """
                SELECT id, installation_id, user_id, session_id, platform, token, token_digest,
                       apns_environment, app_locale, app_version, registration_version, client_sequence,
                       active, inactive_reason, created_at, last_seen_at, updated_at
                FROM identity.push_device
                WHERE installation_id = ?
                """,
                (rs, rowNum) -> mapRow(rs),
                installationId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public static Optional<DeviceRow> findById(JdbcTemplate jdbc, UUID id) {
        List<DeviceRow> rows = jdbc.query(
                """
                SELECT id, installation_id, user_id, session_id, platform, token, token_digest,
                       apns_environment, app_locale, app_version, registration_version, client_sequence,
                       active, inactive_reason, created_at, last_seen_at, updated_at
                FROM identity.push_device
                WHERE id = ?
                """,
                (rs, rowNum) -> mapRow(rs),
                id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public static List<DeviceRow> findAllByUserId(JdbcTemplate jdbc, UUID userId) {
        return jdbc.query(
                """
                SELECT id, installation_id, user_id, session_id, platform, token, token_digest,
                       apns_environment, app_locale, app_version, registration_version, client_sequence,
                       active, inactive_reason, created_at, last_seen_at, updated_at
                FROM identity.push_device
                WHERE user_id = ?
                ORDER BY id ASC
                """,
                (rs, rowNum) -> mapRow(rs),
                userId);
    }

    public static String putBody(
            ObjectMapper objectMapper,
            Long sequence,
            String platform,
            String token,
            String apnsEnvironment,
            String appVersion,
            String appLocale) throws Exception {
        Map<String, Object> map = new LinkedHashMap<>();
        if (sequence != null) {
            map.put("sequence", sequence);
        }
        if (platform != null) {
            map.put("platform", platform);
        }
        if (token != null) {
            map.put("token", token);
        }
        if (apnsEnvironment != null) {
            map.put("apnsEnvironment", apnsEnvironment);
        }
        if (appVersion != null) {
            map.put("appVersion", appVersion);
        }
        if (appLocale != null) {
            map.put("appLocale", appLocale);
        }
        return objectMapper.writeValueAsString(map);
    }

    public static int currentBackendPid(DataSource dataSource) {
        Connection con = DataSourceUtils.getConnection(dataSource);
        try (PreparedStatement ps = con.prepareStatement("SELECT pg_backend_pid()");
                ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                throw new IllegalStateException("pg_backend_pid returned no rows");
            }
            return rs.getInt(1);
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to read pg_backend_pid", ex);
        } finally {
            DataSourceUtils.releaseConnection(con, dataSource);
        }
    }

    public static boolean awaitLockWait(
            JdbcTemplate observerJdbc, int waiterPid, int holderPid, Duration timeout)
            throws InterruptedException {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadlineNanos) {
            List<Boolean> matched = observerJdbc.query(
                    """
                    SELECT wait_event_type, pg_blocking_pids(pid) AS blockers
                    FROM pg_stat_activity
                    WHERE pid = ?
                    """,
                    (rs, rowNum) -> {
                        String waitEventType = rs.getString("wait_event_type");
                        Array arr = rs.getArray("blockers");
                        if (!"Lock".equals(waitEventType) || arr == null) {
                            return false;
                        }
                        Integer[] blockers = (Integer[]) arr.getArray();
                        return Arrays.asList(blockers).contains(holderPid);
                    },
                    waiterPid);
            if (matched.stream().anyMatch(Boolean::booleanValue)) {
                return true;
            }
            TimeUnit.MILLISECONDS.sleep(20);
        }
        return false;
    }

    public static void cleanupUsers(
            JdbcTemplate jdbc,
            SessionStore sessionStore,
            KeycloakIdentityClient keycloakClient,
            List<UUID> userIds) {
        for (UUID userId : new ArrayList<>(userIds)) {
            try {
                sessionStore.deleteAllSessions(userId);
            } catch (RuntimeException ignored) {
            }
            jdbc.update("DELETE FROM identity.push_device WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_permission WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_identity WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.email_code WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.password_reset_token WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_avatar WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
            if (keycloakClient != null) {
                try {
                    keycloakClient.deleteUser(userId);
                } catch (RuntimeException ignored) {
                }
            }
        }
        userIds.clear();
    }

    private static DeviceRow mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new DeviceRow(
                rs.getObject("id", UUID.class),
                rs.getObject("installation_id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("session_id"),
                rs.getString("platform"),
                rs.getString("token"),
                rs.getBytes("token_digest"),
                rs.getString("apns_environment"),
                rs.getString("app_locale"),
                rs.getString("app_version"),
                rs.getInt("registration_version"),
                rs.getLong("client_sequence"),
                rs.getBoolean("active"),
                rs.getString("inactive_reason"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("last_seen_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
