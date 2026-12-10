package vn.unicom.thi360.identity.spi;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.shared.security.Realm;

/** Server-side principal scope. Consumers supply the current row's group and check source/channel policy separately. */
public interface OperationsAccess {

    enum MetricGroup { COMMERCE, EXAM_LEARNING, AI, SUPPORT }
    enum ReportDetail { TOTALS, ORDER_DETAILS, TICKET_DETAILS }
    enum QueueAction { VIEW, MODIFY }

    record QueueAssigneeCandidate(
            Realm realm,
            UUID id,
            String fullName,
            String username,
            String email,
            boolean platformAdmin,
            String avatarUrl) {
        public QueueAssigneeCandidate(
                Realm realm,
                UUID id,
                String fullName,
                String username,
                String email,
                boolean platformAdmin) {
            this(realm, id, fullName, username, email, platformAdmin, null);
        }
    }

    record Session(UUID principalId, Realm realm, String sessionId) {
        public Session {
            Objects.requireNonNull(principalId);
            Objects.requireNonNull(realm);
            if (sessionId == null || sessionId.isBlank()) {
                throw new IllegalArgumentException("Missing session ID");
            }
        }

        @Override
        public String toString() {
            return realm + ":" + principalId;
        }
    }

    record ExportGrant(Session owner, Set<MetricGroup> groups, ReportDetail detail, long scopeVersion) {
        public ExportGrant {
            Objects.requireNonNull(owner);
            groups = Set.copyOf(groups);
            Objects.requireNonNull(detail);
            if (groups.isEmpty() || scopeVersion < 0) {
                throw new IllegalArgumentException("Missing export scope");
            }
        }
    }

    Session currentSession();
    void requirePermission(Session session, Permission permission);
    long scopeVersion(Session session);
    Set<UUID> queues(Session session, QueueAction action);
    Set<MetricGroup> reportGroups(Session session);
    ExportGrant authorizeExport(Session session, Set<MetricGroup> groups, ReportDetail detail);

    /** Re-read the originating session, current permissions and group history at each job stage. */
    void recheckExport(ExportGrant grant);

    /** Also verify the authenticated downloader owns this server-stored grant. */
    void requireDownload(ExportGrant grant);

    /** List active principals eligible to be assigned a ticket in {@code queueId} (APP staff with modify rights + all MASTER platform admins). */
    default List<QueueAssigneeCandidate> eligibleAssignees(UUID queueId, String query, int limit) {
        return List.of();
    }
}
