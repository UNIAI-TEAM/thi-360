package vn.unicom.thi360.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

import java.util.Map;
import java.util.UUID;

class SupportFileTransferIT extends EvidenceHttpFixture {
    @Value("${thi360.security.admin-origins[0]}")
    String adminOrigin;

    @Test
    void boundFileFollowsCommittedTicketQueue() throws Exception {
        var learner = login(false, ANDROID);
        String key = key();
        UUID file = accepted(upload(learner, ANDROID, key, key(), "image/png", PNG));
        UUID ticket = bind(learner, ANDROID, key, "Fixture", file);
        UUID
                a =
                        jdbc.queryForObject(
                                "SELECT queue_id FROM support.ticket WHERE id=?",
                                UUID.class,
                                ticket),
                b = UUID.randomUUID();
        newAccount();
        var source = desk(a);
        newAccount();
        var dest = desk(b);
        UUID recipient = account.getId();
        String url = "/api/v1/admin/support/files/" + file + "/content";
        mockMvc.perform(source.authorize(get(url)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PNG));
        mockMvc.perform(
                        source.authorize(
                                        post(
                                                "/api/v1/admin/support/tickets/"
                                                        + ticket
                                                        + "/transfers"))
                                .header("Origin", adminOrigin)
                                .contentType("application/json")
                                .content(
                                        mapper.writeValueAsBytes(
                                                Map.of(
                                                        "expectedVersion",
                                                        0,
                                                        "destinationQueueId",
                                                        b,
                                                        "recipient",
                                                        Map.of("id", recipient, "realm", "APP"),
                                                        "reason",
                                                        "Fixture transfer"))))
                .andExpect(status().isOk());
        mockMvc.perform(source.authorize(get(url))).andExpect(status().isNotFound());
        mockMvc.perform(dest.authorize(get(url)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PNG));
        mockMvc.perform(learner.authorize(get(file(file))))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PNG));
    }

    private Session desk(UUID group) throws Exception {
        UUID role = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES(?,?,?,?,1)",
                role,
                role.toString(),
                role.toString(),
                "FLOW fixture");
        jdbc.update(
                "INSERT INTO identity.user_role(user_id,role_id) VALUES(?,?)",
                account.getId(),
                role);
        jdbc.update(
                "INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM"
                        + " identity.permission WHERE code IN ('SUPPORT.VIEW','SUPPORT.MODIFY')",
                role);
        jdbc.update(
                "INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key)"
                        + " VALUES('APP',?,'QUEUE',?)",
                account.getId(),
                group.toString());
        return login(true, WEB);
    }
}
