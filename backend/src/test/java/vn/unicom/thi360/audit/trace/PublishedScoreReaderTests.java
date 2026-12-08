package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.unicom.thi360.attempt.tracefeed.PublishedScoreReader;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;

class PublishedScoreReaderTests {
    @ParameterizedTest
    @EnumSource(value = Permission.class, names = {"AUDIT_VIEW", "ATTEMPT_VIEW", "GRADING_VIEW"})
    void eachRequiredPermissionPrecedesAllThreeLookups(Permission missing) {
        UUID attempt = UUID.randomUUID();
        var db = mock(JdbcClient.class);
        var access = mock(OperationsAccess.class);
        var session = new OperationsAccess.Session(UUID.randomUUID(), Realm.APP, "fixture");
        when(access.currentSession()).thenReturn(session);
        doThrow(new ForbiddenException()).when(access).requirePermission(session, missing);
        var reader = new PublishedScoreReader(db, access);
        assertThatThrownBy(() -> reader.publication(attempt, UUID.randomUUID())).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> reader.previous(attempt, 17)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> reader.next(attempt, 4)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> reader.officialAt(attempt, Instant.EPOCH)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> reader.officialRevision(attempt, UUID.randomUUID())).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(db);
    }

    @ParameterizedTest
    @EnumSource(value = Permission.class,
            names = {"AUDIT_VIEW", "ATTEMPT_VIEW", "GRADING_VIEW", "EXAM_VIEW", "QUESTION_VIEW", "CATALOG_VIEW"})
    void leafKeysAreNotReadWithoutEveryDestinationPermission(Permission missing) {
        var db = mock(JdbcClient.class);
        var access = mock(OperationsAccess.class);
        var session = new OperationsAccess.Session(UUID.randomUUID(), Realm.APP, "fixture");
        when(access.currentSession()).thenReturn(session);
        doThrow(new ForbiddenException()).when(access).requirePermission(session, missing);
        var reader = new PublishedScoreReader(db, access);
        assertThatThrownBy(() -> reader.issuedLeaves(UUID.randomUUID(), UUID.randomUUID(), null, 10))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(db);
    }
}
