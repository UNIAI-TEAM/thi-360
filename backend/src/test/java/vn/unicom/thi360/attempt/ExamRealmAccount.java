package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;

record ExamRealmAccount(UUID id, String name) {
    static ExamRealmAccount create(JdbcTemplate db, KeycloakIdentityClient identities, String password, String... permissions) {
        String username = "ex." + UUID.randomUUID();
        UUID id = identities.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "Exam", "Fixture", password, true, false, true));
        return register(db, id, username, permissions);
    }

    static ExamRealmAccount register(JdbcTemplate db, UUID id, String username, String... permissions) {
        db.update("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?,?,?,?,'Exam Fixture',1,2)
                """, id, username, username, username);
        UUID role;
        if (permissions.length == 0) {
            role = db.queryForObject("SELECT id FROM identity.role WHERE code='STUDENT' AND access=2", UUID.class);
        } else {
            role = UUID.randomUUID();
            db.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                    role, username, username, username);
        }
        db.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", id, role);
        for (String permission : permissions) {
            assertThat(db.update("""
                    INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission
                    WHERE code=?
                    """, role, permission)).isOne();
        }
        return new ExamRealmAccount(id, username);
    }
}
