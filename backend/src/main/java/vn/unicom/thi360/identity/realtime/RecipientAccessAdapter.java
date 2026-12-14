package vn.unicom.thi360.identity.realtime;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.identity.application.AuthzSnapshotService;
import vn.unicom.thi360.identity.infrastructure.PlatformAdminRepository;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionAuthzResolver;
import vn.unicom.thi360.shared.security.SessionStore;

@Component
public class RecipientAccessAdapter implements RecipientAccess {

    private final SessionStore sessionStore;
    private final AuthzSnapshotService authzSnapshotService;
    private final UserDirectory userDirectory;
    private final OperationsAccess operationsAccess;
    private final PlatformAdminRepository platformAdminRepository;

    public RecipientAccessAdapter(
            SessionStore sessionStore,
            AuthzSnapshotService authzSnapshotService,
            UserDirectory userDirectory,
            OperationsAccess operationsAccess,
            PlatformAdminRepository platformAdminRepository) {
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore must not be null");
        this.authzSnapshotService =
                Objects.requireNonNull(authzSnapshotService, "authzSnapshotService must not be null");
        this.userDirectory = Objects.requireNonNull(userDirectory, "userDirectory must not be null");
        this.operationsAccess = Objects.requireNonNull(operationsAccess, "operationsAccess must not be null");
        this.platformAdminRepository =
                Objects.requireNonNull(platformAdminRepository, "platformAdminRepository must not be null");
    }

    @Override
    public boolean learnerActive(UUID accountId, String sessionId) {
        if (accountId == null || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        Optional<SessionStore.SessionData> sessionOpt = sessionStore.findSession(sessionId);
        if (sessionOpt.isEmpty()) {
            return false;
        }
        SessionStore.SessionData session = sessionOpt.get();
        if (!accountId.equals(session.userId()) || session.realm() != Realm.APP) {
            return false;
        }
        SessionAuthzResolver.AuthzSnapshot snapshot = authzSnapshotService.resolve(accountId, Realm.APP);
        if (snapshot.access() != Access.EXAM) {
            return false;
        }
        UserDirectory.UserDetailSummary account = userDirectory.findDetailById(accountId).orElse(null);
        if (account == null || account.deleted() || account.platformAdmin() || !"ACTIVE".equals(account.status())) {
            return false;
        }
        return !userDirectory.hasManageAccess(accountId);
    }

    @Override
    public boolean staffHas(UUID principalId, String sessionId, String permissionCode) {
        if (principalId == null || sessionId == null || sessionId.isBlank()
                || permissionCode == null || permissionCode.isBlank()) {
            return false;
        }
        Optional<Permission> permissionOpt = Permission.findByCode(permissionCode);
        if (permissionOpt.isEmpty()) {
            return false;
        }
        Optional<SessionStore.SessionData> sessionOpt = sessionStore.findSession(sessionId);
        if (sessionOpt.isEmpty()) {
            return false;
        }
        SessionStore.SessionData session = sessionOpt.get();
        if (!principalId.equals(session.userId())) {
            return false;
        }

        SessionAuthzResolver.AuthzSnapshot snapshot = authzSnapshotService.resolve(principalId, session.realm());
        if (snapshot.access() != Access.MANAGE || !snapshot.permissions().hasCode(permissionOpt.get().code())) {
            return false;
        }

        try {
            operationsAccess.requirePermission(
                    new OperationsAccess.Session(principalId, session.realm(), sessionId),
                    permissionOpt.get());
            return true;
        } catch (ForbiddenException ex) {
            return false;
        }
    }

    @Override
    public boolean staffChannelEligible(UUID principalId) {
        if (principalId == null) {
            return false;
        }
        if (platformAdminRepository.existsById(principalId)) {
            return true;
        }
        UserDirectory.UserDetailSummary account = userDirectory.findDetailById(principalId).orElse(null);
        if (account == null || account.deleted() || account.platformAdmin() || !"ACTIVE".equals(account.status())) {
            return false;
        }
        PermissionSet live = authzSnapshotService.currentManagePermissions(principalId);
        for (String code : StaffPermissionCodes.ALL) {
            if (live.hasCode(code)) {
                return true;
            }
        }
        return false;
    }
}
