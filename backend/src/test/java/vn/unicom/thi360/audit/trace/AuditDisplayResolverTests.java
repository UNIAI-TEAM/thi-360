package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import vn.unicom.thi360.audit.application.AuditQueryService;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.audit.spi.AuditQueryCriteria;
import vn.unicom.thi360.classroom.spi.ClassroomInfo;
import vn.unicom.thi360.classroom.spi.ClassroomLookupPort;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.spi.TicketScopeLookup;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource;

class AuditDisplayResolverTests {

    @Test
    void listAndDetailAlwaysBatchResolveActorUsernamesAndBusinessTargetLabelsEvenWhenFiltered() {
        var access = mock(OperationsAccess.class);
        var session = new OperationsAccess.Session(UUID.randomUUID(), Realm.APP, "fixture");
        var current = mock(CurrentUserProvider.class);
        var caller = mock(CurrentUser.class);
        when(current.requireCurrentUser()).thenReturn(caller);
        when(caller.permissions()).thenReturn(PermissionSet.all());
        when(access.currentSession()).thenReturn(session);

        var store = mock(DirectAuditStore.class);
        var money = mock(MoneyTraceFeed.class);
        var usage = mock(CommittedUsageFeed.class);
        var users = mock(UserDirectory.class);
        var classes = mock(ClassroomLookupPort.class);
        var exams = mock(PublishedExamPort.class);

        var display = new AuditDisplayResolver(users, classes, money, usage, exams);
        var scope = new AuditEventScope(access, mock(TicketScopeLookup.class), current, mock(SupportWorkflowGraph.class));
        var reader = new DirectAuditReader(store, scope, mock(AuditQueryService.class), money,
                mock(SupportWorkflowSource.class), display);

        UUID platformAdminId = UUID.randomUUID();
        UUID appUserId = UUID.randomUUID();
        UUID grantId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();

        var classGrantEvent = new AuditEventSummary(
                UUID.randomUUID(), Instant.parse("2026-12-08T10:12:14Z"), platformAdminId, null,
                AuditActorType.PLATFORM, "commerce", "CLASS_GRANT_CREATED", "GRANT", grantId.toString(),
                null, AuditOutcome.SUCCESS, "trace-1");
        var orderEvent = new AuditEventSummary(
                UUID.randomUUID(), Instant.parse("2026-12-08T10:11:00Z"), appUserId, null,
                AuditActorType.USER, "commerce", "ORDER_PAID", "ORDER", orderId.toString(),
                null, AuditOutcome.SUCCESS, "trace-2");
        var systemEvent = new AuditEventSummary(
                UUID.randomUUID(), Instant.parse("2026-12-08T10:10:00Z"), null, "worker",
                AuditActorType.SYSTEM, "identity", "LOGIN_FAILED", "USER", appUserId.toString(),
                appUserId.toString(), AuditOutcome.FAILURE, "trace-3");

        when(users.findUsernamesByActors(anyCollection())).thenReturn(Map.of(
                new UserDirectory.ActorKey(Realm.MASTER, platformAdminId), "platform",
                new UserDirectory.ActorKey(Realm.APP, appUserId), "student01"));
        when(users.findByIds(Set.of(appUserId))).thenReturn(Map.of(
                appUserId, new UserDirectory.UserSummary(appUserId, "student01", "Student One", false)));
        when(usage.classAssignment(grantId)).thenReturn(Optional.of(assignmentId));
        when(usage.assignedClass(assignmentId)).thenReturn(Optional.of(classId));
        when(usage.grantedVersion(grantId)).thenReturn(Optional.of(new CommittedUsageFeed.GrantExam(grantId, examId, 1)));
        when(classes.findById(classId)).thenReturn(Optional.of(new ClassroomInfo(classId, "12A1", "Lop 12A1", true, false)));
        var examVersion = new PublishedExamPort.PublishedVersion(
                examId, 1, "SERVING", "PUBLISHED", Instant.EPOCH, "HSA-01", "De thi HSA 01",
                null, "HSA", "EXAM", null, null, "STANDARD", "SHARED", 60, null, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of());
        when(exams.findServing(examId)).thenReturn(Optional.of(new PublishedExamPort.ServingExam(examId, "PUBLISHED", examVersion, List.of())));
        when(money.orderById(orderId)).thenReturn(Optional.of(new MoneyTraceFeed.OrderKey(orderId, "DH-20261208-0001")));

        // Filtered query (outcome=SUCCESS, actorType=null, module=commerce): publishedList() is false.
        var filters = new DirectAuditReader.Filters(
                new AuditQueryCriteria(null, null, null, null, null, null),
                "commerce", null, AuditOutcome.SUCCESS, null, null, null, null, null);
        when(store.scopeCounts(eq(filters), eq(false), eq(null))).thenAnswer(inv -> List.of(
                new DirectAuditStore.ScopeCount("commerce", "CLASS_GRANT_CREATED", "GRANT", "", "g1", 1),
                new DirectAuditStore.ScopeCount("commerce", "ORDER_PAID", "ORDER", "", "g2", 1),
                new DirectAuditStore.ScopeCount("identity", "LOGIN_FAILED", "USER", "", "g3", 1)
        ).stream());
        when(store.scopedPage(eq(filters), eq(false), eq(null), any(), any(), eq(true)))
                .thenReturn(List.of(classGrantEvent, orderEvent, systemEvent));
        when(store.publishedFields(List.of(), false)).thenReturn(Map.of());

        var page = reader.list(filters, new PageQuery(0, 20, Sort.unsorted()));
        assertThat(page.items()).hasSize(3);

        var first = page.items().get(0);
        assertThat(first.actorUsername()).isEqualTo("platform");
        assertThat(first.targetLabel()).isEqualTo("HSA-01 · De thi HSA 01 · 12A1 · Lop 12A1");

        var second = page.items().get(1);
        assertThat(second.actorUsername()).isEqualTo("student01");
        assertThat(second.targetLabel()).isEqualTo("DH-20261208-0001");

        var third = page.items().get(2);
        assertThat(third.actorUsername()).isNull();
        assertThat(third.targetLabel()).isEqualTo("student01");

        // Single batch call to identity (no N+1).
        verify(users, times(1)).findUsernamesByActors(Set.of(
                new UserDirectory.ActorKey(Realm.MASTER, platformAdminId),
                new UserDirectory.ActorKey(Realm.APP, appUserId)));

        // Detail endpoint also resolves actorUsername and targetLabel.
        when(store.byId(classGrantEvent.id())).thenReturn(Optional.of(classGrantEvent));
        var detail = reader.detail(classGrantEvent.id());
        assertThat(detail.actorUsername()).isEqualTo("platform");
        assertThat(detail.targetLabel()).isEqualTo("HSA-01 · De thi HSA 01 · 12A1 · Lop 12A1");
    }
}
