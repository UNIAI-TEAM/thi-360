package vn.unicom.thi360.commerce.pricing;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoCandidate;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoEvaluation;
import vn.unicom.thi360.commerce.pricing.PricingEngine.VoucherCandidate;
import vn.unicom.thi360.commerce.pricing.cart.CartPricing;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingEngine;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput.LineInput;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput.VoucherInput;
import vn.unicom.thi360.commerce.pricing.cart.UnitPrice;
import vn.unicom.thi360.commerce.pricing.cart.VoucherOutcome;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteVoucher.VoucherState;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudience;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionCodeNormalizer;
import vn.unicom.thi360.commerce.promotion.domain.PromotionKind;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScopeItem;
import vn.unicom.thi360.commerce.promotion.domain.PromotionStatus;
import vn.unicom.thi360.commerce.promotion.domain.RedemptionState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionAudienceRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRedemptionRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionScopeItemRepository;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.commerce.storefront.domain.StorefrontSearchText;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository.StoredProduct;
import vn.unicom.thi360.identity.spi.ClassMembershipPort;
import vn.unicom.thi360.shared.api.NotFoundException;

@Service
@Transactional(readOnly = true)
public class RealPriceCalculator implements PriceCalculator {

    private final StorefrontProductRepository storefrontProductRepository;
    private final PromotionRepository promotionRepository;
    private final PromotionScopeItemRepository scopeItemRepository;
    private final PromotionAudienceRepository audienceRepository;
    private final PromotionRedemptionRepository redemptionRepository;
    private final PurchaseHistory purchaseHistory;
    private final ClassMembershipPort classMembershipPort;
    private final CommercePricingProperties properties;
    private final Clock clock;

    public RealPriceCalculator(
            StorefrontProductRepository storefrontProductRepository,
            PromotionRepository promotionRepository,
            PromotionScopeItemRepository scopeItemRepository,
            PromotionAudienceRepository audienceRepository,
            PromotionRedemptionRepository redemptionRepository,
            PurchaseHistory purchaseHistory,
            ClassMembershipPort classMembershipPort,
            CommercePricingProperties properties,
            Clock clock) {
        this.storefrontProductRepository = storefrontProductRepository;
        this.promotionRepository = promotionRepository;
        this.scopeItemRepository = scopeItemRepository;
        this.audienceRepository = audienceRepository;
        this.redemptionRepository = redemptionRepository;
        this.purchaseHistory = purchaseHistory;
        this.classMembershipPort = classMembershipPort;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public PriceResult priceOf(PricedProduct product) {
        Objects.requireNonNull(product, "product must not be null");
        Instant now = clock.instant();
        List<Promotion> activeAutos = promotionRepository.findActiveAutoPromotions(now);
        Map<UUID, ScopeTargets> scopes = loadScopes(activeAutos);
        return computeDisplayPrice(product, activeAutos, scopes);
    }

    @Override
    public Map<UUID, PriceResult> priceOfAll(List<PricedProduct> products) {
        if (products == null || products.isEmpty()) {
            return Map.of();
        }
        Instant now = clock.instant();
        List<Promotion> activeAutos = promotionRepository.findActiveAutoPromotions(now);
        Map<UUID, ScopeTargets> scopes = loadScopes(activeAutos);
        Map<UUID, PriceResult> results = new LinkedHashMap<>(products.size());
        for (PricedProduct product : products) {
            if (product != null && product.productKey() != null) {
                results.put(product.productKey(), computeDisplayPrice(product, activeAutos, scopes));
            }
        }
        return results;
    }

    @Override
    public CartPricingResult quoteCart(CartQuoteCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Instant now = command.now() != null ? command.now() : clock.instant();

        List<LineMeta> lineMetas = new ArrayList<>(command.lines().size());
        List<LineMeta> availableLines = new ArrayList<>(command.lines().size());
        List<String> unavailableCodes = new ArrayList<>();
        for (int i = 0; i < command.lines().size(); i++) {
            CartLineRequest req = command.lines().get(i);
            int position = i + 1;
            String rawCode = req.code() == null ? "" : req.code().trim();
            StoredProduct stored = rawCode.isEmpty()
                    ? null
                    : storefrontProductRepository.findByCode(StorefrontSearchText.normalize(rawCode)).orElse(null);
            if (stored != null && stored.saleState() == SaleState.ON_SALE) {
                LineMeta meta = LineMeta.available(position, stored, req.quantity());
                lineMetas.add(meta);
                availableLines.add(meta);
            } else {
                LineMeta meta = LineMeta.unavailable(position, rawCode, stored, req.quantity());
                lineMetas.add(meta);
                unavailableCodes.add(meta.code());
            }
        }

        List<Promotion> activeAutos;
        Map<UUID, Integer> autoUserBudget;
        VoucherResolution voucherResolution;

        if (command.preview() != null) {
            Promotion target = promotionRepository.findByIdAndDeletedAtIsNull(command.preview().promotionId())
                    .orElseThrow(() -> new NotFoundException("PROMOTION_NOT_FOUND", null));
            autoUserBudget = Map.of();
            if (target.getKind() == PromotionKind.AUTO) {
                activeAutos = List.of(target);
                voucherResolution = VoucherResolution.none();
            } else {
                activeAutos = promotionRepository.findActiveAutoPromotions(now);
                voucherResolution = resolvePreviewVoucher(target, availableLines);
            }
        } else {
            activeAutos = (command.userId() != null && command.excludedPendingOrderId() != null)
                    ? promotionRepository.findActiveAutoPromotionsExcludingPendingOrder(
                            now, command.userId(), command.excludedPendingOrderId())
                    : promotionRepository.findActiveAutoPromotions(now);
            autoUserBudget = computeAutoUserBudget(activeAutos, command.userId(), command.excludedPendingOrderId());
            voucherResolution = resolveVoucher(command, availableLines, now);
        }

        Map<UUID, ScopeTargets> autoScopes = loadScopes(activeAutos);
        List<LineInput> lineInputs = new ArrayList<>(availableLines.size());
        for (LineMeta line : availableLines) {
            List<AutoCandidate> matchingAutos = matchingAutoCandidates(line.toPricedProduct(), activeAutos, autoScopes);
            lineInputs.add(new LineInput(
                    line.position(),
                    line.code(),
                    line.versionNo(),
                    line.listPriceVnd(),
                    line.quantity(),
                    matchingAutos));
        }

        CartPricing pricing = CartPricingEngine.price(new CartPricingInput(
                lineInputs,
                voucherResolution.input(),
                autoUserBudget,
                properties.vnpayMinAmount()));

        VoucherState finalVoucherState;
        AppliedVoucher appliedVoucher = null;
        if (voucherResolution.input() != null) {
            Promotion voucherPromo = voucherResolution.promotion();
            finalVoucherState = switch (pricing.voucher()) {
                case VoucherOutcome.Applied applied -> {
                    appliedVoucher = new AppliedVoucher(
                            voucherPromo.getId(),
                            voucherPromo.getCode(),
                            voucherPromo.getName(),
                            voucherPromo.getDiscountType(),
                            voucherPromo.getDiscountValue(),
                            voucherPromo.getMaxDiscountVnd(),
                            voucherPromo.isCombinable(),
                            applied.discountVnd());
                    yield VoucherState.APPLIED;
                }
                case VoucherOutcome.NotBetter ignored -> VoucherState.NOT_BETTER;
                case VoucherOutcome.MinSubtotal ignored -> VoucherState.MIN_SUBTOTAL;
                case VoucherOutcome.None ignored -> null;
            };
        } else {
            finalVoucherState = voucherResolution.errorState();
        }

        Map<UUID, Promotion> autoById = new HashMap<>(activeAutos.size());
        for (Promotion promo : activeAutos) {
            autoById.put(promo.getId(), promo);
        }
        Map<UUID, AutoPromotionMeta> appliedAutos = new LinkedHashMap<>();
        for (UnitPrice unit : pricing.units()) {
            UUID promoId = unit.promotionId();
            if (promoId != null && !appliedAutos.containsKey(promoId)) {
                Promotion promo = autoById.get(promoId);
                if (promo != null) {
                    appliedAutos.put(promoId, new AutoPromotionMeta(
                            promo.getId(),
                            promo.getName(),
                            promo.getDiscountType(),
                            promo.getDiscountValue(),
                            promo.getMaxDiscountVnd(),
                            promo.getEndsAt()));
                }
            }
        }

        return new CartPricingResult(
                pricing,
                lineMetas,
                unavailableCodes,
                finalVoucherState,
                voucherResolution.code(),
                appliedAutos,
                appliedVoucher);
    }

    private PriceResult computeDisplayPrice(PricedProduct product, List<Promotion> activeAutos,
            Map<UUID, ScopeTargets> scopes) {
        long safeList = Math.max(0L, product.listPriceVnd());
        List<AutoCandidate> matching = matchingAutoCandidates(product, activeAutos, scopes);
        AutoEvaluation best = PricingEngine.selectBestAuto(safeList, matching, properties.vnpayMinAmount());
        if (best == null) {
            return new PriceResult(safeList, safeList, null);
        }
        AutoCandidate c = best.candidate();
        return new PriceResult(safeList, best.promoPrice(), new AppliedPromotion(c.name(), c.endsAt()));
    }

    private Map<UUID, Integer> computeAutoUserBudget(
            List<Promotion> activeAutos, UUID userId, UUID excludedPendingOrderId) {
        List<Promotion> limited = activeAutos.stream()
                .filter(p -> p.getPerUserLimit() != null)
                .toList();
        if (limited.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Integer> budget = new HashMap<>(limited.size());
        if (userId == null) {
            for (Promotion promo : limited) {
                budget.put(promo.getId(), promo.getPerUserLimit());
            }
            return budget;
        }
        List<UUID> limitedIds = limited.stream().map(Promotion::getId).toList();
        Map<UUID, Long> usedUnits = new HashMap<>(limitedIds.size());
        for (Object[] row : redemptionRepository.sumActiveUnitsByPromotionForUserExcludingPendingOrder(
                limitedIds, userId, excludedPendingOrderId)) {
            UUID promoId = (UUID) row[0];
            long units = ((Number) row[1]).longValue();
            usedUnits.put(promoId, units);
        }
        for (Promotion promo : limited) {
            long used = usedUnits.getOrDefault(promo.getId(), 0L);
            long remaining = Math.max(0L, promo.getPerUserLimit() - used);
            budget.put(promo.getId(), (int) Math.min(Integer.MAX_VALUE, remaining));
        }
        return budget;
    }

    private VoucherResolution resolvePreviewVoucher(Promotion target, List<LineMeta> availableLines) {
        ScopeTargets scopeTargets = loadScopes(List.of(target)).getOrDefault(target.getId(), ScopeTargets.EMPTY);
        Set<Integer> eligiblePositions = matchingPositions(target, scopeTargets, availableLines);
        if (eligiblePositions.isEmpty()) {
            return VoucherResolution.error(target.getCode(), VoucherState.NOT_APPLICABLE);
        }
        return VoucherResolution.eligible(
                target,
                new VoucherInput(toVoucherCandidate(target), eligiblePositions, target.getMinEligibleSubtotalVnd()));
    }

    private VoucherResolution resolveVoucher(
            CartQuoteCommand command, List<LineMeta> availableLines, Instant now) {
        if (command.voucherCode() == null || command.voucherCode().isBlank()) {
            return VoucherResolution.none();
        }
        String trimmedCode = command.voucherCode().trim();
        String normalizedCode = PromotionCodeNormalizer.normalize(trimmedCode);
        Promotion promo = promotionRepository.findByCodeNormalizedAndKind(normalizedCode, PromotionKind.VOUCHER)
                .orElse(null);

        if (promo == null || promo.isDeleted() || promo.getStatus() != PromotionStatus.ACTIVE
                || now.isBefore(promo.getStartsAt())) {
            return VoucherResolution.error(trimmedCode, VoucherState.INVALID);
        }
        if (!now.isBefore(promo.getEndsAt())) {
            return VoucherResolution.error(promo.getCode(), VoucherState.EXPIRED);
        }

        if (promo.getTotalLimit() != null) {
            boolean excludedOwn = command.userId() != null
                    && command.excludedPendingOrderId() != null
                    && redemptionRepository.existsByPromotionIdAndUserIdAndOrderIdAndState(
                            promo.getId(), command.userId(), command.excludedPendingOrderId(),
                            RedemptionState.RESERVED);
            int effectiveUsed = Math.max(0, promo.getUsedCount() - (excludedOwn ? 1 : 0));
            if (effectiveUsed >= promo.getTotalLimit()) {
                return VoucherResolution.error(promo.getCode(), VoucherState.EXHAUSTED);
            }
        }

        if (promo.getPerUserLimit() != null) {
            if (command.userId() == null) {
                return VoucherResolution.error(promo.getCode(), VoucherState.USER_LIMIT);
            }
            long userCount = redemptionRepository.countActiveForUserExcludingPendingOrder(
                    promo.getId(), command.userId(), command.excludedPendingOrderId());
            if (userCount >= promo.getPerUserLimit()) {
                return VoucherResolution.error(promo.getCode(), VoucherState.USER_LIMIT);
            }
        }

        ScopeTargets scopeTargets = loadScopes(List.of(promo)).getOrDefault(promo.getId(), ScopeTargets.EMPTY);
        Set<Integer> eligiblePositions = matchingPositions(promo, scopeTargets, availableLines);
        if (eligiblePositions.isEmpty()) {
            return VoucherResolution.error(promo.getCode(), VoucherState.NOT_APPLICABLE);
        }

        if (!isAudienceEligible(promo, command.userId())) {
            return VoucherResolution.error(promo.getCode(), VoucherState.NOT_ELIGIBLE);
        }

        return VoucherResolution.eligible(
                promo,
                new VoucherInput(toVoucherCandidate(promo), eligiblePositions, promo.getMinEligibleSubtotalVnd()));
    }

    private static Set<Integer> matchingPositions(
            Promotion promo, ScopeTargets scopeTargets, List<LineMeta> availableLines) {
        Set<Integer> eligible = new LinkedHashSet<>();
        for (LineMeta line : availableLines) {
            if (matchesScope(promo, scopeTargets, line.toPricedProduct())) {
                eligible.add(line.position());
            }
        }
        return eligible;
    }

    private List<AutoCandidate> matchingAutoCandidates(PricedProduct product, List<Promotion> promotions,
            Map<UUID, ScopeTargets> scopes) {
        if (promotions.isEmpty()) {
            return List.of();
        }
        List<AutoCandidate> matching = new ArrayList<>();
        for (Promotion promo : promotions) {
            ScopeTargets targets = scopes.getOrDefault(promo.getId(), ScopeTargets.EMPTY);
            if (matchesScope(promo, targets, product)) {
                matching.add(toAutoCandidate(promo));
            }
        }
        return matching;
    }

    private boolean isAudienceEligible(Promotion promo, UUID userId) {
        PromotionAudienceType audience = promo.getAudience();
        if (audience == null || audience == PromotionAudienceType.ALL) {
            return true;
        }
        if (userId == null) {
            return false;
        }
        if (audience == PromotionAudienceType.NEW_ACCOUNT) {
            return !purchaseHistory.hasFulfilledOrder(userId);
        }
        List<PromotionAudience> targets = audienceRepository.findByPromotionId(promo.getId());
        Set<UUID> allowedClassIds = new HashSet<>();
        for (PromotionAudience target : targets) {
            if (userId.equals(target.getUserId())) {
                return true;
            }
            if (target.getClassId() != null) {
                allowedClassIds.add(target.getClassId());
            }
        }
        if (allowedClassIds.isEmpty()) {
            return false;
        }
        return classMembershipPort.findCurrentClassesByUserIds(List.of(userId))
                .getOrDefault(userId, List.of()).stream()
                .anyMatch(c -> allowedClassIds.contains(c.id()));
    }

    private Map<UUID, ScopeTargets> loadScopes(List<Promotion> promotions) {
        List<UUID> scopedIds = promotions.stream()
                .filter(p -> p.getScope() == PromotionScope.EXAM_KIND
                        || p.getScope() == PromotionScope.EXAM
                        || p.getScope() == PromotionScope.BUNDLE)
                .map(Promotion::getId)
                .toList();
        if (scopedIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, ScopeTargetsBuilder> builders = new HashMap<>(scopedIds.size());
        for (PromotionScopeItem item : scopeItemRepository.findByPromotionIdIn(scopedIds)) {
            ScopeTargetsBuilder builder = builders.computeIfAbsent(item.getPromotionId(), id -> new ScopeTargetsBuilder());
            if (item.getExamItemId() != null) {
                builder.examKindItemIds.add(item.getExamItemId());
            }
            if (item.getExamId() != null) {
                builder.examIds.add(item.getExamId());
            }
            if (item.getBundleId() != null) {
                builder.bundleIds.add(item.getBundleId());
            }
        }
        Map<UUID, ScopeTargets> result = new HashMap<>(builders.size());
        builders.forEach((id, b) -> result.put(id, b.build()));
        return result;
    }

    private static boolean matchesScope(Promotion promo, ScopeTargets targets, PricedProduct product) {
        return switch (promo.getScope()) {
            case ALL -> true;
            case EXAM_KIND -> product.examKindItemId() != null
                    && targets.examKindItemIds().contains(product.examKindItemId());
            case EXAM -> product.examId() != null
                    && targets.examIds().contains(product.examId());
            case BUNDLE -> product.bundleId() != null
                    && targets.bundleIds().contains(product.bundleId());
        };
    }

    private static AutoCandidate toAutoCandidate(Promotion promo) {
        return new AutoCandidate(promo.getId(), promo.getName(), promo.getDiscountType(),
                promo.getDiscountValue(), promo.getMaxDiscountVnd(), promo.getEndsAt());
    }

    private static VoucherCandidate toVoucherCandidate(Promotion promo) {
        return new VoucherCandidate(promo.getId(), promo.getCode(), promo.getName(), promo.getDiscountType(),
                promo.getDiscountValue(), promo.getMaxDiscountVnd(), promo.isCombinable());
    }

    private record VoucherResolution(Promotion promotion, String code, VoucherInput input, VoucherState errorState) {
        static VoucherResolution none() {
            return new VoucherResolution(null, null, null, null);
        }

        static VoucherResolution error(String code, VoucherState state) {
            return new VoucherResolution(null, code, null, state);
        }

        static VoucherResolution eligible(Promotion promotion, VoucherInput input) {
            return new VoucherResolution(promotion, promotion.getCode(), input, null);
        }
    }

    private record ScopeTargets(Set<UUID> examKindItemIds, Set<UUID> examIds, Set<UUID> bundleIds) {
        static final ScopeTargets EMPTY = new ScopeTargets(Set.of(), Set.of(), Set.of());
    }

    private static final class ScopeTargetsBuilder {
        final Set<UUID> examKindItemIds = new HashSet<>();
        final Set<UUID> examIds = new HashSet<>();
        final Set<UUID> bundleIds = new HashSet<>();

        ScopeTargets build() {
            return new ScopeTargets(Set.copyOf(examKindItemIds), Set.copyOf(examIds), Set.copyOf(bundleIds));
        }
    }
}
