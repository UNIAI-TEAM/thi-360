package vn.unicom.thi360.identity.spi;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.shared.security.Realm;

public interface UserDirectory {

    Optional<UserSummary> findById(UUID userId);
    Optional<UserSummary> findActiveByUsername(String username);


    Map<UUID, UserSummary> findByIds(Collection<UUID> userIds);

    default Map<ActorKey, UserSummary> findSummariesByActors(Collection<ActorKey> actors) {
        if (actors == null || actors.isEmpty()) {
            return Map.of();
        }
        var ids = actors.stream()
                .filter(Objects::nonNull)
                .map(ActorKey::id)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        var summaries = findByIds(ids);
        var result = new LinkedHashMap<ActorKey, UserSummary>();
        for (ActorKey actor : actors) {
            if (actor == null || actor.id() == null) {
                continue;
            }
            UserSummary summary = summaries.get(actor.id());
            if (summary != null) {
                result.put(actor, summary);
            }
        }
        return Map.copyOf(result);
    }

    default Set<UUID> findIdsMatchingQuery(String query, int limit) {
        return Set.of();
    }

    default Map<ActorKey, String> findUsernamesByActors(Collection<ActorKey> actors) {
        if (actors == null || actors.isEmpty()) {
            return Map.of();
        }
        var ids = actors.stream()
                .filter(Objects::nonNull)
                .map(ActorKey::id)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        var summaries = findByIds(ids);
        var result = new LinkedHashMap<ActorKey, String>();
        for (ActorKey actor : actors) {
            if (actor == null || actor.id() == null) {
                continue;
            }
            UserSummary summary = summaries.get(actor.id());
            if (summary != null && summary.username() != null && !summary.username().isBlank()) {
                result.put(actor, summary.username());
            }
        }
        return Map.copyOf(result);
    }

    record ActorKey(Realm realm, UUID id) {
        public ActorKey {
            Objects.requireNonNull(realm, "realm must not be null");
            Objects.requireNonNull(id, "id must not be null");
        }
    }

    Optional<UserDetailSummary> findDetailById(UUID userId);

    Map<UUID, UserDetailSummary> findDetailsByIds(Collection<UUID> userIds);

    default Optional<String> findDeleteReason(UUID userId) {
        return Optional.empty();
    }

    default Optional<MailContact> findMailContact(UUID userId) {
        return Optional.empty();
    }

    default boolean hasManageAccess(UUID userId) {
        return false;
    }

    record MailContact(
            UUID userId,
            String fullName,
            String email,
            boolean emailVerified,
            String preferredLocale
    ) {
    }

    record UserDetailSummary(
            UUID id,
            String code,
            String username,
            String fullName,
            String email,
            String phone,
            String status,
            boolean deleted,
            boolean platformAdmin
    ) {
        public boolean isAvailableForMembership() {
            return !platformAdmin && !deleted && "ACTIVE".equals(status);
        }
    }

    record UserSummary(
            UUID id,
            String username,
            String fullName,
            boolean platformAdmin
    ) {
        public String displayName() {
            return (fullName != null && !fullName.isBlank()) ? fullName : username;
        }
    }
}
