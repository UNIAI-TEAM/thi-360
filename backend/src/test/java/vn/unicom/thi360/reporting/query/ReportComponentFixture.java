package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.databind.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import vn.unicom.thi360.ai.spi.AiReportSource;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.ledger.JdbcCashLedger;
import vn.unicom.thi360.shared.api.*;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.spi.SupportReportSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Isolated downstream HTTP + PostgreSQL slice. ACCESS, job grants and row bindings are controlled boundaries;
 * production authentication/authorization must also run on the final integrated application. */
@SpringJUnitConfig(ReportComponentFixture.Config.class)
abstract class ReportComponentFixture {
    @org.springframework.boot.test.context.TestConfiguration
    @EnableTransactionManagement(proxyTargetClass=true)
    @Import({AppliedReports.class,ReportController.class,ReportSources.class,ReportLearning.class,SnapshotOrderEvidence.class,JdbcCashLedger.class,
            LedgerCashSelection.class,OriginalCashFields.class,CurrentCashSourceRead.class,CashSourceReportController.class})
    static class Config {
        @Bean(initMethod="start",destroyMethod="stop") PostgreSQLContainer<?> pg() { return new PostgreSQLContainer<>("postgres:16-alpine"); }
        @Bean DataSource dataSource(PostgreSQLContainer<?> pg) {
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());
            Flyway.configure().dataSource(ds).schemas("reporting","audit")
                    .locations("classpath:db/migration/audit","classpath:db/migration/reporting")
                    .placeholders(Map.of("auditAppRole",pg.getUsername())).load().migrate();
            return ds;
        }
        @Bean JdbcTemplate jdbc(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean DataSourceTransactionManager tx(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean ObjectMapper json() { return new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS); }
        @Bean OperationsAccess access() { return mock(OperationsAccess.class); }
        @Bean vn.unicom.thi360.identity.spi.SupportReportScope supportScope() {
            return mock(vn.unicom.thi360.identity.spi.SupportReportScope.class);
        }
        @Bean CashDestinationFields fieldPolicy() { return mock(CashDestinationFields.class); }
        @Bean AuditRecorder audit() { return mock(AuditRecorder.class); }
        @Bean AiReportSource aiSource() { return mock(AiReportSource.class); }
        @Bean SupportReportSource supportSource() { return mock(SupportReportSource.class); }
        @Bean ReportSourceBindings.OrderVisibility orderPolicy() { return mock(ReportSourceBindings.OrderVisibility.class); }
    }
    @Autowired ReportController controller;
    @Autowired AppliedReports reports;
    @Autowired CashSourceReportController cashController;
    @Autowired SavedCashSourceFields cash;
    @Autowired CashDestinationFields fieldPolicy;
    final Map<UUID, Set<CashDestinationFields.Field>> fieldGrants = new HashMap<>();
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired DataSourceTransactionManager tx;
    @Autowired OperationsAccess access;
    @Autowired ReportSourceBindings.OrderVisibility policy;
    @Autowired AiReportSource aiSource;
    @Autowired SupportReportSource supportSource;
    static final String ROOT = "/api/v1/admin/reports";
    static final Instant DAY = Instant.parse("2020-12-02T01:00:00Z");
    final Session owner = new Session(UUID.randomUUID(),Realm.APP,"test");
    final UUID product = UUID.randomUUID(), buyer = UUID.randomUUID();
    final Map<UUID,Long> visible = new HashMap<>();
    MockMvc http;
    @BeforeEach void setup() {
        reset(access,policy,fieldPolicy,aiSource,supportSource);
        when(aiSource.summarize(any(),any(),any(),any())).thenReturn(new AiReportSource.Summary(0,0,0,0,0,0));
        when(supportSource.summarize(any(),any(),any(),anyBoolean(),anySet())).thenReturn(new SupportReportSource.Summary(0,0,0,0));
        when(access.currentSession()).thenReturn(owner);
        when(access.reportGroups(owner)).thenReturn(EnumSet.allOf(MetricGroup.class));
        when(access.scopeVersion(owner)).thenReturn(1L);
        when(policy.versions(eq(owner),anySet())).thenAnswer(inv -> {
            var subset = new HashMap<>(visible);
            subset.keySet().retainAll(inv.<Set<UUID>>getArgument(1));
            return Map.copyOf(subset);
        });
        when(fieldPolicy.fields(eq(new CashDestinationFields.Binding(CashDestinationFields.V1,owner,1)),anySet())).thenAnswer(inv -> {
            var granted = new HashMap<UUID, Set<CashDestinationFields.Field>>();
            for (var pin : inv.<Set<CashDestinationFields.Pin>>getArgument(1))
                if (fieldGrants.containsKey(pin.transitionId())) granted.put(pin.transitionId(),fieldGrants.get(pin.transitionId()));
            return Optional.of(granted);
        });
        http = MockMvcBuilders.standaloneSetup(controller,cashController).setControllerAdvice(
                new ReportSnapshotExpiredAdvice(vn.unicom.thi360.shared.web.AppMessages.defaultInstance()),
                new GlobalExceptionHandler(new StaticMessageSource())).build();
    }
    JsonNode body(ResultActions result) throws Exception { return json.readTree(result.andReturn().getResponse().getContentAsByteArray()); }
    JsonNode apply(MetricGroup group) throws Exception {
        var f = json.createObjectNode().put("fromDate","2020-12-01").put("toDate","2020-12-03").put("group",group.name());
        if (group == MetricGroup.COMMERCE) f.putObject("product").put("type","BUNDLE").put("id",product.toString());
        var request = json.createObjectNode().put("filterVersion",1);
        request.set("filter",f);
        return body(http.perform(post(ROOT+"/snapshots").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(request))).andExpect(status().isOk()));
    }
    ResultActions read(String id,String suffix) throws Exception { return http.perform(get(ROOT+"/snapshots/"+id+suffix)); }
    ReportFilter cashFilter() {
        return new ReportFilter(MetricGroup.COMMERCE,LocalDate.parse("2020-12-01"),LocalDate.parse("2020-12-03"),
                null,null,new vn.unicom.thi360.reporting.ledger.LedgerProjection.Product(
                vn.unicom.thi360.reporting.ledger.LedgerProjection.ProductType.BUNDLE,product),null,null,null,null);
    }
    JsonNode cashPage(UUID id,UUID cursor) throws Exception {
        return body(read(id.toString(),"/cash-source-fields?size=1"+(cursor==null?"":"&cursor="+cursor))
                .andExpect(status().isOk()));
    }
    record Source(UUID order,UUID payment,UUID refund,UUID transition) {}
    Source collect(long amount, Instant time) {
        var order=UUID.randomUUID(); var payment=UUID.randomUUID(); var transition=UUID.randomUUID();
        new TransactionTemplate(tx).executeWithoutResult(status -> {
            db.update("""
                    INSERT INTO reporting.cash_order_history(history_id,observed,order_id,buyer_id,product_type,product_id,channel,bucket,
                    created_at,effective_at,paid_at) VALUES (?,?,?,?,'BUNDLE',?,'WEB','OTHER',?,?,?)
                    """,UUID.randomUUID(),advance(),order,buyer,product,Timestamp.from(time),Timestamp.from(time),Timestamp.from(time));
            movement(order,payment,null,transition,null,"PRIMARY",amount,time);
        });
        visible.put(order,1L);
        return new Source(order,payment,null,transition);
    }
    Source refund(Source base,long amount,Instant time) {
        var refund=UUID.randomUUID(); var id=UUID.randomUUID();
        new TransactionTemplate(tx).executeWithoutResult(s -> movement(base.order,base.payment,refund,id,null,"REFUND_PRIMARY",amount,time));
        return new Source(base.order,base.payment,refund,id);
    }
    void reverse(Source original,long amount,Instant time) {
        new TransactionTemplate(tx).executeWithoutResult(s -> movement(original.order,original.payment,original.refund,
                UUID.randomUUID(),original.transition,"REVERSAL",amount,time));
    }
    long advance() {
        return db.queryForObject("""
                UPDATE reporting.cash_checkpoint
                SET watermark=watermark+1,
                    synced_at=GREATEST(COALESCE(synced_at, '-infinity'::timestamptz), statement_timestamp())
                WHERE singleton RETURNING watermark
                """,Long.class);
    }
    void movement(UUID order,UUID payment,UUID refund,UUID id,UUID correction,String kind,long vnd,Instant when) {
        fieldGrants.put(id,Set.of(refund==null ? CashDestinationFields.Field.PAYMENT_AMOUNT_VND :
                correction==null ? CashDestinationFields.Field.REFUND_AMOUNT_VND : CashDestinationFields.Field.REVERSAL_AMOUNT_VND));
        db.update("""
                INSERT INTO reporting.cash_movement(transition_id,observed,order_id,payment_id,refund_id,corrects_id,
                kind,excess,amount_vnd,confirmed_at) VALUES (?,?,?,?,?,?,?,false,?,?)
                """,id,advance(),order,payment,refund,correction,kind,vnd,Timestamp.from(when));
    }
    long measure(JsonNode summary,String key) {
        var value=summary.path("totals").path(key).path("value");
        assertTrue(value.isIntegralNumber(),key); return value.longValue();
    }
}
