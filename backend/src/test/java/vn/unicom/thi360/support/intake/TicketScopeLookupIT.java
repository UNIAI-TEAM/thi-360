package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;
import vn.unicom.thi360.support.spi.TicketScopeLookup;
import vn.unicom.thi360.support.spi.TicketScopeLookup.TicketBinding;

class TicketScopeLookupIT extends SupportHttpFixture {
    @Autowired TicketScopeLookup lookup;
    @Autowired SupportCaseChanges cases;
    @Autowired TransactionTemplate tx;
    @MockitoSpyBean JdbcClient statements;

    @Test
    void bindsSameNameOwnersByTicketIdAndReadsTheCommittedQueue() throws Exception {
        UUID ownerA = account.getId();
        String displayName = account.getFullName();
        UUID ticketA = create(login(false, ANDROID), ANDROID);
        newAccount();
        UUID ownerB = account.getId();
        assertThat(ownerB).isNotEqualTo(ownerA);
        assertThat(account.getFullName()).isEqualTo(displayName);
        UUID ticketB = create(login(false, IOS), IOS);

        Set<UUID> ids = Set.copyOf(List.of(ticketA, UUID.randomUUID(), ticketB, ticketA));
        clearInvocations(statements);
        var before = lookup.lookup(ids);
        assertThat(before).isEqualTo(Map.of(
                ticketA, new TicketBinding(QUEUE, ownerA), ticketB, new TicketBinding(QUEUE, ownerB)));
        verify(statements).sql(contains("support.ticket"));
        com.fasterxml.jackson.databind.JsonNode fields = mapper.valueToTree(before.get(ticketA));
        assertThat(fields).isEqualTo(mapper.valueToTree(
                Map.of("queueId", QUEUE, "relatedAccountId", ownerA)));

        UUID nextQueue = UUID.randomUUID();
        tx.executeWithoutResult(ignored -> cases.startOrTransfer(ticketA, 0, nextQueue));
        assertThat(lookup.lookup(ids)).isEqualTo(Map.of(
                ticketA, new TicketBinding(nextQueue, ownerA), ticketB, new TicketBinding(QUEUE, ownerB)));
        assertThat(lookup.lookup(Set.of(ticketA))).containsOnlyKeys(ticketA);
    }
}
