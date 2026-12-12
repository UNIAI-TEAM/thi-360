package vn.unicom.thi360.commerce.order.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.commerce.entitlement.domain.GrantBenefits;
import vn.unicom.thi360.commerce.order.application.OrderService.OrderItemView;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderItem;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderUnit;

public record LegacyOrderFields(
        ProductType productType,
        UUID examId,
        Integer examVersionNo,
        UUID bundleId,
        Integer bundleVersionNo,
        List<String> optionCodes,
        String productCode,
        String productName,
        long listPriceVnd,
        UUID promotionId,
        long promotionDiscountVnd,
        int attemptsGranted,
        Map<String, Object> benefits,
        int lineCount,
        List<OrderItemView> items,
        Map<UUID, List<OrderItemView>> itemsByLineId) {

    static final String MIXED_BENEFITS_NOTE =
            "Quyền lợi khác nhau theo sản phẩm, xem chi tiết trên web";

    public static LegacyOrderFields of(
            PurchaseOrder order,
            List<PurchaseOrderLine> lines,
            List<PurchaseOrderUnit> units,
            List<PurchaseOrderItem> rawItems) {
        if (lines == null || lines.isEmpty()) {
            List<OrderItemView> fallbackItems = rawItems == null ? List.of() : rawItems.stream()
                    .map(it -> new OrderItemView(
                            it.getId(),
                            it.getExamId(),
                            it.getExamVersionNo(),
                            it.getExamCode(),
                            it.getExamName(),
                            it.getOptionCodes(),
                            it.getAttemptsGranted(),
                            GrantBenefits.fromSource(it.getBenefits()).toMap(),
                            it.getPosition()))
                    .toList();
            return new LegacyOrderFields(
                    order.getProductType(),
                    order.getExamId(),
                    order.getExamVersionNo(),
                    order.getBundleId(),
                    order.getBundleVersionNo(),
                    order.getOptionCodes(),
                    order.getProductCode(),
                    order.getProductName(),
                    order.getListPriceVnd(),
                    order.getPromotionId(),
                    order.getPromotionDiscountVnd(),
                    order.getAttemptsGranted(),
                    GrantBenefits.fromSource(order.getBenefits()).toMap(),
                    1,
                    fallbackItems,
                    Map.of());
        }

        List<PurchaseOrderLine> orderedLines = lines.stream()
                .sorted(Comparator.comparingInt(PurchaseOrderLine::getPosition))
                .toList();
        PurchaseOrderLine first = orderedLines.getFirst();

        Map<UUID, PurchaseOrderLine> lineById = new HashMap<>(orderedLines.size());
        for (PurchaseOrderLine line : orderedLines) {
            lineById.put(line.getId(), line);
        }

        Map<UUID, List<PurchaseOrderItem>> rawByLine = new LinkedHashMap<>();
        List<PurchaseOrderItem> unattached = new ArrayList<>();
        if (rawItems != null) {
            for (PurchaseOrderItem it : rawItems) {
                if (it.getOrderLineId() != null && lineById.containsKey(it.getOrderLineId())) {
                    rawByLine.computeIfAbsent(it.getOrderLineId(), k -> new ArrayList<>()).add(it);
                } else {
                    unattached.add(it);
                }
            }
        }

        boolean preserveOriginalItemPosition = orderedLines.size() == 1 && unattached.isEmpty();
        List<OrderItemView> flattenedItems = new ArrayList<>();
        Map<UUID, List<OrderItemView>> itemsByLineId = new LinkedHashMap<>();
        int nextPos = 1;
        for (PurchaseOrderLine line : orderedLines) {
            List<PurchaseOrderItem> lineRaw = rawByLine.getOrDefault(line.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(PurchaseOrderItem::getPosition))
                    .toList();
            List<OrderItemView> lineViews = new ArrayList<>(lineRaw.size());
            for (PurchaseOrderItem it : lineRaw) {
                int granted = line.getQuantity() * it.getAttemptsGranted();
                int itemPosition = preserveOriginalItemPosition ? it.getPosition() : nextPos++;
                OrderItemView view = new OrderItemView(
                        it.getId(),
                        it.getExamId(),
                        it.getExamVersionNo(),
                        it.getExamCode(),
                        it.getExamName(),
                        it.getOptionCodes(),
                        granted,
                        GrantBenefits.fromSource(it.getBenefits()).toMap(),
                        itemPosition);
                flattenedItems.add(view);
                lineViews.add(view);
            }
            itemsByLineId.put(line.getId(), List.copyOf(lineViews));
        }
        if (!unattached.isEmpty()) {
            unattached.sort(Comparator.comparingInt(PurchaseOrderItem::getPosition));
            for (PurchaseOrderItem it : unattached) {
                flattenedItems.add(new OrderItemView(
                        it.getId(),
                        it.getExamId(),
                        it.getExamVersionNo(),
                        it.getExamCode(),
                        it.getExamName(),
                        it.getOptionCodes(),
                        it.getAttemptsGranted(),
                        GrantBenefits.fromSource(it.getBenefits()).toMap(),
                        nextPos++));
            }
        }

        long totalListPrice = 0L;
        long totalPromoDiscount = 0L;
        UUID firstLinePromotionId = null;
        if (units != null && !units.isEmpty()) {
            for (PurchaseOrderUnit unit : units) {
                totalListPrice += unit.getListPriceVnd();
                totalPromoDiscount += unit.getPromotionDiscountVnd();
                if (firstLinePromotionId == null
                        && first.getId().equals(unit.getLineId())
                        && unit.getPromotionId() != null) {
                    firstLinePromotionId = unit.getPromotionId();
                }
            }
        } else {
            totalListPrice = order.getListPriceVnd();
            totalPromoDiscount = order.getPromotionDiscountVnd();
            firstLinePromotionId = order.getPromotionId();
        }

        boolean singleUnitSingleLine = orderedLines.size() == 1 && first.getQuantity() == 1;
        String productName = orderedLines.size() == 1
                ? first.getProductName()
                : first.getProductName() + " +" + (orderedLines.size() - 1);

        int attemptsGranted;
        if (singleUnitSingleLine) {
            attemptsGranted = first.getAttemptsPerUnit();
        } else if (!flattenedItems.isEmpty()) {
            attemptsGranted = flattenedItems.stream().mapToInt(OrderItemView::attemptsGranted).sum();
        } else {
            attemptsGranted = orderedLines.stream()
                    .mapToInt(l -> l.getQuantity() * l.getAttemptsPerUnit())
                    .sum();
        }

        List<String> optionCodes = intersectOptionCodes(orderedLines);
        Map<String, Object> benefits = combineBenefits(orderedLines);

        return new LegacyOrderFields(
                first.getProductType(),
                first.getExamId(),
                first.getExamVersionNo(),
                first.getBundleId(),
                first.getBundleVersionNo(),
                optionCodes,
                first.getProductCode(),
                productName,
                totalListPrice,
                firstLinePromotionId,
                totalPromoDiscount,
                attemptsGranted,
                benefits,
                orderedLines.size(),
                List.copyOf(flattenedItems),
                Map.copyOf(itemsByLineId));
    }

    private static List<String> intersectOptionCodes(List<PurchaseOrderLine> lines) {
        if (lines.size() == 1) {
            return lines.getFirst().getOptionCodes();
        }
        Set<String> common = new LinkedHashSet<>(lines.getFirst().getOptionCodes());
        for (int i = 1; i < lines.size() && !common.isEmpty(); i++) {
            common.retainAll(lines.get(i).getOptionCodes());
        }
        return common.isEmpty() ? List.of() : List.copyOf(common);
    }

    private static Map<String, Object> combineBenefits(List<PurchaseOrderLine> lines) {
        GrantBenefits first = GrantBenefits.fromSource(lines.getFirst().getBenefits());
        if (lines.size() == 1) {
            return first.toMap();
        }
        boolean allAi = first.aiExplanation();
        boolean allStrength = first.strengthWeakness();
        boolean anyDiff = false;
        for (int i = 1; i < lines.size(); i++) {
            GrantBenefits current = GrantBenefits.fromSource(lines.get(i).getBenefits());
            allAi = allAi && current.aiExplanation();
            allStrength = allStrength && current.strengthWeakness();
            if (current.aiExplanation() != first.aiExplanation()
                    || current.strengthWeakness() != first.strengthWeakness()
                    || !Objects.equals(current.note(), first.note())) {
                anyDiff = true;
            }
        }
        String note = anyDiff ? MIXED_BENEFITS_NOTE : first.note();
        return GrantBenefits.of(allAi, allStrength, note).toMap();
    }
}
