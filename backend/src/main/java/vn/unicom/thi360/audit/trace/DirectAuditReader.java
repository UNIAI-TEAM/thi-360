package vn.unicom.thi360.audit.trace;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.api.AuditEventResponse;
import vn.unicom.thi360.audit.application.AuditQueryService;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.audit.spi.AuditQueryCriteria;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.SupportGroupRef;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.api.PageResponse;
import vn.unicom.thi360.shared.security.RequirePermission;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class DirectAuditReader {
    private static final Pattern PAYMENT_CODE = Pattern.compile("TT-[0-9A-F]{16}");
    enum Kind { ORDER, PAYMENT }
    record BoundTarget(Kind kind, UUID id, boolean replacesTypedCode) {}

    public record Filters(AuditQueryCriteria direct, String module, AuditActorType actorType, AuditOutcome outcome,
            String correlationId, UUID relatedAccountId, String orderCode, String paymentCode, String targetVersion) {
        String typedPaymentCode() {
            String id = direct.targetId() == null ? "" : direct.targetId().trim();
            return direct.targetType() != null && "PAYMENT".equalsIgnoreCase(direct.targetType().trim()) && PAYMENT_CODE.matcher(id).matches()
                    ? id : null;
        }

        boolean publishedList() {
            return module == null && actorType == null && outcome == null && correlationId == null
                    && relatedAccountId == null && orderCode == null && paymentCode == null && typedPaymentCode() == null
                    && targetVersion == null;
        }
    }

    private final DirectAuditStore store;
    private final AuditEventScope scope;
    private final AuditQueryService archivePolicy;
    private final MoneyTraceFeed money;
    private final SupportWorkflowSource workflow;
    private final AuditDisplayResolver display;
    private final SupportGroupDirectory supportGroups;

    @Autowired
    DirectAuditReader(DirectAuditStore store, AuditEventScope scope, AuditQueryService archivePolicy, MoneyTraceFeed money,
                      SupportWorkflowSource workflow, AuditDisplayResolver display, SupportGroupDirectory supportGroups) {
        this.store = store;
        this.scope = scope;
        this.archivePolicy = archivePolicy;
        this.money = money;
        this.workflow = workflow;
        this.display = display;
        this.supportGroups = supportGroups;
    }

    DirectAuditReader(DirectAuditStore store, AuditEventScope scope, AuditQueryService archivePolicy, MoneyTraceFeed money,
                      SupportWorkflowSource workflow, AuditDisplayResolver display) {
        this(store, scope, archivePolicy, money, workflow, display, null);
    }

    @RequirePermission(Permissions.AUDIT_VIEW)
    public PageResponse<AuditEventResponse> list(Filters filters, PageQuery page) {
        var viewer = scope.viewer();
        viewer.requireLiveAudit();
        boolean archive = archivePolicy.includeArchive(filters.direct().from(), filters.direct().to());
        var pageable = page.toPageable();
        if (filters.targetVersion()!=null) {
            String type=filters.direct().targetType();
            if (AuditEventScope.exactUuid(filters.direct().targetId())==null
                    || !("exam".equalsIgnoreCase(type) || "RESULT".equalsIgnoreCase(type))
                    || ("exam".equalsIgnoreCase(type) && !viewer.mayReadExams())) {
                return PageResponse.from(new PageImpl<>(List.of(),pageable,0));
            }
        }
        BoundTarget target = null;
        String typedCode = filters.typedPaymentCode();
        if (filters.orderCode() != null || filters.paymentCode() != null || typedCode != null) {
            if (!viewer.mayReadOrders() || (filters.orderCode() != null && (filters.paymentCode() != null || typedCode != null))) {
                return PageResponse.from(new PageImpl<>(List.of(), pageable, 0));
            }
            if (filters.orderCode() != null) {
                target = money.orderByExactCode(filters.orderCode()).map(k -> new BoundTarget(Kind.ORDER, k.id(), false))
                        .orElse(null);
            } else {
                String code = typedCode != null ? typedCode : filters.paymentCode();
                if (PAYMENT_CODE.matcher(code).matches() && (filters.paymentCode() == null || filters.paymentCode().equals(code))) {
                    target = money.paymentByExactCode(code).map(k -> new BoundTarget(Kind.PAYMENT, k.id(), typedCode != null))
                            .orElse(null);
                }
            }
            if (target == null) {
                return PageResponse.from(new PageImpl<>(List.of(), pageable, 0));
            }
        }
        long total = 0;
        var allowed = new ArrayList<String>();
        var denied = new ArrayList<String>();
        try (var counts = store.scopeCounts(filters, archive, target)) {
            var it = counts.iterator();
            while (it.hasNext()) {
                var batch = nextBatch(it);
                var bindings = viewer.bindings(batch);
                for (var group : batch) {
                    boolean visible = viewer.visible(group, filters.relatedAccountId(), bindings);
                    if (visible) total += group.events();
                    var bucket = visible ? allowed : denied;
                    if (bucket.size() <= DirectAuditStore.BATCH) bucket.add(group.key());
                }
            }
        }
        List<AuditEventSummary> selected;
        boolean exclude = denied.size() < allowed.size();
        var keys = exclude ? denied : allowed;
        if (pageable.getOffset() >= total) {
            selected = List.of();
        } else if (keys.size() <= DirectAuditStore.BATCH) {
            // Both queries see the same repeatable-read snapshot. Apply the smaller
            // set of checked scope keys BEFORE offset; an empty deny list includes all.
            selected = store.scopedPage(filters, archive, target, pageable, keys, exclude);
            var pageBindings = viewer.bindings(selected);
            if (selected.size() != Math.min(total - pageable.getOffset(), pageable.getPageSize())
                    || selected.stream().anyMatch(row -> !viewer.visible(row, filters.relatedAccountId(), pageBindings))) {
                throw new IllegalStateException("Audit page no longer matches its authorized scopes");
            }
        } else {
            // Neither set fits a bounded query. Do not retain every ticket ID: read
            // sorted candidates in batches and stop as soon as the requested page is full.
            selected = new ArrayList<>(pageable.getPageSize());
            long seen = 0;
            try (var stream = store.candidates(filters, archive, page.sort(), target)) {
                var it = stream.iterator();
                while (selected.size() < pageable.getPageSize() && it.hasNext()) {
                    var batch = nextBatch(it);
                    var bindings = viewer.bindings(batch);
                    for (var row : batch) {
                        if (!viewer.visible(row, filters.relatedAccountId(), bindings)) continue;
                        if (seen++ < pageable.getOffset()) continue;
                        selected.add(row);
                        if (selected.size() == pageable.getPageSize()) break;
                    }
                }
            }
        }
        var resolved = display.resolve(selected, viewer);
        var legacyIds = resolved.stream().filter(r -> filters.publishedList()
                        && AuditEventScope.kind(r) == AuditEventScope.Kind.LEGACY)
                .map(AuditEventSummary::id).toList();
        var legacy = store.publishedFields(legacyIds, archive);
        UUID ticket = filters.publishedList() && "TICKET".equalsIgnoreCase(filters.direct().targetType())
                ? AuditEventScope.exactUuid(filters.direct().targetId()) : null;
        var pointers = ticket == null ? Map.<UUID,Map<String,Object>>of() : ticketEvidence(ticket, resolved, archive, viewer);
        var items = resolved.stream().map(r -> legacy.containsKey(r.id())
                ? legacy.get(r.id()).with(r) : r.asListItem(pointers.get(r.id()))).toList();
        return PageResponse.from(new PageImpl<>(items, pageable, total));
    }

    private static <T> List<T> nextBatch(Iterator<T> rows) {
        var batch = new ArrayList<T>(DirectAuditStore.BATCH);
        while (batch.size() < DirectAuditStore.BATCH && rows.hasNext()) batch.add(rows.next());
        return batch;
    }

    private Map<UUID,Map<String,Object>> ticketEvidence(UUID ticket, List<AuditEventSummary> selected, boolean archive,
                                                         AuditEventScope.Viewer viewer) {
        var rows = store.ticketPointers(ticket, selected.stream().map(AuditEventSummary::id).toList(), archive);
        var ids = rows.stream().map(DirectAuditStore.TicketPointers::changeId).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        var changes = ids.isEmpty() ? Map.<UUID,SupportWorkflowSource.Change>of() : workflow.changes(ids);
        Set<UUID> teamIds = new LinkedHashSet<>();
        for (var row : rows) {
            if (row.action().equals("TICKET_RECEIVED") && viewer.seesQueue(row.teamId())) {
                teamIds.add(row.teamId());
            }
        }
        Map<UUID, SupportGroupRef> groupRefs = (teamIds.isEmpty() || supportGroups == null)
                ? Map.of()
                : supportGroups.byIds(teamIds);
        var evidence = new HashMap<UUID,Map<String,Object>>();
        for (var row : rows) {
            if (row.action().equals("TICKET_RECEIVED")) {
                if (viewer.seesQueue(row.teamId())) {
                    var payload = new LinkedHashMap<String, Object>();
                    payload.put("ticketId", ticket);
                    payload.put("teamId", row.teamId());
                    SupportGroupRef group = groupRefs.get(row.teamId());
                    if (group != null) {
                        if (group.nameVi() != null) payload.put("queueNameVi", group.nameVi());
                        if (group.nameEn() != null) payload.put("queueNameEn", group.nameEn());
                    }
                    evidence.put(row.eventId(), Map.copyOf(payload));
                }
            } else if (row.changeId() != null) {
                var change = changes.get(row.changeId());
                if (change != null && ticket.equals(change.ticketId()) && viewer.seesQueue(change.queueId())) {
                    evidence.put(row.eventId(),Map.of("sourceResultId",row.changeId()));
                }
            }
        }
        return evidence;
    }

    AuditEventScope.Viewer viewer() {
        return scope.viewer();
    }

    void requireDestination(vn.unicom.thi360.identity.spi.Permission permission) {
        if (!scope.viewer().has(permission)) throw new vn.unicom.thi360.shared.api.ForbiddenException();
    }

    @RequirePermission(Permissions.AUDIT_VIEW)
    public AuditEventSummary detail(UUID id) {
        var viewer = scope.viewer();
        viewer.requireLiveAudit();
        var row = store.byId(id).orElseThrow(() -> new NotFoundException(null));
        if (!viewer.visible(row, null, viewer.bindings(List.of(row)))) {
            throw new NotFoundException(null);
        }
        return display.resolveOne(row, viewer);
    }
}
