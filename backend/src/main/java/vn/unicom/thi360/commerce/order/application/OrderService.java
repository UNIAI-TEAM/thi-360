package vn.unicom.thi360.commerce.order.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.bundle.domain.BundleSnapshot;
import vn.unicom.thi360.commerce.bundle.domain.BundleVersion;
import vn.unicom.thi360.commerce.bundle.infrastructure.BundleVersionRepository;
import vn.unicom.thi360.commerce.entitlement.access.application.ExamLearnerGate;
import vn.unicom.thi360.commerce.entitlement.domain.GrantBenefits;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderHistory;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderItem;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderUnit;
import vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderItemRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderLineRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderUnitRepository;
import vn.unicom.thi360.commerce.order.infrastructure.StorefrontProductLockRepository;
import vn.unicom.thi360.commerce.payment.domain.Payment;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway.PayRequest;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.pricing.CartQuoteService;
import vn.unicom.thi360.commerce.pricing.PendingPaymentOrderLookup;
import vn.unicom.thi360.commerce.pricing.PriceCalculator;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.AppliedVoucher;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartPricingResult;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartQuoteCommand;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.DiscountApplied;
import vn.unicom.thi360.commerce.pricing.VoucherQuoteRateLimiter;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintLine;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintUnit;
import vn.unicom.thi360.commerce.pricing.cart.UnitPrice;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuote;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.PromotionRevisionChangedException;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.ReserveRequest;
import vn.unicom.thi360.commerce.storefront.application.ProductDiscontinuedException;
import vn.unicom.thi360.commerce.storefront.domain.SaleState;
import vn.unicom.thi360.commerce.storefront.domain.StorefrontSearchText;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository.StoredProduct;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.MailContact;
import vn.unicom.thi360.identity.spi.UserDirectory.UserSummary;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.api.PageResponse;
import vn.unicom.thi360.shared.idempotency.IdempotentCommand;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.web.AppMessages;

@Service
public class OrderService {

    private static final ZoneId GMT_PLUS_7 = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VNP_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final Duration VNPAY_PAYMENT_WINDOW = Duration.ofMinutes(15);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ExamLearnerGate learnerGate;
    private final StorefrontProductLockRepository storefrontLockRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderLineRepository purchaseOrderLineRepository;
    private final PurchaseOrderUnitRepository purchaseOrderUnitRepository;
    private final PurchaseOrderItemRepository purchaseOrderItemRepository;
    private final OrderHistoryRepository orderHistoryRepository;
    private final PaymentRepository paymentRepository;
    private final PriceCalculator priceCalculator;
    private final PendingPaymentOrderLookup pendingPaymentOrderLookup;
    private final PromotionRedemptionService promotionRedemptionService;
    private final FulfillmentService fulfillmentService;
    private final VnpayGateway vnpayGateway;
    private final OrderCodeGenerator codeGenerator;
    private final UserDirectory userDirectory;
    private final IdempotentCommand idempotentCommand;
    private final AuditRecorder auditRecorder;
    private final AppMessages messages;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final Clock clock;
    private final Duration orderExpireDuration;
    private final String webUrl;
    private final BundleVersionRepository bundleVersionRepository;
    private final PublishedExamPort publishedExamPort;
    private final VoucherQuoteRateLimiter voucherQuoteRateLimiter;
    private final EntityManager entityManager;
    private final RealtimePublisher realtimePublisher;

    public OrderService(
            ExamLearnerGate learnerGate,
            StorefrontProductLockRepository storefrontLockRepository,
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository purchaseOrderLineRepository,
            PurchaseOrderUnitRepository purchaseOrderUnitRepository,
            PurchaseOrderItemRepository purchaseOrderItemRepository,
            OrderHistoryRepository orderHistoryRepository,
            PaymentRepository paymentRepository,
            PriceCalculator priceCalculator,
            PendingPaymentOrderLookup pendingPaymentOrderLookup,
            PromotionRedemptionService promotionRedemptionService,
            FulfillmentService fulfillmentService,
            VnpayGateway vnpayGateway,
            OrderCodeGenerator codeGenerator,
            UserDirectory userDirectory,
            IdempotentCommand idempotentCommand,
            AuditRecorder auditRecorder,
            AppMessages messages,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            Clock clock,
            Duration orderExpireDuration,
            String webUrl,
            BundleVersionRepository bundleVersionRepository,
            PublishedExamPort publishedExamPort,
            VoucherQuoteRateLimiter voucherQuoteRateLimiter,
            EntityManager entityManager) {
        this(
                learnerGate,
                storefrontLockRepository,
                purchaseOrderRepository,
                purchaseOrderLineRepository,
                purchaseOrderUnitRepository,
                purchaseOrderItemRepository,
                orderHistoryRepository,
                paymentRepository,
                priceCalculator,
                pendingPaymentOrderLookup,
                promotionRedemptionService,
                fulfillmentService,
                vnpayGateway,
                codeGenerator,
                userDirectory,
                idempotentCommand,
                auditRecorder,
                messages,
                objectMapper,
                transactionManager,
                clock,
                orderExpireDuration,
                webUrl,
                bundleVersionRepository,
                publishedExamPort,
                voucherQuoteRateLimiter,
                entityManager,
                signal -> {});
    }

    @Autowired
    public OrderService(
            ExamLearnerGate learnerGate,
            StorefrontProductLockRepository storefrontLockRepository,
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository purchaseOrderLineRepository,
            PurchaseOrderUnitRepository purchaseOrderUnitRepository,
            PurchaseOrderItemRepository purchaseOrderItemRepository,
            OrderHistoryRepository orderHistoryRepository,
            PaymentRepository paymentRepository,
            PriceCalculator priceCalculator,
            PendingPaymentOrderLookup pendingPaymentOrderLookup,
            PromotionRedemptionService promotionRedemptionService,
            FulfillmentService fulfillmentService,
            VnpayGateway vnpayGateway,
            OrderCodeGenerator codeGenerator,
            UserDirectory userDirectory,
            IdempotentCommand idempotentCommand,
            AuditRecorder auditRecorder,
            AppMessages messages,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${thi360.commerce.order.expire-duration:PT15M}") Duration orderExpireDuration,
            @Value("${thi360.web-url:http://localhost:3000}") String webUrl,
            BundleVersionRepository bundleVersionRepository,
            PublishedExamPort publishedExamPort,
            VoucherQuoteRateLimiter voucherQuoteRateLimiter,
            EntityManager entityManager,
            RealtimePublisher realtimePublisher) {
        this.learnerGate = Objects.requireNonNull(learnerGate);
        this.storefrontLockRepository = Objects.requireNonNull(storefrontLockRepository);
        this.purchaseOrderRepository = Objects.requireNonNull(purchaseOrderRepository);
        this.purchaseOrderLineRepository = Objects.requireNonNull(purchaseOrderLineRepository);
        this.purchaseOrderUnitRepository = Objects.requireNonNull(purchaseOrderUnitRepository);
        this.purchaseOrderItemRepository = Objects.requireNonNull(purchaseOrderItemRepository);
        this.orderHistoryRepository = Objects.requireNonNull(orderHistoryRepository);
        this.paymentRepository = Objects.requireNonNull(paymentRepository);
        this.priceCalculator = Objects.requireNonNull(priceCalculator);
        this.pendingPaymentOrderLookup = Objects.requireNonNull(pendingPaymentOrderLookup);
        this.promotionRedemptionService = Objects.requireNonNull(promotionRedemptionService);
        this.fulfillmentService = Objects.requireNonNull(fulfillmentService);
        this.vnpayGateway = Objects.requireNonNull(vnpayGateway);
        this.codeGenerator = Objects.requireNonNull(codeGenerator);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.idempotentCommand = Objects.requireNonNull(idempotentCommand);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.messages = Objects.requireNonNull(messages);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.txTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.clock = Objects.requireNonNull(clock);
        this.orderExpireDuration = Objects.requireNonNull(orderExpireDuration);
        this.webUrl = normalizeWebUrl(webUrl);
        this.bundleVersionRepository = bundleVersionRepository;
        this.publishedExamPort = publishedExamPort;
        this.voucherQuoteRateLimiter = voucherQuoteRateLimiter;
        this.entityManager = entityManager;
        this.realtimePublisher = Objects.requireNonNull(realtimePublisher);
    }

    public CreateOrderResponse createOrder(
            String idempotencyKey,
            CreateOrderRequest request,
            String clientIp,
            LoginChannel channel) {
        Objects.requireNonNull(channel, "channel must not be null");
        UUID userId = learnerGate.requireLearner();
        CartQuoteService.validateCartLines(request.lines());
        if (!userId.equals(request.expectedAccountId())) {
            throw new ConflictException("ACCOUNT_CHANGED", messages.get("ACCOUNT_CHANGED"));
        }

        String normalizedIp = normalizeIp(clientIp);
        AtomicBoolean freshlyCreated = new AtomicBoolean(false);
        CreateOrderOutcome outcome;
        try {
            outcome = idempotentCommand.execute(
                    idempotencyKey,
                    "order.create",
                    request,
                    CreateOrderOutcome.class,
                    () -> {
                        CreateOrderOutcome created = createOrderInTx(userId, request, normalizedIp, channel);
                        freshlyCreated.set(true);
                        return created;
                    });
        } catch (AutoPromotionStaleException ex) {
            throw new OrderPriceChangedException(
                    recalculateFreshCartQuote(userId, ex.lines, ex.voucherCode));
        }

        if (!outcome.freeOrder()) {
            return outcome.response();
        }

        boolean fulfilled = freshlyCreated.get() && fulfillmentService.fulfill(outcome.orderId());
        OrderDetail fresh = txTemplate.execute(status -> purchaseOrderRepository.findById(outcome.orderId())
                .map(this::buildOrderDetail)
                .orElse(outcome.response().order()));
        String next = (fulfilled || (fresh != null && fresh.state() == OrderState.FULFILLED))
                ? "FULFILLED"
                : "CHECKING";
        return new CreateOrderResponse(fresh, next, null);
    }

    public PageResponse<OrderSummary> listMyOrders(PageQuery pageQuery, OrderState state) {
        UUID userId = learnerGate.requireLearner();
        Page<OrderSummary> page = txTemplate.execute(status -> {
            Page<PurchaseOrder> raw = state == null
                    ? purchaseOrderRepository.findByUserId(userId, pageQuery.toPageable())
                    : purchaseOrderRepository.findByUserIdAndState(userId, state, pageQuery.toPageable());
            List<UUID> orderIds = raw.getContent().stream().map(PurchaseOrder::getId).toList();
            if (orderIds.isEmpty()) {
                return raw.map(o -> toSummary(o, List.of(), List.of(), List.of()));
            }
            Map<UUID, List<PurchaseOrderLine>> linesByOrder = new HashMap<>(orderIds.size());
            for (PurchaseOrderLine line : purchaseOrderLineRepository.findByOrderIdInOrderByOrderIdAscPositionAsc(orderIds)) {
                linesByOrder.computeIfAbsent(line.getOrderId(), k -> new ArrayList<>()).add(line);
            }
            Map<UUID, List<PurchaseOrderUnit>> unitsByOrder = new HashMap<>(orderIds.size());
            for (PurchaseOrderUnit unit : purchaseOrderUnitRepository.findByOrderIdInOrdered(orderIds)) {
                unitsByOrder.computeIfAbsent(unit.getOrderId(), k -> new ArrayList<>()).add(unit);
            }
            Map<UUID, List<PurchaseOrderItem>> itemsByOrder = new HashMap<>(orderIds.size());
            for (PurchaseOrderItem item : purchaseOrderItemRepository.findByOrderIdInOrderByOrderIdAscPositionAsc(orderIds)) {
                itemsByOrder.computeIfAbsent(item.getOrderId(), k -> new ArrayList<>()).add(item);
            }
            return raw.map(order -> toSummary(
                    order,
                    linesByOrder.getOrDefault(order.getId(), List.of()),
                    unitsByOrder.getOrDefault(order.getId(), List.of()),
                    itemsByOrder.getOrDefault(order.getId(), List.of())));
        });
        return PageResponse.from(page);
    }

    public OrderDetail getMyOrder(String code) {
        UUID userId = learnerGate.requireLearner();
        String normalizedCode = normalizeOrderCode(code);
        return txTemplate.execute(status -> {
            PurchaseOrder order = purchaseOrderRepository.findByCodeAndUserId(normalizedCode, userId)
                    .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", messages.get("ORDER_NOT_FOUND")));
            return buildOrderDetail(order);
        });
    }

    public PayOrderResponse payOrder(String code, String idempotencyKey, String clientIp, LoginChannel channel) {
        Objects.requireNonNull(channel, "channel must not be null");
        UUID userId = learnerGate.requireLearner();
        String normalizedCode = normalizeOrderCode(code);
        String normalizedIp = normalizeIp(clientIp);
        if (StringUtils.hasText(idempotencyKey)) {
            return idempotentCommand.execute(
                    idempotencyKey,
                    "order.pay",
                    normalizedCode,
                    Map.of("code", normalizedCode),
                    PayOrderResponse.class,
                    () -> payOrderInTx(userId, normalizedCode, normalizedIp, channel));
        }
        return txTemplate.execute(status -> payOrderInTx(userId, normalizedCode, normalizedIp, channel));
    }

    public OrderDetail cancelOrder(String code, String idempotencyKey) {
        UUID userId = learnerGate.requireLearner();
        String normalizedCode = normalizeOrderCode(code);
        if (StringUtils.hasText(idempotencyKey)) {
            return idempotentCommand.execute(
                    idempotencyKey,
                    "order.cancel",
                    normalizedCode,
                    Map.of("code", normalizedCode),
                    OrderDetail.class,
                    () -> cancelOrderInTx(userId, normalizedCode));
        }
        return txTemplate.execute(status -> cancelOrderInTx(userId, normalizedCode));
    }

    private CreateOrderOutcome createOrderInTx(
            UUID userId, CreateOrderRequest request, String clientIp, LoginChannel channel) {
        Instant now = clock.instant();

        // B3 lock order: user advisory lock -> products (id ASC) -> pending order -> promotions (id ASC).
        storefrontLockRepository.lockUserPendingScope(userId);

        List<String> normalizedCodes = request.lines().stream()
                .map(line -> StorefrontSearchText.normalize(line.code()))
                .toList();
        Map<String, StoredProduct> lockedByCode = storefrontLockRepository.lockByNormalizedCodesInOrder(normalizedCodes);

        List<ResolvedCartLine> resolvedLines = new ArrayList<>(request.lines().size());
        List<CartLineRequest> canonicalLines = new ArrayList<>(request.lines().size());
        for (int i = 0; i < request.lines().size(); i++) {
            CartLineRequest lineReq = request.lines().get(i);
            String requestedCode = lineReq.code().trim();
            String normalized = StorefrontSearchText.normalize(requestedCode);
            StoredProduct stored = requireOnSaleForCart(lockedByCode.get(normalized), requestedCode);
            resolvedLines.add(new ResolvedCartLine(i + 1, stored, lineReq.quantity()));
            canonicalLines.add(new CartLineRequest(stored.code(), lineReq.quantity()));
        }

        String normalizedVoucher = trimToNull(request.voucherCode());
        if (normalizedVoucher != null && voucherQuoteRateLimiter != null) {
            voucherQuoteRateLimiter.checkAndConsume(userId);
        }

        PurchaseOrder existingPending = purchaseOrderRepository.lockPendingByUser(userId).orElse(null);
        UUID existingPendingId = existingPending == null ? null : existingPending.getId();

        CartPricingResult initialCalc = quoteCartForOrder(userId, canonicalLines, normalizedVoucher, existingPendingId, now);
        if (!initialCalc.unavailableCodes().isEmpty()) {
            throw new OrderProductUnavailableException(initialCalc.unavailableCodes().getFirst());
        }

        String expectedFingerprint = request.quoteFingerprint().trim();
        if (!Objects.equals(initialCalc.pricing().fingerprint(), expectedFingerprint)
                || initialCalc.pricing().amountDueVnd() != request.expectedAmountDue()) {
            throw new OrderPriceChangedException(CartQuoteService.toCartQuote(initialCalc));
        }

        Set<UUID> promotionIdsToLock = new LinkedHashSet<>();
        if (existingPending != null) {
            promotionIdsToLock.addAll(storefrontLockRepository.findReservedPromotionIdsByOrderId(existingPendingId));
            addIfNonNull(promotionIdsToLock, existingPending.getVoucherId());
        }
        collectAppliedPromotionIds(initialCalc, promotionIdsToLock);

        CartPricingResult calc = initialCalc;
        Map<UUID, Long> lockedPromotionRevisions = Map.of();
        if (!promotionIdsToLock.isEmpty()) {
            lockedPromotionRevisions = storefrontLockRepository.lockPromotionsInOrderWithRevisions(promotionIdsToLock);
            if (entityManager != null) {
                entityManager.clear();
                if (existingPendingId != null) {
                    existingPending = purchaseOrderRepository.findById(existingPendingId).orElse(null);
                }
            }
            calc = quoteCartForOrder(userId, canonicalLines, normalizedVoucher, existingPendingId, now);
            if (!calc.unavailableCodes().isEmpty()) {
                throw new OrderProductUnavailableException(calc.unavailableCodes().getFirst());
            }
            if (!Objects.equals(calc.pricing().fingerprint(), expectedFingerprint)
                    || calc.pricing().amountDueVnd() != request.expectedAmountDue()
                    || !allAppliedPromotionsLocked(calc, lockedPromotionRevisions)) {
                throw new OrderPriceChangedException(CartQuoteService.toCartQuote(calc));
            }
        }

        if (existingPending != null && canReusePendingOrder(existingPending, calc, now)) {
            Payment payment = createNextPayment(existingPending, clientIp, now);
            String paymentUrl = buildPaymentUrl(existingPending, payment, resolveUserLocale(userId), clientIp, channel);
            orderHistoryRepository.save(new OrderHistory(
                    Ids.newId(),
                    existingPending.getId(),
                    OrderState.PENDING_PAYMENT,
                    OrderState.PENDING_PAYMENT,
                    "LEARNER",
                    "REUSE_PENDING_PAYMENT:" + payment.getTxnRef(),
                    now));
            auditRecorder.record(AuditEvent.builder("commerce", "ORDER_PAYMENT_CREATED")
                    .target("PURCHASE_ORDER", existingPending.getId().toString(), existingPending.getCode())
                    .after(Map.of("txnRef", payment.getTxnRef(), "attemptSeq", payment.getAttemptSeq(), "reused", true))
                    .build());
            OrderDetail detail = buildOrderDetail(existingPending);
            return new CreateOrderOutcome(
                    existingPending.getId(),
                    false,
                    new CreateOrderResponse(detail, "REDIRECT", paymentUrl));
        }

        UUID newOrderId = Ids.newId();
        List<PreparedLine> preparedLines = prepareOrderLines(newOrderId, resolvedLines, calc, now);

        if (existingPending != null) {
            existingPending.beginReplace(now);
            purchaseOrderRepository.saveAndFlush(existingPending);
            emitOrderAndOps(existingPending);
            promotionRedemptionService.releaseByOrder(existingPending.getId());
        }

        UserSummary buyer = userDirectory.findById(userId)
                .orElseThrow(() -> new IllegalStateException("Authenticated buyer missing in identity directory: " + userId));

        String newOrderCode = codeGenerator.nextOrderCode();
        long amountDueVnd = calc.pricing().amountDueVnd();
        boolean isFree = amountDueVnd == 0L;

        PreparedLine firstLine = preparedLines.getFirst();
        PurchaseOrder.Totals totals = new PurchaseOrder.Totals(
                calc.pricing().voucherVnd(),
                calc.discountApplied(),
                amountDueVnd);
        AppliedVoucher appliedVoucher = calc.appliedVoucher();
        PurchaseOrder.VoucherInfo voucherInfo = appliedVoucher == null
                ? null
                : new PurchaseOrder.VoucherInfo(appliedVoucher.id(), appliedVoucher.code());

        PurchaseOrder newOrder = isFree
                ? PurchaseOrder.createFree(
                        newOrderId, newOrderCode, userId, buyer.username(), buyer.fullName(),
                        totals, voucherInfo, now)
                : PurchaseOrder.createPending(
                        newOrderId, newOrderCode, userId, buyer.username(), buyer.fullName(),
                        totals, voucherInfo, now.plus(orderExpireDuration), now);
        newOrder.recordCreationChannel(channel);
        purchaseOrderRepository.saveAndFlush(newOrder);
        emitOrderAndOps(newOrder);

        if (existingPending != null) {
            existingPending.linkReplacement(newOrderId, now);
            purchaseOrderRepository.saveAndFlush(existingPending);
            emitOrderAndOps(existingPending);
            orderHistoryRepository.save(new OrderHistory(
                    Ids.newId(),
                    existingPending.getId(),
                    OrderState.PENDING_PAYMENT,
                    OrderState.REPLACED,
                    "LEARNER",
                    "REPLACED_BY:" + newOrderCode,
                    now));
            auditRecorder.record(AuditEvent.builder("commerce", "ORDER_REPLACED")
                    .target("PURCHASE_ORDER", existingPending.getId().toString(), existingPending.getCode())
                    .after(Map.of("replacedByOrderCode", newOrderCode))
                    .build());
        }

        List<PurchaseOrderLine> linesToSave = new ArrayList<>(preparedLines.size());
        List<PurchaseOrderUnit> unitsToSave = new ArrayList<>();
        List<PurchaseOrderItem> itemsToSave = new ArrayList<>();
        for (PreparedLine prepared : preparedLines) {
            linesToSave.add(prepared.line());
            unitsToSave.addAll(prepared.units());
            itemsToSave.addAll(prepared.items());
        }
        purchaseOrderLineRepository.saveAllAndFlush(linesToSave);
        purchaseOrderUnitRepository.saveAllAndFlush(unitsToSave);
        purchaseOrderItemRepository.saveAllAndFlush(itemsToSave);

        List<ReserveRequest> reserveRequests = buildReserveRequests(calc, lockedPromotionRevisions);
        if (!reserveRequests.isEmpty()) {
            try {
                promotionRedemptionService.reserveForOrder(userId, newOrderId, newOrderCode, reserveRequests);
            } catch (PromotionRevisionChangedException ex) {
                throw new AutoPromotionStaleException(canonicalLines, normalizedVoucher, ex);
            } catch (BusinessRuleException ex) {
                if (appliedVoucher == null) {
                    throw new AutoPromotionStaleException(canonicalLines, normalizedVoucher, ex);
                }
                throw ex;
            }
        }

        orderHistoryRepository.save(new OrderHistory(
                Ids.newId(),
                newOrderId,
                null,
                newOrder.getState(),
                "LEARNER",
                isFree ? "FREE_ORDER_PAID" : "ORDER_CREATED",
                now));

        auditRecorder.record(AuditEvent.builder("commerce", "ORDER_CREATED")
                .target("PURCHASE_ORDER", newOrderId.toString(), newOrderCode)
                .after(Map.of(
                        "productCode", firstLine.line().getProductCode(),
                        "lineCount", linesToSave.size(),
                        "amountDueVnd", newOrder.getAmountDueVnd(),
                        "paymentMethod", newOrder.getPaymentMethod().name(),
                        "state", newOrder.getState().name()))
                .build());

        if (isFree) {
            OrderDetail detail = buildOrderDetail(newOrder);
            return new CreateOrderOutcome(newOrderId, true, new CreateOrderResponse(detail, "CHECKING", null));
        }

        Payment payment = createNextPayment(newOrder, clientIp, now);
        String paymentUrl = buildPaymentUrl(newOrder, payment, resolveUserLocale(userId), clientIp, channel);
        OrderDetail detail = buildOrderDetail(newOrder);
        return new CreateOrderOutcome(newOrderId, false, new CreateOrderResponse(detail, "REDIRECT", paymentUrl));
    }

    private PayOrderResponse payOrderInTx(UUID userId, String normalizedCode, String clientIp, LoginChannel channel) {
        Instant now = clock.instant();
        PurchaseOrder order = purchaseOrderRepository.lockByCode(normalizedCode).orElse(null);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new NotFoundException("ORDER_NOT_FOUND", messages.get("ORDER_NOT_FOUND"));
        }
        if (order.getState() != OrderState.PENDING_PAYMENT || order.getPaymentMethod() != PaymentMethod.VNPAY) {
            throw new ConflictException("ORDER_NOT_PENDING", messages.get("ORDER_NOT_PENDING"));
        }
        if (order.getExpiresAt() != null && !order.getExpiresAt().isAfter(now)) {
            throw new ConflictException("ORDER_EXPIRED", messages.get("ORDER_EXPIRED"));
        }

        List<PurchaseOrderLine> lines = purchaseOrderLineRepository.findByOrderIdOrderByPositionAsc(order.getId());
        if (lines.isEmpty()) {
            throw new IllegalStateException("Order " + order.getCode() + " has no lines");
        }
        List<String> normalizedCodes = lines.stream()
                .map(line -> StorefrontSearchText.normalize(line.getProductCode()))
                .toList();
        Map<String, StoredProduct> byCode = storefrontLockRepository.findByNormalizedCodes(normalizedCodes);
        for (PurchaseOrderLine line : lines) {
            String normalized = StorefrontSearchText.normalize(line.getProductCode());
            requireOnSaleForCart(byCode.get(normalized), line.getProductCode());
        }

        Payment payment = createNextPayment(order, clientIp, now);
        String paymentUrl = buildPaymentUrl(order, payment, resolveUserLocale(userId), clientIp, channel);
        orderHistoryRepository.save(new OrderHistory(
                Ids.newId(),
                order.getId(),
                OrderState.PENDING_PAYMENT,
                OrderState.PENDING_PAYMENT,
                "LEARNER",
                "PAYMENT_ATTEMPT_CREATED:" + payment.getTxnRef(),
                now));
        auditRecorder.record(AuditEvent.builder("commerce", "ORDER_PAYMENT_CREATED")
                .target("PURCHASE_ORDER", order.getId().toString(), order.getCode())
                .after(Map.of("txnRef", payment.getTxnRef(), "attemptSeq", payment.getAttemptSeq(), "reused", false))
                .build());
        OrderDetail detail = buildOrderDetail(order);
        return new PayOrderResponse(detail, "REDIRECT", paymentUrl, payment.getTxnRef(), order.getExpiresAt());
    }

    private OrderDetail cancelOrderInTx(UUID userId, String normalizedCode) {
        Instant now = clock.instant();
        PurchaseOrder order = purchaseOrderRepository.lockByCode(normalizedCode).orElse(null);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new NotFoundException("ORDER_NOT_FOUND", messages.get("ORDER_NOT_FOUND"));
        }
        if (order.getState() != OrderState.PENDING_PAYMENT) {
            throw new ConflictException("ORDER_NOT_PENDING", messages.get("ORDER_NOT_PENDING"));
        }

        order.markCancelled(now);
        purchaseOrderRepository.save(order);
        emitOrderAndOps(order);
        orderHistoryRepository.save(new OrderHistory(
                Ids.newId(),
                order.getId(),
                OrderState.PENDING_PAYMENT,
                OrderState.CANCELLED,
                "LEARNER",
                "CANCELLED_BY_USER",
                now));
        promotionRedemptionService.releaseByOrder(order.getId());
        auditRecorder.record(AuditEvent.builder("commerce", "ORDER_CANCELLED")
                .target("PURCHASE_ORDER", order.getId().toString(), order.getCode())
                .after(Map.of("state", OrderState.CANCELLED.name()))
                .build());
        return buildOrderDetail(order);
    }

    private List<PreparedLine> prepareOrderLines(
            UUID newOrderId,
            List<ResolvedCartLine> resolvedLines,
            CartPricingResult calc,
            Instant now) {
        Map<Integer, List<UnitPrice>> unitsByPosition = new HashMap<>(resolvedLines.size());
        for (UnitPrice unit : calc.pricing().units()) {
            unitsByPosition.computeIfAbsent(unit.position(), k -> new ArrayList<>()).add(unit);
        }

        List<PreparedLine> prepared = new ArrayList<>(resolvedLines.size());
        int nextItemPosition = 1;

        for (ResolvedCartLine entry : resolvedLines) {
            StoredProduct stored = entry.stored();
            int position = entry.position();
            int quantity = entry.quantity();
            UUID lineId = Ids.newId();
            boolean isBundle = stored.productType() == ProductType.BUNDLE || stored.bundleId() != null;

            PurchaseOrderLine orderLine;
            List<PurchaseOrderItem> lineItems;
            if (isBundle) {
                UUID bundleId = Objects.requireNonNull(stored.bundleId(), "bundleId must not be null for BUNDLE product");
                BundleVersion bundleVersion = Objects.requireNonNull(bundleVersionRepository,
                                "bundleVersionRepository is required for BUNDLE orders")
                        .findByBundleIdAndVersionNo(bundleId, stored.versionNo())
                        .orElseThrow(() -> new IllegalStateException(
                                "Missing bundle_version for bundle " + bundleId + " version " + stored.versionNo()));
                BundleSnapshot snapshot = bundleVersion.getSnapshot();
                Map<String, Object> bundleBenefits = toBenefitsMap(snapshot.benefits());
                int attemptsPerExam = snapshot.attemptsPerExam();
                String productName = StringUtils.hasText(snapshot.name()) ? snapshot.name() : stored.name();

                orderLine = PurchaseOrderLine.forBundle(
                        lineId,
                        newOrderId,
                        position,
                        bundleId,
                        stored.versionNo(),
                        stored.code(),
                        productName,
                        List.of(),
                        bundleBenefits,
                        quantity,
                        attemptsPerExam,
                        now);

                List<BundleSnapshot.SnapshotItem> sortedItems = snapshot.items().stream()
                        .sorted(Comparator.comparingInt(BundleSnapshot.SnapshotItem::position))
                        .toList();
                lineItems = new ArrayList<>(sortedItems.size());
                for (BundleSnapshot.SnapshotItem item : sortedItems) {
                    PublishedExamPort.ServingExam serving = (publishedExamPort == null || item.examId() == null)
                            ? null
                            : publishedExamPort.findServing(item.examId()).orElse(null);
                    if (serving == null
                            || !"PUBLISHED".equals(serving.status())
                            || serving.version() == null
                            || serving.version().listing() == null) {
                        throw new OrderProductUnavailableException(stored.code());
                    }
                    PublishedExamPort.PublishedVersion liveVersion = serving.version();
                    List<String> itemOptionCodes = extractServingOptionCodes(serving);
                    lineItems.add(new PurchaseOrderItem(
                            Ids.newId(),
                            newOrderId,
                            lineId,
                            item.examId(),
                            liveVersion.versionNo(),
                            liveVersion.code(),
                            liveVersion.name(),
                            itemOptionCodes,
                            attemptsPerExam,
                            bundleBenefits,
                            resolvedLines.size() == 1 ? item.position() : nextItemPosition++));
                }
            } else {
                ProductDetailSnapshot detailSnapshot = parseDetailSnapshot(stored.detail());
                orderLine = PurchaseOrderLine.forExam(
                        lineId,
                        newOrderId,
                        position,
                        stored.examId(),
                        stored.versionNo(),
                        stored.code(),
                        stored.name(),
                        detailSnapshot.optionCodes(),
                        detailSnapshot.benefits(),
                        quantity,
                        stored.attemptsGranted(),
                        now);

                lineItems = List.of(new PurchaseOrderItem(
                        Ids.newId(),
                        newOrderId,
                        lineId,
                        stored.examId(),
                        stored.versionNo(),
                        stored.code(),
                        stored.name(),
                        detailSnapshot.optionCodes(),
                        stored.attemptsGranted(),
                        detailSnapshot.benefits(),
                        nextItemPosition++));
            }

            List<UnitPrice> rawUnits = unitsByPosition.getOrDefault(position, List.of());
            if (rawUnits.size() != quantity) {
                throw new IllegalStateException(
                        "Priced unit count (" + rawUnits.size() + ") does not match quantity (" + quantity
                                + ") at position " + position);
            }
            List<PurchaseOrderUnit> lineUnits = new ArrayList<>(rawUnits.size());
            for (UnitPrice unitPrice : rawUnits) {
                lineUnits.add(new PurchaseOrderUnit(
                        Ids.newId(),
                        lineId,
                        newOrderId,
                        unitPrice.ordinal(),
                        unitPrice.listPriceVnd(),
                        unitPrice.promotionId(),
                        unitPrice.promotionDiscountVnd(),
                        unitPrice.voucherDiscountVnd(),
                        unitPrice.amountDueVnd()));
            }

            prepared.add(new PreparedLine(orderLine, lineUnits, lineItems));
        }

        return prepared;
    }

    private Payment createNextPayment(PurchaseOrder order, String clientIp, Instant now) {
        int nextSeq = paymentRepository.findMaxAttemptSeqByOrderId(order.getId()) + 1;
        if (nextSeq > OrderCodeGenerator.MAX_ATTEMPT_SEQ) {
            throw new BusinessRuleException("PAYMENT_ATTEMPTS_EXCEEDED");
        }
        String txnRef = codeGenerator.txnRef(order.getCode(), nextSeq);
        Instant payWindowEnd = now.plus(VNPAY_PAYMENT_WINDOW);
        Instant effectiveExpire = (order.getExpiresAt() != null && order.getExpiresAt().isBefore(payWindowEnd))
                ? order.getExpiresAt()
                : payWindowEnd;
        String createDate = VNP_TIME_FMT.format(now.atZone(GMT_PLUS_7));
        String expireDate = VNP_TIME_FMT.format(effectiveExpire.atZone(GMT_PLUS_7));
        Payment payment = new Payment(
                Ids.newId(),
                order.getId(),
                nextSeq,
                txnRef,
                createDate,
                expireDate,
                order.getAmountDueVnd(),
                now);
        Payment saved = paymentRepository.saveAndFlush(payment);
        emitOrderAndOps(order);
        return saved;
    }

    private void emitOrderAndOps(PurchaseOrder order) {
        realtimePublisher.afterCommit(new Signal(
                Topic.ORDER_STATUS,
                order.getCode(),
                new Audience.Owner(order.getUserId(), Realm.APP, null)));
        realtimePublisher.afterCommit(new Signal(
                Topic.OPS_QUEUES,
                null,
                new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null)));
    }

    private String buildPaymentUrl(
            PurchaseOrder order, Payment payment, String locale, String clientIp, LoginChannel channel) {
        return vnpayGateway.pay(new PayRequest(
                payment.getTxnRef(),
                order.getCode(),
                payment.getAmountVnd(),
                "Thanh toan don " + order.getCode(),
                locale,
                webUrl + PaymentReturnPath.of(channel),
                clientIp,
                payment.getVnpCreateDate(),
                payment.getVnpExpireDate()));
    }

    private String resolveUserLocale(UUID userId) {
        return userDirectory.findMailContact(userId)
                .map(MailContact::preferredLocale)
                .filter(StringUtils::hasText)
                .map(locale -> "en".equalsIgnoreCase(locale.trim()) ? "en" : "vn")
                .orElse("vn");
    }

    private CartPricingResult quoteCartForOrder(
            UUID userId, List<CartLineRequest> lines, String voucherCode, UUID excludedPendingOrderId, Instant now) {
        CartPricingResult result = priceCalculator.quoteCart(new CartQuoteCommand(
                userId,
                lines,
                voucherCode,
                excludedPendingOrderId,
                null,
                now));
        result.throwIfVoucherError();
        return result;
    }

    private CartQuote recalculateFreshCartQuote(UUID userId, List<CartLineRequest> lines, String voucherCode) {
        return txTemplate.execute(status -> {
            Instant now = clock.instant();
            UUID survivingPendingId = pendingPaymentOrderLookup.findPendingPaymentOrderId(userId).orElse(null);
            CartPricingResult freshCalc = priceCalculator.quoteCart(new CartQuoteCommand(
                    userId,
                    lines,
                    voucherCode,
                    survivingPendingId,
                    null,
                    now));
            return CartQuoteService.toCartQuote(freshCalc);
        });
    }

    private static void addIfNonNull(Set<UUID> target, UUID id) {
        if (id != null) {
            target.add(id);
        }
    }

    private static void collectAppliedPromotionIds(CartPricingResult calc, Set<UUID> target) {
        for (UnitPrice unit : calc.pricing().units()) {
            addIfNonNull(target, unit.promotionId());
        }
        AppliedVoucher voucher = calc.appliedVoucher();
        if (voucher != null) {
            addIfNonNull(target, voucher.id());
        }
    }

    private static boolean allAppliedPromotionsLocked(CartPricingResult calc, Map<UUID, Long> lockedRevisions) {
        for (UnitPrice unit : calc.pricing().units()) {
            if (unit.promotionId() != null && !lockedRevisions.containsKey(unit.promotionId())) {
                return false;
            }
        }
        AppliedVoucher voucher = calc.appliedVoucher();
        return voucher == null || lockedRevisions.containsKey(voucher.id());
    }

    private StoredProduct requireOnSaleForCart(StoredProduct stored, String requestedCode) {
        if (stored == null) {
            throw new OrderProductUnavailableException(requestedCode);
        }
        if (stored.saleState() == SaleState.DISCONTINUED) {
            throw new ProductDiscontinuedException(stored.code(), stored.name());
        }
        if (stored.saleState() != SaleState.ON_SALE) {
            throw new OrderProductUnavailableException(stored.code());
        }
        return stored;
    }

    private boolean canReusePendingOrder(PurchaseOrder existing, CartPricingResult calc, Instant now) {
        if (existing.getState() != OrderState.PENDING_PAYMENT || existing.getPaymentMethod() != PaymentMethod.VNPAY) {
            return false;
        }
        if (existing.getExpiresAt() != null && !existing.getExpiresAt().isAfter(now)) {
            return false;
        }
        if (calc.pricing().amountDueVnd() <= 0L) {
            return false;
        }
        if (existing.getAmountDueVnd() != calc.pricing().amountDueVnd()) {
            return false;
        }
        if (!computePendingFingerprint(existing).equals(calc.pricing().fingerprint())) {
            return false;
        }
        return paymentRepository.findMaxAttemptSeqByOrderId(existing.getId()) < OrderCodeGenerator.MAX_ATTEMPT_SEQ;
    }

    private String computePendingFingerprint(PurchaseOrder existing) {
        List<PurchaseOrderLine> lines = purchaseOrderLineRepository.findByOrderIdOrderByPositionAsc(existing.getId());
        if (lines.isEmpty()) {
            throw new IllegalStateException("Order " + existing.getCode() + " has no lines");
        }
        List<PurchaseOrderUnit> units = purchaseOrderUnitRepository.findByOrderIdOrdered(existing.getId());
        Map<UUID, List<FingerprintUnit>> unitsByLineId = new HashMap<>(lines.size());
        for (PurchaseOrderUnit unit : units) {
            unitsByLineId.computeIfAbsent(unit.getLineId(), k -> new ArrayList<>())
                    .add(new FingerprintUnit(
                            unit.getOrdinal(),
                            unit.getListPriceVnd(),
                            unit.getPromotionId(),
                            unit.getPromotionDiscountVnd(),
                            unit.getVoucherDiscountVnd()));
        }
        List<FingerprintLine> fpLines = new ArrayList<>(lines.size());
        for (PurchaseOrderLine line : lines) {
            int versionNo = line.getProductType() == ProductType.BUNDLE
                    ? Objects.requireNonNullElse(line.getBundleVersionNo(), 0)
                    : Objects.requireNonNullElse(line.getExamVersionNo(), 0);
            fpLines.add(new FingerprintLine(
                    line.getPosition(),
                    line.getProductCode(),
                    versionNo,
                    line.getQuantity(),
                    unitsByLineId.getOrDefault(line.getId(), List.of())));
        }
        return QuoteFingerprint.of(fpLines, existing.getVoucherId(), existing.getVoucherCode());
    }

    private static Map<String, Object> toBenefitsMap(BundleSnapshot.BundleBenefits benefits) {
        if (benefits == null) {
            return GrantBenefits.of(false, false, null).toMap();
        }
        return GrantBenefits.of(benefits.aiExplanation(), benefits.strengthWeakness(), benefits.note()).toMap();
    }

    private List<String> extractServingOptionCodes(PublishedExamPort.ServingExam serving) {
        if (serving == null || serving.servingPaths() == null) {
            return List.of();
        }
        Set<String> codes = new LinkedHashSet<>();
        for (PublishedExamPort.ServingPath path : serving.servingPaths()) {
            if (path.choices() == null) {
                continue;
            }
            for (PublishedExamPort.PathChoice choice : path.choices()) {
                if (StringUtils.hasText(choice.code())) {
                    codes.add(choice.code());
                }
            }
        }
        return codes.isEmpty() ? List.of() : List.copyOf(codes);
    }

    private static List<ReserveRequest> buildReserveRequests(
            CartPricingResult calc, Map<UUID, Long> lockedPromotionRevisions) {
        Map<UUID, Integer> autoUnits = calc.pricing().autoUnitsUsed();
        Map<UUID, Long> autoDiscountByPromo = new LinkedHashMap<>();
        for (UnitPrice unit : calc.pricing().units()) {
            if (unit.promotionId() != null) {
                autoDiscountByPromo.merge(unit.promotionId(), unit.promotionDiscountVnd(), Long::sum);
            }
        }
        List<ReserveRequest> list = new ArrayList<>(autoUnits.size() + 1);
        for (Map.Entry<UUID, Integer> entry : autoUnits.entrySet()) {
            UUID promoId = entry.getKey();
            int units = entry.getValue();
            if (units > 0) {
                long discount = autoDiscountByPromo.getOrDefault(promoId, 0L);
                list.add(new ReserveRequest(promoId, units, discount, lockedPromotionRevisions.get(promoId)));
            }
        }
        AppliedVoucher voucher = calc.appliedVoucher();
        if (voucher != null) {
            list.add(new ReserveRequest(
                    voucher.id(),
                    1,
                    calc.pricing().voucherVnd(),
                    lockedPromotionRevisions.get(voucher.id())));
        }
        return list;
    }

    private ProductDetailSnapshot parseDetailSnapshot(String rawDetailJson) {
        if (!StringUtils.hasText(rawDetailJson)) {
            return new ProductDetailSnapshot(List.of(), GrantBenefits.of(false, false, null).toMap());
        }
        try {
            JsonNode root = objectMapper.readTree(rawDetailJson);
            List<String> optionCodes = new ArrayList<>();
            JsonNode choiceGroups = root.path("choices");
            if (choiceGroups.isArray()) {
                for (JsonNode group : choiceGroups) {
                    JsonNode options = group.path("options");
                    if (options.isArray()) {
                        for (JsonNode option : options) {
                            String code = option.path("code").asText(null);
                            if (StringUtils.hasText(code)) {
                                optionCodes.add(code);
                            }
                        }
                    }
                }
            }
            Map<String, Object> rawBenefits = Map.of();
            JsonNode benefitsNode = root.get("benefits");
            if (benefitsNode != null && benefitsNode.isObject()) {
                rawBenefits = objectMapper.convertValue(benefitsNode, MAP_TYPE);
            }
            return new ProductDetailSnapshot(
                    List.copyOf(optionCodes),
                    GrantBenefits.fromSource(rawBenefits).toMap());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse storefront product detail JSON", ex);
        }
    }

    private OrderDetail buildOrderDetail(PurchaseOrder order) {
        List<PurchaseOrderLine> rawLines = purchaseOrderLineRepository.findByOrderIdOrderByPositionAsc(order.getId());
        List<PurchaseOrderUnit> rawUnits = rawLines.isEmpty()
                ? List.of()
                : purchaseOrderUnitRepository.findByOrderIdOrdered(order.getId());
        List<PurchaseOrderItem> rawItems = purchaseOrderItemRepository.findByOrderIdOrderByPositionAsc(order.getId());
        LegacyOrderFields legacy = LegacyOrderFields.of(order, rawLines, rawUnits, rawItems);

        Map<UUID, Integer> returnedByLine = new HashMap<>();
        if (!rawLines.isEmpty()) {
            for (Object[] row : purchaseOrderLineRepository.countHeldReturnedUnitsByOrderId(order.getId())) {
                returnedByLine.put((UUID) row[0], ((Number) row[1]).intValue());
            }
        }
        Map<UUID, List<PurchaseOrderUnit>> unitsByLine = new LinkedHashMap<>();
        for (PurchaseOrderUnit unit : rawUnits) {
            unitsByLine.computeIfAbsent(unit.getLineId(), k -> new ArrayList<>()).add(unit);
        }

        List<OrderLineView> lineViews = new ArrayList<>(rawLines.size());
        for (PurchaseOrderLine line : rawLines) {
            List<PurchaseOrderUnit> lineUnits = unitsByLine.getOrDefault(line.getId(), List.of());
            List<OrderLineUnitGroupView> groups = buildUnitGroups(lineUnits);
            long lineTotal = 0L;
            for (PurchaseOrderUnit u : lineUnits) {
                lineTotal += u.getAmountDueVnd();
            }
            int versionNo = line.getProductType() == ProductType.BUNDLE
                    ? Objects.requireNonNullElse(line.getBundleVersionNo(), 0)
                    : Objects.requireNonNullElse(line.getExamVersionNo(), 0);
            lineViews.add(new OrderLineView(
                    line.getId(),
                    line.getPosition(),
                    line.getProductType(),
                    line.getProductCode(),
                    line.getProductName(),
                    versionNo,
                    line.getQuantity(),
                    line.getAttemptsPerUnit(),
                    GrantBenefits.fromSource(line.getBenefits()).toMap(),
                    line.getOptionCodes(),
                    groups,
                    returnedByLine.getOrDefault(line.getId(), 0),
                    lineTotal,
                    legacy.itemsByLineId().getOrDefault(line.getId(), List.of())));
        }

        List<OrderPaymentView> payments = paymentRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .map(p -> new OrderPaymentView(
                        p.getId(),
                        p.getAttemptSeq(),
                        p.getTxnRef(),
                        p.getAmountVnd(),
                        p.getState(),
                        p.isDuplicate(),
                        p.getVnpTransactionNo(),
                        p.getBankCode(),
                        p.getCardType(),
                        p.getPayDate(),
                        p.getResponseCode(),
                        p.getCreatedAt()))
                .toList();
        List<OrderHistoryView> history = orderHistoryRepository.findByOrderIdOrderByAtAsc(order.getId()).stream()
                .map(h -> new OrderHistoryView(h.getId(), h.getFromState(), h.getToState(), h.getActor(), h.getReason(), h.getAt()))
                .toList();
        String replacedByCode = order.getReplacedByOrderId() == null
                ? null
                : purchaseOrderRepository.findById(order.getReplacedByOrderId()).map(PurchaseOrder::getCode).orElse(null);

        return new OrderDetail(
                order.getId(),
                order.getCode(),
                order.getUserId(),
                order.getBuyerUsername(),
                order.getBuyerFullName(),
                legacy.productType(),
                legacy.examId(),
                legacy.examVersionNo(),
                legacy.bundleId(),
                legacy.bundleVersionNo(),
                legacy.optionCodes(),
                legacy.productCode(),
                legacy.productName(),
                legacy.listPriceVnd(),
                legacy.promotionId(),
                legacy.promotionDiscountVnd(),
                order.getVoucherId(),
                order.getVoucherCode(),
                order.getVoucherDiscountVnd(),
                order.getDiscountApplied(),
                order.getAmountDueVnd(),
                legacy.attemptsGranted(),
                legacy.benefits(),
                order.getPaymentMethod(),
                order.getState(),
                order.getReplacedByOrderId(),
                replacedByCode,
                order.getExpiresAt(),
                order.getPaidAt(),
                order.getFulfilledAt(),
                order.getCreatedAt(),
                order.getUpdatedAt(),
                legacy.items(),
                payments,
                history,
                List.copyOf(lineViews));
    }

    private static List<OrderLineUnitGroupView> buildUnitGroups(List<PurchaseOrderUnit> units) {
        if (units == null || units.isEmpty()) {
            return List.of();
        }
        Map<UnitGroupKey, Integer> counts = new LinkedHashMap<>();
        for (PurchaseOrderUnit unit : units) {
            UnitGroupKey key = new UnitGroupKey(
                    unit.getListPriceVnd(),
                    unit.getPromotionDiscountVnd(),
                    unit.getVoucherDiscountVnd(),
                    unit.getAmountDueVnd());
            counts.merge(key, 1, Integer::sum);
        }
        List<OrderLineUnitGroupView> groups = new ArrayList<>(counts.size());
        for (Map.Entry<UnitGroupKey, Integer> entry : counts.entrySet()) {
            UnitGroupKey k = entry.getKey();
            groups.add(new OrderLineUnitGroupView(
                    entry.getValue(),
                    k.listPriceVnd(),
                    k.promotionDiscountVnd(),
                    k.voucherDiscountVnd(),
                    k.amountDueVnd()));
        }
        return List.copyOf(groups);
    }

    private static OrderSummary toSummary(
            PurchaseOrder order,
            List<PurchaseOrderLine> lines,
            List<PurchaseOrderUnit> units,
            List<PurchaseOrderItem> items) {
        LegacyOrderFields legacy = LegacyOrderFields.of(order, lines, units, items);
        return new OrderSummary(
                order.getId(),
                order.getCode(),
                legacy.productType(),
                legacy.examId(),
                legacy.bundleId(),
                legacy.productCode(),
                legacy.productName(),
                legacy.listPriceVnd(),
                legacy.promotionDiscountVnd(),
                order.getVoucherDiscountVnd(),
                order.getDiscountApplied(),
                order.getAmountDueVnd(),
                legacy.attemptsGranted(),
                order.getPaymentMethod(),
                order.getState(),
                order.getExpiresAt(),
                order.getPaidAt(),
                order.getFulfilledAt(),
                order.getCreatedAt(),
                legacy.lineCount());
    }

    private static String normalizeOrderCode(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalizeIp(String ip) {
        return StringUtils.hasText(ip) ? ip.trim() : "127.0.0.1";
    }

    private static String normalizeWebUrl(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "http://localhost:3000";
        }
        String trimmed = raw.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private record ResolvedCartLine(int position, StoredProduct stored, int quantity) {
    }

    private record PreparedLine(
            PurchaseOrderLine line,
            List<PurchaseOrderUnit> units,
            List<PurchaseOrderItem> items) {
    }

    private record UnitGroupKey(
            long listPriceVnd,
            long promotionDiscountVnd,
            long voucherDiscountVnd,
            long amountDueVnd) {
    }

    private record ProductDetailSnapshot(
            List<String> optionCodes,
            Map<String, Object> benefits) {
    }

    private record CreateOrderOutcome(
            UUID orderId,
            boolean freeOrder,
            CreateOrderResponse response) {
    }

    private static final class AutoPromotionStaleException extends RuntimeException {
        private final List<CartLineRequest> lines;
        private final String voucherCode;

        private AutoPromotionStaleException(List<CartLineRequest> lines, String voucherCode, Throwable cause) {
            super(cause);
            this.lines = lines;
            this.voucherCode = voucherCode;
        }
    }

    public record CreateOrderRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<CartLineRequest> lines,
            @Size(max = 100, message = "{validation.order.voucherCode.size}")
            String voucherCode,
            @NotBlank(message = "{validation.order.quoteFingerprint.notBlank}")
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String quoteFingerprint,
            @NotNull(message = "{validation.order.expectedAmountDue.notNull}")
            @Min(value = 0, message = "{validation.order.expectedAmountDue.min}")
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Long expectedAmountDue,
            @NotNull(message = "{validation.order.expectedAccountId.notNull}")
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID expectedAccountId) {
    }

    public record CreateOrderResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OrderDetail order,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"REDIRECT", "FULFILLED", "CHECKING"})
            String next,
            String paymentUrl) {
    }

    public record PayOrderResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OrderDetail order,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "REDIRECT") String next,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String paymentUrl,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String txnRef,
            Instant expiresAt) {
    }

    public record OrderSummary(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ProductType productType,
            UUID examId,
            UUID bundleId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long listPriceVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long promotionDiscountVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long voucherDiscountVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) DiscountApplied discountApplied,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long amountDueVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsGranted,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PaymentMethod paymentMethod,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OrderState state,
            Instant expiresAt,
            Instant paidAt,
            Instant fulfilledAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
            Integer lineCount) {
    }

    public record OrderDetail(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID userId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String buyerUsername,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String buyerFullName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ProductType productType,
            UUID examId,
            Integer examVersionNo,
            UUID bundleId,
            Integer bundleVersionNo,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> optionCodes,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long listPriceVnd,
            UUID promotionId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long promotionDiscountVnd,
            UUID voucherId,
            String voucherCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long voucherDiscountVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) DiscountApplied discountApplied,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long amountDueVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsGranted,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> benefits,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PaymentMethod paymentMethod,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OrderState state,
            UUID replacedByOrderId,
            String replacedByOrderCode,
            Instant expiresAt,
            Instant paidAt,
            Instant fulfilledAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderItemView> items,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderPaymentView> payments,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderHistoryView> history,
            List<OrderLineView> lines) {
    }

    public record OrderLineView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int position,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ProductType productType,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int versionNo,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int quantity,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsPerUnit,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> benefits,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> optionCodes,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderLineUnitGroupView> unitGroups,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int returnedUnits,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long lineTotalVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderItemView> items) {
    }

    public record OrderLineUnitGroupView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int count,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long listPriceVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long promotionDiscountVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long voucherDiscountVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long amountDueVnd) {
    }

    public record OrderItemView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID examId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int examVersionNo,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String examCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String examName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> optionCodes,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsGranted,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> benefits,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int position) {
    }

    public record OrderPaymentView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptSeq,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String txnRef,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long amountVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PaymentState state,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean duplicate,
            String vnpTransactionNo,
            String bankCode,
            String cardType,
            String payDate,
            String responseCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
    }

    public record OrderHistoryView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            String fromState,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String toState,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actor,
            String reason,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant at) {
    }
}
