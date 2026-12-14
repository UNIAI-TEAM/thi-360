package vn.unicom.thi360.commerce.entitlement.access.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.entitlement.access.api.BundleAccessExamItem;
import vn.unicom.thi360.commerce.entitlement.access.api.ExamAccessItem;
import vn.unicom.thi360.commerce.entitlement.access.domain.ExamAccessState;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository.EntitlementRow;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository.ProductRef;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Selection;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.spi.AttemptStatusProvider;
import vn.unicom.thi360.commerce.spi.AttemptStatusProvider.OpenAttempt;

/**
 * {@code POST /me/exam-access/query} (TM 10.2, 16.4, UNI-1791): the state of each product code for one account,
 * read-only. A single exam code maps to its exam through the storefront projection; a bundle code returns {@code NONE}
 * on the bundle row along with per-exam states in {@code items}; an unknown code is {@code NONE}. Both {@code PURCHASE}
 * and {@code CLASS} entitlements contribute to access, attempts left, open attempt detection and next entitlement to
 * consume ({@link EntitlementConsumptionOrder}: {@code CLASS} before {@code PURCHASE}), matching {@link MyExamsService}.
 */
@Service
public class ExamAccessService {

    private static final Logger log = LoggerFactory.getLogger(ExamAccessService.class);

    private final ExamAccessReadRepository repository;
    private final PendingOrderLookup pendingOrders;
    private final AttemptStatusSource attempts;
    private final ObjectMapper mapper;
    private final GrantStartWindowResolver grantSelection;

    public ExamAccessService(ExamAccessReadRepository repository, PendingOrderLookup pendingOrders,
            AttemptStatusSource attempts) {
        this(repository, pendingOrders, attempts, new ObjectMapper(), null);
    }

    public ExamAccessService(ExamAccessReadRepository repository, PendingOrderLookup pendingOrders,
            AttemptStatusSource attempts, ObjectMapper mapper) {
        this(repository, pendingOrders, attempts, mapper, null);
    }

    @Autowired
    public ExamAccessService(ExamAccessReadRepository repository, PendingOrderLookup pendingOrders,
            AttemptStatusSource attempts, ObjectMapper mapper, GrantStartWindowResolver grantSelection) {
        this.repository = repository;
        this.pendingOrders = pendingOrders;
        this.attempts = attempts;
        this.mapper = mapper;
        this.grantSelection = grantSelection;
    }

    /**
     * Repeatable read: entitlements, attempt status and pending orders come from one snapshot (see
     * {@link MyExamsService#list}).
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ExamAccessItem> query(UUID userId, List<String> codes) {
        Map<String, String> requested = new LinkedHashMap<>();
        for (String code : codes) {
            String trimmed = code.trim();
            requested.putIfAbsent(normalize(trimmed), trimmed);
        }
        Map<String, ProductRef> products = repository.findProductsByCodes(requested.keySet()).stream()
                .collect(Collectors.toMap(ProductRef::codeNormalized, p -> p));
        List<EntitlementRow> allEntitlements = repository.findEntitlements(userId);
        Map<UUID, List<EntitlementRow>> entitlementGroups = new HashMap<>();
        List<UUID> relevantEntitlementIds = new ArrayList<>(allEntitlements.size());
        for (EntitlementRow row : allEntitlements) {
            entitlementGroups.computeIfAbsent(row.examId(), ignored -> new ArrayList<>()).add(row);
            relevantEntitlementIds.add(row.id());
        }
        Map<UUID, Selection> selections = grantSelection == null || relevantEntitlementIds.isEmpty()
                ? Map.of()
                : grantSelection.selections(userId, relevantEntitlementIds);
        Map<UUID, String> pendingByExam = new HashMap<>();
        pendingOrders.findPaidUnfulfilled(userId).forEach(p -> pendingByExam.putIfAbsent(p.examId(), p.orderCode()));
        AttemptStatusProvider provider = attempts.get();
        Map<UUID, Optional<OpenAttempt>> openAttemptCache = new HashMap<>();

        List<ExamAccessItem> items = new ArrayList<>(requested.size());
        requested.forEach((normalized, code) -> {
            ProductRef product = products.get(normalized);
            if (product == null) {
                items.add(new ExamAccessItem(code, ExamAccessState.NONE, 0, null, null, false, null, null));
                return;
            }
            if (product.productType() == ProductType.BUNDLE) {
                List<BundleAccessExamItem> bundleItems = buildBundleAccessItems(
                        userId, product.code(), product.detail(), entitlementGroups, selections, pendingByExam, provider,
                        openAttemptCache);
                items.add(new ExamAccessItem(code, ExamAccessState.NONE, 0, null, null, false, null, bundleItems));
                return;
            }
            ResolvedAccess resolved = resolveExamAccess(
                    userId, entitlementGroups.get(product.examId()), selections, pendingByExam.get(product.examId()),
                    provider, openAttemptCache);
            items.add(new ExamAccessItem(code, resolved.state(), resolved.attemptsLeft(), resolved.entitlementId(),
                    resolved.openAttemptId(), resolved.pendingOrderCode() != null, resolved.pendingOrderCode(), null));
        });
        return items;
    }

    private List<BundleAccessExamItem> buildBundleAccessItems(
            UUID userId,
            String productCode,
            String detailJson,
            Map<UUID, List<EntitlementRow>> entitlementGroups,
            Map<UUID, Selection> selections,
            Map<UUID, String> pendingByExam,
            AttemptStatusProvider provider,
            Map<UUID, Optional<OpenAttempt>> openAttemptCache) {
        if (detailJson == null || detailJson.isBlank()) {
            return List.of();
        }
        JsonNode root;
        try {
            root = mapper.readTree(detailJson);
        } catch (Exception ex) {
            log.warn("Failed to parse bundle detail JSON for code={}", productCode, ex);
            return List.of();
        }
        JsonNode itemsNode = root.path("items");
        if (!itemsNode.isArray() || itemsNode.isEmpty()) {
            return List.of();
        }
        List<BundleAccessExamItem> result = new ArrayList<>(itemsNode.size());
        for (JsonNode itemNode : itemsNode) {
            String rawExamId = itemNode.path("examId").asText(null);
            if (rawExamId == null || rawExamId.isBlank()) {
                continue;
            }
            UUID itemExamId;
            try {
                itemExamId = UUID.fromString(rawExamId);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            String itemCode = itemNode.path("code").asText("");
            String itemName = itemNode.path("name").asText("");
            ResolvedAccess resolved = resolveExamAccess(
                    userId, entitlementGroups.get(itemExamId), selections, pendingByExam.get(itemExamId),
                    provider, openAttemptCache);
            result.add(new BundleAccessExamItem(
                    itemExamId,
                    itemCode,
                    itemName,
                    resolved.state(),
                    resolved.attemptsLeft(),
                    resolved.entitlementId(),
                    resolved.openAttemptId(),
                    resolved.pendingOrderCode() != null,
                    resolved.pendingOrderCode()));
        }
        return List.copyOf(result);
    }

    private ResolvedAccess resolveExamAccess(
            UUID userId,
            List<EntitlementRow> group,
            Map<UUID, Selection> selections,
            String pendingOrderCode,
            AttemptStatusProvider provider,
            Map<UUID, Optional<OpenAttempt>> openAttemptCache) {
        if (group == null || group.isEmpty()) {
            ExamAccessState state = ExamAccessState.of(false, 0, false, pendingOrderCode != null);
            return new ResolvedAccess(state, 0, null, null, pendingOrderCode);
        }
        int totalLeft = 0;
        OpenAttempt open = null;
        UUID openEntitlementId = null;
        EntitlementRow purchaseRow = null;
        List<EntitlementRow> effectiveGroup = new ArrayList<>(group.size());
        List<EntitlementConsumptionOrder.Entry> entries = new ArrayList<>(group.size());
        for (EntitlementRow row : group) {
            OpenAttempt found = findOpenAttempt(userId, row, provider, openAttemptCache);
            boolean isClass = "CLASS".equals(row.source());
            int netTotal = row.attemptsTotal() - row.attemptsRevoked();
            boolean hasActivity = found != null || (row.attemptsUsed() + row.attemptsReserved() > 0);
            if (isClass && netTotal <= 0 && !hasActivity) {
                continue;
            }
            effectiveGroup.add(row);
            Selection selection = selections.get(row.id());
            int left = grantSelection != null
                    ? (selection == null ? 0 : selection.attemptsLeft())
                    : row.attemptsLeft();
            totalLeft += left;
            if (open == null && found != null) {
                open = found;
                openEntitlementId = row.id();
            }
            if ("PURCHASE".equals(row.source()) && purchaseRow == null) {
                purchaseRow = row;
            }
            entries.add(new EntitlementConsumptionOrder.Entry(row, selection));
        }
        if (effectiveGroup.isEmpty()) {
            ExamAccessState state = ExamAccessState.of(false, 0, false, pendingOrderCode != null);
            return new ResolvedAccess(state, 0, null, null, pendingOrderCode);
        }
        UUID entitlementId = grantSelection != null
                ? EntitlementConsumptionOrder.pickNextConsumable(entries)
                        .map(e -> e.entitlement().id())
                        .orElse(openEntitlementId != null
                                ? openEntitlementId
                                : (purchaseRow != null ? purchaseRow.id() : effectiveGroup.getFirst().id()))
                : (openEntitlementId != null
                        ? openEntitlementId
                        : (purchaseRow != null ? purchaseRow.id() : effectiveGroup.getFirst().id()));
        ExamAccessState state = ExamAccessState.of(true, totalLeft, open != null, pendingOrderCode != null);
        return new ResolvedAccess(state, totalLeft, entitlementId, open == null ? null : open.attemptId(),
                pendingOrderCode);
    }

    private record ResolvedAccess(
            ExamAccessState state,
            int attemptsLeft,
            UUID entitlementId,
            UUID openAttemptId,
            String pendingOrderCode) {}

    private static OpenAttempt findOpenAttempt(
            UUID userId,
            EntitlementRow entitlement,
            AttemptStatusProvider provider,
            Map<UUID, Optional<OpenAttempt>> openAttemptCache) {
        if (entitlement == null) {
            return null;
        }
        return openAttemptCache
                .computeIfAbsent(entitlement.id(), id -> provider.findOpenAttempt(userId, id))
                .orElse(null);
    }

    /** The way {@code storefront_product.code_normalized} is written: trimmed and lower case. */
    static String normalize(String code) {
        return code.trim().toLowerCase(Locale.ROOT);
    }
}
