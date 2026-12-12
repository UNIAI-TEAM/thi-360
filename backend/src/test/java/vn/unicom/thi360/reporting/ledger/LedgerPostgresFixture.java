package vn.unicom.thi360.reporting.ledger;


import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.unicom.thi360.ApplicationFlyway;
import vn.unicom.thi360.commerce.ledgerfeed.JdbcCommerceLedgerFeed;
import vn.unicom.thi360.commerce.spi.CashMovementDisplaySource.Binding;

@Testcontainers
abstract class LedgerPostgresFixture {
    @Container
    static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine");
    protected static final Instant T = Instant.parse("2026-12-01T16:59:00Z");
    protected static final LocalDate DAY = LocalDate.parse("2026-12-01");
    protected DriverManagerDataSource source;
    protected JdbcTemplate db;
    protected LedgerSourceReader reader;

    /** Stand-in for the producer SPI in isolated ledger tests: identities only, neither code evidenced. */
    protected Map<UUID, Binding> unidentifiedCodes(Set<UUID> ids) {
        var result = new HashMap<UUID, Binding>();
        new NamedParameterJdbcTemplate(db).query("""
                SELECT id, order_id, payment_id, refund_id FROM commerce.money_transition WHERE id IN (:ids)
                """, Map.of("ids", ids), rs -> {
                    var id = rs.getObject("id", UUID.class);
                    result.put(id, new Binding(id, rs.getObject("order_id", UUID.class),
                            rs.getObject("payment_id", UUID.class), rs.getObject("refund_id", UUID.class), null, null));
                });
        return result;
    }

    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword()).defaultSchema("shared")
                .schemas(ApplicationFlyway.schemas())
                .placeholders(Map.of("auditAppRole", DB.getUsername())).load().migrate();
    }

    @BeforeEach
    void isolatedCopyOfMigratedSchema() {
        String name = "ledger_" + UUID.randomUUID().toString().replace("-", "");
        String prefix = "jdbc:postgresql://" + DB.getHost() + ":" + DB.getMappedPort(5432) + "/";
        new JdbcTemplate(new DriverManagerDataSource(prefix + "postgres", DB.getUsername(), DB.getPassword()))
                .execute("CREATE DATABASE " + name + " TEMPLATE " + DB.getDatabaseName());
        source = new DriverManagerDataSource(prefix + name, DB.getUsername(), DB.getPassword());
        db = new JdbcTemplate(source);
        reader = new LedgerSourceReader(new JdbcCommerceLedgerFeed(db));
    }

    protected UUID order(boolean free) {
        return order(free, null);
    }
    protected UUID order(boolean free, String creationChannel) {
        return insertOrderSnapshot(UUID.randomUUID(), free, creationChannel, null, List.of(), null, 0L);
    }

    protected UUID bundleOrder(UUID buyerId, UUID bundleId, List<UUID> childExamIds) {
        return insertOrderSnapshot(buyerId, false, null, bundleId, childExamIds, null, 0L);
    }

    protected UUID voucherOrder(UUID buyerId, UUID voucherId, long voucherDiscountVnd) {
        return insertOrderSnapshot(buyerId, false, null, null, List.of(), voucherId, voucherDiscountVnd);
    }

    protected record CartUnitSpec(long listPriceVnd, UUID promotionId, long promotionDiscountVnd, long voucherDiscountVnd) {
        long amountDueVnd() { return listPriceVnd - promotionDiscountVnd - voucherDiscountVnd; }
    }

    protected record CartLineSpec(String productType, UUID productId, String productCode, String productName,
            int attemptsPerUnit, List<CartUnitSpec> units) {
        long lineTotalVnd() { return units.stream().mapToLong(CartUnitSpec::amountDueVnd).sum(); }
    }

    protected record CartOrderCreated(UUID orderId, List<UUID> lineIds, Map<UUID, List<UUID>> unitIdsByLine) {}

    protected CartOrderCreated cartOrder(UUID buyerId, boolean free, String creationChannel, UUID voucherId,
            List<CartLineSpec> lines) {
        UUID orderId = UUID.randomUUID();
        long promoSum = lines.stream().flatMap(l -> l.units().stream()).mapToLong(CartUnitSpec::promotionDiscountVnd).sum();
        long voucherSum = lines.stream().flatMap(l -> l.units().stream()).mapToLong(CartUnitSpec::voucherDiscountVnd).sum();
        long amountDue = lines.stream().flatMap(l -> l.units().stream()).mapToLong(CartUnitSpec::amountDueVnd).sum();
        String discountApplied = promoSum > 0 && voucherSum > 0 ? "COMBINED"
                : promoSum > 0 ? "PROMOTION_ONLY" : voucherSum > 0 ? "VOUCHER_ONLY" : "NONE";
        var lineIds = new java.util.ArrayList<UUID>();
        var unitIdsByLine = new HashMap<UUID, List<UUID>>();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            for (var l : lines) {
                if ("BUNDLE".equals(l.productType())) {
                    db.update("""
                            INSERT INTO commerce.bundle(id,code,code_normalized,name,exam_kind_item_id,created_at,updated_at)
                            VALUES (?,?,?,?,?,now(),now()) ON CONFLICT (id) DO NOTHING
                            """, l.productId(), l.productCode(), l.productCode().toLowerCase(), l.productName(), UUID.randomUUID());
                }
            }
            db.update("""
                    INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,
                        voucher_id,voucher_discount_vnd,discount_applied,amount_due_vnd,
                        payment_method,state,paid_at,created_at,updated_at,creation_channel)
                    VALUES (?,?,?,'ledger','Ledger',?,?,?,?,?,?,?,?,?,?)
                    """,
                    orderId, orderId.toString(), buyerId, voucherId, voucherSum,
                    discountApplied, amountDue,
                    free ? "FREE" : "VNPAY", free ? "PAID" : "PENDING_PAYMENT",
                    free ? Timestamp.from(T) : null,
                    Timestamp.from(T.minusSeconds(1)), Timestamp.from(T), creationChannel);
            for (int i = 0; i < lines.size(); i++) {
                var l = lines.get(i);
                UUID lineId = UUID.randomUUID();
                lineIds.add(lineId);
                UUID examId = "EXAM".equals(l.productType()) ? l.productId() : null;
                Integer examVer = "EXAM".equals(l.productType()) ? 1 : null;
                UUID bundleId = "BUNDLE".equals(l.productType()) ? l.productId() : null;
                db.update("""
                        INSERT INTO commerce.purchase_order_line(
                            id,order_id,position,product_type,exam_id,exam_version_no,bundle_id,
                            product_code,product_name,option_codes,benefits,quantity,attempts_per_unit,created_at)
                        VALUES (?,?,?,?,?,?,?,?,?,'{}'::text[],'{}'::jsonb,?,?,?)
                        """, lineId, orderId, i + 1, l.productType(), examId, examVer, bundleId,
                        l.productCode(), l.productName(), l.units().size(), l.attemptsPerUnit(),
                        Timestamp.from(T.minusSeconds(1)));
                var unitIds = new java.util.ArrayList<UUID>();
                for (int u = 0; u < l.units().size(); u++) {
                    var spec = l.units().get(u);
                    UUID unitId = UUID.randomUUID();
                    unitIds.add(unitId);
                    db.update("""
                            INSERT INTO commerce.purchase_order_unit(
                                id,line_id,order_id,ordinal,list_price_vnd,promotion_id,promotion_discount_vnd,
                                voucher_discount_vnd,amount_due_vnd)
                            VALUES (?,?,?,?,?,?,?,?,?)
                            """, unitId, lineId, orderId, u + 1, spec.listPriceVnd(), spec.promotionId(),
                            spec.promotionDiscountVnd(), spec.voucherDiscountVnd(), spec.amountDueVnd());
                }
                unitIdsByLine.put(lineId, List.copyOf(unitIds));
            }
        });
        return new CartOrderCreated(orderId, List.copyOf(lineIds), Map.copyOf(unitIdsByLine));
    }

    protected UUID allocateUnitRefund(UUID unitId, UUID refundId, long amountVnd, UUID correctsId, Instant at) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO commerce.unit_refund_allocation(id,unit_id,refund_id,amount_vnd,corrects_id,created_at)
                VALUES (?,?,?,?,?,?)
                """, id, unitId, refundId, amountVnd, correctsId, Timestamp.from(at));
        return id;
    }

    protected UUID insertLineReturn(UUID orderId, UUID lineId, List<Integer> ordinals, long amountVnd,
            String state, Instant at) {
        UUID returnId = UUID.randomUUID();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            db.update("""
                    INSERT INTO commerce.order_line_return(id,order_id,line_id,units,amount_vnd,state,reason,
                        created_by,created_at,idempotency_key)
                    VALUES (?,?,?,?,?,?,'fixture',?,?,?)
                    """, returnId, orderId, lineId, ordinals.size(), amountVnd, state,
                    UUID.randomUUID(), Timestamp.from(at), returnId.toString());
            for (int ordinal : ordinals) {
                db.update("""
                        INSERT INTO commerce.order_line_return_unit(return_id,line_id,ordinal)
                        VALUES (?,?,?)
                        """, returnId, lineId, ordinal);
            }
        });
        return returnId;
    }

    private UUID insertOrderSnapshot(
            UUID buyerId,
            boolean free,
            String creationChannel,
            UUID bundleId,
            List<UUID> childExamIds,
            UUID voucherId,
            long voucherDiscountVnd) {
        UUID id = UUID.randomUUID();
        UUID examId = bundleId == null ? UUID.randomUUID() : null;
        Integer examVersionNo = bundleId == null ? 1 : null;
        String productType = bundleId == null ? "EXAM" : "BUNDLE";
        long listPrice = 120000L;
        long promoDiscount = free ? listPrice : 0L;
        long voucherDiscount = free ? 0L : voucherDiscountVnd;
        long amountDue = listPrice - promoDiscount - voucherDiscount;
        String discountApplied = promoDiscount > 0 ? "PROMOTION_ONLY"
                : (voucherDiscount > 0 ? "VOUCHER_ONLY" : "NONE");
        boolean hasHeaderProductCols = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema='commerce' AND table_name='purchase_order' AND column_name='product_type'
                )
                """, Boolean.class));
        boolean hasResultView = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema='commerce' AND table_name='purchase_order' AND column_name='result_view'
                )
                """, Boolean.class));
        boolean hasLines = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema='commerce' AND table_name='purchase_order_line'
                )
                """, Boolean.class));
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            UUID promotionId = null;
            if (free) {
                promotionId = UUID.randomUUID();
                db.update("""
                        INSERT INTO commerce.promotion(id,kind,name,discount_type,discount_value,
                            starts_at,ends_at,scope,status,created_at,updated_at)
                        VALUES (?,'AUTO','Ledger Free 100%','PERCENT',100,now()-interval '1 day',now()+interval '1 day',
                            'ALL','ACTIVE',now(),now())
                        """, promotionId);
            }
            if (!hasHeaderProductCols) {
                db.update("""
                        INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,
                            voucher_id,voucher_discount_vnd,discount_applied,amount_due_vnd,
                            payment_method,state,paid_at,created_at,updated_at,creation_channel)
                        VALUES (?,?,?,'ledger','Ledger',?,?,?,?,?,?,?,?,?,?)
                        """,
                        id, id.toString(), buyerId, voucherId, voucherDiscount, discountApplied, amountDue,
                        free ? "FREE" : "VNPAY", free ? "PAID" : "PENDING_PAYMENT",
                        free ? Timestamp.from(T) : null,
                        Timestamp.from(T.minusSeconds(1)), Timestamp.from(T), creationChannel);
            } else {
                db.update(hasResultView
                        ? """
                        INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,product_type,
                            exam_id,exam_version_no,bundle_id,product_code,product_name,list_price_vnd,
                            promotion_id,promotion_discount_vnd,voucher_id,voucher_discount_vnd,discount_applied,amount_due_vnd,
                            attempts_granted,result_view,payment_method,state,paid_at,created_at,updated_at,creation_channel)
                        VALUES (?,?,?,'ledger','Ledger',?,?,?,?,?,'Example',?,?,?,?,?,?,?,1,
                            'FULL_SOLUTION',?,?,?,?,?,?)
                        """
                        : """
                        INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,product_type,
                            exam_id,exam_version_no,bundle_id,product_code,product_name,list_price_vnd,
                            promotion_id,promotion_discount_vnd,voucher_id,voucher_discount_vnd,discount_applied,amount_due_vnd,
                            attempts_granted,payment_method,state,paid_at,created_at,updated_at,creation_channel)
                        VALUES (?,?,?,'ledger','Ledger',?,?,?,?,?,'Example',?,?,?,?,?,?,?,1,
                            ?,?,?,?,?,?)
                        """,
                        id, id.toString(), buyerId, productType, examId, examVersionNo, bundleId, id.toString(),
                        listPrice, promotionId, promoDiscount, voucherId, voucherDiscount, discountApplied, amountDue,
                        free ? "FREE" : "VNPAY", free ? "PAID" : "PENDING_PAYMENT",
                        free ? Timestamp.from(T) : null,
                        Timestamp.from(T.minusSeconds(1)), Timestamp.from(T), creationChannel);
            }
            if (hasLines) {
                UUID lineId = UUID.randomUUID();
                db.update("""
                        INSERT INTO commerce.purchase_order_line(
                            id,order_id,position,product_type,exam_id,exam_version_no,bundle_id,
                            product_code,product_name,option_codes,benefits,quantity,attempts_per_unit,created_at)
                        VALUES (?,?,1,?,?,?,?,?,'Example','{}'::text[],'{}'::jsonb,1,1,?)
                        """, lineId, id, productType, examId, examVersionNo, bundleId, id.toString(),
                        Timestamp.from(T.minusSeconds(1)));
                db.update("""
                        INSERT INTO commerce.purchase_order_unit(
                            id,line_id,order_id,ordinal,list_price_vnd,promotion_id,promotion_discount_vnd,
                            voucher_discount_vnd,amount_due_vnd)
                        VALUES (?,?,?,1,?,?,?,?,?)
                        """, UUID.randomUUID(), lineId, id, listPrice, promotionId, promoDiscount, voucherDiscount, amountDue);
                for (int i = 0; i < childExamIds.size(); i++) {
                    UUID child = childExamIds.get(i);
                    db.update("""
                            INSERT INTO commerce.purchase_order_item(
                                id,order_id,order_line_id,exam_id,exam_version_no,exam_code,exam_name,attempts_granted,position)
                            VALUES (?,?,?,?,1,?,'Same name',1,?)
                            """, UUID.randomUUID(), id, lineId, child, child.toString(), i + 1);
                }
            }
        });
        return id;
    }
    protected void history(UUID order, String from, String to, String reason, Instant at) {
        db.update("INSERT INTO commerce.order_history(id,order_id,from_state,to_state,actor,reason,at) VALUES (?,?,?,?,'test',?,?)",
                UUID.randomUUID(), order, from, to, reason, Timestamp.from(at));
    }
    protected UUID attempt(JdbcTemplate jdbc, UUID order, int n, String state, boolean excess) {
        return attempt(jdbc, order, n, 120000L, state, excess);
    }

    protected UUID attempt(JdbcTemplate jdbc, UUID order, int n, long amountVnd, String state, boolean excess) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.payment(id,order_id,attempt_seq,txn_ref,vnp_create_date,vnp_expire_date,
                    amount_vnd,state,is_duplicate,created_at,updated_at)
                VALUES (?,?,?,?,'20261201165900','20261201171500',?,?,?,?,?)
                """, id, order, n, id.toString(), amountVnd, state, excess, Timestamp.from(T), Timestamp.from(T));
        return id;
    }
    protected void classify(UUID id, boolean excess, String decision) {
        db.update("UPDATE commerce.payment SET state='SUCCEEDED',is_duplicate=?,late_success_review=?,updated_at=? WHERE id=?",
                excess, decision, Timestamp.from(T.plusSeconds(60)), id);
    }
    protected UUID refund(UUID order, UUID payment, String state, Instant finished) {
        return refund(order, payment, state, finished, 50000, null);
    }
    protected UUID refund(UUID order, UUID payment, String state, Instant finished, long vnd, UUID decision) {
        UUID id = UUID.randomUUID();
        boolean hasVerifiedSystemError = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema='commerce' AND table_name='refund' AND column_name='verified_system_error'
                )
                """, Boolean.class));
        db.update(hasVerifiedSystemError
                ? """
                INSERT INTO commerce.refund(id,vnp_request_id,payment_id,order_id,amount_vnd,kind,state,reason,
                    verified_system_error,requested_by,requested_at,finished_at,idempotency_key,created_at,updated_at,decision_id)
                VALUES (?,?,?,?,?,'API',?,'example',true,'test',?,?,?,?,?,?)
                """
                : """
                INSERT INTO commerce.refund(id,vnp_request_id,payment_id,order_id,amount_vnd,kind,state,reason,
                    requested_by,requested_at,finished_at,idempotency_key,created_at,updated_at,decision_id)
                VALUES (?,?,?,?,?,'API',?,'example','test',?,?,?,?,?,?)
                """, id, id.toString().replace("-", ""), payment, order, vnd, state, Timestamp.from(T),
                finished == null ? null : Timestamp.from(finished), id.toString(), Timestamp.from(T), Timestamp.from(T), decision);
        return id;
    }
    protected void reject09(UUID id) {
        db.update("UPDATE commerce.refund SET state='FAILED',vnp_transaction_status='09',updated_at=?,finished_at=? WHERE id=?",
                Timestamp.from(T.plusSeconds(86460)), Timestamp.from(T.plusSeconds(86460)), id);
    }
}
