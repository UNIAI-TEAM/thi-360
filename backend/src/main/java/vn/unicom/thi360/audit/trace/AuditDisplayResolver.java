package vn.unicom.thi360.audit.trace;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.classroom.spi.ClassroomInfo;
import vn.unicom.thi360.classroom.spi.ClassroomLookupPort;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.SupportGroupRef;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.spi.TicketScopeLookup;

/** Batch-resolves actor usernames and business target labels for already-authorized audit rows and trace edges. */
@Component
class AuditDisplayResolver {
    private final UserDirectory users;
    private final ClassroomLookupPort classes;
    private final MoneyTraceFeed money;
    private final CommittedUsageFeed usage;
    private final PublishedExamPort exams;
    private final TicketScopeLookup tickets;
    private final SupportGroupDirectory supportGroups;

    @Autowired
    AuditDisplayResolver(
            UserDirectory users,
            ClassroomLookupPort classes,
            MoneyTraceFeed money,
            CommittedUsageFeed usage,
            PublishedExamPort exams,
            TicketScopeLookup tickets,
            SupportGroupDirectory supportGroups) {
        this.users = users;
        this.classes = classes;
        this.money = money;
        this.usage = usage;
        this.exams = exams;
        this.tickets = tickets;
        this.supportGroups = supportGroups;
    }

    AuditDisplayResolver(
            UserDirectory users,
            ClassroomLookupPort classes,
            MoneyTraceFeed money,
            CommittedUsageFeed usage,
            PublishedExamPort exams) {
        this(users, classes, money, usage, exams, null, null);
    }

    AuditEventSummary resolveOne(AuditEventSummary row, AuditEventScope.Viewer viewer) {
        return resolve(List.of(row), viewer).getFirst();
    }

    List<AuditEventSummary> resolve(List<AuditEventSummary> rows, AuditEventScope.Viewer viewer) {
        if (rows.isEmpty()) {
            return rows;
        }
        Map<UserDirectory.ActorKey, String> actorUsernames = resolveActors(rows);
        Map<UUID, String> targetLabels = resolveTargetLabels(rows, viewer);

        var resolved = new ArrayList<AuditEventSummary>(rows.size());
        for (AuditEventSummary row : rows) {
            String actorUsername = resolveActorUsername(row, actorUsernames);
            String targetLabel = hasReadableLabel(row.targetLabel())
                    ? row.targetLabel().trim()
                    : targetLabels.get(row.id());
            resolved.add(row.withDisplay(actorUsername, targetLabel));
        }
        return List.copyOf(resolved);
    }

    String resolveTraceTargetLabel(TraceChain.Ref ref, String existingOrderCode) {
        return resolveTraceTargetLabel(ref, existingOrderCode, null);
    }

    String resolveTraceTargetLabel(TraceChain.Ref ref, String existingOrderCode, AuditEventScope.Viewer viewer) {
        if (ref == null || ref.id() == null || ref.kind() == null) {
            return null;
        }
        if (existingOrderCode != null && !existingOrderCode.isBlank()) {
            return existingOrderCode.trim();
        }
        UUID id = ref.id();
        boolean canReadOrders = viewer == null || viewer.mayReadOrders();
        boolean canReadClasses = viewer == null || viewer.has(Permission.CLASS_VIEW);
        boolean canReadExams = viewer == null || viewer.mayReadExams();
        try {
            return switch (ref.kind()) {
                case ORDER -> (!canReadOrders || money == null) ? null
                        : money.orderById(id).map(MoneyTraceFeed.OrderKey::code).orElse(null);
                case PAYMENT -> (!canReadOrders || money == null) ? null
                        : money.paymentById(id).map(MoneyTraceFeed.PaymentKey::code).orElse(null);
                case CLASS -> (!canReadClasses || classes == null) ? null
                        : classes.findById(id).map(AuditDisplayResolver::formatClass).orElse(null);
                case ASSIGNMENT -> !canReadClasses ? null : resolveAssignmentLabel(id);
                case EXAM_SNAPSHOT, PRODUCT -> !(canReadExams || canReadOrders) ? null : resolveExamLabel(id);
                case GRANT -> resolveGrantLabel(id, canReadClasses, canReadOrders, canReadExams || canReadClasses || canReadOrders);
                case TICKET -> resolveTicketTraceLabel(id, viewer);
                default -> null;
            };
        } catch (ForbiddenException | NotFoundException ignored) {
            return null;
        }
    }

    private Map<UserDirectory.ActorKey, String> resolveActors(List<AuditEventSummary> rows) {
        if (users == null) {
            return Map.of();
        }
        Set<UserDirectory.ActorKey> keys = new LinkedHashSet<>();
        for (AuditEventSummary row : rows) {
            UserDirectory.ActorKey key = actorKey(row);
            if (key != null) {
                keys.add(key);
            }
        }
        return keys.isEmpty() ? Map.of() : users.findUsernamesByActors(keys);
    }

    private static UserDirectory.ActorKey actorKey(AuditEventSummary row) {
        if (row.actorId() == null || row.actorType() == null || row.actorType() == AuditActorType.SYSTEM) {
            return null;
        }
        Realm realm = row.actorType() == AuditActorType.PLATFORM ? Realm.MASTER : Realm.APP;
        return new UserDirectory.ActorKey(realm, row.actorId());
    }

    private static String resolveActorUsername(AuditEventSummary row, Map<UserDirectory.ActorKey, String> batch) {
        if (row.actorType() == AuditActorType.SYSTEM) {
            return null;
        }
        UserDirectory.ActorKey key = actorKey(row);
        if (key != null) {
            String resolved = batch.get(key);
            if (resolved != null && !resolved.isBlank()) {
                return resolved.trim();
            }
        }
        String stored = row.actorUsername();
        return (stored != null && !stored.isBlank()) ? stored.trim() : null;
    }

    private Map<UUID, String> resolveTargetLabels(List<AuditEventSummary> rows, AuditEventScope.Viewer viewer) {
        Set<UUID> userTargetIds = new LinkedHashSet<>();
        Set<UUID> classIds = new LinkedHashSet<>();
        Set<UUID> ticketIds = new LinkedHashSet<>();
        Map<UUID, UUID> rowToClassId = new HashMap<>();
        Map<UUID, UUID> rowToTicketId = new HashMap<>();
        Map<UUID, String> result = new HashMap<>();
        Map<UUID, String> orderCache = new HashMap<>();
        Map<UUID, String> paymentCache = new HashMap<>();
        Map<UUID, String> examCache = new HashMap<>();

        boolean canReadOrders = viewer != null && viewer.mayReadOrders();
        boolean canReadExams = viewer != null && viewer.mayReadExams();
        boolean canReadClasses = viewer != null && viewer.has(Permission.CLASS_VIEW);
        boolean canReadSupport = viewer != null && viewer.has(Permission.SUPPORT_VIEW);

        for (AuditEventSummary row : rows) {
            if (hasReadableLabel(row.targetLabel()) || row.targetType() == null) {
                continue;
            }
            UUID targetUuid = AuditEventScope.exactUuid(row.targetId());
            if (targetUuid == null) {
                continue;
            }
            String type = row.targetType().trim().toUpperCase(Locale.ROOT);
            switch (type) {
                case "USER" -> userTargetIds.add(targetUuid);
                case "CLASS" -> {
                    if (classes != null && (canReadClasses || AuditEventScope.kind(row) == AuditEventScope.Kind.LEGACY)) {
                        classIds.add(targetUuid);
                        rowToClassId.put(row.id(), targetUuid);
                    }
                }
                case "CLASS_EXAM_ASSIGNMENT", "ASSIGNMENT" -> {
                    if (usage != null && classes != null && canReadClasses) {
                        UUID classId = safeAssignedClass(targetUuid);
                        if (classId != null) {
                            classIds.add(classId);
                            rowToClassId.put(row.id(), classId);
                        }
                    }
                }
                case "ORDER", "PURCHASE_ORDER" -> {
                    if (money != null && canReadOrders) {
                        String code = orderCache.computeIfAbsent(targetUuid, this::safeOrderCode);
                        if (code != null) {
                            result.put(row.id(), code);
                        }
                    }
                }
                case "PAYMENT" -> {
                    if (money != null && canReadOrders) {
                        String code = paymentCache.computeIfAbsent(targetUuid, this::safePaymentCode);
                        if (code != null) {
                            result.put(row.id(), code);
                        }
                    }
                }
                case "EXAM", "EXAM_SNAPSHOT", "PRODUCT" -> {
                    if (exams != null && (canReadExams || canReadOrders)) {
                        String label = examCache.computeIfAbsent(targetUuid, this::safeExamLabel);
                        if (label != null) {
                            result.put(row.id(), label);
                        }
                    }
                }
                case "GRANT" -> {
                    String label = resolveGrantLabel(targetUuid, canReadClasses, canReadOrders, canReadExams || canReadClasses || canReadOrders);
                    if (label != null) {
                        result.put(row.id(), label);
                    }
                }
                case "TICKET" -> {
                    if (canReadSupport && tickets != null && supportGroups != null) {
                        ticketIds.add(targetUuid);
                        rowToTicketId.put(row.id(), targetUuid);
                    }
                }
                default -> {
                    // Other target types rely on stored target_label or target type display.
                }
            }
        }

        if (!userTargetIds.isEmpty() && users != null) {
            Map<UUID, UserDirectory.UserSummary> summaries = users.findByIds(userTargetIds);
            for (AuditEventSummary row : rows) {
                if (row.targetType() != null && "USER".equalsIgnoreCase(row.targetType().trim())
                        && !result.containsKey(row.id())) {
                    UUID targetUuid = AuditEventScope.exactUuid(row.targetId());
                    UserDirectory.UserSummary summary = targetUuid == null ? null : summaries.get(targetUuid);
                    if (summary != null && summary.username() != null && !summary.username().isBlank()) {
                        result.put(row.id(), summary.username().trim());
                    }
                }
            }
        }

        if (!classIds.isEmpty() && classes != null) {
            Map<UUID, ClassroomInfo> classMap = classes.findByIds(classIds);
            for (var entry : rowToClassId.entrySet()) {
                ClassroomInfo info = classMap.get(entry.getValue());
                String formatted = formatClass(info);
                if (formatted != null) {
                    result.put(entry.getKey(), formatted);
                }
            }
        }

        if (!ticketIds.isEmpty() && tickets != null && supportGroups != null) {
            Map<UUID, TicketScopeLookup.TicketBinding> bindings = tickets.lookup(Set.copyOf(ticketIds));
            Set<UUID> queueIds = new LinkedHashSet<>();
            for (var binding : bindings.values()) {
                if (binding.queueId() != null && viewer.seesQueue(binding.queueId())) {
                    queueIds.add(binding.queueId());
                }
            }
            if (!queueIds.isEmpty()) {
                Map<UUID, SupportGroupRef> groupMap = supportGroups.byIds(queueIds);
                for (var entry : rowToTicketId.entrySet()) {
                    var binding = bindings.get(entry.getValue());
                    if (binding != null && binding.queueId() != null && viewer.seesQueue(binding.queueId())) {
                        String label = formatSupportGroup(groupMap.get(binding.queueId()));
                        if (label != null) {
                            result.put(entry.getKey(), label);
                        }
                    }
                }
            }
        }

        return result;
    }

    private String resolveTicketTraceLabel(UUID ticketId, AuditEventScope.Viewer viewer) {
        if (tickets == null || supportGroups == null) {
            return null;
        }
        if (viewer != null && !viewer.has(Permission.SUPPORT_VIEW)) {
            return null;
        }
        var binding = tickets.lookup(Set.of(ticketId)).get(ticketId);
        if (binding == null || binding.queueId() == null) {
            return null;
        }
        if (viewer != null && !viewer.seesQueue(binding.queueId())) {
            return null;
        }
        return supportGroups.find(binding.queueId()).map(AuditDisplayResolver::formatSupportGroup).orElse(null);
    }

    private static String formatSupportGroup(SupportGroupRef ref) {
        if (ref == null) {
            return null;
        }
        String vi = ref.nameVi() == null ? null : ref.nameVi().trim();
        if (vi != null && !vi.isBlank()) {
            return vi;
        }
        String en = ref.nameEn() == null ? null : ref.nameEn().trim();
        return (en != null && !en.isBlank()) ? en : null;
    }

    private String resolveAssignmentLabel(UUID assignmentId) {
        if (usage == null || classes == null) {
            return null;
        }
        UUID classId = safeAssignedClass(assignmentId);
        if (classId == null) {
            return null;
        }
        return classes.findById(classId).map(AuditDisplayResolver::formatClass).orElse(null);
    }

    private String resolveGrantLabel(UUID grantId, boolean canReadClasses, boolean canReadOrders, boolean canReadExam) {
        if (usage == null) {
            return null;
        }
        try {
            String examLabel = null;
            if (canReadExam && exams != null) {
                var granted = usage.grantedVersion(grantId);
                if (granted.isPresent()) {
                    examLabel = safeExamLabel(granted.get().examId());
                }
            }
            if (canReadClasses && classes != null) {
                UUID assignmentId = usage.classAssignment(grantId).orElse(null);
                if (assignmentId != null) {
                    UUID classId = safeAssignedClass(assignmentId);
                    String classLabel = classId == null ? null
                            : classes.findById(classId).map(AuditDisplayResolver::formatClass).orElse(null);
                    if (examLabel != null && classLabel != null) {
                        return examLabel + " · " + classLabel;
                    }
                    if (classLabel != null) {
                        return classLabel;
                    }
                }
            }
            if (canReadOrders && money != null) {
                UUID orderId = usage.purchaseOrder(grantId).orElse(null);
                if (orderId != null) {
                    String orderCode = safeOrderCode(orderId);
                    if (examLabel != null && orderCode != null) {
                        return examLabel + " · " + orderCode;
                    }
                    if (orderCode != null) {
                        return orderCode;
                    }
                }
            }
            return examLabel;
        } catch (ForbiddenException | NotFoundException ignored) {
            return null;
        }
    }

    private UUID safeAssignedClass(UUID assignmentId) {
        try {
            return usage.assignedClass(assignmentId).orElse(null);
        } catch (ForbiddenException | NotFoundException ignored) {
            return null;
        }
    }

    private String safeOrderCode(UUID orderId) {
        try {
            return money.orderById(orderId).map(MoneyTraceFeed.OrderKey::code).orElse(null);
        } catch (ForbiddenException | NotFoundException ignored) {
            return null;
        }
    }

    private String safePaymentCode(UUID paymentId) {
        try {
            return money.paymentById(paymentId).map(MoneyTraceFeed.PaymentKey::code).orElse(null);
        } catch (ForbiddenException | NotFoundException ignored) {
            return null;
        }
    }

    private String resolveExamLabel(UUID examId) {
        return exams == null ? null : safeExamLabel(examId);
    }

    private String safeExamLabel(UUID examId) {
        try {
            return exams.findServing(examId)
                    .map(PublishedExamPort.ServingExam::version)
                    .map(AuditDisplayResolver::formatExam)
                    .orElse(null);
        } catch (ForbiddenException | NotFoundException ignored) {
            return null;
        }
    }

    private static boolean hasReadableLabel(String label) {
        return label != null && !label.isBlank() && AuditEventScope.exactUuid(label.trim()) == null;
    }

    private static String formatClass(ClassroomInfo info) {
        if (info == null) {
            return null;
        }
        String code = info.code() == null ? null : info.code().trim();
        String name = info.name() == null ? null : info.name().trim();
        if (code != null && !code.isBlank() && name != null && !name.isBlank()) {
            return code.equalsIgnoreCase(name) ? name : code + " · " + name;
        }
        return (name != null && !name.isBlank()) ? name : (code != null && !code.isBlank() ? code : null);
    }

    private static String formatExam(PublishedExamPort.PublishedVersion version) {
        if (version == null) {
            return null;
        }
        String code = version.code() == null ? null : version.code().trim();
        String name = version.name() == null ? null : version.name().trim();
        if (code != null && !code.isBlank() && name != null && !name.isBlank()) {
            return code.equalsIgnoreCase(name) ? name : code + " · " + name;
        }
        return (code != null && !code.isBlank()) ? code : (name != null && !name.isBlank() ? name : null);
    }
}
