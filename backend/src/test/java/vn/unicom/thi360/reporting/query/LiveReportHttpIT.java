package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEventView;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.*;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.reporting.ledger.CashLedgerImporter;
import vn.unicom.thi360.reporting.metric.MetricFactHistory;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Feed;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.SecurityProperties;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the application HTTP filter chain, live session, real role and group rows.
 * Commerce setup delivers confirmed outcomes to the real application service; no REPORT or LEDGER rows are seeded. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties="thi360.reporting.ledger.scheduling.enabled=false")
@Import(LiveReportHttpIT.ReaderProbe.class)
class LiveReportHttpIT extends AbstractKeycloakIntegrationTest {
    @Autowired KeycloakIdentityClient keycloak;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired SecurityProperties security;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired PaymentOutcomeApplier payments;
    @Autowired CashLedgerImporter importer;
    @Autowired MetricFactHistory metrics;
    @Autowired ReaderProbe probe;
    @Autowired ReportSnapshotReader reader;
    @Autowired SessionStore sessions;
    @LocalServerPort int port;
    final HttpClient client=HttpClient.newHttpClient();
    static final String ROOT="/api/v1/admin/reports";

    /** Test adapter to enter the reader with a real HTTP session. No production export jobs or bytes. */
    @TestComponent @RestController @RequestMapping("/api/v1/fixture/report-reader")
    static class ReaderProbe {
        final ReportSnapshotReader reader;
        final Map<UUID,ReportSnapshotReader.Binding> bindings=new java.util.concurrent.ConcurrentHashMap<>();
        final SavedCashSourceFields cash;
        final Map<UUID,SavedCashSourceFields.Binding> held=new java.util.concurrent.ConcurrentHashMap<>();
        ReaderProbe(ReportSnapshotReader reader,SavedCashSourceFields cash) { this.reader=reader;this.cash=cash; }
        @PostMapping("/{id}/cash-bind") UUID cashBind(@PathVariable UUID id){
            var b=cash.prepare(id);var handle=UUID.randomUUID();held.put(handle,b);return handle;
        }
        @GetMapping("/{id}/cash-status") void cashStatus(@PathVariable UUID id){cash.requireStatus(held.get(id));}
        @GetMapping("/{id}/cash-download") void cashDownload(@PathVariable UUID id){cash.requireDownload(held.get(id));}
        @PostMapping("/{id}/bind") UUID bind(@PathVariable UUID id,@RequestParam ReportDetail level,
                @RequestParam(required=false) String metric) {
            var binding=reader.prepareExport(id,level,metric);
            var handle=UUID.randomUUID(); bindings.put(handle,binding); return handle;
        }
        @GetMapping("/{handle}/download-check") void check(@PathVariable UUID handle) {
            var b=bindings.get(handle); if (b==null) throw new ForbiddenException();
            reader.requireDownload(b);
        }
    }

    private record Actor(UUID id,UUID roleId,String cookies,String name,String password) {}
    private HttpResponse<String> call(String path,String request,String cookies) throws Exception {
        return call(request==null ? "GET" : "POST",path,request,cookies);
    }
    private HttpResponse<String> call(String method,String path,String request,String cookies) throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path))
                .timeout(Duration.ofSeconds(45)).header("Origin",security.adminOrigins().getFirst());
        if (cookies!=null) {
            b.header("Cookie",cookies);
            if (request!=null) for (String cookie:cookies.split("; ")) {
                String prefix=AuthCookieService.XSRF_COOKIE+"=";
                if (cookie.startsWith(prefix)) b.header(AuthCookieService.XSRF_HEADER,cookie.substring(prefix.length()));
            }
        }
        if (request!=null) b.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(request));
        return client.send(b.build(),HttpResponse.BodyHandlers.ofString());
    }
    private Actor actor(String group,String... extraPermissions) throws Exception {
        String name="report."+UUID.randomUUID(), password="Rp!a7"+UUID.randomUUID();
        UUID id=keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(name,null,"Report","Test",password,true,false,true));
        db.update("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?,?,?,?, 'REPORT test',1,2)
                """,id,name,name,name);
        UUID role=UUID.randomUUID();
        db.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",role,name,name,name);
        db.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)",id,role);
        assertEquals(1,db.update("""
                INSERT INTO identity.role_permission(role_id,permission_id)
                SELECT ?,id FROM identity.permission WHERE code='REPORT.VIEW'
                """,role));
        for (String code:extraPermissions) assertEquals(1,db.update("""
                INSERT INTO identity.role_permission(role_id,permission_id)
                SELECT ?,id FROM identity.permission WHERE code=?
                """,role,code));
        db.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'METRIC',?)",id,group);
        var login=call("/api/v1/auth/login",json.writeValueAsString(Map.of("identifier",name,"password",password)),null);
        assertEquals(200,login.statusCode(),"real login");
        String cookies=login.headers().allValues("Set-Cookie").stream().map(c -> c.split(";",2)[0]).collect(Collectors.joining("; "));
        assertTrue(cookies.contains(AuthCookieService.ACCESS_TOKEN_COOKIE+"="),"access cookie");
        return new Actor(id,role,cookies,name,password);
    }

    @Test void liveCommerceGrantReadsCommittedCashButNotOrderDetailsAndRevocationClosesM1() throws Exception {
        var viewer=actor("COMMERCE");
        var other=actor("COMMERCE");
        var commerce=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var buyer=commerce.createLearner();
        var product=commerce.insertOnSaleProduct("HSA",120000,2);
        var date=LocalDate.now(ZoneId.of(ReportFilter.ZONE));
        String query=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of(
                "group","COMMERCE","fromDate",date.minusDays(1).toString(),"toDate",date.plusDays(1).toString(),
                "product",Map.of("type","EXAM","id",product.examId()))));
        pay(commerce,buyer,product);
        var first=apply(viewer,query);
        String m1=ROOT+"/snapshots/"+first.required("snapshotId").asText();
        assertEquals(120000,first.at("/totals/net/value").longValue());
        assertEquals(1,first.at("/totals/people/value").longValue());
        assertEquals(403,call(m1,null,other.cookies).statusCode());
        pay(commerce,buyer,product);
        var next=apply(viewer,query);
        assertEquals(240000,next.at("/totals/net/value").longValue());
        assertEquals(2,next.at("/totals/paidOrders/value").longValue());
        assertEquals(1,next.at("/totals/people/value").longValue());
        var old=call(m1,null,viewer.cookies);
        assertEquals(200,old.statusCode());
        assertEquals(first,json.readTree(old.body()));
        assertFalse(old.body().contains(buyer.id().toString()));
        assertEquals(1,db.update("DELETE FROM identity.ops_group_grant WHERE realm='APP' AND principal_id=? AND kind='METRIC' AND group_key='COMMERCE'",viewer.id));
        var denied=call(m1,null,viewer.cookies);
        assertEquals(403,denied.statusCode());
        assertFalse(json.readTree(denied.body()).has("totals"));
    }
    private JsonNode apply(Actor actor,String query) throws Exception {
        var response=call(ROOT+"/snapshots",query,actor.cookies);
        assertEquals(200,response.statusCode(),"apply with actual REPORT.VIEW and commerce group");
        return json.readTree(response.body());
    }

    @Test void exportBindsRealOwnerSessionAppliedFilterAndCashCutAcrossLaterImportsAndSessionLoss() throws Exception {
        var owner=actor("COMMERCE","REPORT.EXPORT");
        var stranger=actor("COMMERCE","REPORT.EXPORT");
        var commerce=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var buyer=commerce.createLearner();
        var product=commerce.insertOnSaleProduct("HSA",120000,2);
        var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE));
        var query=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of(
                "group","COMMERCE","fromDate",day.minusDays(1).toString(),"toDate",day.plusDays(1).toString(),
                "product",Map.of("type","EXAM","id",product.examId()))));
        pay(commerce,buyer,product);
        var m1=apply(owner,query);
        String bind="/api/v1/fixture/report-reader/"+m1.required("snapshotId").asText()+"/bind";
        assertEquals(403,call(bind+"?level=TOTALS","{}",stranger.cookies).statusCode());
        assertEquals(403,call(bind+"?level=ORDER_DETAILS&metric=net","{}",owner.cookies).statusCode());
        var result=call(bind+"?level=TOTALS","{}",owner.cookies);
        assertEquals(200,result.statusCode());
        var handle=UUID.fromString(json.readTree(result.body()).asText());
        // Mimic restart by reading the trusted binding back through its persistence representation.
        var binding=json.readValue(json.writeValueAsBytes(probe.bindings.get(handle)),ReportSnapshotReader.Binding.class);
        pay(commerce,buyer,product);
        assertEquals(240000,apply(owner,query).at("/totals/net/value").longValue());
        var original=reader.exportSummary(binding);
        assertEquals(120000,original.totals().get("net").value());
        // Compare the complete applied metadata through the same wire codec. valueToTree
        // retains Java LongNode while a parsed JSON integer that fits in int is an IntNode.
        assertEquals(m1.get("watermarks"),json.readTree(json.writeValueAsBytes(original.watermarks())));
        assertEquals(m1.get("filter"),json.readTree(json.writeValueAsBytes(original.filter())));
        assertEquals(ReportSnapshotReader.Dataset.OFFICIAL,binding.dataset());
        assertEquals(owner.id,binding.grant().owner().principalId());
        reader.requireReady(binding);
        String check="/api/v1/fixture/report-reader/"+handle+"/download-check";
        assertEquals(200,call(check,null,owner.cookies).statusCode());
        assertEquals(403,call(check,null,stranger.cookies).statusCode());
        sessions.deleteSession(binding.grant().owner().sessionId());
        assertThrows(ForbiddenException.class,() -> reader.exportSummary(binding));
        assertThrows(ForbiddenException.class,() -> reader.requireReady(binding));
        assertNotEquals(200,call(check,null,owner.cookies).statusCode());
    }

    @Test void reportViewAloneCannotBindAndLosingExportBeforeReadyOrDownloadDeniesTheOldInput() throws Exception {
        var onlyView=actor("AI");
        var exporter=actor("AI","REPORT.EXPORT");
        String query=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of(
                "group","AI","fromDate","2010-01-01","toDate","2010-01-01")));
        var v=apply(onlyView,query);
        String base="/api/v1/fixture/report-reader/";
        assertEquals(403,call(base+v.required("snapshotId").asText()+"/bind?level=TOTALS","{}",onlyView.cookies).statusCode());
        var s=apply(exporter,query);
        var result=call(base+s.required("snapshotId").asText()+"/bind?level=TOTALS","{}",exporter.cookies);
        assertEquals(200,result.statusCode());
        var handle=UUID.fromString(json.readTree(result.body()).asText());
        var binding=probe.bindings.get(handle);
        var amount=reader.exportSummary(binding).totals().get("tasks");
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE,amount.availability());
        assertNull(amount.value());
        assertEquals(1,db.update("""
                delete from identity.role_permission rp using identity.user_role ur,identity.permission p
                where rp.role_id=ur.role_id and ur.user_id=? and p.id=rp.permission_id and p.code='REPORT.EXPORT'
                """,exporter.id));
        assertThrows(ForbiddenException.class,() -> reader.requireReady(binding));
        assertThrows(ForbiddenException.class,() -> reader.exportSummary(binding));
        var denied=call(base+handle+"/download-check",null,exporter.cookies);
        assertEquals(403,denied.statusCode()); assertFalse(json.readTree(denied.body()).has("totals"));
    }

    @Test void supportTotalsUseTheOriginalGrantedQueueWithoutSourcePermissionOrQueueDisclosure() throws Exception {
        var viewer=actor("SUPPORT");
        var queue=UUID.randomUUID();
        var date=LocalDate.parse("2020-12-01");
        var start=date.atStartOfDay(ZoneId.of(ReportFilter.ZONE)).toInstant();
        String query=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of(
                "group","SUPPORT","fromDate",date.toString(),"toDate",date.toString())));
        assertEquals(403,call(ROOT+"/snapshots",query,viewer.cookies).statusCode());
        db.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'QUEUE',?)",
                viewer.id,queue.toString());
        var period=new MetricFactHistory.ConfirmedPeriod(start,start.plus(1,java.time.temporal.ChronoUnit.DAYS));
        long mark=metrics.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RECEIVED,queue),List.of(),Optional.of(period));
        var s=apply(viewer,query);
        assertEquals("CONFIRMED_ZERO",s.at("/totals/received/availability").asText());
        assertTrue(s.at("/totals/received/value").isIntegralNumber());
        assertEquals(0,s.at("/totals/received/value").longValue());
        assertEquals(mark,s.at("/watermarks/TICKET_RECEIVED/watermark").longValue());
        assertEquals("SOURCE_UNAVAILABLE",s.at("/totals/resolved/availability").asText());
        assertFalse(s.toString().contains(queue.toString()));
        var id=ROOT+"/snapshots/"+s.required("snapshotId").asText();
        assertEquals(1,db.update("UPDATE identity.ops_group_grant SET group_key=? WHERE realm='APP' AND principal_id=? AND group_key=? AND kind='QUEUE'",
                UUID.randomUUID().toString(),viewer.id,queue.toString()));
        var denied=call(id,null,viewer.cookies);
        assertEquals(403,denied.statusCode());
        assertFalse(denied.body().contains(queue.toString()));
    }
    @Test void overlappingTeamsCountDistinctAtM1AndLossOfOneGrantClosesTheEntireSnapshot() throws Exception {
        var viewer=actor("SUPPORT");
        UUID a=UUID.randomUUID(), b=UUID.randomUUID(), shared=UUID.randomUUID();
        for (var team:List.of(a,b)) db.update("""
                insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values ('APP',?,'QUEUE',?)
                """,viewer.id,team.toString());
        var start=Instant.parse("2017-11-30T17:00:00Z");
        var period=new MetricFactHistory.ConfirmedPeriod(start,start.plusSeconds(86400));
        publishTickets(a,period,shared,UUID.randomUUID());
        publishTickets(b,period,shared,UUID.randomUUID());
        String query=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of(
                "group","SUPPORT","fromDate","2017-12-01","toDate","2017-12-01")));
        var m1=apply(viewer,query);
        assertEquals(3,m1.at("/totals/received/value").longValue());
        assertEquals("CONFIRMED_ZERO",m1.at("/totals/incidents/availability").asText());
        assertFalse(m1.toString().contains(a.toString())); assertFalse(m1.toString().contains(b.toString()));
        assertFalse(m1.toString().contains(shared.toString()));
        var path=ROOT+"/snapshots/"+m1.required("snapshotId").asText();
        publishTickets(b,period,UUID.randomUUID());
        assertEquals(4,apply(viewer,query).at("/totals/received/value").longValue());
        var old=call(path,null,viewer.cookies);
        assertEquals(200,old.statusCode()); assertEquals(m1,json.readTree(old.body()));
        assertEquals(1,db.update("delete from identity.ops_group_grant where principal_id=? and realm='APP' and kind='QUEUE' and group_key=?",
                viewer.id,b.toString()));
        var denied=call(path,null,viewer.cookies);
        assertEquals(403,denied.statusCode()); assertFalse(json.readTree(denied.body()).has("totals"));
        assertEquals(2,apply(viewer,query).at("/totals/received/value").longValue());
    }

    @Test void incidentSummariesPinTheUnionAndRecheckDisclosureWithoutReturningIds() throws Exception {
        var viewer=actor("SUPPORT","SUPPORT.VIEW","REPORT.EXPORT");
        UUID a=UUID.randomUUID(), b=UUID.randomUUID(), incident=UUID.randomUUID();
        for (UUID team:List.of(a,b)) grantReportQueue(viewer,team);
        var day=LocalDate.parse("2019-04-23");
        String query=supportQuery(day);
        // Fixture input is one historical creation, committed to the source table.
        // Membership history is emitted by the actual FLOW triggers, never seeded in REPORT/METRIC.
        db.update("insert into support.incident(id,queue_id,created_by,creator_realm,created_at,title) values(?,?,?,'APP',?,'report fixture')",
                incident,a,UUID.randomUUID(),java.sql.Timestamp.from(day.atTime(13,0).atZone(ZoneId.of(ReportFilter.ZONE)).toInstant()));
        var empty=apply(viewer,query);
        assertEquals("CONFIRMED_ZERO",empty.at("/totals/incidents/availability").asText());
        assertEquals(0,empty.at("/totals/incidents/value").longValue());
        var first=linkedTicket(a,incident);
        var second=linkedTicket(b,incident);
        var positive=apply(viewer,query);
        String path=ROOT+"/snapshots/"+positive.required("snapshotId").asText();
        assertEquals(1,positive.at("/totals/incidents/value").longValue());
        String privateCut=db.queryForObject("select summary->>'incidentCut' from reporting.applied_snapshot where id=?",
                String.class,UUID.fromString(positive.required("snapshotId").asText()));
        assertNotNull(privateCut);
        for(var hidden:List.of(a.toString(),b.toString(),first.toString(),second.toString(),incident.toString(),privateCut))
            assertFalse(positive.toString().contains(hidden));
        assertEquals(0,readReport(viewer,empty).at("/totals/incidents/value").longValue());
        var original=bindIncident(viewer,positive);
        assertEquals(1L,reader.exportSummary(original).totals().get("incidents").value().longValue());
        assertEquals(1,db.update("update support.ticket set incident_id=null,version=version+1 where id=?",first));
        assertEquals(1,readReport(viewer,positive).at("/totals/incidents/value").longValue());
        assertEquals(1,db.update("update support.ticket set incident_id=null,version=version+1 where id=?",second));
        var lost=call(path,null,viewer.cookies);
        assertEquals(200,lost.statusCode());
        assertEquals("SOURCE_UNAVAILABLE",json.readTree(lost.body()).at("/totals/incidents/availability").asText());
        assertFalse(json.readTree(lost.body()).at("/totals/incidents/value").isNumber());
        assertEquals("CONFIRMED_ZERO",apply(viewer,query).at("/totals/incidents/availability").asText());
    }

    @Test void missingIncidentCutOrOriginalDisclosureCannotBeUpgradedOnReopen() throws Exception {
        var viewer=actor("SUPPORT");
        var a=UUID.randomUUID();
        grantReportQueue(viewer,a);
        var day=LocalDate.parse("2019-05-07");
        var start=day.atStartOfDay(ZoneId.of(ReportFilter.ZONE)).toInstant();
        publishTickets(a,new MetricFactHistory.ConfirmedPeriod(start,start.plusSeconds(86400)),UUID.randomUUID());
        var m1=apply(viewer,supportQuery(day));
        assertEquals(1,m1.at("/totals/received/value").longValue());
        assertEquals("CONFIRMED_ZERO",m1.at("/totals/incidents/availability").asText());
        assertEquals(403,call("/api/v1/fixture/report-reader/"+m1.required("snapshotId").asText()+"/bind?level=TOTALS","{}",viewer.cookies).statusCode());
        assertEquals(1,db.update("insert into identity.role_permission(role_id,permission_id) select ?,id from identity.permission where code='REPORT.EXPORT'",viewer.roleId));
        var m2=apply(viewer,supportQuery(day));
        assertEquals("CONFIRMED_ZERO",m2.at("/totals/incidents/availability").asText());
        assertEquals(403,call("/api/v1/fixture/report-reader/"+m1.required("snapshotId").asText()+"/bind?level=TOTALS","{}",viewer.cookies).statusCode());
        var zero=reader.exportSummary(bindIncident(viewer,m2)).totals().get("incidents");
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO,zero.availability());
        assertEquals(0L,zero.value().longValue());
        // Additional live aggregate access does not widen the saved scope.
        grantReportQueue(viewer,UUID.randomUUID());
        assertEquals("SOURCE_UNAVAILABLE",readReport(viewer,m2).at("/totals/incidents/availability").asText());
        var future=apply(viewer,supportQuery(LocalDate.now(ZoneId.of(ReportFilter.ZONE)).plusDays(2)));
        assertNull(db.queryForObject("select summary->>'incidentCut' from reporting.applied_snapshot where id=?",String.class,
                UUID.fromString(future.required("snapshotId").asText())));
        assertEquals("SOURCE_UNAVAILABLE",readReport(viewer,future).at("/totals/incidents/availability").asText());
    }

    @Test void supportAggregateExporterCanBindPositiveWithoutReadingIncidentDetail() throws Exception {
        var viewer=actor("SUPPORT","REPORT.EXPORT");
        UUID team=UUID.randomUUID(), incident=UUID.randomUUID();
        grantReportQueue(viewer,team);
        var day=LocalDate.parse("2019-05-11");
        db.update("insert into support.incident(id,queue_id,created_by,creator_realm,created_at,title) values(?,?,?,'APP',?,'fixture')",
                incident,team,viewer.id,java.sql.Timestamp.from(day.atTime(13,0).atZone(ZoneId.of(ReportFilter.ZONE)).toInstant()));
        var ticket=linkedTicket(team,incident);
        var report=apply(viewer,supportQuery(day));
        var binding=bindIncident(viewer,report);
        var totals=reader.exportSummary(binding);
        assertEquals(1L,totals.totals().get("incidents").value().longValue());
        assertEquals(403,call("/api/v1/admin/support/incidents/"+incident,null,viewer.cookies).statusCode());
        for(String id:List.of(team.toString(),incident.toString(),ticket.toString())) {
            assertFalse(report.toString().contains(id));
            assertFalse(json.writeValueAsString(totals).contains(id));
        }
        assertEquals(1,db.update("delete from identity.ops_group_grant where realm='APP' and principal_id=? and kind='QUEUE' and group_key=?",viewer.id,team.toString()));
        assertThrows(ForbiddenException.class,() -> reader.exportSummary(binding));
    }

    private ReportSnapshotReader.Binding bindIncident(Actor owner, JsonNode report) throws Exception {
        var result=call("/api/v1/fixture/report-reader/"+report.required("snapshotId").asText()+"/bind?level=TOTALS","{}",owner.cookies);
        assertEquals(200,result.statusCode());
        return probe.bindings.get(UUID.fromString(json.readTree(result.body()).asText()));
    }

    @Test void savedFinalPageAndDigestAreRequiredForReadAndWorker() throws Exception {
        var owner=actor("SUPPORT","REPORT.EXPORT","SUPPORT.VIEW");
        UUID team=UUID.randomUUID();
        grantReportQueue(owner,team);
        var day=LocalDate.parse("2019-04-25");
        for (int i=0;i<101;i++) {
            UUID id=UUID.randomUUID();
            db.update("insert into support.incident(id,queue_id,created_by,creator_realm,created_at,title) values(?,?,?,'APP',?,'fixture')",
                    id,team,owner.id,java.sql.Timestamp.from(day.atTime(13,0).atZone(ZoneId.of(ReportFilter.ZONE)).toInstant()));
            linkedTicket(team,id);
        }
        var report=apply(owner,supportQuery(day));
        assertEquals(101,report.at("/totals/incidents/value").intValue());
        var binding=bindIncident(owner,report);
        assertEquals(101L,reader.exportSummary(binding).totals().get("incidents").value().longValue());
        reader.requireReady(binding);
        assertEquals(1,db.update("update reporting.applied_snapshot set summary=jsonb_set(summary,'{readReceipt,pages,1,comparisonDigest}',to_jsonb('different'::text)) where id=? and jsonb_array_length(summary#>'{incidentReceipt,pages}')=2",binding.snapshotId()));
        assertUnavailable(owner,report,binding);
        var second=apply(owner,supportQuery(day));
        var next=bindIncident(owner,second);
        assertEquals(1,db.update("""
                delete from reporting.incident_membership_snapshot_row where snapshot_id=(select (summary->>'incidentCut')::uuid from reporting.applied_snapshot where id=?)
                and incident_id=(select (summary#>>'{incidentReceipt,pages,1,candidates,0}')::uuid from reporting.applied_snapshot where id=?)
                """,next.snapshotId(),next.snapshotId()));
        assertUnavailable(owner,second,next);
    }

    private void assertUnavailable(Actor owner,JsonNode report,ReportSnapshotReader.Binding binding) throws Exception {
        var result=readReport(owner,report).at("/totals/incidents");
        assertEquals("SOURCE_UNAVAILABLE",result.required("availability").asText());
        assertFalse(result.path("value").isNumber());
        assertThrows(ForbiddenException.class,() -> reader.exportSummary(binding));
        assertThrows(ForbiddenException.class,() -> reader.requireReady(binding));
    }

    @Test void savedEmptyReceiptRequiresOriginalOwnerAndCurrentScope() throws Exception {
        var owner=actor("SUPPORT","REPORT.EXPORT","SUPPORT.VIEW");
        var other=actor("SUPPORT","REPORT.EXPORT","SUPPORT.VIEW");
        UUID team=UUID.randomUUID();
        grantReportQueue(owner,team);
        grantReportQueue(other,team);
        var report=apply(owner,supportQuery(LocalDate.parse("2019-05-08")));
        var binding=bindIncident(owner,report);
        assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO,reader.exportSummary(binding).totals().get("incidents").availability());
        assertEquals(403,call(ROOT+"/snapshots/"+binding.snapshotId(),null,other.cookies).statusCode());
        var login=call("/api/v1/auth/login",json.writeValueAsString(Map.of("identifier",owner.name,"password",owner.password)),null);
        assertEquals(200,login.statusCode());
        var second=login.headers().allValues("Set-Cookie").stream().map(c -> c.split(";",2)[0]).collect(Collectors.joining("; "));
        assertEquals(403,call(ROOT+"/snapshots/"+binding.snapshotId(),null,second).statusCode());
        grantReportQueue(owner,UUID.randomUUID());
        assertUnavailable(owner,report,binding);
        sessions.deleteSession(binding.grant().owner().sessionId());
        assertThrows(ForbiddenException.class,() -> reader.requireReady(binding));
    }

    @Test void missingStoredMeasureOrProofClosesBothArtifactGates() throws Exception {
        var owner=actor("SUPPORT","REPORT.EXPORT","SUPPORT.VIEW");
        grantReportQueue(owner,UUID.randomUUID());
        var report=apply(owner,supportQuery(LocalDate.parse("2019-05-09")));
        UUID id=UUID.fromString(report.required("snapshotId").asText());
        var bound=call("/api/v1/fixture/report-reader/"+id+"/bind?level=TOTALS","{}",owner.cookies);
        assertEquals(200,bound.statusCode());
        UUID handle=UUID.fromString(json.readTree(bound.body()).asText());
        var binding=probe.bindings.get(handle);
        String path="/api/v1/fixture/report-reader/"+handle+"/download-check";
        reader.requireReady(binding);
        assertEquals(200,call(path,null,owner.cookies).statusCode());
        String original=db.queryForObject("select summary::text from reporting.applied_snapshot where id=?",String.class,id);
        for (var remove:List.of("{result,totals,incidents}","{result,totals,incidents,value}","{incidentReceipt}","{readReceipt}")) {
            assertEquals(1,db.update("update reporting.applied_snapshot set summary=?::jsonb #- ?::text[] where id=?",original,remove,id));
            assertThrows(ForbiddenException.class,() -> reader.requireReady(binding));
            assertThrows(ForbiddenException.class,() -> reader.exportSummary(binding));
            assertEquals(403,call(path,null,owner.cookies).statusCode());
        }
    }

    @Test void readOnlyViewerKeepsOriginalReadReceiptWithoutAnExportGrant() throws Exception {
        var viewer=actor("SUPPORT");
        UUID team=UUID.randomUUID(), incident=UUID.randomUUID();
        grantReportQueue(viewer,team);
        var day=LocalDate.parse("2019-05-10");
        db.update("insert into support.incident(id,queue_id,created_by,creator_realm,created_at,title) values(?,?,?,'APP',?,'fixture')",
                incident,team,viewer.id,java.sql.Timestamp.from(day.atTime(13,0).atZone(ZoneId.of(ReportFilter.ZONE)).toInstant()));
        linkedTicket(team,incident);
        var report=apply(viewer,supportQuery(day));
        UUID id=UUID.fromString(report.required("snapshotId").asText());
        assertEquals(1L,readReport(viewer,report).at("/totals/incidents/value").longValue());
        assertEquals(Boolean.TRUE,db.queryForObject("select summary->>'incidentReceipt' is null and summary->>'readReceipt' is not null from reporting.applied_snapshot where id=?",Boolean.class,id));
        assertEquals(403,call("/api/v1/fixture/report-reader/"+id+"/bind?level=TOTALS","{}",viewer.cookies).statusCode());
        assertEquals(1,db.update("update reporting.applied_snapshot set summary=summary-'readReceipt' where id=?",id));
        assertFalse(readReport(viewer,report).at("/totals/incidents/value").isNumber());
    }

    private String supportQuery(LocalDate day) throws Exception {
        return json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of("group","SUPPORT","fromDate",day.toString(),"toDate",day.toString())));
    }
    private void grantReportQueue(Actor viewer,UUID team) {
        db.update("insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values ('APP',?,'QUEUE',?)",viewer.id,team.toString());
    }
    private UUID linkedTicket(UUID team,UUID incident) {
        var ticket=UUID.randomUUID();
        db.update("insert into support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at,incident_id) values(?,?,?,decode('00','hex'),?,'OTHER','WEB',now(),?)",
                ticket,UUID.randomUUID(),ticket.toString(),team,incident);
        return ticket;
    }
    private JsonNode readReport(Actor actor,JsonNode applied) throws Exception {
        var r=call(ROOT+"/snapshots/"+applied.required("snapshotId").asText(),null,actor.cookies);
        assertEquals(200,r.statusCode());
        return json.readTree(r.body());
    }

    private void publishTickets(UUID team,MetricFactHistory.ConfirmedPeriod period,UUID... tickets) {
        var events=Arrays.stream(tickets).map(id -> new AuditEventView(UUID.randomUUID(),period.from().plusSeconds(60),
                null,null,List.of(),AuditActorType.SYSTEM,"support","TICKET_RECEIVED","TICKET",id.toString(),null,null,
                Map.of("ticketId",id,"teamId",team),null,AuditOutcome.SUCCESS,null,null,null)).toList();
        metrics.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RECEIVED,team),events,Optional.of(period));
    }

    @Test void realOrderDestinationAllowsThePinnedDrillAndExportUntilOrderViewIsRevoked() throws Exception {
        var owner=actor("COMMERCE","ORDER.VIEW","REPORT.EXPORT");
        var commerce=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var buyer=commerce.createLearner();
        var product=commerce.insertOnSaleProduct("HSA",120000,2);
        var sale=pay(commerce,buyer,product);
        var second=pay(commerce,buyer,product);
        var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE));
        String query=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of(
                "group","COMMERCE","fromDate",day.minusDays(1).toString(),"toDate",day.plusDays(1).toString(),
                "product",Map.of("type","EXAM","id",product.examId()))));
        var selection=json.createObjectNode().put("filterVersion",1);
        selection.set("filter",json.readTree(query).required("filter"));
        var first=call(ROOT+"/snapshots/cash-source-fields?size=1",selection.toString(),owner.cookies);
        assertEquals(200,first.statusCode());
        var page=json.readTree(first.body());
        String id=page.required("snapshotId").asText();
        String path=ROOT+"/snapshots/"+id+"/cash-source-fields?size=1";
        assertEquals(2,page.required("total").asInt());
        assertEquals(1,page.required("sourceFields").size());
        var field=page.required("sourceFields").get(0);
        assertEquals(1,field.size());assertEquals(120000,field.required("paymentAmountVnd").longValue());
        var cursor=UUID.fromString(page.required("nextCursor").asText());
        for(var order:List.of(sale,second)){
            assertFalse(page.toString().contains(order.id().toString()));
            assertEquals(200,call("/api/v1/admin/orders/"+order.code(),null,owner.cookies).statusCode());
        }
        var bound=call("/api/v1/fixture/report-reader/"+id+"/cash-bind","{}",owner.cookies);
        assertEquals(200,bound.statusCode());
        var handle=UUID.fromString(json.readTree(bound.body()).asText());
        var binding=probe.held.get(handle);
        var tail=probe.cash.materialize(binding,cursor,1);
        assertEquals(2,tail.total());assertEquals(120000,tail.sourceFields().getFirst().paymentAmountVnd().longValue());
        assertNull(tail.nextCursor());
        assertDoesNotThrow(() -> probe.cash.requireReady(binding));
        assertEquals(200,call("/api/v1/fixture/report-reader/"+handle+"/cash-download",null,owner.cookies).statusCode());
        // Exercise the supported role mutation, including its authorization-cache invalidation.
        var administrator=actor("COMMERCE","ROLE.MODIFY","REPORT.EXPORT");
        var reduced=json.writeValueAsString(Map.of("permissionCodes",List.of("REPORT.VIEW","REPORT.EXPORT")));
        assertEquals(200,call("PUT","/api/v1/admin/roles/"+owner.roleId()+"/permissions",reduced,administrator.cookies).statusCode());
        assertEquals(403,call("/api/v1/admin/orders/"+sale.code(),null,owner.cookies).statusCode());
        var denied=call(path+"&cursor="+cursor,null,owner.cookies);
        assertEquals(403,denied.statusCode());
        var error=json.readTree(denied.body());
        assertFalse(error.has("total")); assertFalse(error.has("sourceFields"));
        assertFalse(denied.body().contains(sale.id().toString()));
        assertThrows(ForbiddenException.class,() -> probe.cash.materialize(binding,cursor,1));
        assertEquals(403,call("/api/v1/fixture/report-reader/"+handle+"/cash-download",null,owner.cookies).statusCode());
        assertEquals(200,call(ROOT+"/snapshots/"+id,null,owner.cookies).statusCode());
    }

    @Autowired vn.unicom.thi360.reporting.ledger.CashLedger ledger;

    @Test void officialCashAndRetainedPagesReconcileWithOriginalLedgerCut() throws Exception {
        var owner=actor("COMMERCE","ORDER.VIEW","REPORT.EXPORT");
        var commerce=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var buyer=commerce.createLearner();
        var product=commerce.insertOnSaleProduct("HSA",120000,2);
        var sale=pay(commerce,buyer,product);
        var second=pay(commerce,buyer,product);
        var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE));
        var query=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of(
                "group","COMMERCE","fromDate",day.minusDays(1).toString(),"toDate",day.plusDays(1).toString(),
                "product",Map.of("type","EXAM","id",product.examId()))));
        var selection=json.createObjectNode().put("filterVersion",1);
        selection.set("filter",json.readTree(query).required("filter"));
        var create=call(ROOT+"/snapshots/cash-source-fields?size=1",selection.toString(),owner.cookies);
        assertEquals(200,create.statusCode());
        var id=UUID.fromString(json.readTree(create.body()).required("snapshotId").asText());
        var m1=json.readTree(call(ROOT+"/snapshots/"+id,null,owner.cookies).body());
        var cut=m1.at("/watermarks/commerce");
        var source=ledger.read(new vn.unicom.thi360.reporting.ledger.LedgerProjection.Cut(
                Instant.parse(cut.required("asOf").asText()),cut.required("watermark").asLong()),
                new vn.unicom.thi360.reporting.ledger.LedgerProjection.Window(day.minusDays(1),day.plusDays(1),null,
                        new vn.unicom.thi360.reporting.ledger.LedgerProjection.Product(
                                vn.unicom.thi360.reporting.ledger.LedgerProjection.ProductType.EXAM,product.examId()),null));
        assertEquals(Set.of(sale.id(),second.id()),source.paidOrderIds());
        assertEquals(source.paidOrderIds().size(),m1.at("/totals/paidOrders/value").intValue());
        assertEquals(source.buyerIds().size(),m1.at("/totals/people/value").intValue());
        assertEquals(source.totals().net(),m1.at("/totals/net/value").longValue());
        String page=ROOT+"/snapshots/"+id+"/cash-source-fields?size=1";
        var head=json.readTree(call(page,null,owner.cookies).body());
        String tail=page+"&cursor="+head.required("nextCursor").asText();
        var last=json.readTree(call(tail,null,owner.cookies).body());
        assertEquals(source.totals().net(),head.at("/sourceFields/0/paymentAmountVnd").longValue()+last.at("/sourceFields/0/paymentAmountVnd").longValue());
        pay(commerce,buyer,product);
        assertEquals(head,json.readTree(call(page,null,owner.cookies).body()));
        assertEquals(last,json.readTree(call(tail,null,owner.cookies).body()));
        assertEquals(m1,readReport(owner,m1));
        assertEquals(3,apply(owner,query).at("/totals/paidOrders/value").intValue());
        assertEquals(1,db.update("update reporting.applied_snapshot set summary=summary #- '{cashSourceV1,proof,ledger,entries,1}' where id=?",id));
        var lost=call(page,null,owner.cookies);
        assertEquals(410,lost.statusCode()); assertFalse(json.readTree(lost.body()).has("sourceFields"));
    }

    @Test void protectedOriginalFieldsMatchDestinationGetsWithoutReturningSignedNet() throws Exception {
        var owner=actor("COMMERCE","ORDER.VIEW");var viewer=actor("COMMERCE");
        var fixture=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var product=fixture.insertOnSaleProduct("HSA",120000,2);var order=pay(fixture,fixture.createLearner(),product);
        var dest=json.readTree(call("/api/v1/admin/orders/"+order.code(),null,owner.cookies).body());
        var payment=dest.required("payments").get(0);var refund=UUID.randomUUID();
        db.update("""
            insert into commerce.refund(id,order_id,payment_id,amount_vnd,kind,state,vnp_request_id,
              reason,requested_by,idempotency_key,requested_at,finished_at,created_at,updated_at)
            values(?,?,?,50000,'API','SUCCEEDED',?,'private fixture','synthetic',?,now(),now(),now(),now())
            """,refund,order.id(),UUID.fromString(payment.required("id").asText()),UUID.randomUUID().toString().replace("-",""),refund.toString());
        importer.reconcile();
        var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE));var f=Map.of("group","COMMERCE","fromDate",day.minusDays(1).toString(),
                "toDate",day.plusDays(1).toString(),"product",Map.of("type","EXAM","id",product.examId()));
        String request=json.writeValueAsString(Map.of("filterVersion",1,"filter",f)), path=ROOT+"/snapshots/cash-source-fields";
        var refundGet=call("/api/v1/admin/refunds/"+refund,null,owner.cookies);assertEquals(200,refundGet.statusCode());
        var original=call(path,request,owner.cookies);assertEquals(200,original.statusCode());
        var fresh=json.readTree(original.body());var list=fresh.required("sourceFields");assertEquals(2,list.size());
        assertEquals(payment.required("amountVnd").longValue(),unsigned(list,"paymentAmountVnd"));
        assertEquals(json.readTree(refundGet.body()).required("amountVnd").longValue(),unsigned(list,"refundAmountVnd"));
        assertNoPrivateCash(fresh,order.id(),refund);
        String saved=ROOT+"/snapshots/"+fresh.required("snapshotId").asText();
        assertEquals(70000,json.readTree(call(saved,null,owner.cookies).body()).at("/totals/net/value").longValue());
        db.update("update commerce.refund set state='FAILED',vnp_transaction_status='09',updated_at=now() where id=?",refund);
        importer.reconcile();var now=call(path,request,owner.cookies);assertEquals(200,now.statusCode());var m2=json.readTree(now.body());
        assertEquals(3,m2.required("sourceFields").size());
        var changed=json.readTree(call("/api/v1/admin/refunds/"+refund,null,owner.cookies).body()).required("reversal");
        assertEquals(changed.required("amountVnd").longValue(),unsigned(m2.required("sourceFields"),"reversalAmountVnd"));
        assertEquals(120000,json.readTree(call(ROOT+"/snapshots/"+m2.required("snapshotId").asText(),null,owner.cookies).body()).at("/totals/net/value").longValue());
        assertEquals(70000,json.readTree(call(saved,null,owner.cookies).body()).at("/totals/net/value").longValue());
        assertEquals(403,call("/api/v1/fixture/report-reader/"+fresh.required("snapshotId").asText()+"/cash-bind","{}",owner.cookies).statusCode());
        var reopen=saved+"/cash-source-fields";
        var m1page=json.readTree(call(reopen+"?size=1",null,owner.cookies).body());
        assertEquals(2,m1page.required("total").intValue());
        var tail=json.readTree(call(reopen+"?size=1&cursor="+m1page.required("nextCursor").asText(),null,owner.cookies).body());
        assertEquals(list.get(0),m1page.required("sourceFields").get(0));assertEquals(list.get(1),tail.required("sourceFields").get(0));
        assertEquals(403,call(ROOT+"/snapshots/"+m2.required("snapshotId").asText()+"/cash-source-fields?cursor="+m1page.required("nextCursor").asText(),null,owner.cookies).statusCode());
        assertEquals(403,call(reopen,null,actor("COMMERCE","ORDER.VIEW").cookies).statusCode());
        assertNoPrivateCash(m2,order.id(),refund);
        var denied=call(path,request,viewer.cookies);assertEquals(403,denied.statusCode());assertFalse(json.readTree(denied.body()).has("sourceFields"));
    }
    @Test void equalAmountButChangedOriginalObservationRefusesSourceRead() throws Exception {
        var owner=actor("COMMERCE","ORDER.VIEW");var fixture=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var product=fixture.insertOnSaleProduct("HSA",120000,2);pay(fixture,fixture.createLearner(),product);
        var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE));var q=json.writeValueAsString(Map.of("group","COMMERCE",
                "fromDate",day.minusDays(1).toString(),"toDate",day.plusDays(1).toString(),"product",Map.of("type","EXAM","id",product.examId())));
        var res=call(ROOT+"/snapshots/cash-source-fields",json.writeValueAsString(Map.of("filterVersion",1,"filter",json.readTree(q))),owner.cookies);
        assertEquals(200,res.statusCode());var id=UUID.fromString(json.readTree(res.body()).required("snapshotId").asText());
        assertEquals(1,db.update("""
            update reporting.applied_snapshot set summary=jsonb_set(summary,'{cashSourceV1,proof,ledger,entries,0,evidence,observationRevision}',
              to_jsonb((summary#>>'{cashSourceV1,proof,ledger,entries,0,evidence,observationRevision}')::bigint+1)) where id=?
            """,id));
        var denied=call(ROOT+"/snapshots/"+id+"/cash-source-fields",null,owner.cookies);assertEquals(410,denied.statusCode());
        var error=json.readTree(denied.body());for(String k:List.of("total","sourceFields","nextCursor"))assertFalse(error.has(k));
    }
    @Test void legacyCashSnapshotCannotBecomeAnOriginalFieldsReadOrDetailedJob() throws Exception {
        var owner=actor("COMMERCE","ORDER.VIEW","REPORT.EXPORT");var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE));
        var request=json.writeValueAsString(Map.of("filterVersion",1,
                "filter",Map.of("group","COMMERCE","fromDate",day.toString(),"toDate",day.toString())));
        var old=apply(owner,request);var id=old.required("snapshotId").asText();
        assertEquals(200,call(ROOT+"/snapshots/"+id,null,owner.cookies).statusCode());
        assertEquals(403,call(ROOT+"/snapshots/"+id+"/cash-source-fields",null,owner.cookies).statusCode());
        assertEquals(403,call("/api/v1/fixture/report-reader/"+id+"/cash-bind","{}",owner.cookies).statusCode());
        var bind="/api/v1/fixture/report-reader/"+id+"/bind?level=";
        assertEquals(403,call(bind+"ORDER_DETAILS&metric=net","{}",owner.cookies).statusCode());
        assertEquals(200,call(bind+"TOTALS","{}",owner.cookies).statusCode());
        assertFalse(json.readTree(call(ROOT+"/snapshots/"+id,null,owner.cookies).body()).has("sourceFields"));
    }
    @Test void savedFieldsRequireOriginalExportGrantAtEveryBoundary() throws Exception {
        var owner=actor("COMMERCE","ORDER.VIEW","REPORT.EXPORT");var admin=actor("COMMERCE","ROLE.MODIFY","REPORT.EXPORT","ORDER.VIEW");
        var fixture=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var product=fixture.insertOnSaleProduct("HSA",120000,2);pay(fixture,fixture.createLearner(),product);
        var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE));String req=json.writeValueAsString(Map.of("filterVersion",1,"filter",
                Map.of("group","COMMERCE","fromDate",day.minusDays(1).toString(),"toDate",day.plusDays(1).toString(),"product",Map.of("type","EXAM","id",product.examId()))));
        var path=ROOT+"/snapshots/cash-source-fields";var res=call(path,req,owner.cookies);assertEquals(200,res.statusCode());
        var id=json.readTree(res.body()).required("snapshotId").asText();var fixturePath="/api/v1/fixture/report-reader/";
        var handle=call(fixturePath+id+"/cash-bind","{}",owner.cookies);assertEquals(200,handle.statusCode());
        var h=UUID.fromString(json.readTree(handle.body()).asText());var binding=probe.held.get(h);
        assertEquals(120000L,probe.cash.materialize(binding,null,1).sourceFields().getFirst().paymentAmountVnd().longValue());
        probe.cash.requireReady(binding);String download=fixturePath+h+"/cash-download";
        assertEquals(200,call(download,null,owner.cookies).statusCode());assertEquals(403,call(download,null,admin.cookies).statusCode());
        assertEquals(200,call(fixturePath+h+"/cash-status",null,owner.cookies).statusCode());assertEquals(403,call(fixturePath+h+"/cash-status",null,admin.cookies).statusCode());
        String permissions="/api/v1/admin/roles/"+owner.roleId()+"/permissions";
        for(var grants:List.of(List.of("REPORT.VIEW","REPORT.EXPORT"),List.of("REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW"))){
            assertEquals(200,call("PUT",permissions,json.writeValueAsString(Map.of("permissionCodes",grants)),admin.cookies).statusCode());
            assertThrows(ForbiddenException.class,()->probe.cash.materialize(binding,null,1));assertThrows(ForbiddenException.class,()->probe.cash.requireReady(binding));
            assertEquals(403,call(download,null,owner.cookies).statusCode());
            assertEquals(403,call(fixturePath+h+"/cash-status",null,owner.cookies).statusCode());
            assertEquals(403,call(ROOT+"/snapshots/"+id+"/cash-source-fields",null,owner.cookies).statusCode());
        }
        assertEquals(200,call(path,req,owner.cookies).statusCode());
    }
    @jakarta.persistence.PersistenceContext jakarta.persistence.EntityManager fixtureEntityManager;
    @Test void reversalDayRequiresRecordedOrderHistoryAndReturnsOnlyOriginalMagnitude(
            @Autowired org.springframework.context.ApplicationContext ctx) throws Exception {
        for(boolean recorded:List.of(false,true)) checkReversalDay(ctx,recorded);
    }
    private void checkReversalDay(org.springframework.context.ApplicationContext ctx,boolean recorded) throws Exception {
        var owner=actor("COMMERCE","ORDER.VIEW");var fixture=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var product=fixture.insertOnSaleProduct("HSA",120000,2);var zone=ZoneId.of(ReportFilter.ZONE);
        var day=LocalDate.now(zone).minusDays(1);var previous=day.minusDays(1).atTime(12,0).atZone(zone).toInstant();
        var order=fixture.insertStubOrder(fixture.createLearner(),product,recorded?OrderState.PENDING_PAYMENT:OrderState.PAID,PaymentMethod.VNPAY,120000,previous.plusSeconds(3600),recorded?null:previous);
        var payment=fixture.insertStubPayment(order,1,120000,PaymentState.CREATED);
        // Only the command clock is historical. Session, cut, importer and both HTTP handlers use real clocks.
        var created=java.sql.Timestamp.from(previous.minusSeconds(300));
        db.update("update commerce.purchase_order set created_at=?,updated_at=? where id=?",created,created,order.id());
        db.update("update commerce.payment set created_at=?,updated_at=? where id=?",created,created,payment.id());
        if(recorded){
            var writer=new PaymentOutcomeApplier(
                    ctx.getBean(vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository.class),
                    ctx.getBean(vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository.class),
                    ctx.getBean(vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository.class),
                    ctx.getBean(vn.unicom.thi360.commerce.payment.infrastructure.PaymentEventRepository.class),
                    ctx.getBean(vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.class),
                    ctx.getBean(vn.unicom.thi360.audit.spi.AuditRecorder.class),fixtureEntityManager,
                    ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class),Clock.fixed(previous,zone));
            assertEquals("00",writer.applyIpnOutcome(payment.id(),order.id(),Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","00"),Map.of()).rspCode());
        }else{
            db.update("update commerce.payment set state='SUCCEEDED',updated_at=? where id=?",java.sql.Timestamp.from(previous),payment.id());
        }
        var refund=UUID.randomUUID();var at=java.sql.Timestamp.from(previous.plusSeconds(120));
        db.update("""
            insert into commerce.refund(id,order_id,payment_id,amount_vnd,kind,state,vnp_request_id,reason,requested_by,idempotency_key,requested_at,finished_at,created_at,updated_at)
            values(?,?,?,50000,'API','SUCCEEDED',?,'synthetic','synthetic',?,?,?,?,?)
            """,refund,order.id(),payment.id(),UUID.randomUUID().toString().replace("-",""),refund.toString(),at,at,at,at);
        db.update("update commerce.refund set state='FAILED',vnp_transaction_status='09',updated_at=? where id=?",java.sql.Timestamp.from(day.atTime(12,0).atZone(zone).toInstant()),refund);
        importer.reconcile();
        // Both fixtures have the same confirmed amounts and genuine 09 -> original REFUND edge.
        assertEquals(1,db.queryForObject("""
            select count(*) from reporting.cash_movement r join reporting.cash_movement f on f.transition_id=r.corrects_id
            where r.kind='REVERSAL' and f.kind='REFUND_PRIMARY' and r.refund_id=? and f.refund_id=r.refund_id
              and r.order_id=? and f.order_id=r.order_id and r.payment_id=? and f.payment_id=r.payment_id
              and r.amount_vnd=50000 and f.amount_vnd=r.amount_vnd and f.confirmed_at=? and r.confirmed_at=?
            """,Integer.class,refund,order.id(),payment.id(),at,java.sql.Timestamp.from(day.atTime(12,0).atZone(zone).toInstant())).intValue());
        assertEquals(recorded,db.queryForObject("""
            select exists(select 1 from reporting.cash_order_history h join commerce.order_history c on c.id=h.history_id
              where h.order_id=? and c.order_id=h.order_id and h.product_id=? and c.to_state='PAID')
            """,Boolean.class,order.id(),product.examId()));
        var req=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of("group","COMMERCE","fromDate",day.toString(),"toDate",day.toString(),"product",Map.of("type","EXAM","id",product.examId()))));
        var res=call(ROOT+"/snapshots/cash-source-fields",req,owner.cookies);if(!recorded){
            assertEquals(410,res.statusCode());var error=json.readTree(res.body());
            for(String key:List.of("snapshotId","total","sourceFields","nextCursor"))assertFalse(error.has(key));
            assertEquals("NO_MATCH",apply(owner,req).at("/totals/net/availability").asText());return;
        }
        assertEquals(200,res.statusCode());
        var result=json.readTree(res.body());assertEquals(1,result.required("total").intValue());assertEquals(json.readTree("{\"reversalAmountVnd\":50000}"),result.at("/sourceFields/0"));
        var dest=call("/api/v1/admin/refunds/"+refund,null,owner.cookies);assertEquals(200,dest.statusCode());
        assertEquals(50000,json.readTree(dest.body()).at("/reversal/amountVnd").longValue());
        var reopen=call(ROOT+"/snapshots/"+result.required("snapshotId").asText()+"/cash-source-fields",null,owner.cookies);
        assertEquals(200,reopen.statusCode());assertEquals(result,json.readTree(reopen.body()));
        assertEquals(50000,json.readTree(call(ROOT+"/snapshots/"+result.required("snapshotId").asText(),null,owner.cookies).body()).at("/totals/net/value").longValue());
    }
    @Test void supportDictionaryDoesNotOfferAClientQueueSelector() throws Exception {
        var viewer=actor("SUPPORT");
        var res=call(ROOT+"/dictionary",null,viewer.cookies);
        assertEquals(200,res.statusCode());var defs=json.readTree(res.body());
        assertEquals(4,defs.size());
        for(var def:defs){
            assertEquals("SUPPORT",def.required("group").asText());
            assertEquals(json.readTree("[\"fromDate\",\"toDate\"]"),def.required("dimensions"));
            assertEquals("v5",def.required("ruleVersion").asText());
        }
        var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE)).toString();
        var forged=json.writeValueAsString(Map.of("filterVersion",1,"filter",Map.of(
                "group","SUPPORT","fromDate",day,"toDate",day,"teamId",UUID.randomUUID())));
        assertEquals(403,call(ROOT+"/snapshots",forged,viewer.cookies).statusCode());
    }

    private long unsigned(JsonNode list,String field){
        var matches=new ArrayList<JsonNode>();list.forEach(row->{if(row.has(field))matches.add(row);});
        assertEquals(1,matches.size());return matches.getFirst().required(field).longValue();
    }
    private void assertNoPrivateCash(JsonNode result,UUID order,UUID refund){
        var safe=Set.of("paymentAmountVnd","refundAmountVnd","reversalAmountVnd");
        result.required("sourceFields").forEach(row->row.fieldNames().forEachRemaining(k->assertTrue(row.size()==1 && safe.contains(k) && row.get(k).longValue()>0,k)));
        assertFalse(result.toString().contains(order.toString()));assertFalse(result.toString().contains(refund.toString()));
    }
    private CommerceTestFixtures.StubOrder pay(CommerceTestFixtures fixture,CommerceTestFixtures.LearnerAccount buyer,
            CommerceTestFixtures.StoredTestProduct product) {
        var order=fixture.insertStubOrder(buyer,product,OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,
                120000,Instant.now().plusSeconds(3600),null);
        var payment=fixture.insertStubPayment(order,1,120000,PaymentState.CREATED);
        assertEquals("00",payments.applyIpnOutcome(payment.id(),order.id(),
                Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","00"),Map.of()).rspCode());
        // Wait for both independently committed source feeds and the DB clock used by LEDGER.pin().
        // A successful IPN alone does not prove the importer has passed the transaction visibility horizon.
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            importer.reconcile();
            assertEquals(Boolean.TRUE,db.queryForObject("""
                    select exists(select 1 from reporting.cash_order_history h
                        join reporting.cash_movement m on m.order_id=h.order_id
                        where h.order_id=? and h.product_id=? and m.payment_id=? and m.kind='PRIMARY'
                        and h.paid_at<=statement_timestamp() and h.effective_at<=statement_timestamp()
                        and m.confirmed_at<=statement_timestamp())
                    """,Boolean.class,order.id(),product.examId(),payment.id()),"expected original paid history and movement at a readable cut");
        });
        return order;
    }
}
