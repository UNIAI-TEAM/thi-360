package vn.unicom.thi360.commerce.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Savepoint;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.DiscountApplied;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionStatus;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.storefront.api.AnswerTypeGroup;
import vn.unicom.thi360.commerce.storefront.api.DecimalRange;
import vn.unicom.thi360.commerce.storefront.api.DetailBenefits;
import vn.unicom.thi360.commerce.storefront.api.DetailChoiceGroup;
import vn.unicom.thi360.commerce.storefront.api.DetailChoiceOption;
import vn.unicom.thi360.commerce.storefront.api.DetailPart;
import vn.unicom.thi360.commerce.storefront.api.DetailScoring;
import vn.unicom.thi360.commerce.storefront.api.ExamKindRef;
import vn.unicom.thi360.commerce.storefront.api.IntRange;
import vn.unicom.thi360.commerce.storefront.api.ProductCard;
import vn.unicom.thi360.commerce.storefront.api.ProductDetail;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;
import vn.unicom.thi360.shared.security.TestSecurity.TestSecuritySupport;

/**
 * Bộ dựng dữ liệu dùng chung cho test đơn hàng, thanh toán, cấp quyền (plan CM-3a, B1).
 * Mọi tài khoản, sản phẩm, mã khuyến mãi, đơn hàng đều sinh mã ngẫu nhiên, không giả định bảng rỗng.
 */
public class CommerceTestFixtures {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final CatalogLookup catalogLookup;
    private final PromotionRepository promotionRepository;
    private final TestSecuritySupport securitySupport;
    private final PlatformTransactionManager transactionManager;

    private final List<UUID> userIds = new ArrayList<>();
    private final List<UUID> examIds = new ArrayList<>();
    private final List<UUID> promotionIds = new ArrayList<>();
    private final List<UUID> orderIds = new ArrayList<>();
    private final List<UUID> classIds = new ArrayList<>();
    private final List<String> mailRecipients = new ArrayList<>();

    public CommerceTestFixtures(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            CatalogLookup catalogLookup,
            PromotionRepository promotionRepository,
            TestSecuritySupport securitySupport) {
        this(jdbc, mapper, catalogLookup, promotionRepository, securitySupport, null);
    }

    public CommerceTestFixtures(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            CatalogLookup catalogLookup,
            PromotionRepository promotionRepository,
            TestSecuritySupport securitySupport,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.catalogLookup = catalogLookup;
        this.promotionRepository = promotionRepository;
        this.securitySupport = securitySupport;
        this.transactionManager = transactionManager;
    }

    public LearnerAccount createLearner() {
        return createLearner(true, "vi", 2, false);
    }

    public LearnerAccount createLearner(boolean emailVerified, String preferredLocale) {
        return createLearner(emailVerified, preferredLocale, 2, false);
    }

    public LearnerAccount createLearner(
            boolean emailVerified, String preferredLocale, int statusCode, boolean deleted) {
        UUID userId = UUID.randomUUID();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String username = "cm3a." + userId.toString().substring(0, 8);
        String email = username + "@test.local";
        String fullName = "Hoc Vien " + username;
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp verifiedAt = emailVerified ? now : null;
        Timestamp deletedAt = deleted ? now : null;
        jdbc.update("""
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     email_verified_at, preferred_locale, source, status, must_change_password,
                     deleted_at, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, false, ?, ?, ?, ?, ?, 0)
                """,
                userId,
                String.format("U%06d", seq),
                username,
                username.toLowerCase(),
                fullName,
                email,
                email.toLowerCase(),
                verifiedAt,
                preferredLocale == null ? "vi" : preferredLocale,
                statusCode,
                deletedAt,
                now,
                userId,
                now,
                userId);
        userIds.add(userId);
        mailRecipients.add(email);
        return new LearnerAccount(userId, username, fullName, email);
    }

    public RequestPostProcessor asLearner(LearnerAccount account) {
        return securitySupport.apply(new SimulatedPrincipal(
                account.id(), account.username(), "STUDENT", false, List.of()));
    }

    public RequestPostProcessor asMobileLearner(LearnerAccount account) {
        return securitySupport.apply(new SimulatedPrincipal(
                account.id(), account.username(), "STUDENT", false, List.of(), LoginChannel.MOBILE));
    }

    public RequestPostProcessor asManager(UUID userId, String username, String... permissions) {
        return securitySupport.apply(new SimulatedPrincipal(
                userId, username, null, false, permissions == null ? List.of() : List.of(permissions)));
    }

    public UUID createClassRoom() {
        UUID classId = UUID.randomUUID();
        String code = "CLS" + shortToken();
        jdbc.update("""
                INSERT INTO classroom.class_room
                    (id, code, code_normalized, name, status, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, 1, now(), now(), 0)
                """, classId, code, code.toLowerCase(), "Class " + code);
        classIds.add(classId);
        return classId;
    }

    public void addClassMember(UUID classId, UUID userId) {
        jdbc.update("""
                INSERT INTO classroom.class_member (class_id, user_id, joined_at, added_by)
                VALUES (?, ?, now(), ?)
                """, classId, userId, userId);
    }

    public StoredTestProduct insertOnSaleProduct(String kindCode, long listPriceVnd, int attemptsGranted) {
        return insertProduct(kindCode, "ON_SALE", listPriceVnd, attemptsGranted, 1, List.of("OPT-A", "OPT-B"));
    }

    public StoredTestProduct insertOnSaleProduct(
            String kindCode, long listPriceVnd, int attemptsGranted, int versionNo, List<String> optionCodes) {
        return insertProduct(kindCode, "ON_SALE", listPriceVnd, attemptsGranted, versionNo, optionCodes);
    }

    public StoredTestProduct insertProduct(
            String kindCode,
            String saleState,
            long listPriceVnd,
            int attemptsGranted,
            int versionNo,
            List<String> optionCodes) {
        UUID examId = UUID.randomUUID();
        UUID examKindItemId = catalogLookup.findActiveItem("EXAM", kindCode).orElseThrow().id();
        String code = "ORDP" + shortToken();
        String name = "Exam " + code;

        List<DetailChoiceOption> choiceOptions = optionCodes == null ? List.of() : optionCodes.stream()
                .map(opt -> new DetailChoiceOption(
                        "BRANCH", opt, "Option " + opt, null, null, null, List.of(), List.of(), List.of()))
                .toList();
        List<DetailChoiceGroup> choiceGroups = choiceOptions.isEmpty()
                ? List.of()
                : List.of(new DetailChoiceGroup("Phần tự chọn", choiceOptions));
        DetailBenefits benefits = new DetailBenefits(true, false, "Luyện tập nâng cao");

        ProductCard card = new ProductCard(
                code, name, "Tóm tắt " + code, null,
                new ExamKindRef(kindCode, kindCode, kindCode),
                "FULL", null, "STANDARD",
                new IntRange(50, 50), new IntRange(75, 75),
                attemptsGranted, listPriceVnd, listPriceVnd, null, versionNo);
        ProductDetail detail = new ProductDetail(
                code, name, "Tóm tắt " + code, null,
                new ExamKindRef(kindCode, kindCode, kindCode),
                "FULL", null, "STANDARD",
                new IntRange(50, 50), new IntRange(75, 75),
                new DecimalRange(BigDecimal.valueOf(100), BigDecimal.valueOf(100)),
                attemptsGranted, listPriceVnd, listPriceVnd, null, versionNo,
                "Mô tả " + code, null, null,
                List.of(new DetailPart(1, "Phần 1", new IntRange(50, 50), new IntRange(75, 75),
                        new DecimalRange(BigDecimal.valueOf(100), BigDecimal.valueOf(100)),
                        true, List.of(new AnswerTypeGroup("SINGLE_CHOICE", 50, null)))),
                choiceGroups,
                new DetailScoring("PER_PART", BigDecimal.valueOf(100), null, "LINEAR"),
                List.of(),
                benefits);

        jdbc.update("""
                INSERT INTO commerce.storefront_product
                    (id, exam_id, code, code_normalized, version_no, sale_state, name, search_text, exam_item_id,
                     kind_code, scope, question_count, question_count_max, duration_minutes, duration_minutes_max,
                     max_points, max_points_max, build_mode, list_price_vnd, attempts_granted,
                     card, detail, projection_hash, published_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'FULL', 50, 50, 75, 75, 100.00, 100.00, 'STANDARD',
                        ?, ?, ?::jsonb, ?::jsonb, ?, now(), now())
                """,
                UUID.randomUUID(), examId, code, code.toLowerCase(), versionNo, saleState, name,
                (name + " " + code).toLowerCase(), examKindItemId, kindCode,
                listPriceVnd, attemptsGranted, toJson(card), toJson(detail), "hash-" + shortToken());
        examIds.add(examId);
        return new StoredTestProduct(examId, examKindItemId, code, name, versionNo, listPriceVnd, attemptsGranted);
    }

    public void updateStorefrontPriceAndVersion(
            UUID examId, long newListPriceVnd, int newVersionNo, String saleState) {
        String code = jdbc.queryForObject(
                "SELECT code FROM commerce.storefront_product WHERE exam_id = ?", String.class, examId);
        jdbc.update("""
                UPDATE commerce.storefront_product
                SET list_price_vnd = ?, version_no = ?, sale_state = ?, updated_at = now()
                WHERE exam_id = ?
                """, newListPriceVnd, newVersionNo, saleState, examId);
        if (code != null && !examIds.contains(examId)) {
            examIds.add(examId);
        }
    }

    public Promotion createVoucher(
            String prefix,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            Integer totalLimit,
            Integer perUserLimit,
            boolean combinable,
            PromotionScope scope,
            PromotionAudienceType audience) {
        Instant now = Instant.now();
        return createVoucher(
                prefix, discountType, discountValue, maxDiscountVnd,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                totalLimit, perUserLimit, combinable, scope, audience);
    }

    public Promotion createVoucher(
            String prefix,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            Instant startsAt,
            Instant endsAt,
            Integer totalLimit,
            Integer perUserLimit,
            boolean combinable,
            PromotionScope scope,
            PromotionAudienceType audience) {
        UUID id = Ids.newId();
        String code = prefix + shortToken();
        promotionIds.add(id);
        return promotionRepository.saveAndFlush(Promotion.voucher(
                id, "Voucher " + code, null, code, discountType, discountValue, maxDiscountVnd, null,
                startsAt, endsAt, totalLimit, perUserLimit, combinable, scope, audience,
                PromotionStatus.ACTIVE, Instant.now(), null, null));
    }

    public Promotion createAutoPromotion(
            String name, DiscountType discountType, long discountValue, Long maxDiscountVnd,
            Instant startsAt, Instant endsAt, Integer totalLimit, PromotionScope scope) {
        UUID id = Ids.newId();
        promotionIds.add(id);
        return promotionRepository.saveAndFlush(Promotion.auto(
                id, name, null, discountType, discountValue, maxDiscountVnd,
                startsAt, endsAt, totalLimit, null, scope, PromotionStatus.ACTIVE, Instant.now(), null, null));
    }

    public StubOrder insertOrder(LearnerAccount buyer, OrderSnapshot snapshot) {
        Objects.requireNonNull(buyer, "buyer must not be null");
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        if (snapshot.lines() == null || snapshot.lines().isEmpty() || snapshot.lines().size() > 20) {
            throw new IllegalArgumentException("snapshot must contain 1..20 lines");
        }
        UUID orderId = Ids.newId();
        String orderCode = "DH261121" + shortToken().substring(0, 6);
        Instant createdAt = snapshot.createdAt() != null ? snapshot.createdAt() : Instant.now();
        Timestamp createdTs = Timestamp.from(createdAt);
        Timestamp expiresTs = snapshot.expiresAt() == null ? null : Timestamp.from(snapshot.expiresAt());
        Timestamp paidTs = snapshot.paidAt() == null ? null : Timestamp.from(snapshot.paidAt());
        Timestamp fulfilledTs = snapshot.fulfilledAt() == null ? null : Timestamp.from(snapshot.fulfilledAt());

        long totalList = 0L;
        long totalPromo = 0L;
        long totalVoucher = 0L;
        long totalDue = 0L;
        UUID headerPromoId = null;
        for (OrderLineSnapshot line : snapshot.lines()) {
            if (line.quantity() < 1 || line.quantity() > 10) {
                throw new IllegalArgumentException("line quantity must be 1..10");
            }
            if (line.units() == null || line.units().size() != line.quantity()) {
                throw new IllegalArgumentException("line units size must match quantity");
            }
            for (OrderUnitSnapshot unit : line.units()) {
                long due = unit.amountDueVnd();
                if (unit.listPriceVnd() < 0 || unit.promotionDiscountVnd() < 0
                        || unit.voucherDiscountVnd() < 0 || due < 0) {
                    throw new IllegalArgumentException("unit amounts must be non-negative");
                }
                if (unit.promotionDiscountVnd() > 0 && unit.promotionId() == null) {
                    throw new IllegalArgumentException("promotionId is required when promotionDiscountVnd > 0");
                }
                if (headerPromoId == null && unit.promotionId() != null) {
                    headerPromoId = unit.promotionId();
                }
                totalList += unit.listPriceVnd();
                totalPromo += unit.promotionDiscountVnd();
                totalVoucher += unit.voucherDiscountVnd();
                totalDue += due;
            }
        }
        VoucherSnapshot voucher = snapshot.voucher();
        long expectedVoucher = voucher == null ? 0L : voucher.discountVnd();
        if (totalVoucher != expectedVoucher) {
            throw new IllegalArgumentException(
                    "sum of unit voucher discounts (" + totalVoucher + ") must match voucher.discountVnd ("
                            + expectedVoucher + ")");
        }
        if (totalVoucher > 0 && (voucher == null || voucher.id() == null)) {
            throw new IllegalArgumentException("voucher.id is required when voucherDiscountVnd > 0");
        }
        DiscountApplied discountApplied;
        if (totalPromo > 0 && totalVoucher > 0) {
            discountApplied = DiscountApplied.COMBINED;
        } else if (totalPromo > 0) {
            discountApplied = DiscountApplied.PROMOTION_ONLY;
        } else if (totalVoucher > 0) {
            discountApplied = DiscountApplied.VOUCHER_ONLY;
        } else {
            discountApplied = DiscountApplied.NONE;
        }

        OrderLineSnapshot first = snapshot.lines().getFirst();
        UUID resolvedHeaderPromoId = headerPromoId;
        long resolvedTotalList = totalList;
        long resolvedTotalPromo = totalPromo;
        long resolvedTotalVoucher = totalVoucher;
        long resolvedTotalDue = totalDue;
        UUID voucherId = voucher == null ? null : voucher.id();
        String voucherCode = voucher == null ? null : voucher.code();

        runInTx(jdbc, transactionManager, () -> {
            jdbc.update("""
                    INSERT INTO commerce.purchase_order
                        (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                         bundle_id, bundle_version_no, option_codes, product_code, product_name, list_price_vnd,
                         promotion_id, promotion_discount_vnd, voucher_id, voucher_code, voucher_discount_vnd,
                         discount_applied, amount_due_vnd, attempts_granted, benefits, payment_method, state,
                         expires_at, paid_at, fulfilled_at, created_at, updated_at, version)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?,
                            ?, ?, ?, ?, ?, 0)
                    """,
                    orderId, orderCode, buyer.id(), buyer.username(), buyer.fullName(),
                    first.productType().name(), first.examId(), first.examVersionNo(),
                    first.bundleId(), first.bundleVersionNo(),
                    first.optionCodes().toArray(String[]::new),
                    first.productCode(), first.productName(), resolvedTotalList,
                    resolvedHeaderPromoId, resolvedTotalPromo, voucherId, voucherCode, resolvedTotalVoucher,
                    discountApplied.name(), resolvedTotalDue, first.attemptsPerUnit(),
                    toJson(first.benefits()),
                    snapshot.paymentMethod().name(), snapshot.state().name(),
                    expiresTs, paidTs, fulfilledTs, createdTs, createdTs);

            int itemPos = 1;
            for (int i = 0; i < snapshot.lines().size(); i++) {
                OrderLineSnapshot line = snapshot.lines().get(i);
                UUID lineId = Ids.newId();
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_line
                            (id, order_id, position, product_type, exam_id, exam_version_no,
                             bundle_id, bundle_version_no, product_code, product_name,
                             option_codes, benefits, quantity, attempts_per_unit, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
                        """,
                        lineId, orderId, i + 1, line.productType().name(),
                        line.examId(), line.examVersionNo(),
                        line.bundleId(), line.bundleVersionNo(),
                        line.productCode(), line.productName(),
                        line.optionCodes().toArray(String[]::new),
                        toJson(line.benefits()), line.quantity(), line.attemptsPerUnit(), createdTs);

                for (int u = 0; u < line.units().size(); u++) {
                    OrderUnitSnapshot unit = line.units().get(u);
                    jdbc.update("""
                            INSERT INTO commerce.purchase_order_unit
                                (id, line_id, order_id, ordinal, list_price_vnd, promotion_id,
                                 promotion_discount_vnd, voucher_discount_vnd, amount_due_vnd)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                            Ids.newId(), lineId, orderId, u + 1, unit.listPriceVnd(), unit.promotionId(),
                            unit.promotionDiscountVnd(), unit.voucherDiscountVnd(), unit.amountDueVnd());
                }

                if (line.productType() == ProductType.EXAM) {
                    jdbc.update("""
                            INSERT INTO commerce.purchase_order_item
                                (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name,
                                 option_codes, attempts_granted, benefits, position)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                            """,
                            Ids.newId(), orderId, lineId, line.examId(), line.examVersionNo(),
                            line.productCode(), line.productName(),
                            line.optionCodes().toArray(String[]::new),
                            line.attemptsPerUnit(), toJson(line.benefits()), itemPos++);
                } else {
                    for (BundleExamSnapshot exam : line.bundleExams()) {
                        jdbc.update("""
                                INSERT INTO commerce.purchase_order_item
                                    (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name,
                                     option_codes, attempts_granted, benefits, position)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                                """,
                                Ids.newId(), orderId, lineId, exam.examId(), exam.examVersionNo(),
                                exam.examCode(), exam.examName(),
                                exam.optionCodes().toArray(String[]::new),
                                exam.attemptsGranted(), toJson(line.benefits()), itemPos++);
                    }
                }
            }
        });
        orderIds.add(orderId);
        return new StubOrder(orderId, orderCode);
    }

    public StubOrder insertCartOrder(
            LearnerAccount buyer,
            OrderState state,
            PaymentMethod paymentMethod,
            Instant paidAt,
            List<OrderLineSnapshot> lines,
            VoucherSnapshot voucher) {
        Instant now = Instant.now();
        Instant expiresAt = state == OrderState.PENDING_PAYMENT ? now.plusSeconds(900) : null;
        Instant fulfilledAt = state == OrderState.FULFILLED ? (paidAt != null ? paidAt : now) : null;
        return insertOrder(buyer, new OrderSnapshot(
                state, paymentMethod, lines, voucher, expiresAt, paidAt, fulfilledAt, now));
    }

    public StubOrder insertCartOrder(
            LearnerAccount buyer,
            OrderState state,
            PaymentMethod paymentMethod,
            Instant paidAt,
            List<OrderLineSnapshot> lines) {
        return insertCartOrder(buyer, state, paymentMethod, paidAt, lines, null);
    }

    public List<UUID> lineIdsOf(UUID orderId) {
        return lineIdsOf(jdbc, orderId);
    }

    public static List<UUID> lineIdsOf(JdbcTemplate jdbc, UUID orderId) {
        return jdbc.queryForList(
                "SELECT id FROM commerce.purchase_order_line WHERE order_id = ? ORDER BY position ASC",
                UUID.class, orderId);
    }

    public StubOrder insertStubOrder(
            LearnerAccount buyer,
            StoredTestProduct product,
            OrderState state,
            PaymentMethod paymentMethod,
            long amountDueVnd,
            Instant expiresAt,
            Instant paidAt) {
        if (amountDueVnd != product.listPriceVnd()) {
            throw new IllegalArgumentException(
                    "insertStubOrder requires amountDueVnd (" + amountDueVnd + ") == product.listPriceVnd ("
                            + product.listPriceVnd() + "); use insertOrder(buyer, OrderSnapshot) instead");
        }
        return insertOrder(buyer, new OrderSnapshot(
                state,
                paymentMethod,
                List.of(OrderLineSnapshot.exam(product)),
                null,
                expiresAt,
                paidAt,
                null,
                Instant.now()));
    }

    public StubOrder insertPaidOrder(LearnerAccount buyer, StoredTestProduct product, long amountVnd, Instant paidAt) {
        StubOrder order = insertStubOrder(buyer, product, OrderState.PAID, PaymentMethod.VNPAY, amountVnd, null, paidAt);
        insertStubPayment(order, 1, amountVnd, PaymentState.SUCCEEDED);
        return order;
    }

    public StubPayment insertStubPayment(StubOrder order, int attemptSeq, long amountVnd, PaymentState state) {
        UUID paymentId = Ids.newId();
        String txnRef = order.code() + String.format("%02d", attemptSeq);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                INSERT INTO commerce.payment
                    (id, order_id, attempt_seq, txn_ref, vnp_create_date, vnp_expire_date, amount_vnd, state,
                     is_duplicate, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, '20261121100000', '20261121101500', ?, ?, false, ?, ?, 0)
                """, paymentId, order.id(), attemptSeq, txnRef, amountVnd, state.name(), now, now);
        return new StubPayment(paymentId, txnRef);
    }

    public GrantOrderResult.Line grantOrder(EntitlementGrantService grantService, UUID orderId, String orderCode,
            UUID userId, UUID examId, int attempts) {
        List<UUID> lines = lineIdsOf(orderId);
        UUID orderLineId = lines.isEmpty() ? null : lines.getFirst();
        return grantService.grantForOrder(new GrantOrderCommand(
                orderId, orderCode, userId,
                List.of(new GrantLine(orderLineId, examId, 1, attempts, List.of(), Map.of("aiExplanation", true)))))
                .lines().getFirst();
    }

    public void trackOrderId(UUID orderId) {
        if (orderId != null && !orderIds.contains(orderId)) {
            orderIds.add(orderId);
        }
    }

    public void cleanup() {
        for (UUID userId : userIds) {
            deleteRefundChainForUser(jdbc, userId);
            jdbc.update("""
                    DELETE FROM commerce.payment_event
                    WHERE payment_id IN (
                        SELECT p.id FROM commerce.payment p
                        JOIN commerce.purchase_order o ON o.id = p.order_id
                        WHERE o.user_id = ?
                    )
                    """, userId);
            jdbc.update("""
                    DELETE FROM commerce.payment
                    WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)
                    """, userId);
            jdbc.update("""
                    DELETE FROM commerce.order_history
                    WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)
                    """, userId);
            jdbc.update("""
                    DELETE FROM commerce.purchase_order_item
                    WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)
                    """, userId);
            jdbc.update("DELETE FROM commerce.promotion_redemption WHERE user_id = ?", userId);
            jdbc.update("""
                    DELETE FROM commerce.entitlement_usage
                    WHERE grant_id IN (
                        SELECT g.id FROM commerce.entitlement_grant g
                        JOIN commerce.entitlement e ON e.id = g.entitlement_id
                        WHERE e.user_id = ?
                    )
                    """, userId);
            jdbc.update("""
                    DELETE FROM commerce.entitlement_grant
                    WHERE entitlement_id IN (SELECT id FROM commerce.entitlement WHERE user_id = ?)
                    """, userId);
            jdbc.update("DELETE FROM commerce.entitlement WHERE user_id = ?", userId);
            jdbc.update("UPDATE commerce.purchase_order SET replaced_by_order_id = NULL WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM commerce.purchase_order WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM classroom.class_member WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM shared.email_message WHERE user_id = ?", userId);
        }
        for (UUID orderId : orderIds) {
            deleteRefundChainForOrder(jdbc, orderId);
            jdbc.update("DELETE FROM commerce.payment_event WHERE payment_id IN (SELECT id FROM commerce.payment WHERE order_id = ?)", orderId);
            jdbc.update("DELETE FROM commerce.payment WHERE order_id = ?", orderId);
            jdbc.update("DELETE FROM commerce.order_history WHERE order_id = ?", orderId);
            jdbc.update("DELETE FROM commerce.purchase_order_item WHERE order_id = ?", orderId);
            jdbc.update("DELETE FROM commerce.promotion_redemption WHERE order_id = ?", orderId);
            jdbc.update("DELETE FROM commerce.entitlement_grant WHERE order_id = ?", orderId);
            jdbc.update("UPDATE commerce.purchase_order SET replaced_by_order_id = NULL WHERE id = ? OR replaced_by_order_id = ?", orderId, orderId);
            jdbc.update("DELETE FROM commerce.purchase_order WHERE id = ?", orderId);
        }
        for (String email : mailRecipients) {
            jdbc.update("DELETE FROM shared.email_message WHERE lower(to_email) = lower(?)", email);
        }
        for (UUID promoId : promotionIds) {
            jdbc.update("DELETE FROM commerce.promotion_redemption WHERE promotion_id = ?", promoId);
            jdbc.update("DELETE FROM commerce.promotion_audience WHERE promotion_id = ?", promoId);
            jdbc.update("DELETE FROM commerce.promotion_scope_item WHERE promotion_id = ?", promoId);
            jdbc.update("DELETE FROM commerce.promotion_change_log WHERE promotion_id = ?", promoId);
            jdbc.update("DELETE FROM commerce.promotion WHERE id = ?", promoId);
        }
        for (UUID examId : examIds) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        }
        for (UUID classId : classIds) {
            jdbc.update("DELETE FROM classroom.class_member WHERE class_id = ?", classId);
            jdbc.update("DELETE FROM classroom.class_room WHERE id = ?", classId);
        }
        for (UUID userId : userIds) {
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        orderIds.clear();
        promotionIds.clear();
        examIds.clear();
        classIds.clear();
        mailRecipients.clear();
        userIds.clear();
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize storefront fixture JSON", ex);
        }
    }

    public static void insertMinimalStubOrder(
            JdbcTemplate jdbc, UUID orderId, UUID userId, UUID examId, String orderCode) {
        insertMinimalStubOrder(jdbc, orderId, userId, examId, orderCode, OrderState.PAID);
    }

    public static void insertMinimalStubOrder(
            JdbcTemplate jdbc, UUID orderId, UUID userId, UUID examId, String orderCode, OrderState state) {
        String effectiveCode = (orderCode != null && !orderCode.isBlank())
                ? orderCode
                : "STUB-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
        UUID effectiveExamId = examId != null ? examId : UUID.randomUUID();
        UUID effectiveUserId = userId != null ? userId : UUID.randomUUID();
        String productCode = "STUB-" + effectiveExamId.toString().replace("-", "").substring(0, 10).toUpperCase();
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp paidTs = (state == OrderState.PAID || state == OrderState.FULFILLED || state == OrderState.REFUNDED)
                ? now
                : null;
        runInTx(jdbc, () -> {
            int inserted = jdbc.update("""
                    INSERT INTO commerce.purchase_order
                        (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                         option_codes, product_code, product_name, list_price_vnd, discount_applied, amount_due_vnd,
                         attempts_granted, benefits, payment_method, state, paid_at,
                         created_at, updated_at, version)
                    VALUES (?, ?, ?, 'stub.buyer', 'Stub Buyer', 'EXAM', ?, 1,
                            '{}'::text[], ?, 'Stub Exam', 100000, 'NONE', 100000,
                            1, '{}'::jsonb, 'VNPAY', ?, ?, ?, ?, 0)
                    ON CONFLICT (id) DO NOTHING
                    """,
                    orderId,
                    effectiveCode,
                    effectiveUserId,
                    effectiveExamId,
                    productCode,
                    state.name(),
                    paidTs,
                    now,
                    now);
            if (inserted > 0) {
                UUID lineId = Ids.newId();
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_line
                            (id, order_id, position, product_type, exam_id, exam_version_no,
                             product_code, product_name, option_codes, benefits, quantity, attempts_per_unit, created_at)
                        VALUES (?, ?, 1, 'EXAM', ?, 1, ?, 'Stub Exam', '{}'::text[], '{}'::jsonb, 1, 1, ?)
                        """, lineId, orderId, effectiveExamId, productCode, now);
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_unit
                            (id, line_id, order_id, ordinal, list_price_vnd, promotion_discount_vnd,
                             voucher_discount_vnd, amount_due_vnd)
                        VALUES (?, ?, ?, 1, 100000, 0, 0, 100000)
                        """, Ids.newId(), lineId, orderId);
            }
        });
    }

    public static void insertMinimalFreeStubOrder(
            JdbcTemplate jdbc, UUID orderId, UUID userId, UUID examId, String orderCode, UUID promotionId) {
        Objects.requireNonNull(promotionId, "promotionId is required for a FREE stub order");
        String effectiveCode = (orderCode != null && !orderCode.isBlank())
                ? orderCode
                : "FREE-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
        UUID effectiveExamId = examId != null ? examId : UUID.randomUUID();
        UUID effectiveUserId = userId != null ? userId : UUID.randomUUID();
        String productCode = "STUB-" + effectiveExamId.toString().replace("-", "").substring(0, 10).toUpperCase();
        Timestamp now = Timestamp.from(Instant.now());
        runInTx(jdbc, () -> {
            int inserted = jdbc.update("""
                    INSERT INTO commerce.purchase_order
                        (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                         option_codes, product_code, product_name, list_price_vnd, promotion_id, promotion_discount_vnd,
                         discount_applied, amount_due_vnd, attempts_granted, benefits, payment_method, state, paid_at,
                         created_at, updated_at, version)
                    VALUES (?, ?, ?, 'stub.buyer', 'Stub Buyer', 'EXAM', ?, 1,
                            '{}'::text[], ?, 'Stub Exam', 100000, ?, 100000,
                            'PROMOTION_ONLY', 0, 1, '{}'::jsonb, 'FREE', 'PAID', ?, ?, ?, 0)
                    ON CONFLICT (id) DO NOTHING
                    """,
                    orderId, effectiveCode, effectiveUserId, effectiveExamId, productCode, promotionId, now, now, now);
            if (inserted > 0) {
                UUID lineId = Ids.newId();
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_line
                            (id, order_id, position, product_type, exam_id, exam_version_no,
                             product_code, product_name, option_codes, benefits, quantity, attempts_per_unit, created_at)
                        VALUES (?, ?, 1, 'EXAM', ?, 1, ?, 'Stub Exam', '{}'::text[], '{}'::jsonb, 1, 1, ?)
                        """, lineId, orderId, effectiveExamId, productCode, now);
                jdbc.update("""
                        INSERT INTO commerce.purchase_order_unit
                            (id, line_id, order_id, ordinal, list_price_vnd, promotion_id, promotion_discount_vnd,
                             voucher_discount_vnd, amount_due_vnd)
                        VALUES (?, ?, ?, 1, 100000, ?, 100000, 0, 0)
                        """, Ids.newId(), lineId, orderId, promotionId);
            }
        });
    }

    public static UUID insertMinimalBundleStubOrder(
            JdbcTemplate jdbc, UUID orderId, UUID userId, UUID bundleId, String orderCode,
            List<BundleExamSnapshot> exams) {
        String effectiveCode = (orderCode != null && !orderCode.isBlank())
                ? orderCode
                : "STUB-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
        int attemptsPerUnit = (exams != null && !exams.isEmpty()) ? exams.getFirst().attemptsGranted() : 1;
        Timestamp now = Timestamp.from(Instant.now());
        UUID lineId = Ids.newId();
        runInTx(jdbc, () -> {
            jdbc.update("""
                    INSERT INTO commerce.purchase_order
                        (id, code, user_id, buyer_username, buyer_full_name, product_type, bundle_id,
                         option_codes, product_code, product_name, list_price_vnd, discount_applied, amount_due_vnd,
                         attempts_granted, benefits, payment_method, state, paid_at,
                         created_at, updated_at, version)
                    VALUES (?, ?, ?, 'stub.buyer', 'Stub Buyer', 'BUNDLE', ?,
                            '{}'::text[], ?, 'Stub Bundle', 100000, 'NONE', 100000,
                            ?, '{}'::jsonb, 'VNPAY', 'PAID', ?, ?, ?, 0)
                    """, orderId, effectiveCode, userId, bundleId, effectiveCode, attemptsPerUnit, now, now, now);
            jdbc.update("""
                    INSERT INTO commerce.purchase_order_line
                        (id, order_id, position, product_type, bundle_id, product_code, product_name,
                         option_codes, benefits, quantity, attempts_per_unit, created_at)
                    VALUES (?, ?, 1, 'BUNDLE', ?, ?, 'Stub Bundle', '{}'::text[], '{}'::jsonb, 1, ?, ?)
                    """, lineId, orderId, bundleId, effectiveCode, attemptsPerUnit, now);
            jdbc.update("""
                    INSERT INTO commerce.purchase_order_unit
                        (id, line_id, order_id, ordinal, list_price_vnd, promotion_discount_vnd,
                         voucher_discount_vnd, amount_due_vnd)
                    VALUES (?, ?, ?, 1, 100000, 0, 0, 100000)
                    """, Ids.newId(), lineId, orderId);
            if (exams != null) {
                for (int i = 0; i < exams.size(); i++) {
                    BundleExamSnapshot exam = exams.get(i);
                    jdbc.update("""
                            INSERT INTO commerce.purchase_order_item
                                (id, order_id, order_line_id, exam_id, exam_version_no, exam_code, exam_name,
                                 option_codes, attempts_granted, benefits, position)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, '{}'::jsonb, ?)
                            """,
                            Ids.newId(), orderId, lineId, exam.examId(), exam.examVersionNo(),
                            exam.examCode(), exam.examName(), exam.optionCodes().toArray(String[]::new),
                            exam.attemptsGranted(), i + 1);
                }
            }
        });
        return lineId;
    }

    private static void runInTx(JdbcTemplate jdbc, Runnable action) {
        runInTx(jdbc, null, action);
    }

    private static void runInTx(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, Runnable action) {
        if (transactionManager != null) {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> action.run());
            return;
        }
        DataSource dataSource = Objects.requireNonNull(jdbc.getDataSource(), "JdbcTemplate has no DataSource");
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            executeInsideActiveTransaction(dataSource, action);
            return;
        }
        new TransactionTemplate(new DataSourceTransactionManager(dataSource))
                .executeWithoutResult(status -> action.run());
    }

    private static void executeInsideActiveTransaction(DataSource dataSource, Runnable action) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            Savepoint savepoint = connection.getAutoCommit() ? null : connection.setSavepoint();
            try {
                action.run();
                if (savepoint != null) {
                    releaseSavepointQuietly(connection, savepoint);
                }
            } catch (Throwable ex) {
                if (savepoint != null) {
                    try {
                        connection.rollback(savepoint);
                    } catch (SQLException rollbackEx) {
                        ex.addSuppressed(rollbackEx);
                    }
                }
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Cannot participate in active transaction", ex);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private static void releaseSavepointQuietly(Connection connection, Savepoint savepoint) throws SQLException {
        try {
            connection.releaseSavepoint(savepoint);
        } catch (SQLFeatureNotSupportedException ignored) {
        }
    }

    public static void deleteStubOrder(JdbcTemplate jdbc, UUID orderId) {
        if (orderId == null) {
            return;
        }
        deleteRefundChainForOrder(jdbc, orderId);
        jdbc.update("DELETE FROM commerce.payment_event WHERE payment_id IN (SELECT id FROM commerce.payment WHERE order_id = ?)", orderId);
        jdbc.update("DELETE FROM commerce.payment WHERE order_id = ?", orderId);
        jdbc.update("DELETE FROM commerce.order_history WHERE order_id = ?", orderId);
        jdbc.update("DELETE FROM commerce.purchase_order_item WHERE order_id = ?", orderId);
        jdbc.update("DELETE FROM commerce.promotion_redemption WHERE order_id = ?", orderId);
        jdbc.update("DELETE FROM commerce.entitlement_usage WHERE grant_id IN (SELECT id FROM commerce.entitlement_grant WHERE order_id = ?)", orderId);
        jdbc.update("DELETE FROM commerce.entitlement_grant WHERE order_id = ?", orderId);
        jdbc.update("UPDATE commerce.purchase_order SET replaced_by_order_id = NULL WHERE id = ? OR replaced_by_order_id = ?", orderId, orderId);
        jdbc.update("DELETE FROM commerce.purchase_order WHERE id = ?", orderId);
    }

    public static void deleteStubOrdersForUser(JdbcTemplate jdbc, UUID userId) {
        if (userId == null) {
            return;
        }
        deleteRefundChainForUser(jdbc, userId);
        jdbc.update("""
                DELETE FROM commerce.payment_event
                WHERE payment_id IN (
                    SELECT p.id FROM commerce.payment p
                    JOIN commerce.purchase_order o ON o.id = p.order_id
                    WHERE o.user_id = ?
                )
                """, userId);
        jdbc.update("DELETE FROM commerce.payment WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)", userId);
        jdbc.update("DELETE FROM commerce.order_history WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)", userId);
        jdbc.update("DELETE FROM commerce.purchase_order_item WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)", userId);
        jdbc.update("DELETE FROM commerce.promotion_redemption WHERE user_id = ? OR order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)", userId, userId);
        jdbc.update("""
                DELETE FROM commerce.entitlement_usage
                WHERE grant_id IN (
                    SELECT g.id FROM commerce.entitlement_grant g
                    JOIN commerce.entitlement e ON e.id = g.entitlement_id
                    WHERE e.user_id = ?
                )
                OR grant_id IN (
                    SELECT g.id FROM commerce.entitlement_grant g
                    JOIN commerce.purchase_order o ON o.id = g.order_id
                    WHERE o.user_id = ?
                )
                """, userId, userId);
        jdbc.update("""
                DELETE FROM commerce.entitlement_grant
                WHERE entitlement_id IN (SELECT id FROM commerce.entitlement WHERE user_id = ?)
                   OR order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)
                """, userId, userId);
        jdbc.update("DELETE FROM commerce.entitlement WHERE user_id = ?", userId);
        jdbc.update("UPDATE commerce.purchase_order SET replaced_by_order_id = NULL WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM commerce.purchase_order WHERE user_id = ?", userId);
    }

    private static void deleteRefundChainForOrder(JdbcTemplate jdbc, UUID orderId) {
        jdbc.update("DELETE FROM commerce.refund_credit_verification WHERE order_id = ?", orderId);
        jdbc.update("""
                DELETE FROM commerce.verified_manual_settlement
                WHERE decision_id IN (
                    SELECT d.id FROM commerce.refund_decision d
                    JOIN commerce.payment p ON p.id = d.payment_id
                    WHERE p.order_id = ?
                )
                """, orderId);
        jdbc.update("DELETE FROM commerce.refund WHERE order_id = ?", orderId);
        jdbc.update("DELETE FROM commerce.order_line_return WHERE order_id = ?", orderId);
        jdbc.update("""
                DELETE FROM commerce.refund_decision_ticket
                WHERE decision_id IN (
                    SELECT d.id FROM commerce.refund_decision d
                    JOIN commerce.payment p ON p.id = d.payment_id
                    WHERE p.order_id = ?
                )
                """, orderId);
        jdbc.update("""
                DELETE FROM commerce.refund_decision
                WHERE payment_id IN (SELECT id FROM commerce.payment WHERE order_id = ?)
                """, orderId);
        jdbc.update("""
                DELETE FROM commerce.verified_refund_claim
                WHERE payment_id IN (SELECT id FROM commerce.payment WHERE order_id = ?)
                """, orderId);
        jdbc.update("""
                DELETE FROM commerce.refund_source_finding
                WHERE payment_id IN (SELECT id FROM commerce.payment WHERE order_id = ?)
                """, orderId);
    }

    private static void deleteRefundChainForUser(JdbcTemplate jdbc, UUID userId) {
        jdbc.update("""
                DELETE FROM commerce.refund_credit_verification
                WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)
                """, userId);
        jdbc.update("""
                DELETE FROM commerce.verified_manual_settlement
                WHERE decision_id IN (
                    SELECT d.id FROM commerce.refund_decision d
                    JOIN commerce.payment p ON p.id = d.payment_id
                    JOIN commerce.purchase_order o ON o.id = p.order_id
                    WHERE o.user_id = ?
                )
                """, userId);
        jdbc.update("""
                DELETE FROM commerce.refund
                WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)
                """, userId);
        jdbc.update("""
                DELETE FROM commerce.order_line_return
                WHERE order_id IN (SELECT id FROM commerce.purchase_order WHERE user_id = ?)
                """, userId);
        jdbc.update("""
                DELETE FROM commerce.refund_decision_ticket
                WHERE decision_id IN (
                    SELECT d.id FROM commerce.refund_decision d
                    JOIN commerce.payment p ON p.id = d.payment_id
                    JOIN commerce.purchase_order o ON o.id = p.order_id
                    WHERE o.user_id = ?
                )
                """, userId);
        jdbc.update("""
                DELETE FROM commerce.refund_decision
                WHERE payment_id IN (
                    SELECT p.id FROM commerce.payment p
                    JOIN commerce.purchase_order o ON o.id = p.order_id
                    WHERE o.user_id = ?
                )
                """, userId);
        jdbc.update("""
                DELETE FROM commerce.verified_refund_claim
                WHERE payment_id IN (
                    SELECT p.id FROM commerce.payment p
                    JOIN commerce.purchase_order o ON o.id = p.order_id
                    WHERE o.user_id = ?
                )
                """, userId);
        jdbc.update("""
                DELETE FROM commerce.refund_source_finding
                WHERE payment_id IN (
                    SELECT p.id FROM commerce.payment p
                    JOIN commerce.purchase_order o ON o.id = p.order_id
                    WHERE o.user_id = ?
                )
                """, userId);
    }

    public static String shortToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    public record LearnerAccount(UUID id, String username, String fullName, String email) {
    }

    public record StoredTestProduct(
            UUID examId,
            UUID examKindItemId,
            String code,
            String name,
            int versionNo,
            long listPriceVnd,
            int attemptsGranted) {
    }

    public record StubOrder(UUID id, String code) {
    }

    public record StubPayment(UUID id, String txnRef) {
    }

    public record BundleExamSnapshot(
            UUID examId,
            int examVersionNo,
            String examCode,
            String examName,
            List<String> optionCodes,
            int attemptsGranted) {

        public BundleExamSnapshot {
            optionCodes = optionCodes == null ? List.of() : List.copyOf(optionCodes);
        }

        public static BundleExamSnapshot from(StoredTestProduct product) {
            return new BundleExamSnapshot(
                    product.examId(), product.versionNo(), product.code(), product.name(),
                    List.of("OPT-A"), product.attemptsGranted());
        }
    }

    public record OrderUnitSnapshot(
            long listPriceVnd,
            UUID promotionId,
            long promotionDiscountVnd,
            long voucherDiscountVnd) {

        public long amountDueVnd() {
            return listPriceVnd - promotionDiscountVnd - voucherDiscountVnd;
        }

        public static OrderUnitSnapshot fullPrice(long listPriceVnd) {
            return new OrderUnitSnapshot(listPriceVnd, null, 0L, 0L);
        }
    }

    public record OrderLineSnapshot(
            ProductType productType,
            UUID examId,
            Integer examVersionNo,
            UUID bundleId,
            Integer bundleVersionNo,
            String productCode,
            String productName,
            List<String> optionCodes,
            Map<String, Object> benefits,
            int quantity,
            int attemptsPerUnit,
            List<OrderUnitSnapshot> units,
            List<BundleExamSnapshot> bundleExams) {

        public OrderLineSnapshot {
            optionCodes = optionCodes == null ? List.of() : List.copyOf(optionCodes);
            benefits = benefits == null ? Map.of() : Map.copyOf(benefits);
            units = units == null ? List.of() : List.copyOf(units);
            bundleExams = bundleExams == null ? List.of() : List.copyOf(bundleExams);
        }

        public static OrderLineSnapshot exam(StoredTestProduct product) {
            return exam(product, 1, product.attemptsGranted(), null, 0L, 0L,
                    List.of("OPT-A"), Map.of("aiExplanation", true));
        }

        public static OrderLineSnapshot exam(
                StoredTestProduct product,
                int quantity,
                int attemptsPerUnit,
                UUID promotionId,
                long promoDiscountPerUnit,
                long voucherDiscountPerUnit,
                List<String> optionCodes,
                Map<String, Object> benefits) {
            List<OrderUnitSnapshot> unitList = new ArrayList<>(quantity);
            for (int i = 0; i < quantity; i++) {
                unitList.add(new OrderUnitSnapshot(
                        product.listPriceVnd(), promotionId, promoDiscountPerUnit, voucherDiscountPerUnit));
            }
            return new OrderLineSnapshot(
                    ProductType.EXAM, product.examId(), product.versionNo(), null, null,
                    product.code(), product.name(), optionCodes, benefits,
                    quantity, attemptsPerUnit, unitList, List.of());
        }

        public static OrderLineSnapshot examUnits(
                StoredTestProduct product,
                int attemptsPerUnit,
                List<OrderUnitSnapshot> units,
                List<String> optionCodes,
                Map<String, Object> benefits) {
            return new OrderLineSnapshot(
                    ProductType.EXAM, product.examId(), product.versionNo(), null, null,
                    product.code(), product.name(), optionCodes, benefits,
                    units.size(), attemptsPerUnit, units, List.of());
        }

        public static OrderLineSnapshot bundle(
                UUID bundleId,
                Integer bundleVersionNo,
                String code,
                String name,
                int quantity,
                int attemptsPerUnit,
                List<OrderUnitSnapshot> units,
                List<BundleExamSnapshot> bundleExams,
                Map<String, Object> benefits) {
            return new OrderLineSnapshot(
                    ProductType.BUNDLE, null, null, bundleId, bundleVersionNo,
                    code, name, List.of(), benefits,
                    quantity, attemptsPerUnit, units, bundleExams);
        }
    }

    public record VoucherSnapshot(UUID id, String code, long discountVnd) {
    }

    public record OrderSnapshot(
            OrderState state,
            PaymentMethod paymentMethod,
            List<OrderLineSnapshot> lines,
            VoucherSnapshot voucher,
            Instant expiresAt,
            Instant paidAt,
            Instant fulfilledAt,
            Instant createdAt) {

        public static OrderSnapshot freeByVoucher(
                StoredTestProduct product, Promotion voucher, OrderState state, Instant paidAt) {
            return new OrderSnapshot(
                    state,
                    PaymentMethod.FREE,
                    List.of(OrderLineSnapshot.exam(
                            product, 1, product.attemptsGranted(), null, 0L, product.listPriceVnd(),
                            List.of("OPT-A"), Map.of("aiExplanation", true))),
                    new VoucherSnapshot(voucher.getId(), voucher.getCode(), product.listPriceVnd()),
                    null,
                    paidAt,
                    state == OrderState.FULFILLED ? paidAt : null,
                    Instant.now());
        }

        public static OrderSnapshot freeByPromotion(
                StoredTestProduct product, Promotion promotion, OrderState state, Instant paidAt) {
            return new OrderSnapshot(
                    state,
                    PaymentMethod.FREE,
                    List.of(OrderLineSnapshot.exam(
                            product, 1, product.attemptsGranted(), promotion.getId(), product.listPriceVnd(), 0L,
                            List.of("OPT-A"), Map.of("aiExplanation", true))),
                    null,
                    null,
                    paidAt,
                    state == OrderState.FULFILLED ? paidAt : null,
                    Instant.now());
        }
    }
}
