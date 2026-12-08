package vn.unicom.thi360.audit;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.shared.security.*;

/** Makes a legacy list request with a real session and an explicitly granted role. */
class LiveAuditListCaller implements BeforeEachCallback, AfterEachCallback {
    private final Set<String> rights;
    LiveAuditListCaller(String... rights) { this.rights = rights.length == 0 ? Set.of("AUDIT.VIEW") : Set.of(rights); }

    void revokeOrderView() { revoke("ORDER.VIEW"); }

    void revoke(String right) {
        db.update("DELETE FROM identity.role_permission WHERE role_id=? AND permission_id IN (SELECT id FROM identity.permission WHERE code=?)", role, right);
    }

    private ExtensionContext context;
    private JdbcTemplate db;
    private SessionStore sessions;
    private final UUID viewer = UUID.randomUUID(), role = UUID.randomUUID();
    private final String sid = UUID.randomUUID().toString();

    public void beforeEach(ExtensionContext context) { this.context = context; }

    RequestPostProcessor request() {
        var app = SpringExtension.getApplicationContext(context);
        if (db == null) {
            db = app.getBean(JdbcTemplate.class);
            sessions = app.getBean(SessionStore.class);
            db.update("INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status) VALUES (?,?,?,?,?,1,2)",
                    viewer, viewer.toString(), viewer.toString(), viewer.toString(), "Audit reader");
            db.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                    role, role.toString(), role.toString(), "Audit reader");
            for (var right : rights) db.update("INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission WHERE code=?", role, right);
            db.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", viewer, role);
            sessions.createSession(sid, viewer, Realm.APP);
        }
        var permissions = app.getBean(PermissionCatalog.class).encodeCodes(rights);
        var user = new CurrentUser(viewer, viewer.toString(), Realm.APP, Access.MANAGE, permissions);
        return SecurityMockMvcRequestPostProcessors.authentication(new CurrentUserAuthenticationToken(user, sid));
    }

    public void afterEach(ExtensionContext ignored) {
        if (db == null) return;
        sessions.deleteSession(sid);
        db.update("DELETE FROM identity.user_role WHERE user_id=? AND role_id=?", viewer, role);
        db.update("DELETE FROM identity.role_permission WHERE role_id=?", role);
        db.update("DELETE FROM identity.role WHERE id=?", role);
        db.update("DELETE FROM identity.user_account WHERE id=?", viewer);
    }
}
