package vn.unicom.thi360.identity;

import vn.unicom.thi360.support.workflow.TicketFacts;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;
import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.reporting.metric.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.*;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.reporting.query.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(SavedTicketReportIT.Probe.class)
class SavedTicketReportIT extends SupportHttpFixture {
    @RestController static class Probe {
        final SavedTicketReports tickets;final Map<UUID,SavedTicketReports.Binding> jobs=new HashMap<>();
        Probe(SavedTicketReports tickets){this.tickets=tickets;}
        @PostMapping("/api/v1/admin/fixture/saved-ticket/{id}") UUID prepare(@PathVariable UUID id){
            var b=tickets.prepare(id);var key=UUID.randomUUID();jobs.put(key,b);return key;
        }
        @GetMapping("/api/v1/admin/fixture/saved-ticket/{id}") boolean download(@PathVariable UUID id){
            tickets.requireDownload(jobs.get(id));return true;
        }
    }
    @Autowired Probe probe;@Autowired SavedTicketReports tickets;@Autowired MetricFactHistory history;
    @Autowired OperationsAccess access;@Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Test void realTransferRoundTripInvalidatesSavedPageAndOldBindingWithUnchangedActorGrants() throws Exception {
        var learner=login(false,ANDROID);UUID t=create(learner,ANDROID);var initial=TicketFacts.of(jdbcTemplate,t);
        newAccount();staff(QUEUE,"SUPPORT.VIEW","SUPPORT.MODIFY","REPORT.VIEW","REPORT.EXPORT");UUID b=UUID.randomUUID();
        jdbc.update("insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values('APP',?,'QUEUE',?),('APP',?,'METRIC','SUPPORT')",
                account.getId(),b.toString(),account.getId());
        var web=login(true,null);var owner=new OperationsAccess.Session(account.getId(),Realm.APP,web.sid());
        long authority=access.scopeVersion(owner);
        var day=initial.receivedAt().atZone(ZoneId.of(ReportFilter.ZONE)).toLocalDate();
        var filter=new ReportFilter(OperationsAccess.MetricGroup.SUPPORT,day,day,ReportFilter.ZONE,null,null,null,null,null,null);
        var period=new MetricFactHistory.ConfirmedPeriod(filter.start(),filter.until());
        var event=new AuditEventView(UUID.randomUUID(),initial.receivedAt(),null,null,List.of(),AuditActorType.SYSTEM,
                "support","TICKET_RECEIVED","TICKET",t.toString(),null,null,Map.of("ticketId",t,"teamId",QUEUE),null,AuditOutcome.SUCCESS,null,null,null);
        history.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RECEIVED,QUEUE),List.of(event),Optional.of(period));
        history.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RECEIVED,b),List.of(),Optional.of(period));
        var request=Map.of("filterVersion",1,"filter",filter,"cell","RECEIVED");
        String root="/api/v1/admin/reports/snapshots",jobs="/api/v1/admin/fixture/saved-ticket/";
        var old=ok(send(web,null,root+"/tickets",request)).required("snapshotId").asText();
        String page=root+"/"+old+"/tickets";var original=ok(read(web,page));
        assertEquals(1,original.required("total").intValue());var row=original.required("items").get(0);
        assertEquals(2,row.size());assertEquals("RECEIVED",row.required("metric").asText());assertEquals(day.toString(),row.required("businessDate").asText());
        assertFalse(original.toString().contains(t.toString()));assertFalse(original.toString().contains("Fixture description"));
        var job=UUID.fromString(ok(send(web,null,jobs+old,Map.of())).asText());var binding=probe.jobs.get(job);
        assertEquals(1,tickets.page(binding,null,1).total());tickets.requireReady(binding);ok(read(web,jobs+job));
        String move="/api/v1/admin/support/tickets/"+t+"/transfers";
        for(UUID target:List.of(b,QUEUE)){
            long ver=TicketFacts.of(jdbcTemplate,t).ticketVersion();
            ok(send(web,null,move,Map.of("expectedVersion",ver,"destinationQueueId",target,"reason","fixture transfer")));
            var denied=mapper.readTree(read(web,page).andExpect(status().isForbidden()).andReturn().getResponse().getContentAsByteArray());
            for(String k:List.of("items","total","nextCursor"))assertFalse(denied.has(k));
            assertThrows(ForbiddenException.class,()->tickets.page(binding,null,1));assertThrows(ForbiddenException.class,()->tickets.requireReady(binding));
            read(web,jobs+job).andExpect(status().isForbidden());
        }
        assertEquals(initial.scopeVersion()+2,TicketFacts.of(jdbcTemplate,t).scopeVersion());assertEquals(authority,access.scopeVersion(owner));
        var fresh=ok(send(web,null,root+"/tickets",request)).required("snapshotId").asText();
        assertNotEquals(old,fresh);var newJob=UUID.fromString(ok(send(web,null,jobs+fresh,Map.of())).asText());
        tickets.requireReady(probe.jobs.get(newJob));ok(read(web,jobs+newJob));assertThrows(ForbiddenException.class,()->tickets.requireReady(binding));
    }

    @Test void confirmedEmptyResolvedCellIsDistinctFromMissingCoverageAndAggregateOnly() throws Exception {
        newAccount();staff(QUEUE,"REPORT.VIEW","SUPPORT.VIEW");jdbc.update(
                "insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values('APP',?,'METRIC','SUPPORT')",account.getId());
        var web=login(true,null);var date=LocalDate.of(2017,2,3);
        var f=new ReportFilter(OperationsAccess.MetricGroup.SUPPORT,date,date,ReportFilter.ZONE,null,null,null,null,null,null);
        var root="/api/v1/admin/reports/snapshots";var request=Map.of("filterVersion",1,"filter",f,"cell","RESOLVED");
        send(web,null,root+"/tickets",request).andExpect(status().isGone());
        history.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RESOLVED,QUEUE),List.of(),
                Optional.of(new MetricFactHistory.ConfirmedPeriod(f.start(),f.until())));
        var snap=ok(send(web,null,root+"/tickets",request)).required("snapshotId").asText();
        var zero=ok(read(web,root+"/"+snap+"/tickets"));assertEquals(0,zero.required("total").intValue());assertEquals(0,zero.required("items").size());
        send(web,null,"/api/v1/admin/fixture/saved-ticket/"+snap,Map.of()).andExpect(status().isForbidden());
        var legacy=ok(send(web,null,root,Map.of("filterVersion",1,"filter",f))).required("snapshotId").asText();
        read(web,root+"/"+legacy+"/tickets").andExpect(status().isForbidden());
        newAccount();staff(QUEUE,"REPORT.VIEW","REPORT.EXPORT");jdbc.update(
                "insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values('APP',?,'METRIC','SUPPORT')",account.getId());
        var viewer=login(true,null);ok(send(viewer,null,root,Map.of("filterVersion",1,"filter",f)));
        var denied=mapper.readTree(send(viewer,null,root+"/tickets",request).andExpect(status().isForbidden()).andReturn().getResponse().getContentAsByteArray());
        assertFalse(denied.has("total"));assertFalse(denied.has("items"));read(viewer,root+"/"+snap+"/tickets").andExpect(status().isForbidden());
    }
}
