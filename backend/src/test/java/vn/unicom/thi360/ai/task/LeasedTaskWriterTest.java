package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.unicom.thi360.ai.application.task.AiSignals;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.CompleteResult;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.OutputDraft;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.ReserveOutcome;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.StepEnsureSpec;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.LeaseToken;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.TaskState;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.audit.spi.AiTaskRecorder;

class LeasedTaskWriterTest {

    private JdbcTemplate jdbcTemplate;
    private AiTaskRecorder aiTaskRecorder;
    private LeasedTaskWriter writer;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        aiTaskRecorder = mock(AiTaskRecorder.class);
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {}

            @Override
            public void rollback(TransactionStatus status) {}
        };
        writer = new LeasedTaskWriter(jdbcTemplate, new ObjectMapper(), aiTaskRecorder, txManager, AiSignals.noop());
    }

    @Test
    void renewLease_fencesByLeaseEpochAndReturnsZeroWhenStale() {
        UUID taskId = UUID.randomUUID();
        LeaseToken staleToken = new LeaseToken(taskId, 1L);
        Instant leaseUntil = Instant.parse("2026-12-09T10:00:00Z");

        when(jdbcTemplate.update(anyString(), eq(Timestamp.from(leaseUntil)), eq(taskId), eq(1L)))
                .thenReturn(0);

        int rows = writer.renewLease(staleToken, leaseUntil);

        assertThat(rows).isZero();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).update(sql.capture(), eq(Timestamp.from(leaseUntil)), eq(taskId), eq(1L));
        assertThat(sql.getValue())
                .contains("lease_epoch = ?")
                .contains("GREATEST(lease_until, ?)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void reserveModelCall_fencesByLeaseEpochAndReturnsLostLeaseWithoutInsertingCall() {
        UUID taskId = UUID.randomUUID();
        LeaseToken staleToken = new LeaseToken(taskId, 1L);
        Instant now = Instant.parse("2026-12-09T10:00:00Z");
        Instant leaseUntil = now.plusSeconds(90);

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq(2L),
                        eq(Timestamp.from(leaseUntil)),
                        eq(taskId),
                        eq(1L),
                        eq(3)))
                .thenReturn(List.of());
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(taskId)))
                .thenReturn(List.of());

        ReserveOutcome outcome = writer.reserveModelCall(
                staleToken, UsageFeature.EXPLANATION, 2L, "gpt-6.1-terra", null, now, leaseUntil);

        assertThat(outcome).isInstanceOf(ReserveOutcome.LostLease.class);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate)
                .query(
                        sql.capture(),
                        any(RowMapper.class),
                        eq(2L),
                        eq(Timestamp.from(leaseUntil)),
                        eq(taskId),
                        eq(1L),
                        eq(3));
        assertThat(sql.getValue()).contains("lease_epoch = ?").contains("calls_sent < ?");
        verify(jdbcTemplate, never()).update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void parkWaitingForSteps_fencesByLeaseEpochAndReturnsZeroWhenStale() {
        UUID taskId = UUID.randomUUID();
        LeaseToken staleToken = new LeaseToken(taskId, 1L);
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(taskId), eq(1L)))
                .thenReturn(List.of());

        int parked = writer.parkWaitingForSteps(
                staleToken,
                List.of(new StepEnsureSpec(
                        UUID.randomUUID(),
                        "digest-1",
                        MediaKind.IMAGE_DESCRIPTION,
                        "IMAGE_DESCRIPTION:a:digest-1",
                        Map.of())),
                now);

        assertThat(parked).isZero();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), eq(taskId), eq(1L));
        assertThat(sql.getValue()).contains("lease_epoch = ?");
        verify(jdbcTemplate, never()).update(anyString(), any(), any());
    }

    @Test
    void completeMainTask_fencesByLeaseEpochAndSkipsPublishAndAuditWhenStale() {
        UUID taskId = UUID.randomUUID();
        LeaseToken staleToken = new LeaseToken(taskId, 1L);
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        when(jdbcTemplate.update(anyString(), eq(Timestamp.from(now)), eq(taskId), eq(1L)))
                .thenReturn(0);

        TaskRow row = new TaskRow(
                taskId,
                TaskFeature.EXPLANATION,
                "key-1",
                UUID.randomUUID(),
                Map.of(),
                "vi",
                "fp-1",
                TaskState.RUNNING,
                null,
                1L,
                1,
                1L,
                now.plusSeconds(30),
                now,
                now,
                null);
        OutputDraft draft = new OutputDraft(
                row, null, Map.of("whyCorrect", "ok"), 1, 1, List.of(), AiTask.Feature.EXPLANATION);

        AtomicBoolean stillCurrentCalled = new AtomicBoolean(false);
        AtomicBoolean onPublishedCalled = new AtomicBoolean(false);

        CompleteResult result = writer.completeMainTask(
                staleToken,
                draft,
                () -> {
                    stillCurrentCalled.set(true);
                    return true;
                },
                id -> onPublishedCalled.set(true),
                now);

        assertThat(result.applied()).isFalse();
        assertThat(result.published()).isFalse();
        assertThat(stillCurrentCalled).isFalse();
        assertThat(onPublishedCalled).isFalse();
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
        verifyNoInteractions(aiTaskRecorder);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).update(sql.capture(), eq(Timestamp.from(now)), eq(taskId), eq(1L));
        assertThat(sql.getValue()).contains("lease_epoch = ?");
    }

    @Test
    void completeMediaStep_fencesByLeaseEpochAndDoesNotWriteMediaTextOrWakeWaitersWhenStale() {
        UUID stepId = UUID.randomUUID();
        LeaseToken staleToken = new LeaseToken(stepId, 1L);
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        when(jdbcTemplate.update(anyString(), eq(Timestamp.from(now)), eq(stepId), eq(1L)))
                .thenReturn(0);

        int rows = writer.completeMediaStep(
                staleToken,
                UUID.randomUUID(),
                "digest-1",
                MediaKind.AUDIO_TRANSCRIPT,
                "transcript",
                "scribe_v2",
                now);

        assertThat(rows).isZero();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).update(sql.capture(), eq(Timestamp.from(now)), eq(stepId), eq(1L));
        assertThat(sql.getValue()).contains("lease_epoch = ?");
        verify(jdbcTemplate, never()).update(eq("DELETE FROM ai.task_wait WHERE step_id = ?"), eq(stepId));
    }

    @Test
    void failTask_fencesByLeaseEpochAndDoesNotPropagateOrEmitAuditWhenStale() {
        UUID stepId = UUID.randomUUID();
        LeaseToken staleToken = new LeaseToken(stepId, 1L);
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        when(jdbcTemplate.update(
                        anyString(), eq(Failure.PROVIDER_UNAVAILABLE.name()), eq(Timestamp.from(now)), eq(stepId), eq(1L)))
                .thenReturn(0);

        int rows = writer.failTask(staleToken, TaskFeature.AUDIO_TRANSCRIPT, Failure.PROVIDER_UNAVAILABLE, now);

        assertThat(rows).isZero();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate)
                .update(
                        sql.capture(),
                        eq(Failure.PROVIDER_UNAVAILABLE.name()),
                        eq(Timestamp.from(now)),
                        eq(stepId),
                        eq(1L));
        assertThat(sql.getValue()).contains("lease_epoch = ?");
        verifyNoInteractions(aiTaskRecorder);
        verify(jdbcTemplate, never()).update(eq("DELETE FROM ai.task_wait WHERE step_id = ?"), eq(stepId));
    }
}
