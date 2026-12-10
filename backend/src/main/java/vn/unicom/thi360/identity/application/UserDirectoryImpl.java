package vn.unicom.thi360.identity.application;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.domain.Normalizer;
import vn.unicom.thi360.identity.domain.PlatformAdmin;
import vn.unicom.thi360.identity.domain.RoleStatus;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.infrastructure.PlatformAdminRepository;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.infrastructure.UserRoleRepository;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.Realm;

@Service
@Transactional(readOnly = true)
public class UserDirectoryImpl implements UserDirectory {

    private final UserAccountRepository userAccountRepository;
    private final PlatformAdminRepository platformAdminRepository;
    private final UserRoleRepository userRoleRepository;

    public UserDirectoryImpl(
            UserAccountRepository userAccountRepository,
            PlatformAdminRepository platformAdminRepository,
            UserRoleRepository userRoleRepository) {
        this.userAccountRepository = userAccountRepository;
        this.platformAdminRepository = platformAdminRepository;
        this.userRoleRepository = userRoleRepository;
    }

    @Override
    public Optional<UserSummary> findById(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return userAccountRepository.findById(userId)
                .map(UserDirectoryImpl::toSummary)
                .or(() -> platformAdminRepository.findById(userId).map(UserDirectoryImpl::toSummary));
    }

    @Override
    public Optional<UserSummary> findActiveByUsername(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        return userAccountRepository.findActiveByUsernameNormalized(Normalizer.normalize(username))
                .map(UserDirectoryImpl::toSummary);
    }

    @Override
    public Map<UUID, UserSummary> findByIds(Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        Set<UUID> uniqueIds = new LinkedHashSet<>();
        for (UUID id : userIds) {
            if (id != null) {
                uniqueIds.add(id);
            }
        }
        if (uniqueIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, UserSummary> result = new LinkedHashMap<>();
        for (UserAccount account : userAccountRepository.findAllByIdIn(uniqueIds)) {
            result.put(account.getId(), toSummary(account));
        }
        if (result.size() < uniqueIds.size()) {
            Set<UUID> missing = new LinkedHashSet<>(uniqueIds);
            missing.removeAll(result.keySet());
            for (PlatformAdmin admin : platformAdminRepository.findAllByIdIn(missing)) {
                result.put(admin.getId(), toSummary(admin));
            }
        }
        return Map.copyOf(result);
    }

    @Override
    public Map<ActorKey, String> findUsernamesByActors(Collection<ActorKey> actors) {
        if (actors == null || actors.isEmpty()) {
            return Map.of();
        }
        Set<UUID> appIds = new LinkedHashSet<>();
        Set<UUID> masterIds = new LinkedHashSet<>();
        for (ActorKey actor : actors) {
            if (actor == null || actor.id() == null || actor.realm() == null) {
                continue;
            }
            if (actor.realm() == Realm.MASTER) {
                masterIds.add(actor.id());
            } else {
                appIds.add(actor.id());
            }
        }
        Map<ActorKey, String> result = new LinkedHashMap<>();
        if (!appIds.isEmpty()) {
            for (UserAccount account : userAccountRepository.findAllByIdIn(appIds)) {
                if (account.getUsername() != null && !account.getUsername().isBlank()) {
                    result.put(new ActorKey(Realm.APP, account.getId()), account.getUsername());
                }
            }
        }
        if (!masterIds.isEmpty()) {
            for (PlatformAdmin admin : platformAdminRepository.findAllByIdIn(masterIds)) {
                if (admin.getUsername() != null && !admin.getUsername().isBlank()) {
                    result.put(new ActorKey(Realm.MASTER, admin.getId()), admin.getUsername());
                }
            }
        }
        return Map.copyOf(result);
    }

    @Override
    public Map<ActorKey, UserSummary> findSummariesByActors(Collection<ActorKey> actors) {
        if (actors == null || actors.isEmpty()) {
            return Map.of();
        }
        Set<UUID> appIds = new LinkedHashSet<>();
        Set<UUID> masterIds = new LinkedHashSet<>();
        for (ActorKey actor : actors) {
            if (actor == null || actor.id() == null || actor.realm() == null) {
                continue;
            }
            if (actor.realm() == Realm.MASTER) {
                masterIds.add(actor.id());
            } else {
                appIds.add(actor.id());
            }
        }
        Map<ActorKey, UserSummary> result = new LinkedHashMap<>();
        if (!appIds.isEmpty()) {
            for (UserAccount account : userAccountRepository.findAllByIdIn(appIds)) {
                result.put(new ActorKey(Realm.APP, account.getId()), toSummary(account));
            }
        }
        if (!masterIds.isEmpty()) {
            for (PlatformAdmin admin : platformAdminRepository.findAllByIdIn(masterIds)) {
                result.put(new ActorKey(Realm.MASTER, admin.getId()), toSummary(admin));
            }
        }
        return Map.copyOf(result);
    }

    @Override
    public Set<UUID> findIdsMatchingQuery(String query, int limit) {
        if (query == null || query.isBlank() || limit <= 0) {
            return Set.of();
        }
        String normalized = query.strip().toLowerCase(Locale.ROOT);
        String escaped = normalized
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        int capped = Math.clamp(limit, 1, 500);
        return Set.copyOf(userAccountRepository.findIdsMatchingQuery("%" + escaped + "%", PageRequest.of(0, capped)));
    }

    @Override
    public Optional<UserDetailSummary> findDetailById(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return userAccountRepository.findById(userId)
                .map(UserDirectoryImpl::toDetailSummary)
                .or(() -> platformAdminRepository.findById(userId).map(UserDirectoryImpl::toDetailSummary));
    }

    @Override
    public Map<UUID, UserDetailSummary> findDetailsByIds(Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        Set<UUID> uniqueIds = new LinkedHashSet<>();
        for (UUID id : userIds) {
            if (id != null) {
                uniqueIds.add(id);
            }
        }
        if (uniqueIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, UserDetailSummary> result = new LinkedHashMap<>();
        for (UserAccount account : userAccountRepository.findAllByIdIn(uniqueIds)) {
            result.put(account.getId(), toDetailSummary(account));
        }
        if (result.size() < uniqueIds.size()) {
            Set<UUID> missing = new LinkedHashSet<>(uniqueIds);
            missing.removeAll(result.keySet());
            for (PlatformAdmin admin : platformAdminRepository.findAllByIdIn(missing)) {
                result.put(admin.getId(), toDetailSummary(admin));
            }
        }
        return Map.copyOf(result);
    }

    @Override
    public Optional<String> findDeleteReason(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return userAccountRepository.findById(userId)
                .map(UserAccount::getDeleteReason)
                .filter(reason -> reason != null && !reason.isBlank());
    }

    @Override
    public Optional<MailContact> findMailContact(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return userAccountRepository.findById(userId)
                .map(UserDirectoryImpl::toMailContact);
    }

    @Override
    public boolean hasManageAccess(UUID userId) {
        if (userId == null) {
            return false;
        }
        return userRoleRepository.existsActiveRoleWithAccess(userId, RoleStatus.ACTIVE, Access.MANAGE);
    }

    private static MailContact toMailContact(UserAccount account) {
        String fullName = (account.getFullName() != null && !account.getFullName().isBlank())
                ? account.getFullName()
                : account.getUsername();
        String locale = account.getPreferredLocale();
        String normalizedLocale = (locale == null || locale.isBlank())
                ? UserAccount.DEFAULT_LOCALE
                : locale.trim();
        return new MailContact(
                account.getId(),
                fullName,
                account.getEmail(),
                account.getEmailVerifiedAt() != null,
                normalizedLocale);
    }

    private static UserSummary toSummary(UserAccount account) {
        return new UserSummary(
                account.getId(),
                account.getUsername(),
                account.getFullName(),
                false);
    }

    private static UserSummary toSummary(PlatformAdmin admin) {
        return new UserSummary(
                admin.getId(),
                admin.getUsername(),
                admin.displayName(),
                true);
    }

    private static UserDetailSummary toDetailSummary(UserAccount account) {
        return new UserDetailSummary(
                account.getId(),
                account.getCode(),
                account.getUsername(),
                account.getFullName(),
                account.getEmail(),
                account.getPhone(),
                account.getStatus().name(),
                account.isDeleted(),
                false);
    }

    private static UserDetailSummary toDetailSummary(PlatformAdmin admin) {
        return new UserDetailSummary(
                admin.getId(),
                null,
                admin.getUsername(),
                admin.displayName(),
                null,
                admin.getPhone(),
                "ACTIVE",
                false,
                true);
    }
}
