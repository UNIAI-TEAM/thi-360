package vn.unicom.thi360.identity.push.infrastructure;

import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class PushDeviceLocks {

    private final JdbcTemplate jdbcTemplate;

    public PushDeviceLocks(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    public void lockPutGlobal() {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtext('identity.push_device'), hashtext('push-device-put'))",
                rs -> {});
    }

    public void lockUser(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtext('identity.push_user'), hashtext(?))",
                rs -> {},
                userId.toString());
    }
}
