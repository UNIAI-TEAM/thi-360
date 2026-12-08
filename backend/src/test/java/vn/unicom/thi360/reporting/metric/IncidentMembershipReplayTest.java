package vn.unicom.thi360.reporting.metric;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.support.workflow.spi.IncidentMembershipSource;
import vn.unicom.thi360.support.workflow.spi.IncidentMembershipSource.*;

class IncidentMembershipReplayTest {
    private final IncidentMembershipSource source = mock(IncidentMembershipSource.class);
    private final Instant t = Instant.parse("2026-12-03T00:00:00Z");
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), i = UUID.randomUUID();
    private final UUID x = UUID.randomUUID(), y = UUID.randomUUID();

    @Test
    void fixedCursorAcrossFilteredPagesRetainsTheOtherTicketOnUnlinkAndMovesTheLastOne() {
        Cut c = cut(9);
        when(source.read(c,0,500)).thenReturn(new Page(List.of(f(1,x,Kind.BASELINE,null,a)),1));
        when(source.read(c,1,500)).thenReturn(new Page(List.of(),4));
        when(source.read(c,4,500)).thenReturn(new Page(List.of(f(5,y,Kind.LINK,null,b),f(6,x,Kind.UNLINK,a,null),
                f(8,y,Kind.MOVE,b,a)),9));
        var rows = IncidentMembershipSnapshotReader.memberships(source,c,t,t.plusSeconds(1)).orElseThrow();
        assertEquals(Set.of(new IncidentMembershipSnapshotReader.Membership(a,i,t)),rows);
    }

    @Test
    void completedEmptyIsDistinctFromANonadvancingPageOrMissingPredecessor() {
        Cut c = cut(7);
        when(source.read(c,0,500)).thenReturn(new Page(List.of(),7));
        assertTrue(IncidentMembershipSnapshotReader.memberships(source,c,t,t.plusSeconds(1)).orElseThrow().isEmpty());
        when(source.read(c,0,500)).thenReturn(new Page(List.of(),0));
        assertTrue(IncidentMembershipSnapshotReader.memberships(source,c,t,t.plusSeconds(1)).isEmpty());
        when(source.read(c,0,500)).thenReturn(new Page(List.of(f(5,x,Kind.UNLINK,a,null)),7));
        assertTrue(IncidentMembershipSnapshotReader.memberships(source,c,t,t.plusSeconds(1)).isEmpty());
    }

    private Cut cut(long through) { return new Cut(UUID.randomUUID(),t,1,through,t.plusSeconds(120),Set.of(a,b)); }
    private Fact f(long pos, UUID ticket, Kind kind, UUID before, UUID after) {
        return new Fact(pos,i,t,ticket,pos,kind,before,after,t.plusSeconds(pos),t.plusSeconds(pos+1));
    }
}
