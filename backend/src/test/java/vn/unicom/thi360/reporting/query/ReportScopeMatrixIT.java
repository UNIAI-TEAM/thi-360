package vn.unicom.thi360.reporting.query;

import java.util.*;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportScopeMatrixIT extends ReportComponentFixture {
    @Test void changedRowBindingIsRemovedBeforeCountAndPage() throws Exception {
        var early=collect(37,DAY); var late=collect(42,DAY.plusSeconds(1));
        var saved=cash.apply(cashFilter(),1);
        UUID id=saved.snapshotId();
        var before=body(read(id.toString(),"").andExpect(status().isOk()));
        assertFalse(before.toString().contains(early.order().toString()));
        var old=cashPage(id,null);
        assertEquals(2,old.required("total").asInt());
        var cursor=UUID.fromString(old.required("nextCursor").asText());
        assertEquals(Set.of(37L,42L),Set.of(old.at("/sourceFields/0/paymentAmountVnd").longValue(),
                cashPage(id,cursor).at("/sourceFields/0/paymentAmountVnd").longValue()));
        visible.put(late.order(),2L);
        for (var suffix:List.of("/cash-source-fields","/cash-source-fields?cursor="+cursor)) {
            var denied=body(read(id.toString(),suffix).andExpect(status().isForbidden()));
            assertFalse(denied.has("total"));assertFalse(denied.has("sourceFields"));assertFalse(denied.has("nextCursor"));
            assertFalse(denied.toString().contains(late.order().toString()));
        }
        visible.put(late.order(),1L);
        fieldGrants.remove(early.transition());
        read(id.toString(),"/cash-source-fields").andExpect(status().isForbidden());
        doThrow(new ForbiddenException()).when(access).requirePermission(owner,Permission.ORDER_VIEW);
        read(id.toString(),"/cash-source-fields").andExpect(status().isForbidden());
        assertEquals(79,measure(body(read(id.toString(),"").andExpect(status().isOk())),"gross"));
    }

    @Test void eachGroupIsIndependentAndAnotherOwnerCannotOpenTheSnapshot() throws Exception {
        for (var group : MetricGroup.values()) {
            when(access.reportGroups(owner)).thenReturn(Set.of(group));
            var dictionary=body(http.perform(get(ROOT+"/dictionary")).andExpect(status().isOk()));
            assertTrue(dictionary.size()>0); for (var d:dictionary) assertEquals(group.name(),d.get("group").asText());
        }
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.COMMERCE,MetricGroup.AI));
        var s=apply(MetricGroup.COMMERCE);
        var id=s.get("snapshotId").asText();
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.AI));
        read(id,"").andExpect(status().isForbidden());
        var stranger=new Session(UUID.randomUUID(),owner.realm(),"other");
        when(access.currentSession()).thenReturn(stranger);
        when(access.reportGroups(stranger)).thenReturn(Set.of(MetricGroup.COMMERCE));
        var denied=body(read(id,"").andExpect(status().isForbidden()));
        assertFalse(denied.toString().contains(id));
    }

    @Test void aiFeatureFilterAcceptsActiveValuesAndRejectsRetiredPractice() throws Exception {
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.AI));
        for (String validFeature : List.of("EXPLANATION", "STRENGTH_WEAKNESS")) {
            var filter = json.createObjectNode()
                    .put("fromDate", "2020-12-01")
                    .put("toDate", "2020-12-03")
                    .put("group", "AI")
                    .put("feature", validFeature);
            var req = json.createObjectNode().put("filterVersion", 1);
            req.set("filter", filter);
            http.perform(post(ROOT + "/snapshots")
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(req)))
                    .andExpect(status().isOk());
        }
        var retiredFilter = json.createObjectNode()
                .put("fromDate", "2020-12-01")
                .put("toDate", "2020-12-03")
                .put("group", "AI")
                .put("feature", "PRACTICE");
        var retiredReq = json.createObjectNode().put("filterVersion", 1);
        retiredReq.set("filter", retiredFilter);
        http.perform(post(ROOT + "/snapshots")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(retiredReq)))
                .andExpect(status().isBadRequest());
    }
}
