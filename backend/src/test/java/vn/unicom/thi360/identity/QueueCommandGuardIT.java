package vn.unicom.thi360.identity;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.identity.spi.QueueCommandGuard;
import vn.unicom.thi360.identity.spi.QueueCommandGuard.Assigned;
import vn.unicom.thi360.identity.spi.QueueCommandGuard.Destination;
import vn.unicom.thi360.identity.spi.QueueCommandGuard.SourceOnly;
import vn.unicom.thi360.identity.spi.QueueCommandGuard.Unassigned;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;

class QueueCommandGuardIT extends OperationsAccessFixture {
    @Autowired QueueCommandGuard guard;
    @Autowired TransactionTemplate tx;
    private final UUID source = UUID.randomUUID(), dest = UUID.randomUUID(), effect = UUID.randomUUID();

    @BeforeEach
    void createEffectTable() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS public.queue_guard_test_effect(id uuid PRIMARY KEY)");
        supportGroup(source);
        supportGroup(dest);
    }

    @ParameterizedTest
    @CsvSource({"RECIPIENT_QUEUE,true", "RECIPIENT_QUEUE,false", "ACTOR_BIT,true", "ACTOR_BIT,false",
            "RECIPIENT_EXTRA,false", "RECIPIENT_MANAGE,true", "MASTER_DELETE,false", "MASTER_DELETE,true"})
    void withdrawalAndCommandCannotCommitInStaleOrder(String withdrawal, boolean commandFirst) throws Exception {
        Actor operator = actor("SUPPORT.VIEW", "SUPPORT.MODIFY");
        group(operator, "QUEUE", source.toString());
        UUID recipientId;
        Realm realm;
        Runnable revoke;
        if (withdrawal.equals("MASTER_DELETE")) {
            recipientId = UUID.randomUUID();
            realm = Realm.MASTER;
            jdbc.update("INSERT INTO identity.platform_admin(id,username) VALUES (?,?)", recipientId, "master-" + recipientId);
            jdbc.update("""
                    INSERT INTO identity.ops_group_grant(realm,principal_id,group_key,kind)
                    VALUES ('MASTER',?,?,'QUEUE')
                    """, recipientId, dest.toString());
            revoke = () -> assertThat(jdbc.update("DELETE FROM identity.platform_admin WHERE id=?", recipientId)).isOne();
        } else {
            Actor recipient = actor("SUPPORT.VIEW");
            recipientId = recipient.id();
            realm = Realm.APP;
            group(recipient, "QUEUE", dest.toString());
            jdbc.update("""
                    INSERT INTO identity.user_permission(user_id,permission_id,reason)
                    SELECT ?,id,'fixture' FROM identity.permission WHERE code='SUPPORT.MODIFY'
                    """, recipientId);
            revoke = switch (withdrawal) {
                case "RECIPIENT_QUEUE" -> () -> assertThat(jdbc.update("""
                        DELETE FROM identity.ops_group_grant WHERE realm='APP' AND principal_id=?
                        AND kind='QUEUE' AND group_key=?
                        """, recipientId, dest.toString())).isOne();
                case "ACTOR_BIT" -> () -> assertThat(jdbc.update("""
                        DELETE FROM identity.role_permission WHERE role_id=?
                        AND permission_id=(SELECT id FROM identity.permission WHERE code='SUPPORT.VIEW')
                        """, operator.role())).isOne();
                case "RECIPIENT_EXTRA" -> () -> assertThat(jdbc.update(
                        "DELETE FROM identity.user_permission WHERE user_id=?", recipientId)).isOne();
                case "RECIPIENT_MANAGE" -> () -> assertThat(jdbc.update(
                        "UPDATE identity.role SET access=2 WHERE id=?", recipient.role())).isOne();
                default -> throw new IllegalArgumentException(withdrawal);
            };
        }
        var target = new Assigned(dest, realm, recipientId);
        var peerPid = new CompletableFuture<Integer>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var peer = tx.execute(status -> {
                int leaderPid = pid();
                if (commandFirst) apply(operator, target); else revoke.run();
                var result = CompletableFuture.supplyAsync(() -> {
                    try {
                        tx.executeWithoutResult(other -> {
                            peerPid.complete(pid());
                            if (commandFirst) revoke.run(); else apply(operator, target);
                        });
                        return true;
                    } catch (ForbiddenException denied) {
                        return false;
                    }
                }, pool);
                await().atMost(Duration.ofSeconds(12)).until(() -> peerPid.isDone()
                        && Boolean.TRUE.equals(jdbc.queryForObject("SELECT ?=ANY(pg_blocking_pids(?))",
                                Boolean.class, leaderPid, peerPid.join())));
                return result;
            });
            assertThat(peer.get(15, SECONDS)).isEqualTo(commandFirst);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.queue_guard_test_effect WHERE id=?", Integer.class,
                effect)).isEqualTo(commandFirst ? 1 : 0);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> apply(operator, target)))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void unassignedMoveRequiresBothQueuesAndAnActualCallerTransaction() throws Exception {
        Actor operator = actor("SUPPORT.VIEW", "SUPPORT.MODIFY");
        group(operator, "QUEUE", source.toString());
        assertThatThrownBy(() -> guard.requireModify(source, new SourceOnly())).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> apply(operator, new Unassigned(dest))))
                .isInstanceOf(ForbiddenException.class);
        group(operator, "QUEUE", dest.toString());
        tx.executeWithoutResult(s -> apply(operator, new Unassigned(dest)));
        sessions.deleteSession(operator.session().sessionId());
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> apply(operator, new SourceOnly())))
                .isInstanceOf(ForbiddenException.class);
    }

    private int pid() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private void apply(Actor operator, Destination target) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new CurrentUserAuthenticationToken(
                new CurrentUser(operator.id(), "operator", Realm.APP, Access.MANAGE, PermissionSet.empty()),
                operator.session().sessionId()));
        SecurityContextHolder.setContext(context);
        try {
            guard.requireModify(source, target);
            jdbc.update("INSERT INTO public.queue_guard_test_effect VALUES (?)", effect);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
