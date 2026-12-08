package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class SupportTransferAuthorityIT extends SupportHttpFixture {
    @Autowired TransactionTemplate tx;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void transferAndRecipientWithdrawalHaveOneSerialOrder(boolean transferFirst) throws Exception {
        UUID ticket = create(login(false, ANDROID), ANDROID), destination = UUID.randomUUID();
        newAccount();
        UUID recipient = account.getId();
        staff(destination, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var staff = login(true, null);
        var peerPid = new CompletableFuture<Integer>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var peer =
                    tx.execute(
                            leader -> {
                                int leaderPid = pid();
                                if (transferFirst)
                                    assertThat(move(staff, ticket, destination, recipient))
                                            .isEqualTo(200);
                                else withdraw(destination, recipient);
                                var future =
                                        CompletableFuture.supplyAsync(
                                                () ->
                                                        tx.execute(
                                                                peerTx -> {
                                                                    peerPid.complete(pid());
                                                                    if (transferFirst) {
                                                                        withdraw(
                                                                                destination,
                                                                                recipient);
                                                                        return 0;
                                                                    }
                                                                    int status =
                                                                            move(
                                                                                    staff,
                                                                                    ticket,
                                                                                    destination,
                                                                                    recipient);
                                                                    if (status >= 400)
                                                                        peerTx.setRollbackOnly();
                                                                    return status;
                                                                }),
                                                executor);
                                await().atMost(Duration.ofSeconds(15))
                                        .until(
                                                () ->
                                                        peerPid.isDone()
                                                                && Boolean.TRUE.equals(
                                                                        jdbc.queryForObject(
                                                                                "SELECT"
                                                                                    + " ?=ANY(pg_blocking_pids(?))",
                                                                                Boolean.class,
                                                                                leaderPid,
                                                                                peerPid.join())));
                                return future;
                            });
            assertThat(peer.get(20, TimeUnit.SECONDS)).isEqualTo(transferFirst ? 0 : 403);
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT queue_id FROM support.ticket WHERE id=?",
                                UUID.class,
                                ticket))
                .isEqualTo(transferFirst ? destination : QUEUE);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT scope_version FROM support.ticket WHERE id=?",
                                Long.class,
                                ticket))
                .isEqualTo(transferFirst ? 1L : 0L);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.workflow_change WHERE ticket_id=?",
                                Long.class,
                                ticket))
                .isEqualTo(transferFirst ? 1L : 0L);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM shared.outbox_event WHERE"
                                    + " payload->>'targetId'=? AND"
                                    + " payload->>'action'='TICKET_TRANSFERRED'",
                                Long.class,
                                ticket.toString()))
                .isEqualTo(transferFirst ? 1L : 0L);
    }

    private int pid() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private void withdraw(UUID queue, UUID recipient) {
        assertThat(
                        jdbc.update(
                                "DELETE FROM identity.ops_group_grant WHERE realm='APP' AND"
                                    + " kind='QUEUE' AND principal_id=? AND group_key=?",
                                recipient,
                                queue.toString()))
                .isOne();
    }

    private int move(Session actor, UUID ticket, UUID dest, UUID recipient) {
        try {
            return send(
                            actor,
                            null,
                            "/api/v1/admin/support/tickets/" + ticket + "/transfers",
                            Map.of(
                                    "expectedVersion",
                                    0,
                                    "destinationQueueId",
                                    dest,
                                    "recipient",
                                    Map.of("realm", "APP", "id", recipient),
                                    "reason",
                                    "Fixture"))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
