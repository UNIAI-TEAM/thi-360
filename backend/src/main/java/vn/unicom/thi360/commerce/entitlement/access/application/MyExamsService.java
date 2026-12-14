package vn.unicom.thi360.commerce.entitlement.access.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.classroom.spi.ClassroomInfo;
import vn.unicom.thi360.classroom.spi.ClassroomLookupPort;
import vn.unicom.thi360.commerce.entitlement.access.api.MyExamBundleRef;
import vn.unicom.thi360.commerce.entitlement.access.api.MyExamCard;
import vn.unicom.thi360.commerce.entitlement.access.api.MyExamClassRef;
import vn.unicom.thi360.commerce.entitlement.access.application.PendingOrderLookup.PendingOrder;
import vn.unicom.thi360.commerce.entitlement.access.domain.ExamAccessState;
import vn.unicom.thi360.commerce.entitlement.access.domain.MyExamAction;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository.EntitlementRow;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository.ProductRef;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver;
import vn.unicom.thi360.commerce.entitlement.application.GrantStartWindowResolver.Selection;
import vn.unicom.thi360.commerce.spi.AttemptStatusProvider;
import vn.unicom.thi360.commerce.spi.AttemptStatusProvider.OpenAttempt;
import vn.unicom.thi360.commerce.spi.AttemptStatusProvider.ResultAttempt;
import vn.unicom.thi360.commerce.storefront.api.ExamKindRef;
import vn.unicom.thi360.commerce.storefront.api.IntRange;
import vn.unicom.thi360.commerce.storefront.api.LocalizedName;
import vn.unicom.thi360.commerce.storefront.api.ProductCard;
import vn.unicom.thi360.commerce.storefront.application.StorefrontProjector;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Listing;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Part;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPath;
import vn.unicom.thi360.shared.storage.FocusPoint;

/**
 * {@code GET /me/exams} (TM 12, UNI-2774, UNI-1791): one card per exam combining the account's purchase and class
 * entitlements, plus a "checking" card for every paid unfulfilled order (also when the exam is already owned). Attempt
 * counts come from the granted entitlements (never from the product on sale), the open and latest result attempt from
 * {@link AttemptStatusProvider} merged across all sources of the exam, the sale state and names from the storefront
 * projection (falling back to {@link PublishedExamPort} for class-assigned exams without a commercial listing), and
 * question count / duration from the serving paths of {@link PublishedExamPort} for the next grant to consume
 * ({@link EntitlementConsumptionOrder}: {@code CLASS} before {@code PURCHASE}). Read-only.
 */
@Service
public class MyExamsService {

    private static final Logger log = LoggerFactory.getLogger(MyExamsService.class);
    private static final String EXAM_GROUP = "EXAM";
    private static final String SUBJECT_GROUP = "SUBJECT";

    private final ExamAccessReadRepository repository;
    private final GrantStartWindowResolver grantSelection;
    private final PendingOrderLookup pendingOrders;
    private final AttemptStatusSource attempts;
    private final PublishedExamPort exams;
    private final ObjectMapper mapper;
    private final ClassroomLookupPort classrooms;
    private final CatalogLookup catalog;

    public MyExamsService(
            ExamAccessReadRepository repository,
            GrantStartWindowResolver grantSelection,
            PendingOrderLookup pendingOrders,
            AttemptStatusSource attempts,
            PublishedExamPort exams,
            ObjectMapper mapper,
            ClassroomLookupPort classrooms,
            CatalogLookup catalog) {
        this.repository = repository;
        this.grantSelection = grantSelection;
        this.pendingOrders = pendingOrders;
        this.attempts = attempts;
        this.exams = exams;
        this.mapper = mapper;
        this.classrooms = classrooms;
        this.catalog = catalog;
    }

    /**
     * Repeatable read: entitlements, grants, attempt status and pending orders of one request come from one snapshot, so
     * a fulfillment that commits between the reads (paid order becomes an entitlement) shows as one side of the commit,
     * never as neither.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<MyExamCard> list(UUID userId) {
        List<EntitlementRow> entitlements = repository.findEntitlements(userId);
        List<PendingOrder> pending = pendingOrders.findPaidUnfulfilled(userId);

        Set<UUID> examIds = new LinkedHashSet<>();
        Set<UUID> classIds = new LinkedHashSet<>();
        for (EntitlementRow e : entitlements) {
            examIds.add(e.examId());
            if ("CLASS".equals(e.source()) && e.sourceRef() != null) {
                classIds.add(e.sourceRef());
            }
        }
        pending.forEach(p -> examIds.add(p.examId()));

        Map<UUID, ProductRef> products = new HashMap<>();
        repository.findProductsByExamIds(examIds).forEach(p -> products.put(p.examId(), p));
        Map<UUID, Selection> grants =
                grantSelection.selections(userId, entitlements.stream().map(EntitlementRow::id).toList());
        Map<UUID, String> pendingByExam = new HashMap<>();
        pending.forEach(p -> pendingByExam.putIfAbsent(p.examId(), p.orderCode()));
        Map<UUID, List<MyExamBundleRef>> bundlesByExam = repository.findPurchasedBundlesByUser(userId);
        Map<UUID, ClassroomInfo> classroomsById =
                classIds.isEmpty() ? Map.of() : classrooms.findByIds(classIds);

        Map<UUID, Optional<ServingExam>> servingByExam = new HashMap<>();
        Function<UUID, Optional<ServingExam>> serving =
                examId -> servingByExam.computeIfAbsent(examId, exams::findServing);
        List<MyExamCard> cards = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (PendingOrder order : pending) {
            if (!seen.add(order.orderCode() + "|" + order.examId())) {
                continue;
            }
            ProductRef product = products.get(order.examId());
            if (product == null) {
                log.warn("Paid order {} has no storefront product for exam {}; its checking card is left out",
                        order.orderCode(), order.examId());
                continue;
            }
            CardMeta meta = metaFromProduct(product);
            cards.add(checkingCard(meta, order.orderCode(),
                    bundlesByExam.getOrDefault(product.examId(), List.of()), serving));
        }
        AttemptStatusProvider provider = attempts.get();
        Map<UUID, List<LoadedEntitlement>> groupedByExam = new LinkedHashMap<>();
        for (int i = entitlements.size() - 1; i >= 0; i--) {
            EntitlementRow entitlement = entitlements.get(i);
            boolean isClass = "CLASS".equals(entitlement.source());
            OpenAttempt open = provider.findOpenAttempt(userId, entitlement.id()).orElse(null);
            ResultAttempt result = provider.findLatestResultAttempt(userId, entitlement.id()).orElse(null);
            boolean hasHistory = open != null || result != null
                    || (entitlement.attemptsUsed() + entitlement.attemptsReserved() > 0);
            int netTotal = entitlement.attemptsTotal() - entitlement.attemptsRevoked();
            if (isClass && netTotal <= 0 && !hasHistory) {
                // Class assignment was revoked before the student started any attempt: leave out the empty 0/0 card.
                continue;
            }
            groupedByExam
                    .computeIfAbsent(entitlement.examId(), ignored -> new ArrayList<>())
                    .add(new LoadedEntitlement(entitlement, grants.get(entitlement.id()), open, result, hasHistory));
        }
        for (Map.Entry<UUID, List<LoadedEntitlement>> entry : groupedByExam.entrySet()) {
            UUID examId = entry.getKey();
            List<LoadedEntitlement> group = entry.getValue();
            ProductRef product = products.get(examId);
            CardMeta meta = product != null
                    ? metaFromProduct(product)
                    : metaFromServing(examId, serving.apply(examId));
            if (meta == null) {
                log.warn("Entitlements for exam {} have neither storefront product nor serving exam; card is left out",
                        examId);
                continue;
            }
            cards.add(mergedCard(meta, group, pendingByExam, bundlesByExam, classroomsById, serving));
        }
        return cards;
    }

    private MyExamCard checkingCard(
            CardMeta meta,
            String pendingOrderCode,
            List<MyExamBundleRef> bundles,
            Function<UUID, Optional<ServingExam>> serving) {
        ExamAccessState state = ExamAccessState.of(false, 0, false, pendingOrderCode != null);
        IntRange questions = meta.questionCount();
        IntRange minutes = meta.durationMinutes();
        Optional<ServingExam> servingExam = serving.apply(meta.examId());
        if (servingExam.isPresent()) {
            List<ServingPath> paths = eligiblePaths(servingExam.get().servingPaths(), null);
            questions = paths.isEmpty() ? null : orElse(range(paths, ServingPath::questionCount), questions);
            minutes = paths.isEmpty() ? null : orElse(range(paths, ServingPath::durationMinutes), minutes);
        }
        return new MyExamCard(
                null,
                meta.code(),
                meta.name(),
                meta.examKind(),
                meta.format(),
                meta.scopeLabel(),
                meta.buildMode(),
                meta.coverUrl(),
                meta.coverFocus(),
                questions,
                minutes,
                0,
                0,
                meta.saleState(),
                state,
                null,
                null,
                null,
                pendingOrderCode != null,
                pendingOrderCode,
                MyExamAction.of(state, 0, false, false, false, false, pendingOrderCode != null),
                bundles,
                null,
                null,
                null,
                meta.examId(),
                List.of());
    }

    private MyExamCard mergedCard(
            CardMeta meta,
            List<LoadedEntitlement> group,
            Map<UUID, String> pendingByExam,
            Map<UUID, List<MyExamBundleRef>> bundlesByExam,
            Map<UUID, ClassroomInfo> classroomsById,
            Function<UUID, Optional<ServingExam>> serving) {
        int attemptsLeft = 0;
        int attemptsTotal = 0;
        OpenAttempt open = null;
        LoadedEntitlement openOwner = null;
        ResultAttempt latestResult = null;
        boolean hasHistory = false;
        boolean hasPurchase = false;
        boolean hasClass = false;
        LoadedEntitlement purchaseEntry = null;
        List<EntitlementConsumptionOrder.Entry> orderEntries = new ArrayList<>(group.size());

        for (LoadedEntitlement item : group) {
            int itemLeft = item.selection() == null ? 0 : item.selection().attemptsLeft();
            attemptsLeft += itemLeft;
            attemptsTotal += item.entitlement().attemptsTotal() - item.entitlement().attemptsRevoked();
            if (open == null && item.open() != null) {
                open = item.open();
                openOwner = item;
            }
            latestResult = pickLatestResult(latestResult, item.result());
            if (item.hasHistory()) {
                hasHistory = true;
            }
            if ("CLASS".equals(item.entitlement().source())) {
                hasClass = true;
            } else {
                hasPurchase = true;
                if (purchaseEntry == null) {
                    purchaseEntry = item;
                }
            }
            orderEntries.add(new EntitlementConsumptionOrder.Entry(item.entitlement(), item.selection()));
        }

        LoadedEntitlement primary = resolvePrimaryEntitlement(group, orderEntries, openOwner, purchaseEntry);
        Selection primarySelection = primary.selection();
        ExamAccessState state = ExamAccessState.of(true, attemptsLeft, open != null, false);
        String pendingOrderCode = hasPurchase ? pendingByExam.get(meta.examId()) : null;
        List<MyExamBundleRef> bundles = hasPurchase ? bundlesByExam.getOrDefault(meta.examId(), List.of()) : List.of();
        boolean onSale = hasPurchase && meta.saleState() == SaleState.ON_SALE;

        IntRange questions = meta.questionCount();
        IntRange minutes = meta.durationMinutes();
        Optional<ServingExam> servingExam = serving.apply(meta.examId());
        if (servingExam.isPresent()) {
            List<ServingPath> paths = eligiblePaths(
                    servingExam.get().servingPaths(),
                    primarySelection == null ? null : Set.copyOf(primarySelection.cardOptions()));
            // Nothing the buyer can be given (E25): no range, and not the public catalog range either.
            questions = paths.isEmpty() ? null : orElse(range(paths, ServingPath::questionCount), questions);
            minutes = paths.isEmpty() ? null : orElse(range(paths, ServingPath::durationMinutes), minutes);
        }

        List<MyExamClassRef> classes = collectClassRefs(group, primary, classroomsById);
        String source = hasPurchase && hasClass ? "BOTH" : (hasClass ? "CLASS" : "PURCHASE");
        UUID classId = classes.isEmpty() ? null : classes.getFirst().classId();
        String className = classes.isEmpty() ? null : classes.getFirst().className();

        return new MyExamCard(
                primary.entitlement().id(),
                meta.code(),
                meta.name(),
                meta.examKind(),
                meta.format(),
                meta.scopeLabel(),
                meta.buildMode(),
                meta.coverUrl(),
                meta.coverFocus(),
                questions,
                minutes,
                attemptsLeft,
                attemptsTotal,
                meta.saleState(),
                state,
                open == null ? null : open.attemptId(),
                open == null ? null : open.state(),
                latestResult == null ? null : latestResult.attemptId(),
                pendingOrderCode != null,
                pendingOrderCode,
                MyExamAction.of(state, attemptsLeft, open != null, latestResult != null, hasHistory, onSale,
                        pendingOrderCode != null),
                bundles,
                source,
                classId,
                className,
                meta.examId(),
                classes);
    }

    private static LoadedEntitlement resolvePrimaryEntitlement(
            List<LoadedEntitlement> group,
            List<EntitlementConsumptionOrder.Entry> orderEntries,
            LoadedEntitlement openOwner,
            LoadedEntitlement purchaseEntry) {
        Optional<EntitlementConsumptionOrder.Entry> consumable =
                EntitlementConsumptionOrder.pickNextConsumable(orderEntries);
        if (consumable.isPresent()) {
            UUID chosenId = consumable.get().entitlement().id();
            for (LoadedEntitlement item : group) {
                if (item.entitlement().id().equals(chosenId)) {
                    return item;
                }
            }
        }
        if (openOwner != null) {
            return openOwner;
        }
        return purchaseEntry != null ? purchaseEntry : group.getFirst();
    }

    private static List<MyExamClassRef> collectClassRefs(
            List<LoadedEntitlement> group,
            LoadedEntitlement primary,
            Map<UUID, ClassroomInfo> classroomsById) {
        Map<UUID, MyExamClassRef> ordered = new LinkedHashMap<>();
        if ("CLASS".equals(primary.entitlement().source()) && primary.entitlement().sourceRef() != null) {
            UUID id = primary.entitlement().sourceRef();
            ClassroomInfo info = classroomsById.get(id);
            ordered.put(id, new MyExamClassRef(id, info != null ? info.name() : null));
        }
        for (LoadedEntitlement item : group) {
            if (!"CLASS".equals(item.entitlement().source()) || item.entitlement().sourceRef() == null) {
                continue;
            }
            UUID id = item.entitlement().sourceRef();
            ordered.computeIfAbsent(id, key -> {
                ClassroomInfo info = classroomsById.get(key);
                return new MyExamClassRef(key, info != null ? info.name() : null);
            });
        }
        return List.copyOf(ordered.values());
    }

    private static ResultAttempt pickLatestResult(ResultAttempt current, ResultAttempt candidate) {
        if (candidate == null) {
            return current;
        }
        if (current == null) {
            return candidate;
        }
        if (current.finishedAt() == null) {
            return candidate.finishedAt() != null ? candidate : current;
        }
        if (candidate.finishedAt() == null) {
            return current;
        }
        return candidate.finishedAt().isAfter(current.finishedAt()) ? candidate : current;
    }

    private record LoadedEntitlement(
            EntitlementRow entitlement,
            Selection selection,
            OpenAttempt open,
            ResultAttempt result,
            boolean hasHistory) {}

    private CardMeta metaFromProduct(ProductRef product) {
        ProductCard stored = read(product.card());
        return new CardMeta(
                product.examId(),
                product.code(),
                stored.name(),
                stored.examKind(),
                stored.format(),
                stored.scopeLabel(),
                stored.buildMode(),
                stored.coverUrl(),
                FocusPoint.forDisplay(stored.coverFocus(), stored.coverUrl() != null),
                stored.questionCount(),
                stored.durationMinutes(),
                product.saleState());
    }

    private CardMeta metaFromServing(UUID examId, Optional<ServingExam> servingOpt) {
        if (servingOpt.isEmpty() || servingOpt.get().version() == null) {
            return null;
        }
        ServingExam servingExam = servingOpt.get();
        PublishedVersion version = servingExam.version();
        if (version.code() == null || version.name() == null) {
            return null;
        }
        ExamKindRef kind = resolveKindRef(version);
        LocalizedName scopeLabel = resolveScopeLabel(version);
        String format = version.scope() != null ? version.scope() : "FULL";
        String buildMode = "REVIEW".equals(version.buildMode()) ? "REVIEW" : "STANDARD";
        Listing listing = version.listing();
        String coverUrl = listing != null && listing.coverAssetId() != null
                ? StorefrontProjector.COVER_URL_PREFIX + listing.coverAssetId()
                : null;
        FocusPoint coverFocus = listing == null
                ? null
                : FocusPoint.forDisplay(listing.coverFocus(), listing.coverAssetId() != null);
        IntRange questions = range(servingExam.servingPaths(), ServingPath::questionCount);
        IntRange minutes = range(servingExam.servingPaths(), ServingPath::durationMinutes);
        return new CardMeta(
                examId,
                version.code(),
                version.name(),
                kind,
                format,
                scopeLabel,
                buildMode,
                coverUrl,
                coverFocus,
                questions,
                minutes,
                SaleState.DISCONTINUED);
    }

    private ExamKindRef resolveKindRef(PublishedVersion version) {
        if (catalog != null && version.kindItemId() != null) {
            Optional<CatalogItemView> item = catalog.findItem(version.kindItemId());
            if (item.isPresent()) {
                return new ExamKindRef(version.kindCode(), item.get().nameVi(), item.get().nameEn());
            }
        }
        if (version.kindCode() != null) {
            if (catalog != null) {
                for (CatalogItemView item : catalog.listGroupItems(EXAM_GROUP)) {
                    if (item.code().trim().equalsIgnoreCase(version.kindCode().trim())) {
                        return new ExamKindRef(version.kindCode(), item.nameVi(), item.nameEn());
                    }
                }
            }
            return new ExamKindRef(version.kindCode(), version.kindCode(), version.kindCode());
        }
        return new ExamKindRef("EXAM", "EXAM", "EXAM");
    }

    private LocalizedName resolveScopeLabel(PublishedVersion version) {
        if ("PART".equals(version.scope())) {
            List<Part> parts = version.parts();
            // A PART exam may hold several parts (UNI-3060): the label names each frozen part.
            String name = parts == null ? null : parts.stream().map(Part::name).filter(java.util.Objects::nonNull)
                    .collect(java.util.stream.Collectors.joining(", "));
            if (name == null || name.isEmpty()) name = version.partCode();
            return name == null ? null : new LocalizedName(name, name);
        }
        if (catalog != null && "SUBJECT".equals(version.scope()) && version.subjectItemId() != null) {
            for (CatalogItemView item : catalog.listGroupItems(SUBJECT_GROUP)) {
                if (item.id().equals(version.subjectItemId())) {
                    return new LocalizedName(item.nameVi(), item.nameEn());
                }
            }
        }
        return null;
    }

    /**
     * The serving paths the one given grant can be served (E25): a path with choices is eligible when every choice is
     * among the grant's purchased option codes; a path with none is eligible for every grant. {@code null} option
     * codes (a paid order with no entitlement yet) keep every serving path. Empty when nothing is eligible.
     */
    private static List<ServingPath> eligiblePaths(List<ServingPath> servingPaths, Set<String> purchasedOptionCodes) {
        if (purchasedOptionCodes == null) {
            return servingPaths;
        }
        Set<String> purchased = normalizeCodes(purchasedOptionCodes);
        return servingPaths.stream()
                .filter(path -> path.choices().stream().allMatch(choice -> choice.code() != null
                        && purchased.contains(choice.code().trim().toLowerCase(Locale.ROOT))))
                .toList();
    }

    private static Set<String> normalizeCodes(Set<String> codes) {
        Set<String> normalized = new HashSet<>();
        codes.forEach(code -> normalized.add(code.trim().toLowerCase(Locale.ROOT)));
        return normalized;
    }

    private static IntRange orElse(IntRange range, IntRange fallback) {
        return range != null ? range : fallback;
    }

    private static IntRange range(List<ServingPath> paths, Function<ServingPath, Integer> value) {
        Integer min = null;
        Integer max = null;
        for (ServingPath path : paths) {
            Integer v = value.apply(path);
            if (v == null) {
                continue;
            }
            min = min == null || v < min ? v : min;
            max = max == null || v > max ? v : max;
        }
        return min == null ? null : new IntRange(min, max);
    }

    private ProductCard read(String json) {
        try {
            return mapper.readValue(json, ProductCard.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored storefront card is not readable", e);
        }
    }

    private record CardMeta(
            UUID examId,
            String code,
            String name,
            ExamKindRef examKind,
            String format,
            LocalizedName scopeLabel,
            String buildMode,
            String coverUrl,
            FocusPoint coverFocus,
            IntRange questionCount,
            IntRange durationMinutes,
            SaleState saleState) {}
}
