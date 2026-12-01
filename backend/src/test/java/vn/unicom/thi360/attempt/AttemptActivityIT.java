package vn.unicom.thi360.attempt;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.spi.Permissions;

@Transactional
class AttemptActivityIT extends AbstractAttemptDsIT {
    @Test
    void reportAndRecordListAgreeAtVietnamMidnightAndKeepFaultClosuresOutOfSubmissions() throws Exception {
        UUID exam = UUID.randomUUID();
        for (String reason : new String[]{"SUBMITTED", "FAULT_CLOSED", null}) {
            jdbc.update("""
                    INSERT INTO attempt.attempt (id,user_id,exam_id,exam_version_no,entitlement_id,grant_id,
                        exam_name,exam_kind_code,scope,timing,navigation_mode,seed,generation_token,state,
                        result_view,created_at,started_at,end_reason)
                    VALUES (gen_random_uuid(),gen_random_uuid(),?,1,gen_random_uuid(),gen_random_uuid(),
                        'Activity report','HSA','FULL','PER_PART','SEQUENTIAL',1,gen_random_uuid(),?,
                        'SCORE','2030-01-01 16:59:00Z','2030-01-01 17:00:00Z',?)
                    """, exam, reason == null ? "IN_PROGRESS" : "SCORED", reason);
        }
        var viewer = asUser(Permissions.ATTEMPT_VIEW);
        String report = "/api/v1/admin/attempts/activity-report";
        mockMvc.perform(get(report).param("end","2030-01-02").param("days","7").with(viewer))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].day").value("2030-01-02"))
                .andExpect(jsonPath("$[0].starts").value(3)).andExpect(jsonPath("$[0].submitted").value(1));
        for (boolean submitted : new boolean[]{true, false}) {
            mockMvc.perform(get("/api/v1/admin/attempts").param("exam",exam.toString()).param("kind","HSA")
                            .param("from","2030-01-02").param("to","2030-01-02")
                            .param("submitted",Boolean.toString(submitted)).with(viewer))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(submitted ? 1 : 2));
        }
        mockMvc.perform(get(report).param("end","2030-01-02").param("days","1").with(viewer))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(get(report).param("end","2030-01-02").param("days","30").with(asUser(Permissions.ORDER_VIEW)))
                .andExpect(status().isForbidden());
    }
}
