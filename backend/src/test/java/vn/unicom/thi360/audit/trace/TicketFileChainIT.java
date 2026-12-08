package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.audit.spi.AuditEvent.Operation;

class TicketFileChainIT extends TraceGraphHttpFixture {
    private final UUID ticket = id(), message = id(), file = id(), queue = id();
    private UUID received;

    @BeforeEach void seedTicket() {
        jdbc.update("INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission WHERE code='SUPPORT.VIEW'",role);
        jdbc.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'QUEUE',?)",viewer,queue.toString());
        jdbc.update("INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at) VALUES (?,?,'r','x',?,'OTHER','WEB',now())",ticket,viewer,queue);
        jdbc.update("INSERT INTO support.message(id,ticket_id,author_id,kind,message_key,fingerprint,body,received_at) VALUES (?,?,?,'INITIAL','m','x','private body',now())",message,ticket,viewer);
        jdbc.update("INSERT INTO support.message_file(message_id,file_id) VALUES (?,?)",message,file);
        jdbc.update("""
                INSERT INTO support.evidence(id,owner_id,intent_key,file_key,digest,media_type,byte_count,received_at,state,message_id)
                VALUES (?,?,'r','f',decode(repeat('00',32),'hex'),'image/png',1,now(),'READY',?)
                """,file,viewer,message);
        received = event(Operation.TICKET_RECEIVED,ticket,message,Map.of("ticketId",ticket,"teamId",queue));
        outbox.relayBatch(100);
    }

    @Override MockHttpServletRequestBuilder request(String path) {
        return get(path).with(asUser(viewer,user,"AUDIT.VIEW","SUPPORT.VIEW"));
    }

    @Test void visibleMessageFileUsesExistingEdgeShapeAndRevocationOnlyRemovesLink() throws Exception {
        var result = chain(received,"FORWARD","FILE");
        var to = Map.of("kind","FILE","id",file);
        var from = Map.of("kind","TICKET","id",ticket);
        JsonNode expected = json.valueToTree(Map.of("state","PRESENT","targets",java.util.List.of(to),"edges",
                java.util.List.of(Map.of("from",from,"relation","MESSAGE_FILE","to",to,"evidenceId",message))));
        assertThat(result).isEqualTo(expected);
        jdbc.update("UPDATE support.evidence SET state='REVOKED' WHERE id=?",file);
        assertRestricted(received);
        assertThat(read(request(PATH+"/"+received)).required("id").asText()).isEqualTo(received.toString());
        assertThat(read(request(PATH).param("targetType","TICKET").param("targetId",ticket.toString()))
                .required("totalItems").asLong()).isOne();
    }

    @Test void differentMessageHiddenMessageAndFileLifecycleCannotSupplyEdges() throws Exception {
        var other = id();
        jdbc.update("INSERT INTO support.message(id,ticket_id,author_id,kind,message_key,fingerprint,body,received_at) VALUES (?,?,?,'SUPPLEMENT','other','x','other',now())",other,ticket,viewer);
        var supplement = event(Operation.TICKET_SUPPLEMENTED,ticket,other,Map.of("ticketId",ticket,"teamId",queue));
        var lifecycle = event(Operation.FILE_PROCESSED,file,id(),Map.of());
        outbox.relayBatch(100);
        assertRestricted(supplement);
        jdbc.update("UPDATE support.message SET hidden=true WHERE id=?",message);
        assertRestricted(received);
        mockMvc.perform(request(PATH+"/"+lifecycle+"/chain").param("requestedKind","FILE")).andExpect(status().isNotFound());
    }

    private void assertRestricted(UUID event) throws Exception {
        assertThat(chain(event,"FORWARD","FILE")).isEqualTo(json.readTree("{\"state\":\"RESTRICTED\"}"));
    }
}
