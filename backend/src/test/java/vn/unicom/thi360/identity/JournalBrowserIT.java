package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.application.*;
import vn.unicom.thi360.audit.infrastructure.*;
import vn.unicom.thi360.audit.infrastructure.capture.OperationTransitions;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.*;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.refund.application.MoneyAudit;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.shared.outbox.*;

@EnabledIfEnvironmentVariable(named="JOURNAL_PHASE",matches="smoke|common|trace|detail")
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties="server.address=127.0.0.1")
class JournalBrowserIT extends SupportHttpFixture {
    @LocalServerPort int apiPort;
    @Autowired AuditRecorder recorder;
    @Autowired AuditPartitionManager partitions;
    @Autowired AuditProperties properties;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AutowireCapableBeanFactory factory;
    @Autowired OperationTransitions transitions;
    @Autowired OutboxPublisher publisher;
    @Autowired OutboxRelay relay;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired PaymentRepository payments;
    static final String ORIGIN="http://localhost:"+port();
    static int port(){try(var s=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){return s.getLocalPort();}catch(Exception e){throw new IllegalStateException(e);}}
    @DynamicPropertySource static void origin(DynamicPropertyRegistry r){r.add("thi360.security.admin-origins[0]",()->ORIGIN);}
    void drain(){for(int i=0;i<100;i++)if(relay.relayBatch()==0)return;throw new IllegalStateException("outbox did not drain");}
    Map<String,Object> identity(String... permissions){
        newAccount();staff(QUEUE,permissions);
        return Map.of("id",account.getId(),"username",account.getUsername());
    }
    @Test void registeredPhase() throws Exception {
        var stage=Path.of(System.getenv("JOURNAL_STAGE")).toRealPath();
        var phase=System.getenv("JOURNAL_PHASE");
        mapper.writeValue(Path.of(System.getenv("JOURNAL_RECORD_DIR"),"java-owner.json").toFile(),Map.of("javaPid",ProcessHandle.current().pid(),"admin",ORIGIN,"apiUrl","http://localhost:"+apiPort,"phase",phase));
        var seed=new LinkedHashMap<String,Object>();
        seed.put("viewer",identity("AUDIT.VIEW","ORDER.VIEW","CLASS.VIEW","QUESTION.VIEW","QUESTION.MODIFY","ATTEMPT.VIEW","GRADING.VIEW","USER.VIEW","USER.ASSIGN"));
        var session=login(true,null);
        var f=new CommerceTestFixtures(jdbc,mapper,catalog,promotions,testSecuritySupport);
        try {
            if(phase.equals("detail")){
                var original=question(session);
                // Put the historical edit on page two without changing its time, actor or revisions.
                assertThat(jdbc.update("""
                    INSERT INTO audit.audit_event(id,occurred_at,actor_type,actor_id,module,action,target_type,target_id,outcome,reason)
                    SELECT ('f'||substr(replace(e.id::text,'-',''),2,19)||lpad(to_hex(n),12,'0'))::uuid,
                        e.occurred_at,e.actor_type,e.actor_id,e.module,e.action,e.target_type,e.target_id,e.outcome,'Adjacent fixture receipt'
                    FROM audit.audit_event e CROSS JOIN generate_series(1,103) n WHERE e.id=?
                    """,original.get("eventId"))).isEqualTo(103);
                seed.put("question",original);
            }
            if(phase.equals("common")){
                seed.put("question",question(session));
                seed.put("payments",paymentCases(f));
                seed.put("revokee",identity("QUESTION.VIEW"));
                assertThat(jdbc.update("insert into identity.user_permission(user_id,permission_id,reason) select ?,id,'JOURNAL fixture' from identity.permission where code='AUDIT.VIEW'",account.getId())).isOne();
            }
            if(phase.equals("trace")){
                seed.put("restricted",identity("AUDIT.VIEW","ORDER.VIEW","CLASS.VIEW"));
                // A TRACE provider must run its writers against this Spring context, before returning coordinates.
                var providers=ServiceLoader.load(JournalTraceSeed.class).stream().limit(2).toList();
                var supplied=System.getenv("JOURNAL_TRACE_RELAY");
                if(supplied!=null){
                    assertThat(providers).as("exactly one relay source").isEmpty();
                    var file=Path.of(supplied).toRealPath();byte[] bytes;
                    try(var in=Files.newInputStream(file)){bytes=in.readNBytes(32769);}
                    assertThat(bytes.length).isBetween(2,32768);
                    var digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
                    assertThat(java.util.HexFormat.of().formatHex(digest)).isEqualTo(System.getenv("JOURNAL_TRACE_SHA256"));
                    seed.put("relay",mapper.readTree(bytes));
                }else{
                    assertThat(providers).as("missing same-database TRACE writer/relay; no browser started").hasSize(1);
                    seed.put("relay",providers.getFirst().get().produce(factory));
                }
                drain();
            }
            seed.put("password",PASSWORD);
            var pb=new ProcessBuilder("node","tests/helpers/journal-browser/launch.mjs").directory(stage.resolve("e2e").toFile())
                .redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT);
            pb.environment().put("THI360_API_URL","http://localhost:"+apiPort);
            pb.environment().put("THI360_ADMIN_URL",ORIGIN);
            pb.environment().put("JOURNAL_OWNER_PID",String.valueOf(ProcessHandle.current().pid()));
            var child=pb.start();
            try{
                try(var stream=child.getOutputStream()){mapper.writeValue(stream,seed);}
                assertThat(child.waitFor(11,TimeUnit.MINUTES)).as("bounded fixture/browser phase").isTrue();
                assertThat(child.exitValue()).as("fixture or browser failure; see phase receipt").isZero();
            }finally{
                if(child.isAlive()){
                    var descendants=child.toHandle().descendants().toList();
                    descendants.reversed().forEach(ProcessHandle::destroyForcibly);child.destroyForcibly();
                    assertThat(child.waitFor(10,TimeUnit.SECONDS)).isTrue();
                    assertThat(descendants).noneMatch(ProcessHandle::isAlive);
                }
            }
        }finally{f.cleanup();}
    }

    Map<String,Object> question(Session user) throws Exception{
        var body=mapper.readTree("""
        {"type":"SINGLE_CHOICE","subjectCode":"TOAN","gradeCode":"G10","difficultyCode":"NB","taskTypeCode":"SINGLE","content":"<p>Initial</p>","body":{"type":"SINGLE_CHOICE","options":[{"id":"o1","content":"<p>A</p>","correct":true},{"id":"o2","content":"<p>B</p>","correct":false}]}}
        """);
        var path="/api/v1/admin/questions";
        var res=mockMvc.perform(user.authorize(post(path)).header("Origin",ORIGIN).header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)))
            .andExpect(status().isCreated()).andReturn().getResponse();
        UUID id=UUID.fromString(mapper.readTree(res.getContentAsByteArray()).at("/summary/id").asText());
        Map<String,Object> first=null;
        for(int edit=0;edit<2;edit++){
            var rev=jdbc.queryForObject("select revision from questionbank.question where id=?",Long.class,id);
            mockMvc.perform(user.authorize(put(path+"/"+id)).header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("expectedRevision",rev,"content","<p>Edit "+edit+"</p>","body",body.get("body"))))).andExpect(status().isOk());
            drain();
            var rows=jdbc.queryForList("select id, before->>'versionId' as before_id,after->>'versionId' as after_id from audit.audit_event where target_id=? and action='QUESTION.UPDATE' order by occurred_at,id",id.toString());
            assertThat(rows).hasSize(edit+1);
            var r=rows.get(edit);
            assertThat(r.get("before_id")).isNotNull().isNotEqualTo(r.get("after_id"));
            if(edit==0) first=Map.of("id",id,"eventId",r.get("id"),"before",r.get("before_id"),"after",r.get("after_id"));
            else assertThat(first.get("after")).isEqualTo(r.get("before_id"));
        }
        return first;
    }

    List<Map<String,Object>> paymentCases(CommerceTestFixtures f){
        var tx=new TransactionTemplate(transactions);
        Instant old=Instant.parse("2014-06-02T12:00:00Z");
        var historical=new AuditRecorderImpl(publisher,Clock.fixed(old,ZoneOffset.UTC),transitions);
        tx.executeWithoutResult(s->partitions.ensureQuarterPartitionFor(old));
        var buyer=f.createLearner();var exam=f.insertOnSaleProduct("HSA",120000,2);
        var out=new ArrayList<Map<String,Object>>();
        for(boolean archive:List.of(true,false)){
            var order=f.insertStubOrder(buyer,exam,OrderState.PAID,PaymentMethod.VNPAY,120000,null,Instant.now());
            var payment=f.insertStubPayment(order,1,120000,PaymentState.SUCCEEDED);
            tx.executeWithoutResult(s->MoneyAudit.collection(archive?historical:recorder,payments.findById(payment.id()).orElseThrow(),false));drain();
            UUID receipt=jdbc.queryForObject("select event_id from audit.operation_transition where module='commerce' and target_type='PAYMENT' and transition_key=? and target_id=?",UUID.class,"PAYMENT_CONFIRMED:"+payment.id(),payment.id());
            String code=jdbc.queryForObject("select code from commerce.payment_lookup_code where payment_id=?",String.class,payment.id());
            var row=new LinkedHashMap<String,Object>();row.put("code",code);row.put("eventId",receipt);row.put("paymentId",payment.id());
            if(archive){
                var job=new AuditArchiveJob(partitions,properties,recorder,transactions,Clock.fixed(Instant.parse("2018-01-01T00:00:00Z"),ZoneOffset.UTC));
                assertThat(job.run().archivedPartitions()).contains("audit_event_2014q2");
                row.put("from",old.minusSeconds(1).toString());row.put("to",old.plusSeconds(1).toString());
            }
            out.add(row);
        }
        return out;
    }
}
