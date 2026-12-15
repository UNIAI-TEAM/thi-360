package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.DatedPaymentFixture;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderSnapshot;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties="server.address=127.0.0.1")
@EnabledIfEnvironmentVariable(named="DESK_BROWSER_STAGE",matches=".+")
class DeskBrowserIT extends SupportHttpFixture {
    @LocalServerPort int apiPort;
    @Autowired ApplicationContext context;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired TransactionTemplate tx;
    @Autowired FulfillmentService fulfillment;
    @Autowired PurchaseOrderRepository orders;
    @jakarta.persistence.PersistenceContext jakarta.persistence.EntityManager clockEntityManager;
    @Autowired PaymentRepository payments;
    @Autowired AuditRecorder audit;
    @Autowired OutboxRelay outbox;
    @Autowired PublishedExamPort exams;
    static final String ORIGIN="http://localhost:"+port();
    static int port(){try(var socket=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){return socket.getLocalPort();}catch(Exception e){throw new IllegalStateException(e);}}
    @DynamicPropertySource static void origin(DynamicPropertyRegistry r){
        PublishedExamSetSupport.useDatabase(r,POSTGRES);
        // Three active browsers poll the ticket while each read also checks live permissions.
        r.add("spring.datasource.hikari.maximum-pool-size",()->10);
        // The test drives fulfillment itself; polling the pending fixture must never race a retry worker.
        r.add("thi360.commerce.scheduling.enabled",()->"false");
        r.add("thi360.security.admin-origins[0]",()->ORIGIN);
    }

    private static Set<Integer> deskCalendarYears() {
        int currentYear = java.time.Year.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).getValue();
        return new LinkedHashSet<>(List.of(2020, 2021, currentYear, currentYear + 1));
    }

    @BeforeEach
    void seedDeskBusinessCalendars() {
        for (int year : deskCalendarYears()) {
            jdbc.update("DELETE FROM support.business_calendar_year WHERE year = ?", year);
            jdbc.update(
                    "INSERT INTO support.business_calendar_year(id, year, source, version) VALUES (?, ?, 'fixture', 1)",
                    UUID.randomUUID(),
                    year);
            jdbc.update(
                    "INSERT INTO support.business_calendar_holiday(id, calendar_year, holiday_date) VALUES (?, ?, ?)",
                    UUID.randomUUID(),
                    year,
                    Date.valueOf(LocalDate.of(year, 1, 1)));
        }
    }

    @AfterEach
    void cleanupDeskBusinessCalendars() {
        for (int year : deskCalendarYears()) {
            jdbc.update("DELETE FROM support.business_calendar_year WHERE year = ?", year);
        }
    }

    record Purchase(CommerceTestFixtures.StubOrder order, UUID payment) {}
    record Issuance(UUID entitlement, UUID grant) {}
    record AttemptSource(UUID ticket, UUID id, UUID grant, UUID orderId, String orderCode,
                         UUID paymentId, UUID paymentEvent, UUID grantEvent, UUID essay) {}

    private AttemptSource attemptTicket(Session learner) throws Exception {
        AttemptTestFixtures.ensureDsBuilt(context);
        String examCode = "DS-BCA-FULL-MINI";
        UUID exam = AttemptTestFixtures.dsExamId(jdbc,examCode);
        var fixtures = new CommerceTestFixtures(jdbc,mapper,catalog,promotions,testSecuritySupport,tx.getTransactionManager());
        var buyer = new CommerceTestFixtures.LearnerAccount(account.getId(),account.getUsername(),"Fixture Student",null);
        var product = new CommerceTestFixtures.StoredTestProduct(exam,null,examCode,"Desk exam",
                exams.findServing(exam).orElseThrow().version().versionNo(),100_000,1);
        var purchase = tx.execute(s -> {
            var order = fixtures.insertOrder(buyer, new OrderSnapshot(
                    OrderState.PENDING_PAYMENT,
                    PaymentMethod.VNPAY,
                    List.of(OrderLineSnapshot.exam(
                            product, 1, product.attemptsGranted(), null, 0L, 0L,
                            List.of("CA2"), Map.of("aiExplanation", true))),
                    null,
                    null,
                    null,
                    null,
                    Instant.now()));
            var payment = fixtures.insertStubPayment(order,1,100_000,PaymentState.CREATED);
            // The historical order and payment predate the historical notification.
            var created=java.sql.Timestamp.from(Instant.parse("2020-12-31T09:25:00Z"));
            jdbc.update("UPDATE commerce.purchase_order SET created_at=?,updated_at=? WHERE id=?",created,created,order.id());
            jdbc.update("UPDATE commerce.payment SET created_at=?,updated_at=?,vnp_create_date='20201231162500',vnp_expire_date='20201231164000' WHERE id=?",created,created,payment.id());
            assertThat(DatedPaymentFixture.accept(context,clockEntityManager,order,payment,Instant.parse("2020-12-31T09:30:00Z")).fulfillOrderId())
                    .isEqualTo(order.id());
            assertThat(fulfillment.fulfillLockedPaidOrder(orders.lockById(order.id()).orElseThrow(),"SYSTEM","FULFILLED")).isTrue();
            return new Purchase(order,payment.id());
        });
        var line = jdbc.queryForObject("SELECT entitlement_id,id FROM commerce.entitlement_grant WHERE order_id=?",
                (r,i) -> new Issuance(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),purchase.order().id());
        var prepared = ok(mockMvc.perform(learner.authorize(get("/api/v1/me/entitlements/{id}/prepare",line.entitlement()))));
        var response = mockMvc.perform(learner.authorize(post("/api/v1/me/attempts"))
                        .header("Idempotency-Key",key()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("entitlementId",line.entitlement(),
                                "preparationToken",prepared.required("preparationToken").asText()))))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as("start BCA attempt: %s",mapper.readTree(response.getContentAsByteArray()).path("code")).isEqualTo(202);
        UUID attempt = UUID.fromString(mapper.readTree(response.getContentAsByteArray()).required("attemptId").asText());
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT state FROM attempt.attempt WHERE id=? AND grant_id=? AND user_id=?",
                String.class,attempt,line.grant(),account.getId())).isEqualTo("IN_PROGRESS"));
        var ticket = ok(send(learner,ANDROID,TICKETS,Map.of("category","ATTEMPT","description","Exam enquiry",
                "source",Map.of("kind","ATTEMPT","id",attempt),"requestKey",key()))).required("ticketId").asText();
        String usage = "SELECT state FROM commerce.entitlement_usage WHERE attempt_id=? AND grant_id=?";
        assertThat(jdbc.queryForObject(usage,String.class,attempt,line.grant())).isEqualTo("RESERVED");
        var editSession = ok(mockMvc.perform(learner.authorize(post("/api/v1/me/attempts/{id}/session",attempt))))
                .required("sessionId").asText();
        var parts = jdbc.queryForList("SELECT id FROM attempt.attempt_part WHERE attempt_id=? ORDER BY ord",UUID.class,attempt);
        var essay = jdbc.queryForMap("SELECT id,part_id FROM attempt.attempt_item WHERE attempt_id=? AND question_type='ESSAY' AND in_scope ORDER BY ord LIMIT 1",attempt);
        UUID itemId=(UUID)essay.get("id");
        for (var part : parts) {
            if (part.equals(parts.getLast())) {
                var choiceRes = mockMvc.perform(learner.authorize(post("/api/v1/me/attempts/" + attempt + "/parts/" + part + "/choice"))
                                .header("X-Attempt-Session", editSession).header("Idempotency-Key", key())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsBytes(Map.of("optionCode", "CA2"))))
                        .andReturn().getResponse();
                assertThat(choiceRes.getStatus()).isEqualTo(202);
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT state FROM attempt.attempt_part WHERE id=?", String.class, part)).isEqualTo("OPEN"));
            }
            var endpoint=part.equals(parts.getLast()) ? "/submit" : "/parts/"+part+"/finish";
            var answers=part.equals(essay.get("part_id")) ? List.of(Map.of("itemId",itemId,"seq",1,
                    "answer",Map.of("type","ESSAY","html","<p>Desk essay receipt</p>"))) : List.of();
            ok(mockMvc.perform(learner.authorize(post("/api/v1/me/attempts/"+attempt+endpoint))
                    .header("X-Attempt-Session",editSession).header("Idempotency-Key",key())
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(Map.of("finalAnswers",answers)))));
        }
        drainFixtureEvents();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(()->assertThat(jdbc.queryForObject(
                "SELECT state FROM attempt.attempt WHERE id=?",String.class,attempt)).isEqualTo("PENDING_REVIEW"));
        assertThat(jdbc.queryForObject(usage,String.class,attempt,line.grant())).isEqualTo("USED");
        return new AttemptSource(UUID.fromString(ticket),attempt,line.grant(),purchase.order().id(),
                purchase.order().code(),purchase.payment(),event("PAYMENT_CONFIRMED",purchase.payment()),event("GRANT_CREATED",line.grant()),itemId);
    }

    private void drainFixtureEvents() {
        // Seeding the exam creates hundreds of real events. Run the relay on this thread so that
        // a time limit on polling cannot interrupt a batch partway through its transactions.
        for (int batch = 0; batch < 100; batch++) {
            if (outbox.relayBatch(100) == 0) return;
        }
        throw new AssertionError("Desk fixture outbox still has work after 10,000 events");
    }

    private UUID event(String action,UUID target) {
        return jdbc.queryForObject("SELECT event_id FROM audit.operation_transition WHERE module='commerce' AND transition_key=? AND target_id=?",
                UUID.class,action+":"+target,target);
    }
    Map<String,String> agent(UUID queue,String... permissions){
        newAccount();staff(queue,permissions);
        return Map.of("name",account.getUsername(),"id",account.getId().toString());
    }
    record PendingGrant(UUID order, UUID ticket) {}

    private PendingGrant pendingGrant(Session learner) throws Exception {
        var fixtures=new CommerceTestFixtures(jdbc,mapper,catalog,promotions,testSecuritySupport,tx.getTransactionManager());
        var buyer=new CommerceTestFixtures.LearnerAccount(account.getId(),account.getUsername(),"Pending grant learner",null);
        var product=fixtures.insertOnSaleProduct("HSA",150_000,1);
        var order=fixtures.insertStubOrder(buyer,product,OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,150_000,null,null);
        var payment=fixtures.insertStubPayment(order,1,150_000,PaymentState.CREATED);
        assertThat(DatedPaymentFixture.accept(context,clockEntityManager,order,payment,Instant.now()).fulfillOrderId()).isEqualTo(order.id());
        var ticket=ok(send(learner,ANDROID,TICKETS,Map.of("category","ORDER","description","Access not yet issued",
                "source",Map.of("kind","ORDER","id",order.id()),"requestKey",key()))).required("ticketId").asText();
        return new PendingGrant(order.id(),UUID.fromString(ticket));
    }

    private void runBrowser(ProcessBuilder builder, int minutes) throws Exception {
        var dir = Files.createDirectories(Path.of(System.getenv("DESK_BROWSER_RESULTS")));
        var log = Files.createTempFile(dir, "browser-process-", ".log");
        // Failsafe owns the forked JVM's native streams. Keep Chromium and Next.js on private streams.
        var child = builder.redirectInput(ProcessBuilder.Redirect.PIPE)
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            child.getOutputStream().close();
            assertThat(child.waitFor(minutes, TimeUnit.MINUTES)).as("browser timeout; see %s", log).isTrue();
            assertThat(child.exitValue()).as("browser exit; see %s", log).isZero();
        } finally {
            if (child.isAlive()) {
                child.descendants().toList().reversed().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named="DESK_BROWSER_SCOPE", matches="header-filter")
    void supportAndAuditFiltersOnRealPages() throws Exception {
        var ticket=create(login(false,ANDROID),ANDROID);
        var operator=agent(QUEUE,"SUPPORT.VIEW","SUPPORT.MODIFY","AUDIT.VIEW");
        ok(send(login(true,null),null,"/api/v1/admin/support/tickets/"+ticket+"/assignments",Map.of("expectedVersion",0)));
        var e2e=Path.of(System.getenv("DESK_BROWSER_STAGE")).toRealPath().resolve("e2e");
        var process=new ProcessBuilder("node","node_modules/@playwright/test/cli.js","test","--config","tests/helpers/desk-browser.config.ts","support-audit-layout.spec.ts").directory(e2e.toFile());
        var env=process.environment();env.put("THI360_ADMIN_URL",ORIGIN);env.put("THI360_API_URL","http://localhost:"+apiPort);
        env.put("DESK_FILTER_LAYOUT_CASE",mapper.writeValueAsString(Map.of("operator",operator,"password",PASSWORD,"ticket",ticket)));
        runBrowser(process, 4);
    }

    @Test
    @EnabledIfEnvironmentVariable(named="DESK_BROWSER_SCOPE", matches="journal")
    void journalReturnsToFilteredSource() throws Exception {
        var learner=login(false,ANDROID);
        var attempt=attemptTicket(learner);
        var ticket=ok(send(login(false,ANDROID),ANDROID,TICKETS,Map.of("category","ORDER","description","Journal order enquiry",
                "source",Map.of("kind","ORDER","id",attempt.orderId()),"requestKey",key()))).required("ticketId").asText();
        var supervisor=agent(QUEUE,"SUPPORT.VIEW","SUPPORT.MODIFY","ORDER.VIEW","AUDIT.VIEW","GRADING.VIEW");
        assertThat(jdbc.update("INSERT INTO identity.user_permission(user_id,permission_id,reason) SELECT ?,id,'Journal browser fixture' FROM identity.permission WHERE code='ATTEMPT.VIEW'",account.getId())).isOne();
        var e2e=Path.of(System.getenv("DESK_BROWSER_STAGE")).toRealPath().resolve("e2e");
        var process=new ProcessBuilder("node","node_modules/@playwright/test/cli.js","test","--config","tests/helpers/desk-browser.config.ts","operations/desk-journal-roundtrip.spec.ts")
                .directory(e2e.toFile());
        var env=process.environment();
        env.put("THI360_ADMIN_URL",ORIGIN);env.put("THI360_WEB_URL",ORIGIN);env.put("THI360_API_URL","http://localhost:"+apiPort);
        env.put("THI360_DEV_PLATFORM_PASSWORD",TEST_PLATFORM_PASSWORD);
        env.put("DESK_BROWSER_CASE",mapper.writeValueAsString(Map.of("supervisor",supervisor,"ticket",ticket,"orderCode",attempt.orderCode(),"password",PASSWORD,"attempt",attempt)));
        runBrowser(process, 5);
    }

    @Test
    @EnabledIfEnvironmentVariable(named="DESK_BROWSER_SCOPE", matches="incident")
    void incidentMembershipAt320() throws Exception {
        var ownerA=account.getId();
        var ticketA=create(login(false,ANDROID),ANDROID);
        newAccount();
        var ownerB=account.getId();
        var ticketB=create(login(false,ANDROID),ANDROID);
        assertThat(ownerA).isNotEqualTo(ownerB);
        var supervisor=agent(QUEUE,"SUPPORT.VIEW","SUPPORT.MODIFY");
        var colleague=agent(QUEUE,"SUPPORT.VIEW","SUPPORT.MODIFY");
        var outside=agent(UUID.randomUUID(),"SUPPORT.VIEW","SUPPORT.MODIFY");
        var e2e=Path.of(System.getenv("DESK_BROWSER_STAGE")).toRealPath().resolve("e2e");
        var process=new ProcessBuilder("node","node_modules/@playwright/test/cli.js","test","--config","tests/helpers/desk-browser.config.ts","operations/desk-incident-membership.spec.ts")
                .directory(e2e.toFile());
        var env=process.environment();
        env.put("THI360_ADMIN_URL",ORIGIN);env.put("THI360_API_URL","http://localhost:"+apiPort);
        env.put("DESK_BROWSER_CASE",mapper.writeValueAsString(Map.of("supervisor",supervisor,"first",colleague,"second",outside,"password",PASSWORD,
                "incident",Map.of("first",ticketA,"second",ticketB,"ownerA",ownerA,"ownerB",ownerB))));
        runBrowser(process, 4);
    }

    @Test void transferChangesTwoOpenDesks() throws Exception {
        var learner=login(false,ANDROID);
        var attempt=attemptTicket(learner);
        var pending=pendingGrant(learner);
        var orderId=attempt.orderId();var orderCode=attempt.orderCode();
        var ticket=UUID.fromString(ok(send(learner,ANDROID,TICKETS,Map.of("category","ORDER","description","Order enquiry",
                "source",Map.of("kind","ORDER","id",orderId),"requestKey",key()))).required("ticketId").asText());
        var ownerA=account.getId();
        var incidentTicketA=create(learner,ANDROID);
        newAccount();
        var ownerB=account.getId();
        var incidentTicketB=create(login(false,ANDROID),ANDROID);
        assertThat(ownerA).isNotEqualTo(ownerB);
        var incidentCase=Map.of("first",incidentTicketA,"second",incidentTicketB,"ownerA",ownerA,"ownerB",ownerB);
        var destination=UUID.randomUUID();
        var first=agent(QUEUE,"SUPPORT.VIEW","SUPPORT.MODIFY","AUDIT.VIEW");
        // Record the evidence as the agent who already owns this queue's workflow permissions.
        var operator=login(true,null);
        String clockPath="/api/v1/admin/support/tickets/"+ticket;
        ok(send(operator,null,clockPath+"/channel-receipts",Map.of("expectedVersion",0,"channel","EMAIL",
                "sourceReference","desk-technical-"+key(),"receivedAt","2020-12-10T01:00:00Z")));
        String evidence=clockPath+"/refund-clock/evidence";
        ok(send(operator,null,evidence,Map.of("expectedVersion",1,"kind","INCIDENT","effectiveAt","2020-12-10T02:00:00Z","evidenceId",UUID.randomUUID())));
        ok(send(operator,null,evidence,Map.of("expectedVersion",2,"kind","EMAIL","effectiveAt","2020-12-10T02:30:00Z",
                "emailFields",List.of("LOGIN_NAME"),"evidenceId",UUID.randomUUID())));
        ok(send(operator,null,evidence,Map.of("expectedVersion",3,"kind","EMAIL","effectiveAt","2020-12-10T03:00:00Z",
                "emailFields",List.of("ORDER_CODE","LOGIN_NAME","DESCRIPTION"),"evidenceId",UUID.randomUUID())));
        var second=agent(destination,"SUPPORT.VIEW","SUPPORT.MODIFY");
        var supervisor=agent(QUEUE,"SUPPORT.VIEW","SUPPORT.MODIFY","ORDER.VIEW","AUDIT.VIEW","GRADING.VIEW");
        // Set up all grants before the supervisor's first session resolves its permissions.
        assertThat(jdbc.update("INSERT INTO identity.user_permission(user_id,permission_id,reason) SELECT ?,id,'Desk browser fixture' FROM identity.permission WHERE code='ATTEMPT.VIEW'",account.getId())).isOne();
        jdbc.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'QUEUE',?)",account.getId(),destination.toString());
        var e2e=Path.of(System.getenv("DESK_BROWSER_STAGE")).toRealPath().resolve("e2e");
        var process=new ProcessBuilder("node","node_modules/@playwright/test/cli.js","test","--config","tests/helpers/desk-browser.config.ts")
            .directory(e2e.toFile());
        var env=process.environment();
        env.put("THI360_ADMIN_URL",ORIGIN);env.put("THI360_WEB_URL",ORIGIN);env.put("THI360_API_URL","http://localhost:"+apiPort);
        env.put("THI360_DEV_PLATFORM_PASSWORD",TEST_PLATFORM_PASSWORD);
        if ("transfer".equals(System.getenv("DESK_BROWSER_SCOPE"))) process.command().add("admin-support-desk.spec.ts");
        env.put("DESK_BROWSER_CASE",mapper.writeValueAsString(Map.of("first",first,"second",second,
            "supervisor",supervisor,"ticket",ticket,"password",PASSWORD,"destination",destination,"orderCode",orderCode,"attempt",attempt,"incident",incidentCase,"grantTicket",pending.ticket())));
        runBrowser(process, 4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.entitlement_grant WHERE order_id=?",Integer.class,pending.order())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.refund WHERE order_id=?",Integer.class,pending.order())).isZero();
        assertThat(jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id=?",UUID.class,ticket)).isEqualTo(destination);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support.workflow_change WHERE ticket_id=? AND action='ASSIGN'",Integer.class,ticket)).isOne();
    }
}
