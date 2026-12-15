package vn.unicom.thi360.support.realtime;

import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.realtime.spi.ResourceAccess;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

@Component
public class TicketResourceAccess implements ResourceAccess {

    public static final String KIND = "ticket";

    private final JdbcClient db;
    private final SessionStore sessions;
    private final UserDirectory users;

    public TicketResourceAccess(JdbcClient db, SessionStore sessions, UserDirectory users) {
        this.db = Objects.requireNonNull(db, "db must not be null");
        this.sessions = Objects.requireNonNull(sessions, "sessions must not be null");
        this.users = Objects.requireNonNull(users, "users must not be null");
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean canRead(UUID principalId, Realm realm, String sessionId, String id) {
        if (principalId == null
                || realm != Realm.APP
                || sessionId == null
                || sessionId.isBlank()
                || id == null
                || id.isBlank()) {
            return false;
        }
        UUID ticketId;
        try {
            ticketId = UUID.fromString(id);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        if (!sessions.existsForUser(sessionId, principalId, Realm.APP)) {
            return false;
        }
        UserDirectory.UserDetailSummary account = users.findDetailById(principalId).orElse(null);
        if (account == null || account.deleted() || account.platformAdmin() || !"ACTIVE".equals(account.status())) {
            return false;
        }
        return Boolean.TRUE.equals(
                db.sql("SELECT EXISTS (SELECT 1 FROM support.ticket WHERE id = ? AND owner_id = ?)")
                        .params(ticketId, principalId)
                        .query(Boolean.class)
                        .single());
    }
}
