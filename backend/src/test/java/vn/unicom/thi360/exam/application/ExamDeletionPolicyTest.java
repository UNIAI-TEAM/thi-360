package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowCallbackHandler;
import vn.unicom.thi360.exam.spi.ExamDeleteBlockReason;
import vn.unicom.thi360.exam.spi.ExamDeletionBlocker;

class ExamDeletionPolicyTest {

    @Test
    void returnsEmptyForNullOrEmptyInput() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ExamDeletionBlocker blocker = mock(ExamDeletionBlocker.class);
        ExamDeletionPolicy policy = new ExamDeletionPolicy(jdbc, List.of(blocker));

        assertThat(policy.blockReasons(null)).isEmpty();
        assertThat(policy.blockReasons(List.of())).isEmpty();
        assertThat(policy.blockReasonOf(null)).isEmpty();
        verify(blocker, never()).findBlockers(any());
    }

    @Test
    void prioritizesPublishedOverExternalBlockersAndSkipsQueryingExternalForPublished() {
        UUID publishedId = UUID.randomUUID();
        UUID blockedByMultiple = UUID.randomUUID();
        UUID deletableId = UUID.randomUUID();

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doAnswer(invocation -> {
            RowCallbackHandler handler = invocation.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject(1, UUID.class)).thenReturn(publishedId);
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(PreparedStatementSetter.class), any(RowCallbackHandler.class));

        ExamDeletionBlocker attemptBlocker = ids -> {
            assertThat(ids).containsExactlyInAnyOrder(blockedByMultiple, deletableId);
            return Map.of(blockedByMultiple, Set.of(ExamDeleteBlockReason.EXAM_DELETE_HAS_ATTEMPTS));
        };
        ExamDeletionBlocker commerceBlocker = ids -> {
            assertThat(ids).containsExactlyInAnyOrder(blockedByMultiple, deletableId);
            return Map.of(
                    blockedByMultiple,
                    Set.of(
                            ExamDeleteBlockReason.EXAM_DELETE_IN_BUNDLE,
                            ExamDeleteBlockReason.EXAM_DELETE_HAS_ORDERS));
        };

        ExamDeletionPolicy policy = new ExamDeletionPolicy(jdbc, List.of(commerceBlocker, attemptBlocker));
        Map<UUID, ExamDeleteBlockReason> reasons =
                policy.blockReasons(List.of(publishedId, blockedByMultiple, deletableId));

        assertThat(reasons)
                .containsEntry(publishedId, ExamDeleteBlockReason.EXAM_DELETE_PUBLISHED)
                .containsEntry(blockedByMultiple, ExamDeleteBlockReason.EXAM_DELETE_HAS_ATTEMPTS)
                .doesNotContainKey(deletableId);
    }

    @Test
    void prioritizesOrdersOverClassAndBundle() {
        UUID examA = UUID.randomUUID();
        UUID examB = UUID.randomUUID();

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ExamDeletionBlocker commerceBlocker = ids -> Map.of(
                examA, Set.of(ExamDeleteBlockReason.EXAM_DELETE_IN_BUNDLE, ExamDeleteBlockReason.EXAM_DELETE_HAS_ORDERS),
                examB, Set.of(ExamDeleteBlockReason.EXAM_DELETE_IN_BUNDLE, ExamDeleteBlockReason.EXAM_DELETE_ASSIGNED_TO_CLASS));

        ExamDeletionPolicy policy = new ExamDeletionPolicy(jdbc, List.of(commerceBlocker));
        Map<UUID, ExamDeleteBlockReason> reasons = policy.blockReasons(List.of(examA, examB));

        assertThat(reasons)
                .containsEntry(examA, ExamDeleteBlockReason.EXAM_DELETE_HAS_ORDERS)
                .containsEntry(examB, ExamDeleteBlockReason.EXAM_DELETE_ASSIGNED_TO_CLASS);
    }
}
