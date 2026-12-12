package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.unicom.thi360.ApplicationFlyway;
import vn.unicom.thi360.ai.spi.AiReportSource;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.ExportGrant;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.reporting.export.ReportExportController;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;
import vn.unicom.thi360.reporting.query.ReportSnapshotExpiredAdvice;
import vn.unicom.thi360.shared.api.GlobalExceptionHandler;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.support.spi.SupportReportSource;
import vn.unicom.thi360.support.workflow.spi.TicketDetailDisclosure;

@Testcontainers
class CashLineAllocationMigrationIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant T = Instant.parse("2026-12-01T16:59:00Z");
    private static final Instant D2 = T.plusSeconds(60);
    private static final Instant D3 = T.plusSeconds(86460);
    private static final LocalDate DAY = LocalDate.parse("2026-12-01");
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final List<String> PRE_MIGRATION_TOTALS_HEADERS = List.of(
            "people", "paidOrders", "primary", "excess", "gross", "voucherDiscount", "refund", "net");
    private static final List<String> POST_MIGRATION_TOTALS_HEADERS = List.of(
            "people", "paidOrders", "quantity", "primary", "excess", "gross", "voucherDiscount", "refund", "net");
    private static final List<String> CASH_SOURCE_HEADERS = List.of(
            "paymentAmountVnd", "refundAmountVnd", "reversalAmountVnd");
    private static final List<String> PRE_MIGRATION_SUMMARY_KEYS = List.of(
            "people", "paidOrders", "freeOrders", "pendingOrders",
            "primary", "excess", "gross", "voucherDiscount", "refund", "net");

    private record IsolatedDb(DriverManagerDataSource dataSource, JdbcTemplate db,
            org.flywaydb.core.api.configuration.FluentConfiguration flyway) {}

    private record PreMigrationBaseline(
            boolean observed,
            Map<String, Long> summaryMetrics,
            List<List<String>> totalsCsvRows,
            List<List<String>> cashSourceCsvRows) {}

    private IsolatedDb createPreMigrationDatabase() throws Exception {
        String name = "alloc_mig_" + UUID.randomUUID().toString().replace("-", "");
        String prefix = "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/";
        try (var conn = DriverManager.getConnection(prefix + "postgres", PG.getUsername(), PG.getPassword());
             var st = conn.createStatement()) {
            st.execute("CREATE DATABASE " + name + " TEMPLATE template0");
        }
        String url = prefix + name;
        var fly = Flyway.configure().dataSource(url, PG.getUsername(), PG.getPassword())
                .defaultSchema("shared")
                .schemas(ApplicationFlyway.schemas())
                .placeholders(Map.of("auditAppRole", PG.getUsername()));
        fly.target("202612111800").load().migrate();
        var ds = new DriverManagerDataSource(url, PG.getUsername(), PG.getPassword());
        return new IsolatedDb(ds, new JdbcTemplate(ds), fly);
    }

    @Test
    void legacySingleLineExcessPreserved() throws Exception {
        var iso = createPreMigrationDatabase();
        var db = iso.db();

        UUID buyer = UUID.randomUUID();
        UUID examA = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        UUID primaryPay = UUID.randomUUID();
        UUID excessPay = UUID.randomUUID();
        UUID historyId = UUID.randomUUID();
        UUID trPrimary = UUID.randomUUID();
        UUID trExcess = UUID.randomUUID();

        new TransactionTemplate(new DataSourceTransactionManager(iso.dataSource())).executeWithoutResult(status -> {
            db.update("""
                    INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,product_type,
                        exam_id,exam_version_no,product_code,product_name,list_price_vnd,promotion_discount_vnd,
                        voucher_discount_vnd,discount_applied,amount_due_vnd,attempts_granted,payment_method,state,
                        paid_at,created_at,updated_at,creation_channel)
                    VALUES (?,'ORD-LEGACY-1',?,'legacy','Legacy User','EXAM',?,1,'EX-A','Exam A',100000,0,0,'NONE',
                        100000,1,'VNPAY','PAID',?,?,?,'WEB')
                    """, orderId, buyer, examA, Timestamp.from(T), Timestamp.from(T.minusSeconds(10)), Timestamp.from(T));
            db.update("""
                    INSERT INTO commerce.purchase_order_line(id,order_id,position,product_type,exam_id,exam_version_no,
                        product_code,product_name,option_codes,benefits,quantity,attempts_per_unit,created_at)
                    VALUES (?,?,1,'EXAM',?,1,'EX-A','Exam A','{}'::text[],'{}'::jsonb,1,1,?)
                    """, lineId, orderId, examA, Timestamp.from(T.minusSeconds(10)));
            db.update("""
                    INSERT INTO commerce.purchase_order_unit(id,line_id,order_id,ordinal,list_price_vnd,
                        promotion_discount_vnd,voucher_discount_vnd,amount_due_vnd)
                    VALUES (?,?,?,1,100000,0,0,100000)
                    """, UUID.randomUUID(), lineId, orderId);
        });

        db.update("""
                INSERT INTO reporting.cash_order_history(history_id,observed,order_id,buyer_id,product_type,product_id,
                    voucher_discount_vnd,channel,bucket,created_at,effective_at,paid_at)
                VALUES (?,1,?,?,'EXAM',?,0,'WEB','OTHER',?,?,?)
                """, historyId, orderId, buyer, examA,
                Timestamp.from(T.minusSeconds(10)), Timestamp.from(T), Timestamp.from(T));
        db.update("""
                INSERT INTO reporting.cash_movement(transition_id,observed,order_id,payment_id,kind,excess,amount_vnd,confirmed_at)
                VALUES (?,2,?,?,'PRIMARY',false,100000,?),
                       (?,3,?,?,'EXCESS',true,100000,?)
                """, trPrimary, orderId, primaryPay, Timestamp.from(T),
                trExcess, orderId, excessPay, Timestamp.from(D2));
        db.update("UPDATE reporting.cash_checkpoint SET watermark=3, synced_at=? WHERE singleton",
                Timestamp.from(D3));

        var upgrade = iso.flyway().target("202612120200").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        upgrade.validate();

        assertEquals(1, db.queryForObject("SELECT count(*) FROM reporting.cash_order_line WHERE history_id=?", Integer.class, historyId));
        assertEquals(2, db.queryForObject("SELECT count(*) FROM reporting.cash_line_allocation WHERE line_id=?", Integer.class, lineId));

        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("UPDATE reporting.cash_line_allocation SET amount_vnd=1 WHERE transition_id=?", trExcess));
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("DELETE FROM reporting.cash_order_line WHERE history_id=?", historyId));

        var ledger = new JdbcCashLedger(db);
        var cut = new Cut(D3, 3L);
        var filteredA = ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, examA), null));
        assertEquals(100_000L, filteredA.totals().primary());
        assertEquals(100_000L, filteredA.totals().excess());
        assertEquals(200_000L, filteredA.totals().gross());
        assertEquals(1L, filteredA.quantity());
    }

    @Test
    void reportsUnchanged() throws Exception {
        var iso = createPreMigrationDatabase();
        var db = iso.db();

        UUID examA = UUID.randomUUID();
        UUID bundleB = UUID.randomUUID();
        UUID childExam = UUID.randomUUID();
        UUID examC = UUID.randomUUID();
        UUID voucherId = UUID.randomUUID();

        UUID buyer1 = UUID.randomUUID(), buyer2 = UUID.randomUUID(), buyer3 = UUID.randomUUID();
        UUID orderRev = UUID.randomUUID(), orderExcess = UUID.randomUUID(), orderBundle = UUID.randomUUID(),
                orderFree = UUID.randomUUID(), orderPending = UUID.randomUUID();
        UUID payRev = UUID.randomUUID(), payExcessMain = UUID.randomUUID(), payExcessDup = UUID.randomUUID(),
                payBundle = UUID.randomUUID();
        UUID refRev = UUID.randomUUID(), refExcess = UUID.randomUUID();
        UUID trRevMain = UUID.randomUUID(), trRevRef = UUID.randomUUID(), trRev09 = UUID.randomUUID();
        UUID trExMain = UUID.randomUUID(), trExDup = UUID.randomUUID(), trExRef = UUID.randomUUID();
        UUID trBundleMain = UUID.randomUUID();

        long obs = 0;
        db.update("""
                INSERT INTO reporting.cash_order_history(history_id,observed,order_id,buyer_id,product_type,product_id,
                    voucher_id,voucher_discount_vnd,channel,bucket,created_at,effective_at,paid_at,free_confirmed_at)
                VALUES (?,?,?,?, 'EXAM', ?, NULL, 0, 'WEB', 'OTHER', ?, ?, ?, NULL),
                       (?,?,?,?, 'EXAM', ?, NULL, 0, 'WEB', 'OTHER', ?, ?, ?, NULL),
                       (?,?,?,?, 'BUNDLE', ?, ?, 40000, 'APP', 'OTHER', ?, ?, ?, NULL),
                       (?,?,?,?, 'EXAM', ?, ?, 50000, 'WEB', 'FREE', ?, ?, NULL, ?),
                       (?,?,?,?, 'EXAM', ?, NULL, 0, 'WEB', 'PENDING', ?, ?, NULL, NULL)
                """,
                UUID.randomUUID(), ++obs, orderRev, buyer1, examA, Timestamp.from(T.minusSeconds(10)), Timestamp.from(T), Timestamp.from(T),
                UUID.randomUUID(), ++obs, orderExcess, buyer2, examA, Timestamp.from(T.minusSeconds(10)), Timestamp.from(T), Timestamp.from(T),
                UUID.randomUUID(), ++obs, orderBundle, buyer1, bundleB, voucherId, Timestamp.from(T.minusSeconds(10)), Timestamp.from(D2), Timestamp.from(D2),
                UUID.randomUUID(), ++obs, orderFree, buyer3, examC, voucherId, Timestamp.from(T.minusSeconds(10)), Timestamp.from(T), Timestamp.from(T),
                UUID.randomUUID(), ++obs, orderPending, buyer3, examA, Timestamp.from(T), Timestamp.from(T));

        db.update("""
                INSERT INTO reporting.cash_movement(transition_id,observed,order_id,payment_id,refund_id,corrects_id,
                    kind,excess,amount_vnd,confirmed_at)
                VALUES (?,?,?, ?, NULL, NULL, 'PRIMARY', false, 120000, ?),
                       (?,?,?, ?, ?, NULL, 'REFUND_PRIMARY', false, 50000, ?),
                       (?,?,?, ?, ?, ?, 'REVERSAL', false, 50000, ?),
                       (?,?,?, ?, NULL, NULL, 'PRIMARY', false, 100000, ?),
                       (?,?,?, ?, NULL, NULL, 'EXCESS', true, 100000, ?),
                       (?,?,?, ?, ?, NULL, 'REFUND_EXCESS', true, 100000, ?),
                       (?,?,?, ?, NULL, NULL, 'PRIMARY', false, 260000, ?)
                """,
                trRevMain, ++obs, orderRev, payRev, Timestamp.from(T),
                trRevRef, ++obs, orderRev, payRev, refRev, Timestamp.from(D2),
                trRev09, ++obs, orderRev, payRev, refRev, trRevRef, Timestamp.from(D3),
                trExMain, ++obs, orderExcess, payExcessMain, Timestamp.from(T),
                trExDup, ++obs, orderExcess, payExcessDup, Timestamp.from(D2),
                trExRef, ++obs, orderExcess, payExcessDup, refExcess, Timestamp.from(D3),
                trBundleMain, ++obs, orderBundle, payBundle, Timestamp.from(D2));

        long finalWatermark = obs;
        Instant cutAsOf = D3.plusSeconds(10);
        db.update("UPDATE reporting.cash_checkpoint SET watermark=?, synced_at=? WHERE singleton",
                finalWatermark, Timestamp.from(cutAsOf));

        assertNull(db.queryForObject("SELECT to_regclass('reporting.cash_order_line')", String.class));
        assertNull(db.queryForObject("SELECT to_regclass('reporting.cash_line_allocation')", String.class));

        Map<String, Window> matrix = new LinkedHashMap<>();
        matrix.put("all-3-days", new Window(DAY, DAY.plusDays(2), null, null, null));
        matrix.put("day-0", new Window(DAY, DAY, null, null, null));
        matrix.put("day-1", new Window(DAY.plusDays(1), DAY.plusDays(1), null, null, null));
        matrix.put("day-2", new Window(DAY.plusDays(2), DAY.plusDays(2), null, null, null));
        matrix.put("exam-A", new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, examA), null));
        matrix.put("bundle-B", new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.BUNDLE, bundleB), null));
        matrix.put("child-exam", new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, childExam), null));
        matrix.put("exam-C-free", new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, examC), null));
        matrix.put("voucher", new Window(DAY, DAY.plusDays(2), null, null, voucherId));

        Map<String, PreMigrationBaseline> before = new LinkedHashMap<>();
        for (var entry : matrix.entrySet()) {
            before.put(entry.getKey(), computePreMigrationSqlBaseline(db, cutAsOf, finalWatermark, entry.getValue()));
        }

        var upgrade = iso.flyway().target("202612120200").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        upgrade.validate();

        Integer mismatched = db.queryForObject("""
                SELECT count(*) FROM reporting.cash_movement m
                WHERE m.amount_vnd <> COALESCE((
                    SELECT SUM(a.amount_vnd) FROM reporting.cash_line_allocation a
                    WHERE a.transition_id = m.transition_id
                ), 0)
                """, Integer.class);
        assertEquals(0, mismatched);

        Map<UUID, CashDestinationFields.Field> movementFields = Map.of(
                trRevMain, CashDestinationFields.Field.PAYMENT_AMOUNT_VND,
                trRevRef, CashDestinationFields.Field.REFUND_AMOUNT_VND,
                trRev09, CashDestinationFields.Field.REVERSAL_AMOUNT_VND,
                trExMain, CashDestinationFields.Field.PAYMENT_AMOUNT_VND,
                trExDup, CashDestinationFields.Field.PAYMENT_AMOUNT_VND,
                trExRef, CashDestinationFields.Field.REFUND_AMOUNT_VND,
                trBundleMain, CashDestinationFields.Field.PAYMENT_AMOUNT_VND);

        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.registerBean(DataSource.class, iso::dataSource);
            ctx.register(ReportingSliceConfig.class);
            ctx.refresh();

            var owner = new Session(UUID.randomUUID(), Realm.APP, "migration-test");
            var access = ctx.getBean(OperationsAccess.class);
            var orderVisibility = ctx.getBean(AdminOrderVisibility.class);
            var fieldPolicy = ctx.getBean(CashDestinationFields.class);
            var json = ctx.getBean(ObjectMapper.class);

            when(access.currentSession()).thenReturn(owner);
            when(access.reportGroups(owner)).thenReturn(EnumSet.allOf(MetricGroup.class));
            when(access.scopeVersion(owner)).thenReturn(1L);
            when(access.authorizeExport(eq(owner), anySet(), any())).thenAnswer(inv ->
                    new ExportGrant(owner, inv.getArgument(1), inv.getArgument(2), 1L));
            when(orderVisibility.visibleOrderIds(eq(owner), anySet())).thenAnswer(inv ->
                    Set.copyOf(inv.<Set<UUID>>getArgument(1)));
            when(fieldPolicy.fields(eq(new CashDestinationFields.Binding(CashDestinationFields.V1, owner, 1L)), anySet()))
                    .thenAnswer(inv -> {
                        var granted = new HashMap<UUID, Set<CashDestinationFields.Field>>();
                        for (var pin : inv.<Set<CashDestinationFields.Pin>>getArgument(1)) {
                            var field = movementFields.get(pin.transitionId());
                            if (field != null) {
                                granted.put(pin.transitionId(), Set.of(field));
                            }
                        }
                        return Optional.of(granted);
                    });

            Object reportController = ctx.getBean(Class.forName("vn.unicom.thi360.reporting.query.ReportController"));
            Object cashSourceController = ctx.getBean(Class.forName("vn.unicom.thi360.reporting.query.CashSourceReportController"));
            Object exportController = ctx.getBean(ReportExportController.class);
            Object reportExports = ctx.getBean(Class.forName("vn.unicom.thi360.reporting.export.ReportExports"));
            Method runOne = reportExports.getClass().getDeclaredMethod("runOne");
            runOne.setAccessible(true);

            MockMvc http = MockMvcBuilders.standaloneSetup(reportController, cashSourceController, exportController)
                    .setControllerAdvice(
                            new ReportSnapshotExpiredAdvice(AppMessages.defaultInstance()),
                            new GlobalExceptionHandler(new StaticMessageSource()))
                    .setMessageConverters(
                            new ByteArrayHttpMessageConverter(),
                            new MappingJackson2HttpMessageConverter(json))
                    .build();

            for (var entry : matrix.entrySet()) {
                String label = entry.getKey();
                Window window = entry.getValue();
                PreMigrationBaseline expected = before.get(label);
                Map<String, Object> filterBody = toFilterJson(window);

                JsonNode snapshot = postJson(http, json, "/api/v1/admin/reports/snapshots",
                        Map.of("filterVersion", 1, "filter", filterBody), null, 200);
                assertEquals("v9", snapshot.required("definitionVersion").asText(), label + " version");
                assertTrue(snapshot.required("totals").has("quantity"), label + " quantity present");
                assertEquals(expected.observed() ? "DATA" : "NO_MATCH",
                        snapshot.at("/totals/quantity/availability").asText(), label + " quantity availability");

                for (String metric : PRE_MIGRATION_SUMMARY_KEYS) {
                    JsonNode node = snapshot.required("totals").required(metric);
                    if (expected.observed()) {
                        assertEquals("DATA", node.required("availability").asText(), label + " " + metric + " availability");
                        assertEquals(expected.summaryMetrics().get(metric), node.required("value").asLong(),
                                label + " " + metric + " value");
                    } else {
                        assertEquals("NO_MATCH", node.required("availability").asText(), label + " " + metric + " availability");
                        assertTrue(node.path("value").isNull(), label + " " + metric + " value null");
                    }
                }

                UUID totalsSnapshotId = UUID.fromString(snapshot.required("snapshotId").asText());
                JsonNode totalsJob = postJson(http, json, "/api/v1/admin/reports/exports",
                        Map.of("snapshotId", totalsSnapshotId, "detail", "TOTALS"), UUID.randomUUID(), 202);
                UUID totalsJobId = UUID.fromString(totalsJob.required("jobId").asText());
                assertEquals(Boolean.TRUE, runOne.invoke(reportExports), label + " run totals export");

                String totalsCsv = downloadCsv(http, totalsJobId);
                try (var parser = CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).get()
                        .parse(new StringReader(totalsCsv))) {
                    assertEquals(POST_MIGRATION_TOTALS_HEADERS, parser.getHeaderNames(), label + " totals CSV headers");
                    List<String> normalizedHeaders = parser.getHeaderNames().stream()
                            .filter(h -> !h.equals("quantity")).toList();
                    assertEquals(PRE_MIGRATION_TOTALS_HEADERS, normalizedHeaders, label + " totals CSV pre-migration headers");
                    List<List<String>> actualRows = new ArrayList<>();
                    for (CSVRecord rec : parser.getRecords()) {
                        List<String> row = new ArrayList<>(PRE_MIGRATION_TOTALS_HEADERS.size());
                        for (String header : PRE_MIGRATION_TOTALS_HEADERS) {
                            row.add(rec.get(header));
                        }
                        actualRows.add(row);
                    }
                    assertEquals(expected.totalsCsvRows(), actualRows, label + " totals CSV rows");
                }

                JsonNode cashSnapshot = postJson(http, json, "/api/v1/admin/reports/snapshots/cash-source-fields",
                        Map.of("filterVersion", 1, "filter", filterBody), null, 200);
                UUID cashSnapshotId = UUID.fromString(cashSnapshot.required("snapshotId").asText());
                JsonNode cashJob = postJson(http, json, "/api/v1/admin/reports/exports",
                        Map.of("snapshotId", cashSnapshotId, "detail", "ORDER_DETAILS", "metric", "cashSourceFields"),
                        UUID.randomUUID(), 202);
                UUID cashJobId = UUID.fromString(cashJob.required("jobId").asText());
                assertEquals(Boolean.TRUE, runOne.invoke(reportExports), label + " run cash source export");

                String cashCsv = downloadCsv(http, cashJobId);
                try (var parser = CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).get()
                        .parse(new StringReader(cashCsv))) {
                    assertEquals(CASH_SOURCE_HEADERS, parser.getHeaderNames(), label + " cash source CSV headers");
                    List<List<String>> actualCashRows = new ArrayList<>();
                    for (CSVRecord rec : parser.getRecords()) {
                        actualCashRows.add(List.of(
                                rec.get("paymentAmountVnd"),
                                rec.get("refundAmountVnd"),
                                rec.get("reversalAmountVnd")));
                    }
                    assertEquals(expected.cashSourceCsvRows(), actualCashRows, label + " cash source CSV rows");
                }
            }

            assertEquals(0L, before.get("child-exam").summaryMetrics().get("gross"));
            assertFalse(before.get("child-exam").observed());
            assertEquals(90_000L, before.get("voucher").summaryMetrics().get("voucherDiscount"));
            assertEquals(7, before.get("all-3-days").cashSourceCsvRows().size());
            assertEquals(2, before.get("day-2").cashSourceCsvRows().size());
        }
    }

    private static PreMigrationBaseline computePreMigrationSqlBaseline(
            JdbcTemplate db, Instant asOf, long watermark, Window window) {
        Instant start = window.from().atStartOfDay(VN).toInstant();
        Instant until = window.to().plusDays(1).atStartOfDay(VN).toInstant();
        String productType = window.product() == null ? null : window.product().type().name();
        UUID productId = window.product() == null ? null : window.product().id();
        UUID voucherId = window.voucherId();

        record SqlOrder(UUID orderId, UUID buyerId, String bucket, long voucherDiscountVnd,
                Instant createdAt, Instant paidAt, Instant freeConfirmedAt) {}
        record SqlMovement(UUID transitionId, UUID orderId, UUID paymentId, UUID refundId, UUID correctsId,
                String kind, long amountVnd, Instant confirmedAt) {
            int transitionRank() {
                return switch (kind) {
                    case "PRIMARY", "EXCESS" -> 0;
                    case "REFUND_PRIMARY", "REFUND_EXCESS" -> 1;
                    case "REVERSAL" -> 2;
                    default -> throw new IllegalStateException("Unexpected kind: " + kind);
                };
            }
            UUID sourceId() {
                return refundId != null ? refundId : paymentId;
            }
        }

        List<SqlOrder> matchingOrders = db.query("""
                WITH latest_orders AS (
                    SELECT DISTINCT ON (order_id)
                           order_id, buyer_id, product_type, product_id, voucher_id, voucher_discount_vnd,
                           bucket, created_at, paid_at, free_confirmed_at
                    FROM reporting.cash_order_history
                    WHERE observed <= ? AND effective_at <= ?
                    ORDER BY order_id, effective_at DESC, observed DESC
                )
                SELECT order_id, buyer_id, bucket, voucher_discount_vnd, created_at, paid_at, free_confirmed_at
                FROM latest_orders
                WHERE (?::text IS NULL OR (product_type = ? AND product_id = ?))
                  AND (?::uuid IS NULL OR voucher_id = ?)
                """,
                (rs, n) -> new SqlOrder(
                        rs.getObject("order_id", UUID.class),
                        rs.getObject("buyer_id", UUID.class),
                        rs.getString("bucket"),
                        rs.getLong("voucher_discount_vnd"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("paid_at") == null ? null : rs.getTimestamp("paid_at").toInstant(),
                        rs.getTimestamp("free_confirmed_at") == null ? null : rs.getTimestamp("free_confirmed_at").toInstant()),
                watermark, Timestamp.from(asOf),
                productType, productType, productId,
                voucherId, voucherId);

        Set<UUID> matchingOrderIds = new HashSet<>();
        for (SqlOrder o : matchingOrders) {
            matchingOrderIds.add(o.orderId());
        }

        List<SqlMovement> visibleMovements = db.query("""
                SELECT transition_id, order_id, payment_id, refund_id, corrects_id, kind, amount_vnd, confirmed_at
                FROM reporting.cash_movement
                WHERE observed <= ? AND confirmed_at <= ?
                """,
                (rs, n) -> new SqlMovement(
                        rs.getObject("transition_id", UUID.class),
                        rs.getObject("order_id", UUID.class),
                        rs.getObject("payment_id", UUID.class),
                        rs.getObject("refund_id", UUID.class),
                        rs.getObject("corrects_id", UUID.class),
                        rs.getString("kind"),
                        rs.getLong("amount_vnd"),
                        rs.getTimestamp("confirmed_at").toInstant()),
                watermark, Timestamp.from(asOf));

        Set<UUID> visibleTransitionIds = new HashSet<>();
        Set<UUID> principalOrderIds = new HashSet<>();
        for (SqlMovement m : visibleMovements) {
            visibleTransitionIds.add(m.transitionId());
            if ("PRIMARY".equals(m.kind())) {
                principalOrderIds.add(m.orderId());
            }
        }

        List<SqlMovement> windowMovements = new ArrayList<>();
        long primary = 0, excess = 0, refund = 0, reversed = 0;
        for (SqlMovement m : visibleMovements) {
            if (!matchingOrderIds.contains(m.orderId())) continue;
            if (m.confirmedAt().isBefore(start) || !m.confirmedAt().isBefore(until)) continue;
            if ("REVERSAL".equals(m.kind()) && (m.correctsId() == null || !visibleTransitionIds.contains(m.correctsId()))) {
                continue;
            }
            windowMovements.add(m);
            switch (m.kind()) {
                case "PRIMARY" -> primary += m.amountVnd();
                case "EXCESS" -> excess += m.amountVnd();
                case "REFUND_PRIMARY", "REFUND_EXCESS" -> refund += m.amountVnd();
                case "REVERSAL" -> reversed += m.amountVnd();
                default -> throw new IllegalStateException("Unexpected kind: " + m.kind());
            }
        }
        windowMovements.sort(Comparator.comparing(SqlMovement::confirmedAt)
                .thenComparingInt(SqlMovement::transitionRank)
                .thenComparing(SqlMovement::sourceId));

        Set<UUID> buyers = new HashSet<>();
        long paidOrders = 0, freeOrders = 0, pendingOrders = 0, voucherDiscount = 0;
        for (SqlOrder o : matchingOrders) {
            if ("FREE".equals(o.bucket())) {
                if (o.freeConfirmedAt() != null && !o.freeConfirmedAt().isBefore(start)
                        && o.freeConfirmedAt().isBefore(until) && !o.freeConfirmedAt().isAfter(asOf)) {
                    freeOrders++;
                    voucherDiscount += o.voucherDiscountVnd();
                }
            } else if ("PENDING".equals(o.bucket())) {
                if (!o.createdAt().isBefore(start) && o.createdAt().isBefore(until)) {
                    pendingOrders++;
                }
            } else if (principalOrderIds.contains(o.orderId()) && o.paidAt() != null
                    && !o.paidAt().isBefore(start) && o.paidAt().isBefore(until) && !o.paidAt().isAfter(asOf)) {
                buyers.add(o.buyerId());
                paidOrders++;
                voucherDiscount += o.voucherDiscountVnd();
            }
        }

        long people = buyers.size();
        long gross = primary + excess;
        long net = gross - (refund - reversed);
        boolean observed = !windowMovements.isEmpty() || people > 0 || paidOrders > 0 || freeOrders > 0 || pendingOrders > 0;

        Map<String, Long> metrics = new LinkedHashMap<>();
        metrics.put("people", people);
        metrics.put("paidOrders", paidOrders);
        metrics.put("freeOrders", freeOrders);
        metrics.put("pendingOrders", pendingOrders);
        metrics.put("primary", primary);
        metrics.put("excess", excess);
        metrics.put("gross", gross);
        metrics.put("voucherDiscount", voucherDiscount);
        metrics.put("refund", refund);
        metrics.put("net", net);

        List<List<String>> totalsRows = observed
                ? List.of(List.of(
                        Long.toString(people),
                        Long.toString(paidOrders),
                        Long.toString(primary),
                        Long.toString(excess),
                        Long.toString(gross),
                        Long.toString(voucherDiscount),
                        Long.toString(refund),
                        Long.toString(net)))
                : List.of();

        List<List<String>> cashRows = new ArrayList<>(windowMovements.size());
        for (SqlMovement m : windowMovements) {
            String amount = Long.toString(m.amountVnd());
            cashRows.add(switch (m.kind()) {
                case "PRIMARY", "EXCESS" -> List.of(amount, "", "");
                case "REFUND_PRIMARY", "REFUND_EXCESS" -> List.of("", amount, "");
                case "REVERSAL" -> List.of("", "", amount);
                default -> throw new IllegalStateException("Unexpected kind: " + m.kind());
            });
        }
        return new PreMigrationBaseline(observed, metrics, totalsRows, cashRows);
    }

    private static Map<String, Object> toFilterJson(Window window) {
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("group", "COMMERCE");
        filter.put("fromDate", window.from().toString());
        filter.put("toDate", window.to().toString());
        if (window.product() != null) {
            filter.put("product", Map.of(
                    "type", window.product().type().name(),
                    "id", window.product().id().toString()));
        }
        if (window.voucherId() != null) {
            filter.put("voucherId", window.voucherId().toString());
        }
        return filter;
    }

    private static JsonNode postJson(
            MockMvc http, ObjectMapper json, String path, Object body, UUID idempotencyKey, int expectedStatus)
            throws Exception {
        var req = post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body));
        if (idempotencyKey != null) {
            req.header("Idempotency-Key", idempotencyKey.toString());
        }
        var res = http.perform(req).andExpect(status().is(expectedStatus)).andReturn();
        return json.readTree(res.getResponse().getContentAsByteArray());
    }

    private static String downloadCsv(MockMvc http, UUID jobId) throws Exception {
        var res = http.perform(get("/api/v1/admin/reports/exports/{id}/download", jobId))
                .andExpect(status().isOk())
                .andReturn();
        return new String(res.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    @ComponentScan(
            basePackages = {"vn.unicom.thi360.reporting.query", "vn.unicom.thi360.reporting.export"},
            excludeFilters = @ComponentScan.Filter(
                    type = FilterType.REGEX,
                    pattern = ".*(IT|Test|Fixture)(\\$.*)?"))
    static class ReportingSliceConfig {
        @Bean
        JdbcTemplate jdbcTemplate(DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        TransactionTemplate transactionTemplate(DataSourceTransactionManager txManager) {
            return new TransactionTemplate(txManager);
        }

        @Bean
        JdbcCashLedger cashLedger(JdbcTemplate db) {
            return new JdbcCashLedger(db);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper()
                    .findAndRegisterModules()
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean("reportExportStorage")
        ObjectStorage reportExportStorage() {
            Map<String, byte[]> store = new ConcurrentHashMap<>();
            return new ObjectStorage() {
                @Override
                public void put(String key, byte[] content, String contentType) {
                    store.put(key, content.clone());
                }

                @Override
                public Optional<byte[]> get(String key) {
                    byte[] value = store.get(key);
                    return value == null ? Optional.empty() : Optional.of(value.clone());
                }

                @Override
                public void delete(String key) {
                    store.remove(key);
                }

                @Override
                public boolean exists(String key) {
                    return store.containsKey(key);
                }
            };
        }

        @Bean
        OperationsAccess operationsAccess() {
            return mock(OperationsAccess.class);
        }

        @Bean
        SupportReportScope supportReportScope() {
            return mock(SupportReportScope.class);
        }

        @Bean
        AdminOrderVisibility adminOrderVisibility() {
            return mock(AdminOrderVisibility.class);
        }

        @Bean
        CashDestinationFields cashDestinationFields() {
            return mock(CashDestinationFields.class);
        }

        @Bean
        AuditRecorder auditRecorder() {
            return mock(AuditRecorder.class);
        }

        @Bean
        AiReportSource aiReportSource() {
            return mock(AiReportSource.class);
        }

        @Bean
        SupportReportSource supportReportSource() {
            return mock(SupportReportSource.class);
        }

        @Bean
        TicketDetailDisclosure ticketDetailDisclosure() {
            return mock(TicketDetailDisclosure.class);
        }

        @Bean
        AppMessages appMessages() {
            return AppMessages.defaultInstance();
        }
    }
}
