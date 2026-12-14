package vn.unicom.thi360.identity.push.infrastructure;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.push.domain.PushDevice;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.identity.spi.PushTarget;

@Repository
public class PushDeviceJdbcRepository {

    private static final String SELECT_COLUMNS =
            """
            id, installation_id, user_id, session_id, platform, token, token_digest,
            apns_environment, app_locale, app_version, registration_version, client_sequence,
            active, inactive_reason, created_at, last_seen_at, updated_at
            """;

    private final JdbcTemplate jdbcTemplate;

    public PushDeviceJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    public record AccountState(boolean active) {}

    public record DeviceWithAccount(
            PushDevice device,
            boolean accountActive,
            String preferredLocale
    ) {}

    public record DeviceOwner(UUID registrationId, UUID userId) {}

    public Optional<AccountState> lockAccountForShare(UUID userId) {
        List<AccountState> rows = jdbcTemplate.query(
                "SELECT status, deleted_at FROM identity.user_account WHERE id = ? FOR SHARE",
                (rs, rowNum) -> {
                    short status = rs.getShort("status");
                    Timestamp deletedAt = rs.getTimestamp("deleted_at");
                    return new AccountState(status == UserStatus.ACTIVE.code() && deletedAt == null);
                },
                userId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public List<PushDevice> lockForPutOrderedById(UUID installationId, byte[] tokenDigest) {
        return jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM identity.push_device"
                        + " WHERE installation_id = ? OR token_digest = ?"
                        + " ORDER BY id ASC FOR UPDATE",
                (rs, rowNum) -> mapDevice(rs),
                installationId,
                tokenDigest);
    }

    public Optional<PushDevice> lockForUnregister(
            UUID installationId, UUID userId, int registrationVersion, long sequence) {
        List<PushDevice> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM identity.push_device"
                        + " WHERE installation_id = ? AND user_id = ?"
                        + "   AND registration_version = ? AND client_sequence < ? AND active = true"
                        + " ORDER BY id ASC FOR UPDATE",
                (rs, rowNum) -> mapDevice(rs),
                installationId,
                userId,
                registrationVersion,
                sequence);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public List<PushDevice> lockActiveByUserAndSessionOrderedById(UUID userId, String sessionId) {
        return jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM identity.push_device"
                        + " WHERE user_id = ? AND session_id = ? AND active = true"
                        + " ORDER BY id ASC FOR UPDATE",
                (rs, rowNum) -> mapDevice(rs),
                userId,
                sessionId);
    }

    public List<PushDevice> lockActiveByUserAndSessionsOrderedById(UUID userId, Collection<String> sessionIds) {
        if (sessionIds.isEmpty()) {
            return List.of();
        }
        String[] sidArray = sessionIds.toArray(String[]::new);
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            "SELECT " + SELECT_COLUMNS
                                    + " FROM identity.push_device"
                                    + " WHERE user_id = ? AND session_id = ANY(?) AND active = true"
                                    + " ORDER BY id ASC FOR UPDATE");
                    ps.setObject(1, userId);
                    ps.setArray(2, con.createArrayOf("text", sidArray));
                    return ps;
                },
                (rs, rowNum) -> mapDevice(rs));
    }

    public List<PushDevice> lockActiveByUserOrderedById(UUID userId) {
        return jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM identity.push_device"
                        + " WHERE user_id = ? AND active = true"
                        + " ORDER BY id ASC FOR UPDATE",
                (rs, rowNum) -> mapDevice(rs),
                userId);
    }

    public Optional<PushDevice> lockActiveMatchingVersionForUpdate(UUID registrationId, int registrationVersion) {
        List<PushDevice> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM identity.push_device"
                        + " WHERE id = ? AND registration_version = ? AND active = true"
                        + " ORDER BY id ASC FOR UPDATE",
                (rs, rowNum) -> mapDevice(rs),
                registrationId,
                registrationVersion);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public List<DeviceOwner> findOwnersByIds(Collection<UUID> registrationIds) {
        if (registrationIds.isEmpty()) {
            return List.of();
        }
        UUID[] idArray = registrationIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            "SELECT id, user_id FROM identity.push_device WHERE id = ANY(?)");
                    ps.setArray(1, con.createArrayOf("uuid", idArray));
                    return ps;
                },
                (rs, rowNum) -> new DeviceOwner(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class)));
    }

    public List<PushDevice> lockByIdsOrderedById(Collection<UUID> registrationIds) {
        if (registrationIds.isEmpty()) {
            return List.of();
        }
        UUID[] idArray = registrationIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            "SELECT " + SELECT_COLUMNS
                                    + " FROM identity.push_device WHERE id = ANY(?) ORDER BY id ASC FOR UPDATE");
                    ps.setArray(1, con.createArrayOf("uuid", idArray));
                    return ps;
                },
                (rs, rowNum) -> mapDevice(rs));
    }

    public List<PushTarget> findActiveTargetsByUserIds(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        UUID[] userIdArray = userIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT id, registration_version, user_id, platform
                            FROM identity.push_device
                            WHERE user_id = ANY(?) AND active = true
                            ORDER BY id ASC
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", userIdArray));
                    return ps;
                },
                (rs, rowNum) -> new PushTarget(
                        rs.getObject("id", UUID.class),
                        rs.getInt("registration_version"),
                        rs.getObject("user_id", UUID.class),
                        Delivery.Platform.valueOf(rs.getString("platform"))));
    }

    public List<DeviceWithAccount> resolveWithAccountForShare(Collection<UUID> registrationIds) {
        if (registrationIds.isEmpty()) {
            return List.of();
        }
        UUID[] idArray = registrationIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT d.id, d.installation_id, d.user_id, d.session_id, d.platform, d.token, d.token_digest,
                                   d.apns_environment, d.app_locale, d.app_version, d.registration_version, d.client_sequence,
                                   d.active, d.inactive_reason, d.created_at, d.last_seen_at, d.updated_at,
                                   u.status AS account_status, u.deleted_at AS account_deleted_at,
                                   u.preferred_locale AS account_locale
                            FROM identity.push_device d
                            JOIN identity.user_account u ON u.id = d.user_id
                            WHERE d.id = ANY(?)
                            ORDER BY d.id ASC
                            FOR SHARE OF d
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", idArray));
                    return ps;
                },
                (rs, rowNum) -> {
                    PushDevice device = mapDevice(rs);
                    short status = rs.getShort("account_status");
                    Timestamp deletedAt = rs.getTimestamp("account_deleted_at");
                    String locale = rs.getString("account_locale");
                    return new DeviceWithAccount(
                            device,
                            status == UserStatus.ACTIVE.code() && deletedAt == null,
                            locale);
                });
    }

    public void insert(PushDevice device) {
        jdbcTemplate.update(
                """
                INSERT INTO identity.push_device (
                    id, installation_id, user_id, session_id, platform, token, token_digest,
                    apns_environment, app_locale, app_version, registration_version, client_sequence,
                    active, inactive_reason, created_at, last_seen_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                device.getId(),
                device.getInstallationId(),
                device.getUserId(),
                device.getSessionId(),
                device.getPlatform().name(),
                device.getToken(),
                device.getTokenDigest(),
                device.getApnsEnvironment(),
                device.getAppLocale(),
                device.getAppVersion(),
                device.getRegistrationVersion(),
                device.getClientSequence(),
                device.isActive(),
                device.getInactiveReason() == null ? null : device.getInactiveReason().name(),
                Timestamp.from(device.getCreatedAt()),
                Timestamp.from(device.getLastSeenAt()),
                Timestamp.from(device.getUpdatedAt()));
    }

    public void refreshSameRegistration(
            UUID id, long clientSequence, String appVersion, String appLocale, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                """
                UPDATE identity.push_device
                SET client_sequence = ?,
                    app_version = ?,
                    app_locale = ?,
                    last_seen_at = ?,
                    updated_at = ?
                WHERE id = ?
                """,
                clientSequence,
                appVersion,
                appLocale,
                ts,
                ts,
                id);
    }

    public void updateWithNewVersion(
            UUID id,
            UUID userId,
            String sessionId,
            Delivery.Platform platform,
            String token,
            byte[] tokenDigest,
            String apnsEnvironment,
            String appVersion,
            String appLocale,
            int registrationVersion,
            long clientSequence,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                """
                UPDATE identity.push_device
                SET user_id = ?,
                    session_id = ?,
                    platform = ?,
                    token = ?,
                    token_digest = ?,
                    apns_environment = ?,
                    app_version = ?,
                    app_locale = ?,
                    registration_version = ?,
                    client_sequence = ?,
                    active = true,
                    inactive_reason = NULL,
                    last_seen_at = ?,
                    updated_at = ?
                WHERE id = ?
                """,
                userId,
                sessionId,
                platform.name(),
                token,
                tokenDigest,
                apnsEnvironment,
                appVersion,
                appLocale,
                registrationVersion,
                clientSequence,
                ts,
                ts,
                id);
    }

    public void markInactive(UUID id, PushDeviceInactiveReason reason, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE identity.push_device
                SET active = false,
                    inactive_reason = ?,
                    updated_at = ?
                WHERE id = ?
                """,
                reason.name(),
                Timestamp.from(now),
                id);
    }

    public void markUnregistered(UUID id, long clientSequence, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE identity.push_device
                SET active = false,
                    inactive_reason = 'UNREGISTERED',
                    client_sequence = ?,
                    updated_at = ?
                WHERE id = ?
                """,
                clientSequence,
                Timestamp.from(now),
                id);
    }

    public void updateSessionId(UUID id, String newSessionId, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE identity.push_device
                SET session_id = ?,
                    updated_at = ?
                WHERE id = ?
                """,
                newSessionId,
                Timestamp.from(now),
                id);
    }

    private static PushDevice mapDevice(ResultSet rs) throws SQLException {
        String reasonRaw = rs.getString("inactive_reason");
        return new PushDevice(
                rs.getObject("id", UUID.class),
                rs.getObject("installation_id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("session_id"),
                Delivery.Platform.valueOf(rs.getString("platform")),
                rs.getString("token"),
                rs.getBytes("token_digest"),
                rs.getString("apns_environment"),
                rs.getString("app_locale"),
                rs.getString("app_version"),
                rs.getInt("registration_version"),
                rs.getLong("client_sequence"),
                rs.getBoolean("active"),
                reasonRaw == null ? null : PushDeviceInactiveReason.valueOf(reasonRaw),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("last_seen_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
