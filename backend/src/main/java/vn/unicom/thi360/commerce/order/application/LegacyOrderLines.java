package vn.unicom.thi360.commerce.order.application;

import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderItem;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderUnit;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderLineRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderUnitRepository;
import vn.unicom.thi360.shared.ids.Ids;

@Component
public class LegacyOrderLines {

    private final PurchaseOrderLineRepository lineRepository;
    private final PurchaseOrderUnitRepository unitRepository;

    public LegacyOrderLines(
            PurchaseOrderLineRepository lineRepository,
            PurchaseOrderUnitRepository unitRepository) {
        this.lineRepository = Objects.requireNonNull(lineRepository);
        this.unitRepository = Objects.requireNonNull(unitRepository);
    }

    public PurchaseOrderLine write(PurchaseOrder order, List<PurchaseOrderItem> items) {
        int attemptsPerUnit = (order.getProductType() == ProductType.BUNDLE && items != null && !items.isEmpty())
                ? items.getFirst().getAttemptsGranted()
                : order.getAttemptsGranted();
        PurchaseOrderLine line = order.getProductType() == ProductType.BUNDLE
                ? PurchaseOrderLine.forBundle(
                        Ids.newId(),
                        order.getId(),
                        1,
                        order.getBundleId(),
                        order.getBundleVersionNo(),
                        order.getProductCode(),
                        order.getProductName(),
                        order.getOptionCodes(),
                        order.getBenefits(),
                        1,
                        attemptsPerUnit,
                        order.getCreatedAt())
                : PurchaseOrderLine.forExam(
                        Ids.newId(),
                        order.getId(),
                        1,
                        order.getExamId(),
                        order.getExamVersionNo(),
                        order.getProductCode(),
                        order.getProductName(),
                        order.getOptionCodes(),
                        order.getBenefits(),
                        1,
                        attemptsPerUnit,
                        order.getCreatedAt());
        lineRepository.saveAndFlush(line);

        PurchaseOrderUnit unit = new PurchaseOrderUnit(
                Ids.newId(),
                line.getId(),
                order.getId(),
                1,
                order.getListPriceVnd(),
                order.getPromotionId(),
                order.getPromotionDiscountVnd(),
                order.getVoucherDiscountVnd(),
                order.getAmountDueVnd());
        unitRepository.saveAndFlush(unit);

        if (items != null) {
            for (PurchaseOrderItem item : items) {
                item.attachOrderLine(line.getId());
            }
        }
        return line;
    }
}
