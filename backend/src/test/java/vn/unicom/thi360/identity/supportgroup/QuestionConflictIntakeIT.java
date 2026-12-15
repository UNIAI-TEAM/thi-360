package vn.unicom.thi360.identity.supportgroup;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake.QuestionConflict;

class QuestionConflictIntakeIT extends AbstractIntegrationTest {

    @Autowired private QuestionConflictIntake conflictIntake;
    @Autowired private SupportGroupAdministration administration;
    @Autowired private SupportGroupDirectory directory;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate tx;

    private UUID originalIntakeId;

    @BeforeEach
    void rememberIntake() {
        originalIntakeId = directory.intakeGroupId();
    }

    @AfterEach
    void restoreIntake() {
        try {
            if (!directory.intakeGroupId().equals(originalIntakeId)) {
                setPlatformActor();
                int v = versionOf(originalIntakeId);
                administration.makeIntake(originalIntakeId, v, null);
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void questionConflictsFollowThreeBranchesAcrossIntakeGroupSwitch() {
        UUID question1 = Ids.newId();
        UUID question2 = Ids.newId();
        UUID output1 = Ids.newId();
        UUID output2 = Ids.newId();
        UUID output3 = Ids.newId();

        UUID firstTicket = conflictIntake.report(new QuestionConflict(question1, 1, "Sai đáp án câu 1", output1));
        assertThat(queueOf(firstTicket)).isEqualTo(originalIntakeId);

        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord newIntake = administration.create("Nhóm học thuật " + suffix, "Academic team " + suffix);
        administration.makeIntake(newIntake.id(), newIntake.version(), null);
        SecurityContextHolder.clearContext();

        UUID replayed = conflictIntake.report(new QuestionConflict(question1, 1, "Sai đáp án câu 1", output1));
        assertThat(replayed).isEqualTo(firstTicket);
        assertThat(queueOf(firstTicket)).isEqualTo(originalIntakeId);

        UUID merged = conflictIntake.report(new QuestionConflict(question1, 1, "Lặp lại xung đột câu 1", output2));
        assertThat(merged).isEqualTo(firstTicket);
        assertThat(queueOf(firstTicket)).isEqualTo(originalIntakeId);
        assertThat(reportCountOf(firstTicket)).isEqualTo(2);

        UUID secondTicket = conflictIntake.report(new QuestionConflict(question2, 1, "Sai đề câu 2", output3));
        assertThat(secondTicket).isNotEqualTo(firstTicket);
        assertThat(queueOf(secondTicket)).isEqualTo(newIntake.id());
        assertThat(reportCountOf(secondTicket)).isEqualTo(1);
    }

    @Test
    void questionConflictWaitingOnClosingOpenTicketRoutesNewTicketToSwitchedIntakeNotSuspendedGroup() throws Exception {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord groupA = administration.create("Nhóm đóng A " + suffix, "Close race A " + suffix);
        SupportGroupRecord groupB = administration.create("Nhóm đóng B " + suffix, "Close race B " + suffix);
        groupA = administration.makeIntake(groupA.id(), groupA.version(), null);
        SecurityContextHolder.clearContext();

        UUID questionId = Ids.newId();
        UUID openTicketId = conflictIntake.report(
                new QuestionConflict(questionId, 1, "Xung đột ban đầu", Ids.newId()));
        assertThat(queueOf(openTicketId)).isEqualTo(groupA.id());

        var closerHoldingLock = new CountDownLatch(1);
        UUID groupAId = groupA.id();
        UUID groupBId = groupB.id();
        int groupBVersion = groupB.version();

        try (var pool = Executors.newFixedThreadPool(2)) {
            CompletableFuture<UUID> reporterFuture = tx.execute(status -> {
                int closerPid = pid();
                jdbc.update("""
                        UPDATE support.ticket
                        SET state = 'RESOLVED', closed_at = now(), version = version + 1
                        WHERE id = ?
                        """, openTicketId);
                closerHoldingLock.countDown();

                var reporter = CompletableFuture.supplyAsync(() -> {
                    awaitLatch(closerHoldingLock);
                    return conflictIntake.report(
                            new QuestionConflict(questionId, 1, "Xung đột sau khi đóng phiếu", Ids.newId()));
                }, pool);

                await().atMost(Duration.ofSeconds(12)).until(() -> hasBlockedPeer(closerPid));
                assertThat(reporter.isDone()).isFalse();

                try {
                    CompletableFuture.runAsync(() -> {
                        setPlatformActor();
                        try {
                            administration.makeIntake(groupBId, groupBVersion, null);
                            administration.suspend(groupAId, versionOf(groupAId), null);
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                    }, pool).get(15, SECONDS);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
                return reporter;
            });

            UUID newTicketId = reporterFuture.get(15, SECONDS);
            assertThat(newTicketId).isNotEqualTo(openTicketId);
            assertThat(queueOf(newTicketId)).isEqualTo(groupBId);
            assertThat(directory.find(groupAId).orElseThrow().active()).isFalse();
            assertThat(reportCountOf(newTicketId)).isEqualTo(1);
        }
    }

    @Test
    void questionConflictCreationSerializesBothOrdersWithIntakeSwitchAndDoesNotBlockMergeOrReplay() throws Exception {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord groupA = administration.create("Nhóm xung đột A " + suffix, "QC race A " + suffix);
        SupportGroupRecord groupB = administration.create("Nhóm xung đột B " + suffix, "QC race B " + suffix);
        SupportGroupRecord groupC = administration.create("Nhóm xung đột C " + suffix, "QC race C " + suffix);
        groupA = administration.makeIntake(groupA.id(), groupA.version(), null);
        SecurityContextHolder.clearContext();

        UUID existingQuestion = Ids.newId();
        UUID existingOutput = Ids.newId();
        UUID existingTicket = conflictIntake.report(
                new QuestionConflict(existingQuestion, 1, "Xung đột đã mở", existingOutput));
        UUID groupAId = groupA.id();
        UUID groupBId = groupB.id();
        int groupBVersion = groupB.version();
        assertThat(queueOf(existingTicket)).isEqualTo(groupAId);

        var switchHoldingLock = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            CompletableFuture<UUID> order1TicketFuture = tx.execute(status -> {
                int leaderPid = pid();
                setPlatformActor();
                try {
                    administration.makeIntake(groupBId, groupBVersion, null);
                } finally {
                    SecurityContextHolder.clearContext();
                }
                switchHoldingLock.countDown();

                try {
                    CompletableFuture.runAsync(() -> {
                        awaitLatch(switchHoldingLock);
                        assertThat(conflictIntake.report(
                                        new QuestionConflict(existingQuestion, 1, "Phát lại", existingOutput)))
                                .isEqualTo(existingTicket);
                        assertThat(conflictIntake.report(
                                        new QuestionConflict(existingQuestion, 1, "Gộp vào phiếu mở", Ids.newId())))
                                .isEqualTo(existingTicket);
                        assertThat(directory.intakeGroupId()).isEqualTo(groupAId);
                    }, pool).get(10, SECONDS);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }

                var newConflict = CompletableFuture.supplyAsync(() -> {
                    awaitLatch(switchHoldingLock);
                    return conflictIntake.report(
                            new QuestionConflict(Ids.newId(), 1, "Xung đột mới khi đang đổi nhóm", Ids.newId()));
                }, pool);

                await().atMost(Duration.ofSeconds(12))
                        .until(() -> newConflict.isDone() || hasBlockedPeer(leaderPid));
                return newConflict;
            });

            UUID order1Ticket = order1TicketFuture.get(15, SECONDS);
            assertThat(queueOf(order1Ticket)).isEqualTo(groupBId);
            assertThat(queueOf(existingTicket)).isEqualTo(groupAId);
            assertThat(reportCountOf(existingTicket)).isEqualTo(2);
        }

        UUID raceQuestion = Ids.newId();
        var blockerReady = new CountDownLatch(1);
        var switchPid = new CompletableFuture<Integer>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            Order2Outcome outcome = tx.execute(status -> {
                int blockerPid = pid();
                UUID dummyTicketId = Ids.newId();
                jdbc.update("""
                        INSERT INTO support.ticket(id, owner_id, request_key, fingerprint, queue_id,
                            category, channel, source_id, received_at)
                        VALUES (?, NULL, ?, ?, ?, 'QUESTION', 'SYSTEM', ?, ?)
                        """,
                        dummyTicketId,
                        "qc:" + dummyTicketId,
                        new byte[] {1, 2, 3},
                        groupBId,
                        Ids.newId(),
                        Timestamp.from(Instant.now()));
                jdbc.update("""
                        INSERT INTO support.question_conflict(ticket_id, question_id, question_version_no,
                            description, report_count, open)
                        VALUES (?, ?, 1, 'Chặn ghi giữa giao dịch', 1, true)
                        """, dummyTicketId, raceQuestion);
                blockerReady.countDown();

                var writer = CompletableFuture.supplyAsync(() -> {
                    awaitLatch(blockerReady);
                    return conflictIntake.report(
                            new QuestionConflict(raceQuestion, 1, "Xung đột đang giữ khoá chia sẻ", Ids.newId()));
                }, pool);

                await().atMost(Duration.ofSeconds(12)).until(() -> firstBlockedPeer(blockerPid).isPresent());
                int writerPid = firstBlockedPeer(blockerPid).orElseThrow();

                var switcher = CompletableFuture.runAsync(() -> {
                    setPlatformActor();
                    try {
                        tx.executeWithoutResult(other -> {
                            switchPid.complete(pid());
                            administration.makeIntake(groupC.id(), groupC.version(), null);
                        });
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }, pool);

                await().atMost(Duration.ofSeconds(12))
                        .until(() -> switcher.isDone() || (switchPid.isDone() && isBlockedBy(writerPid, switchPid.join())));
                boolean switchedBeforeCommit = switcher.isDone();
                status.setRollbackOnly();
                return new Order2Outcome(writer, switcher, switchedBeforeCommit);
            });

            UUID raceTicket = outcome.writerFuture().get(15, SECONDS);
            outcome.switchFuture().get(15, SECONDS);
            assertThat(outcome.switchedBeforeCommit())
                    .as("makeIntake must wait for in-flight question conflict ticket creation")
                    .isFalse();
            assertThat(queueOf(raceTicket)).isEqualTo(groupB.id());
        }

        setPlatformActor();
        administration.suspend(groupB.id(), versionOf(groupB.id()), null);
        SecurityContextHolder.clearContext();
        assertThat(directory.intakeGroupId()).isEqualTo(groupC.id());
        assertThat(directory.find(groupB.id()).orElseThrow().active()).isFalse();
    }

    private UUID queueOf(UUID ticketId) {
        return jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id = ?", UUID.class, ticketId);
    }

    private int reportCountOf(UUID ticketId) {
        Integer c = jdbc.queryForObject(
                "SELECT report_count FROM support.question_conflict WHERE ticket_id = ?", Integer.class, ticketId);
        return c == null ? 0 : c;
    }

    private int versionOf(UUID id) {
        Integer v = jdbc.queryForObject("SELECT version FROM identity.support_group WHERE id = ?", Integer.class, id);
        return v == null ? 0 : v;
    }

    private int pid() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private boolean hasBlockedPeer(int leaderPid) {
        return firstBlockedPeer(leaderPid).isPresent();
    }

    private Optional<Integer> firstBlockedPeer(int leaderPid) {
        var pids = jdbc.queryForList(
                "SELECT pid FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                Integer.class,
                leaderPid);
        return pids.isEmpty() ? Optional.empty() : Optional.of(pids.getFirst());
    }

    private boolean isBlockedBy(int leaderPid, int blockedPid) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, leaderPid, blockedPid));
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(15, SECONDS)) {
                throw new IllegalStateException("Timed out waiting on latch");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ex);
        }
    }

    private static String shortSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private void setPlatformActor() {
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new CurrentUserAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), "platform", Realm.MASTER, Access.MANAGE, PermissionSet.all()),
                "sg-qc-sid"));
        SecurityContextHolder.setContext(ctx);
    }

    private record Order2Outcome(
            CompletableFuture<UUID> writerFuture,
            CompletableFuture<Void> switchFuture,
            boolean switchedBeforeCommit) {}
}
