package vn.unicom.thi360.support.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class TicketScopeReadAdapterTest {
    @Test
    void emptySetNeedsNoDatabaseRead() {
        var db = mock(JdbcClient.class);
        assertThat(new TicketScopeReadAdapter(db).lookup(Set.of())).isEmpty();
        verifyNoInteractions(db);
    }
}
