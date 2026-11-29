package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.PermissionCatalogSync;

/** R-2 AC-57, rủi ro: hết {@code lock_timeout} khi chờ tiến trình khác đồng bộ mã quyền thì khởi động dừng, báo rõ lý do. */
@TestPropertySource(properties = "thi360.identity.permission-sync.lock-timeout=PT1S")
class PermissionCatalogSyncLockTimeoutIT extends AbstractIntegrationTest {

    @Autowired
    private PermissionCatalogSync permissionCatalogSync;

    @Test
    void startupStopsWithAClearErrorWhenTheSyncLockIsHeldPastLockTimeout() throws Exception {
        try (Connection holder = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute(
                    "SELECT pg_advisory_xact_lock(hashtext('identity.permission_catalog'), hashtext('sync'))");

            long started = System.nanoTime();
            assertThatThrownBy(permissionCatalogSync::afterSingletonsInstantiated)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("khóa đồng bộ mã quyền");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
        }
    }
}
