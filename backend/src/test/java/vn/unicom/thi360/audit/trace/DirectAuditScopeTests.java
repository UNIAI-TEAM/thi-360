package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Sort;
import vn.unicom.thi360.audit.application.AuditQueryService;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditOutcome;
import vn.unicom.thi360.audit.spi.AuditQueryCriteria;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.support.spi.TicketScopeLookup;
import vn.unicom.thi360.support.spi.TicketScopeLookup.TicketBinding;

class DirectAuditScopeTests {
    final OperationsAccess access = mock(OperationsAccess.class);
    final OperationsAccess.Session session = new OperationsAccess.Session(UUID.randomUUID(), Realm.APP, "fixture");
    final TicketScopeLookup tickets = mock(TicketScopeLookup.class);
    final DirectAuditStore store = mock(DirectAuditStore.class);
    final MoneyTraceFeed money = mock(MoneyTraceFeed.class);
    final CurrentUserProvider current = mock(CurrentUserProvider.class);
    final DirectAuditReader reader = new DirectAuditReader(store, new AuditEventScope(access, tickets, current, mock(vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph.class)),
            mock(AuditQueryService.class), money, mock(vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource.class),
            new AuditDisplayResolver(null, null, money, null, null));
    final UUID queue = UUID.randomUUID(), account = UUID.randomUUID(), newAccount = UUID.randomUUID();
    final AuditEventSummary allowed = ticket(), denied = ticket(), unknown = ticket(), otherOwner = ticket();
    final DirectAuditReader.Filters filter = new DirectAuditReader.Filters(
            new AuditQueryCriteria(null, null, null, null, null, null), null, null, null, null, account, null, null, null);

    DirectAuditScopeTests() {
        var caller = mock(CurrentUser.class);
        when(current.requireCurrentUser()).thenReturn(caller);
        when(caller.permissions()).thenReturn(PermissionSet.all());
        when(access.currentSession()).thenReturn(session);
        when(access.queues(session, OperationsAccess.QueueAction.VIEW)).thenReturn(Set.of(queue));
        when(tickets.lookup(any())).thenAnswer(inv -> {
            Set<UUID> requested = inv.getArgument(0);
            var rows = new java.util.HashMap<>(Map.of(id(allowed), new TicketBinding(queue, account),
                    id(denied), new TicketBinding(UUID.randomUUID(), account),
                    id(otherOwner), new TicketBinding(queue, newAccount)));
            rows.keySet().retainAll(requested);
            return rows;
        });
        when(store.scopeCounts(any(), eq(false), org.mockito.ArgumentMatchers.isNull())).thenAnswer(inv ->
                List.of(denied, unknown, otherOwner, allowed).stream().map(row -> new DirectAuditStore.ScopeCount(
                        row.module(),row.action(),row.targetType(),row.targetId(),row.targetId(),1)));
        when(store.scopedPage(any(), eq(false), org.mockito.ArgumentMatchers.isNull(), any(),
                eq(List.of(allowed.targetId())), eq(false))).thenReturn(List.of(allowed));
        when(store.publishedFields(List.of(), false)).thenReturn(Map.of());
    }

    @Test
    void sourceScopeAndDurableOwnerAreAppliedBeforeCountAndOffset() {
        var first = reader.list(filter, new PageQuery(0, 1, Sort.unsorted()));
        assertThat(first.totalItems()).isOne();
        assertThat(first.items()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(allowed.id());
            assertThat(item.actorUsername()).isNull();
            assertThat(item.before()).isNull();
        });
        var next = reader.list(filter, new PageQuery(1, 1, Sort.unsorted()));
        assertThat(next.totalItems()).isOne();
        assertThat(next.items()).isEmpty();
        verify(access, org.mockito.Mockito.times(2)).requirePermission(session, Permission.AUDIT_VIEW);
    }

    @Test
    void manyMixedScopesDoNotBuildUnboundedSqlParametersOrDrainTheCandidateStream() {
        when(store.scopeCounts(any(),eq(false),org.mockito.ArgumentMatchers.isNull())).thenAnswer(inv ->
                IntStream.range(0,600).mapToObj(i -> {
                    var r = (i % 2 == 0) ? denied : allowed;
                    return new DirectAuditStore.ScopeCount(r.module(),"ACTION_"+i,r.targetType(),r.targetId(),
                            "group-"+i,5);
                }));
        var consumed = new AtomicInteger();
        when(store.candidates(any(),eq(false),any(),org.mockito.ArgumentMatchers.isNull())).thenAnswer(inv ->
                IntStream.range(0,3000).mapToObj(i -> {
                    consumed.incrementAndGet();
                    return i % 2 == 0 ? denied : allowed;
                }));
        var page = reader.list(filter,new PageQuery(1,20,Sort.unsorted()));
        assertThat(page.totalItems()).isEqualTo(1500);
        assertThat(page.items()).hasSize(20).allMatch(item -> item.id().equals(allowed.id()));
        assertThat(consumed.get()).isLessThanOrEqualTo(DirectAuditStore.BATCH);
    }

    @Test
    void detailChecksCurrentQueueAgainAndMissingMappingIsIndistinguishableFromAbsent() {
        when(store.byId(allowed.id())).thenReturn(java.util.Optional.of(allowed));
        when(store.byId(unknown.id())).thenReturn(java.util.Optional.of(unknown));
        assertThat(reader.detail(allowed.id()).id()).isEqualTo(allowed.id());
        when(access.queues(session, OperationsAccess.QueueAction.VIEW)).thenReturn(Set.of());
        for (var id : List.of(allowed.id(), unknown.id(), UUID.randomUUID())) {
            assertThatThrownBy(() -> reader.detail(id)).isInstanceOf(NotFoundException.class);
        }
    }

    @Test
    void permissionIsCheckedBeforeLookingUpAnyTicketOrLoadingHistoricalPayloads() {
        doThrow(new ForbiddenException()).when(access).requirePermission(session, Permission.SUPPORT_VIEW);
        var result = reader.list(filter, new PageQuery(0, 1, Sort.unsorted()));
        assertThat(result.totalItems()).isZero();
        verify(tickets, never()).lookup(any());
        verify(store).publishedFields(List.of(), false);
    }

    @Test
    void unavailableSourceAndFailedStoreDoNotBecomeSuccessfulEmptyLists() {
        doThrow(new DataAccessResourceFailureException("fixture")).when(tickets).lookup(any());
        assertThatThrownBy(() -> reader.list(filter, new PageQuery(0, 1, Sort.unsorted())))
                .isInstanceOf(DataAccessResourceFailureException.class);
        when(store.scopeCounts(any(),eq(false),org.mockito.ArgumentMatchers.isNull())).thenThrow(new DataAccessResourceFailureException("fixture"));
        assertThatThrownBy(() -> reader.list(filter, new PageQuery(0, 1, Sort.unsorted())))
                .isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void unmappedCanonicalCodeNeverFallsBackToTheRawStringOrAnOrderRelationship() {
        String code = "TT-00000000000000AB";
        var direct = new AuditQueryCriteria(" PAYMENT ", " " + code + " ", null, null, null, null);
        var f = new DirectAuditReader.Filters(direct, null, null, null, null, null, null, null, null);
        var result = reader.list(f, new PageQuery(0, 1, Sort.unsorted()));
        assertThat(result.totalItems()).isZero();
        verify(money).paymentByExactCode(code);
        verify(store, never()).scopeCounts(any(), eq(false), any());
    }

    @Test
    void scopeDenialPrecedesResolvingEvenAKnownCode() {
        doThrow(new ForbiddenException()).when(access).requirePermission(session, Permission.ORDER_VIEW);
        var f = new DirectAuditReader.Filters(filter.direct(), null, null, null, null, null, null, "TT-00000000000000AB", null);
        assertThat(reader.list(f, new PageQuery(0, 1, Sort.unsorted())).totalItems()).isZero();
        org.mockito.Mockito.verifyNoInteractions(money);
    }

    @Test
    void red_businessCalendarAuditEventIsVisibleToAuditViewer() {
        var calendarEvent = new AuditEventSummary(
                UUID.randomUUID(),
                Instant.EPOCH,
                account,
                "holiday.admin",
                AuditActorType.USER,
                "support",
                "BUSINESS_CALENDAR_UPDATED",
                "BUSINESS_CALENDAR",
                "2026",
                "2026",
                AuditOutcome.SUCCESS,
                null);
        var noAccountFilter = new DirectAuditReader.Filters(
                new AuditQueryCriteria("BUSINESS_CALENDAR", "2026", null, "BUSINESS_CALENDAR_UPDATED", null, null),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        when(store.scopeCounts(any(), eq(false), org.mockito.ArgumentMatchers.isNull())).thenAnswer(inv ->
                List.of(new DirectAuditStore.ScopeCount(
                        calendarEvent.module(),
                        calendarEvent.action(),
                        calendarEvent.targetType(),
                        calendarEvent.targetId(),
                        "cal-key",
                        1)).stream());
        when(store.scopedPage(any(), eq(false), org.mockito.ArgumentMatchers.isNull(), any(),
                eq(List.of()), eq(true))).thenReturn(List.of(calendarEvent));
        when(store.publishedFields(List.of(calendarEvent.id()), false)).thenReturn(Map.of(
                calendarEvent.id(),
                new DirectAuditStore.PublishedFields(
                        "holiday.admin",
                        List.of(),
                        "2026",
                        null,
                        Map.of("year", 2026, "addedDates", List.of("2026-06-14")),
                        null,
                        null,
                        null)));

        var page = reader.list(noAccountFilter, new PageQuery(0, 10, Sort.unsorted()));

        assertThat(page.totalItems()).isOne();
        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(calendarEvent.id());
            assertThat(item.actorUsername()).isEqualTo("holiday.admin");
            assertThat(item.targetLabel()).isEqualTo("2026");
            assertThat(item.after()).containsEntry("year", 2026);
        });
    }

    private AuditEventSummary ticket() {
        // All four have the same actor and timestamp; neither is evidence of the related account.
        return new AuditEventSummary(UUID.randomUUID(), Instant.EPOCH, account, AuditActorType.USER,
                "support", "TICKET_RECEIVED", "TICKET", UUID.randomUUID().toString(), AuditOutcome.SUCCESS, null);
    }

    private UUID id(AuditEventSummary row) {
        return UUID.fromString(row.targetId());
    }
}
