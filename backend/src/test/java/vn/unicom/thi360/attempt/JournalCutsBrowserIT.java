package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.*;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

@EnabledIfEnvironmentVariable(named="JOURNAL_PHASE",matches="cuts")
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1","thi360.commerce.scheduling.enabled=false"})
class JournalCutsBrowserIT extends AbstractAttemptDsIT {
    static final String ORIGIN=JournalBrowserProbe.origin();
    @DynamicPropertySource static void localReader(DynamicPropertyRegistry r){
        r.add("thi360.keycloak.url",()->ensureKeycloakStarted().getAuthServerUrl());
        r.add("thi360.security.admin-origins[0]",()->ORIGIN);
        r.add("spring.datasource.hikari.maximum-pool-size",()->10);
    }
    @LocalServerPort int port;
    @Autowired KeycloakIdentityClient identity;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired PaymentOutcomeApplier paymentWriter;
    @Autowired OutboxRelay outbox;
    @Autowired AuditRecorder audit;
    @Autowired TransactionTemplate transactions;

    @Test void distinctTerminalBranchesHideUnavailableIdentifiers() throws Exception {
        var student=createStudent("journal-class");
        var tag=UUID.randomUUID().toString().substring(0,8);
        var http=mockMvc.perform(post("/api/v1/admin/classes").with(asUser(Permissions.CLASS_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsBytes(Map.of("code","TRACE-"+tag,"name","Trace "+tag))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var room=UUID.fromString(objectMapper.readTree(http.getContentAsByteArray()).required("id").asText());
        mockMvc.perform(post("/api/v1/admin/classes/{id}/members",room).with(asUser(Permissions.CLASS_MODIFY)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("userIds",List.of(student))))).andExpect(status().isOk());
        var exam=AttemptTestFixtures.dsExamId(jdbc,"DS-HSA-PART-MATH-MINI");
        http=mockMvc.perform(post("/api/v1/admin/classes/{classId}/exam-assignments",room).with(asUser(Permissions.CLASS_MODIFY))
                .header("Idempotency-Key",UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(Map.of("examIds",List.of(exam),"attemptsGranted",2,
                    "resultView","SCORE_AND_ANSWERS","autoGrantNewMembers",true,"note","Journal class grant"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var assigned=UUID.fromString(objectMapper.readTree(http.getContentAsByteArray()).at("/assignments/0/id").asText());
        var grant=jdbc.queryForObject("SELECT id FROM commerce.entitlement_grant WHERE class_assignment_id=?",UUID.class,assigned);
        var entitlement=jdbc.queryForObject("SELECT entitlement_id FROM commerce.entitlement_grant WHERE id=?",UUID.class,grant);
        var used=startAndAwaitOpen(student,UUID.randomUUID().toString(),entitlement,null);
        assertThat(used.getGrantId()).isEqualTo(grant);
        var session=claimSession(student,used.getId());
        assertThat(performSubmit(student,used.getId(),UUID.randomUUID().toString(),session,null)
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT state FROM commerce.entitlement_usage WHERE grant_id=? AND attempt_id=?",
                String.class,grant,used.getId())).isEqualTo("USED");
        var fixtures=new CommerceTestFixtures(jdbc,objectMapper,catalog,promotions,testSecuritySupport);
        try{
            mutableClock.setAt(Instant.now());
            var product=fixtures.insertOnSaleProduct("HSA",120000,2);
            var purchase=fixtures.insertStubOrder(fixtures.createLearner(),product,OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,120000,mutableClock.instant().plusSeconds(900),null);
            var pay=fixtures.insertStubPayment(purchase,1,120000,PaymentState.CREATED);
            assertThat(paymentWriter.applyIpnOutcome(pay.id(),purchase.id(),Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","00"),Map.of()).rspCode()).isEqualTo("00");
            // A historical event whose attempt no longer has a reconstructible grant.
            var legacy=UUID.randomUUID();var change=UUID.randomUUID();
            transactions.executeWithoutResult(tx->audit.record(AuditEvent.Operation.ATTEMPT_FAULT_MARKED.on(legacy,change).build()));
            for(int i=0;i<1000;i++){if(outbox.relayBatch()==0)break;}
            var classReceipt=event("CLASS_GRANT_CREATED",grant);
            var paymentReceipt=event("PAYMENT_CONFIRMED",pay.id());
            var oldReceipt=event("ATTEMPT_FAULT_MARKED",legacy);
            var cuts=List.of(
                Map.of("state","NOT_APPLICABLE","eventId",classReceipt,"concealed",pay.id(),"negativeControlReceipt",paymentReceipt),
                Map.of("state","NOT_YET","eventId",paymentReceipt,"concealed",grant,"negativeControlReceipt",classReceipt),
                Map.of("state","MISSING_SOURCE","eventId",oldReceipt,"concealed",grant,"negativeControlReceipt",classReceipt),
                Map.of("state","RESTRICTED","eventId",classReceipt,"concealed",used.getId()));
            String password="Fixture!"+UUID.randomUUID();
            var full=JournalBrowserProbe.reader(jdbc,identity,password,"AUDIT.VIEW","CLASS.VIEW","ORDER.VIEW","ATTEMPT.VIEW");
            var limited=JournalBrowserProbe.reader(jdbc,identity,password,"AUDIT.VIEW","CLASS.VIEW","ORDER.VIEW");
            JournalBrowserProbe.run(objectMapper,ORIGIN,port,Map.of("viewer",full,"restricted",limited,"password",password,"terminal",cuts));
        }finally{fixtures.cleanup();}
    }
    UUID event(String action,UUID target){
        return jdbc.queryForObject("SELECT id FROM audit.audit_event WHERE action=? AND target_id=?",UUID.class,action,target.toString());
    }
}
