package vn.unicom.thi360.commerce.fulfillment;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.supportref.PurchaseGrantClocks;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.DatedPaymentFixture;
import vn.unicom.thi360.support.intake.spi.PurchaseGrantClock.State;

class PurchaseGrantClockIT extends AbstractIntegrationTest {
    @Autowired ApplicationContext context;
    @Autowired JdbcTemplate db;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @PersistenceContext EntityManager em;
    CommerceTestFixtures setup;
    CommerceTestFixtures.LearnerAccount learner;
    CommerceTestFixtures.StubOrder order;
    CommerceTestFixtures.StubPayment payment;

    @BeforeEach void prepare() {
        db.update("DELETE FROM support.business_calendar_year WHERE year IN (2026, 2027, 2028)");
        seedCalendarYear(2026, "test-calendar", LocalDate.of(2026, 1, 1));
        seedCalendarYear(2027, "test-calendar", LocalDate.of(2027, 1, 1));
        setup=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        learner=setup.createLearner();
        var product=setup.insertOnSaleProduct("HSA",120_000,2);
        order=setup.insertStubOrder(learner,product,OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,120_000,null,null);
        payment=setup.insertStubPayment(order,1,120_000,PaymentState.CREATED);
    }
    @AfterEach void clean() {
        setup.cleanup();
        db.update("DELETE FROM support.business_calendar_year WHERE year IN (2026, 2027, 2028)");
    }

    private void seedCalendarYear(int year, String source, LocalDate holiday) {
        db.update("INSERT INTO support.business_calendar_year(id, year, source, version) VALUES (?, ?, ?, 1)",
                UUID.randomUUID(), year, source);
        db.update("INSERT INTO support.business_calendar_holiday(id, calendar_year, holiday_date) VALUES (?, ?, ?)",
                UUID.randomUUID(), year, Date.valueOf(holiday));
    }

    PurchaseGrantClocks readAt(Instant instant) {
        return new PurchaseGrantClocks(jdbc,(rule,origin)->{throw new AssertionError("reading recalculated the frozen calendar");},
                json,Clock.fixed(instant,ZoneOffset.UTC));
    }

    @Test void onlyACountedReceiptStartsTheClockAndTheDeadlineNeverIssuesAccess() {
        var paid=Instant.parse("2026-12-31T09:30:00Z");
        var due=Instant.parse("2027-01-08T10:00:00Z");
        var before=readAt(due.minusMillis(1));
        assertThat(before.forOwner(learner.id(),order.id()).orElseThrow().state()).isEqualTo(State.UNKNOWN);
        assertThat(DatedPaymentFixture.accept(context,em,order,payment,paid).fulfillOrderId()).isEqualTo(order.id());
        assertThat(DatedPaymentFixture.accept(context,em,order,payment,paid.plusSeconds(3600)).fulfillOrderId()).isNull();
        var excess=setup.insertStubPayment(order,2,120_000,PaymentState.CREATED);
        assertThat(DatedPaymentFixture.accept(context,em,order,excess,paid.plusSeconds(7200)).fulfillOrderId()).isNull();
        var facts=before.forOwner(learner.id(),order.id()).orElseThrow();
        assertThat(facts.receivedAt()).isEqualTo(paid);
        assertThat(facts.dueAt()).isEqualTo(due);
        assertThat(facts.grantedAt()).isNull();
        assertThat(facts.state()).isEqualTo(State.PENDING_GRANT);
        assertThat(facts.calendars().get(2026).version()).isEqualTo("v1");
        assertThat(facts.calendars().get(2027).version()).isEqualTo("v1");
        assertThat(readAt(due).forOwner(learner.id(),order.id()).orElseThrow().state()).isEqualTo(State.DUE_UNGRANTED);
        assertThat(before.forOwner(UUID.randomUUID(),order.id())).isEmpty();
        assertThat(db.queryForList("select payment_id from commerce.purchase_grant_clock where order_id=?",UUID.class,order.id()))
            .containsExactly(payment.id());
        assertThat(db.queryForObject("select count(*) from commerce.entitlement_grant where order_id=?",Integer.class,order.id())).isZero();
        assertThat(db.queryForObject("select count(*) from commerce.refund where order_id=?",Integer.class,order.id())).isZero();
    }

    @Test void missingCalendarKeepsTheVerifiedStartWithoutInventingADueTime() {
        var paid=Instant.parse("2027-12-31T09:30:00Z");
        assertThat(DatedPaymentFixture.accept(context,em,order,payment,paid).fulfillOrderId()).isEqualTo(order.id());
        var facts=readAt(paid.plusSeconds(2_000_000)).forOwner(learner.id(),order.id()).orElseThrow();
        assertThat(facts.receivedAt()).isEqualTo(paid);
        assertThat(facts.state()).isEqualTo(State.UNKNOWN);
        assertThat(facts.dueAt()).isNull();
        assertThat(facts.missingYear()).isEqualTo(2028);
    }
}
