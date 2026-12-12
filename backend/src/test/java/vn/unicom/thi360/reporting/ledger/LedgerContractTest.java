package vn.unicom.thi360.reporting.ledger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.LineAllocation;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

/** Replays the published reference examples; the synthetic observations below are not MONEY/DB events. */
class LedgerContractTest {
    @TestFactory
    Stream<DynamicTest> publishedMoneyWindows() throws IOException {
        Path fixtures = Path.of(System.getProperty("thi360.test.operationsFixtures", "../contracts/operations/v1"));
        var contract = new ObjectMapper().readTree(fixtures.resolve("money.json").toFile());
        List<DynamicTest> tests = new ArrayList<>();
        for (var w : contract.required("windows")) {
            tests.add(DynamicTest.dynamicTest(w.required("id").asText(), () -> verify(contract, w)));
        }
        return tests.stream();
    }

    private static void verify(JsonNode contract, JsonNode w) {
        var scenario = contract.required("scenarios").required(w.required("scenario").asText());
        var cut = contract.required("cuts").required(w.required("cut").asText());
        var snapshot = new Cut(time(cut, "asOf"), cut.required("watermarks").required("commerce").asLong());
        var f = w.required("filter");
        var window = new Window(LocalDate.parse(f.required("from").asText()), LocalDate.parse(f.required("to").asText()),
                Channel.valueOf(f.required("platform").asText()), null, null);

        var history = new ArrayList<Observation<OrderVersion>>();
        for (var o : scenario.required("orders")) {
            var created = time(o, "created_at");
            var paid = time(o, "paid_at");
            var free = time(o, "confirmedAt");
            boolean bundle = o.has("itemIds");
            var product = new Product(bundle ? ProductType.BUNDLE : ProductType.EXAM,
                    id(o.path("productId").asText("reference-exam")));
            var bucket = free != null ? OrderBucket.FREE : paid != null ? OrderBucket.OTHER : OrderBucket.PENDING;
            history.add(new Observation<>(1, new OrderVersion(id(o, "id"), id(o, "personId"), product, null,
                    Channel.valueOf(o.required("platform").asText()), bucket, created,
                    paid != null ? paid : free != null ? free : created, paid, free)));
        }
        var byId = new HashMap<String, LedgerMovement>();
        for (var r : scenario.required("rows")) {
            var order = id(r, "orderId");
            var payment = id(r, "paymentId");
            var at = time(r, "confirmedAt");
            long amount = r.required("vnd").longValue();
            var row = new LedgerMovement(order, payment, r.has("refundId") ? id(r, "refundId") : null,
                            r.has("decisionId") ? id(r, "decisionId") : null, Kind.valueOf(r.required("kind").asText()),
                            amount, at);
            byId.put(r.required("id").asText(), row);
        }
        var cash = new ArrayList<Observation<LedgerMovement>>();
        var deliveries = scenario.path("deliveryRowIds");
        if (deliveries.isArray()) {
            deliveries.forEach(ref -> cash.add(new Observation<>(2, byId.get(ref.asText()))));
        } else {
            byId.values().forEach(row -> cash.add(new Observation<>(row.kind() == Kind.REVERSAL ? 12 : 2, row)));
        }

        var result = LedgerProjection.read(snapshot, window, history, cash);
        assertEquals(ids(w.required("personIds")), result.buyerIds());
        assertEquals(ids(w.required("orderIds")), result.paidOrderIds());
        assertEquals(w.required("rowIds").size(), result.rows().size());
        var expectedRows = new HashSet<LedgerMovement>();
        w.required("rowIds").forEach(ref -> expectedRows.add(byId.get(ref.asText())));
        assertEquals(expectedRows, new HashSet<>(result.rows().stream().map(Detail::movement).toList()));
        var totals = w.required("totals");
        assertEquals(new Totals(totals.required("primary").asLong(), totals.required("excess").asLong(),
                totals.required("refund").asLong(), totals.required("reversed").asLong()), result.totals());
        assertEquals(totals.required("gross").asLong(), result.totals().gross());
        assertEquals(totals.required("netRefund").asLong(), result.totals().netRefund());
        assertEquals(totals.required("net").asLong(), result.totals().net());
        switch (w.required("id").asText()) {
            case "repeat-buyer" -> {
                assertEquals(Set.of(id("DH-FREE")), result.freeOrderIds());
                assertEquals(Set.of(id("DH-WAIT")), result.pendingOrderIds());
                var order = scenario.required("orders").get(0);
                var product = new Product(ProductType.BUNDLE, id(order, "productId"));
                assertEquals(120000, productTotal(snapshot, window, history, cash, product));
                assertEquals(2, order.required("itemIds").size());
                for (var child : order.required("itemIds")) {
                    assertEquals(0, productTotal(snapshot, window, history, cash,
                            new Product(ProductType.EXAM, id(child.asText()))));
                }
            }
            case "original-day-at-M2" -> assertEquals(byId.get("L-2503"), result.rows().getFirst().linkedRefundOrReversal());
            case "09-day" -> assertEquals(byId.get("L-2502"), result.rows().getFirst().linkedRefundOrReversal());
            case "M1" -> assertTrue(result.rows().stream().allMatch(d -> d.linkedRefundOrReversal() == null));
            default -> { }
        }
    }

    private static long productTotal(Cut cut, Window window, List<Observation<OrderVersion>> history,
            List<Observation<LedgerMovement>> cash, Product product) {
        return LedgerProjection.read(cut, new Window(window.from(), window.to(), window.channel(), product, null),
                history, cash).totals().primary();
    }

    @Test
    void multiLineCartScenarioAllocatesByLineAndCountsQuantity() throws IOException {
        Path fixtures = Path.of(System.getProperty("thi360.test.operationsFixtures", "../contracts/operations/v1"));
        var contract = new ObjectMapper().readTree(fixtures.resolve("money.json").toFile());
        var scenario = contract.required("scenarios").required("multiLineCart");
        var cutNode = contract.required("cuts").required("M2");
        var snapshot = new Cut(time(cutNode, "asOf"), cutNode.required("watermarks").required("commerce").asLong());

        var history = new ArrayList<Observation<OrderVersion>>();
        for (var o : scenario.required("orders")) {
            var orderLines = new ArrayList<OrderLine>();
            for (var ln : o.required("lines")) {
                orderLines.add(new OrderLine(
                        id(ln, "lineId"),
                        ln.required("position").asInt(),
                        new Product(ProductType.valueOf(ln.required("productType").asText()), id(ln, "productId")),
                        ln.required("quantity").asInt(),
                        ln.required("voucherDiscountVnd").asLong()));
            }
            var first = orderLines.getFirst().product();
            var created = time(o, "created_at");
            var paid = time(o, "paid_at");
            history.add(new Observation<>(1, new OrderVersion(id(o, "id"), id(o, "personId"), first, null, 0L,
                    Channel.valueOf(o.required("platform").asText()), OrderBucket.OTHER, created, paid, paid, null,
                    orderLines)));
        }

        var cash = new ArrayList<Observation<LedgerMovement>>();
        for (var r : scenario.required("rows")) {
            var allocs = new ArrayList<LineAllocation>();
            for (var ln : r.required("lines")) {
                allocs.add(new LineAllocation(
                        id(ln, "lineId"),
                        new Product(ProductType.valueOf(ln.required("productType").asText()), id(ln, "productId")),
                        ln.required("amountVnd").asLong()));
            }
            cash.add(new Observation<>(2, new LedgerMovement(
                    id(r, "orderId"),
                    id(r, "paymentId"),
                    r.has("refundId") ? id(r, "refundId") : null,
                    null,
                    Kind.valueOf(r.required("kind").asText()),
                    r.required("vnd").asLong(),
                    time(r, "confirmedAt"),
                    new LedgerMovement.Source(id(r, "id"), null, false),
                    allocs)));
        }

        var baseWindow = new Window(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-03"), Channel.WEB, null, null);
        var expUnfiltered = scenario.required("expected").required("unfiltered");
        var unfiltered = LedgerProjection.read(snapshot, baseWindow, history, cash);
        assertEquals(expUnfiltered.required("primary").asLong(), unfiltered.totals().primary());
        assertEquals(expUnfiltered.required("refund").asLong(), unfiltered.totals().refund());
        assertEquals(expUnfiltered.required("net").asLong(), unfiltered.totals().net());
        assertEquals(expUnfiltered.required("quantity").asLong(), unfiltered.quantity());
        assertEquals(expUnfiltered.required("paidOrders").asInt(), unfiltered.paidOrderIds().size());

        for (var p : scenario.required("expected").required("byProduct")) {
            var prod = new Product(ProductType.valueOf(p.required("productType").asText()), id(p, "productId"));
            var filtered = LedgerProjection.read(snapshot,
                    new Window(baseWindow.from(), baseWindow.to(), baseWindow.channel(), prod, null), history, cash);
            assertEquals(p.required("primary").asLong(), filtered.totals().primary());
            assertEquals(p.required("refund").asLong(), filtered.totals().refund());
            assertEquals(p.required("net").asLong(), filtered.totals().net());
            assertEquals(p.required("quantity").asLong(), filtered.quantity());
        }
    }

    static UUID id(String value) { return UUID.nameUUIDFromBytes(value.getBytes(UTF_8)); }
    private static UUID id(JsonNode node, String key) { return id(node.required(key).asText()); }
    private static Set<UUID> ids(JsonNode list) {
        var ids = new HashSet<UUID>();
        list.forEach(n -> ids.add(id(n.asText())));
        return ids;
    }
    private static Instant time(JsonNode node, String key) {
        return node.hasNonNull(key) ? Instant.parse(node.get(key).asText()) : null;
    }
}
