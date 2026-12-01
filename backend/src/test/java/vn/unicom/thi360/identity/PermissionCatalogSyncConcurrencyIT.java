package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.PermissionCatalogSync;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.Permissions;

/**
 * R-2 AC-57 (UNI-2905): nhiều tiến trình cùng chạy {@link PermissionCatalogSync#sync()} trên cơ sở dữ liệu thiếu mã
 * quyền. Mỗi tiến trình được mô phỏng bằng một luồng có giao dịch riêng; một kết nối "cổng" giữ khóa bảng để hai
 * giao dịch chắc chắn chồng nhau trước khi đọc danh mục.
 */
class PermissionCatalogSyncConcurrencyIT extends AbstractIntegrationTest {

    private static final String SYNC_LOCK =
            "pg_advisory_xact_lock(hashtext('identity.permission_catalog'), hashtext('sync'))";
    private static final String TRY_SYNC_LOCK =
            "pg_try_advisory_xact_lock(hashtext('identity.permission_catalog'), hashtext('sync'))";
    private static final List<String> CANDIDATE_CODES = List.of(
            Permissions.ORDER_REFUND, Permissions.APPEARANCE_MODIFY, Permissions.PERMISSION_VIEW, Permissions.ROLE_MODIFY);
    private static final Duration GATE_WAIT = Duration.ofSeconds(10);

    @Autowired
    private PermissionCatalogSync permissionCatalogSync;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ExecutorService processes = Executors.newFixedThreadPool(2);

    @AfterEach
    void restoreCatalog() {
        processes.shutdownNow();
        permissionCatalogSync.sync();
    }

    @Test
    void concurrentSyncsOnDatabaseMissingPermissions_allSucceed_andLeaveTheSameRowsAsASingleRun() throws Exception {
        List<String> codes = codesHeldOnlyBySystemRoles();
        List<Map<String, Object>> savedGrants = grantsOf(codes);
        assertThat(savedGrants).isNotEmpty();

        deletePermissions(codes);
        permissionCatalogSync.sync();
        CatalogState singleRun = catalogState();
        assertThat(grantsOf(codes)).isEqualTo(savedGrants);

        deletePermissions(codes);
        permissionCatalogSync.sync();
        permissionCatalogSync.sync();
        assertThat(catalogState()).as("two runs in a row").isEqualTo(singleRun);

        deletePermissions(codes);
        LockWaits waits = raceTwoSyncsBehindGate();

        assertThat(catalogState()).as("two overlapping runs").isEqualTo(singleRun);
        for (String code : codes) {
            assertThat(jdbcTemplate.queryForList(
                            "SELECT bit_index FROM identity.permission WHERE code = ?", Integer.class, code))
                    .as("rows of %s", code)
                    .containsExactly(Permission.fromCode(code).bitIndex());
        }
        assertThat(grantsOf(codes)).isEqualTo(savedGrants);
        assertThat(waits.advisory())
                .as("the second transaction queued on the sync advisory lock, not on the table")
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void syncCompletesWhenTheProcessHoldingTheLockIsTerminated() throws Exception {
        try (Connection holder = openConnection()) {
            holder.setAutoCommit(false);
            execute(holder, "SELECT " + SYNC_LOCK);
            int holderPid = queryInt(holder, "SELECT pg_backend_pid()");

            Future<?> sync = processes.submit(permissionCatalogSync::sync);
            assertThat(awaitUngrantedLocks(1).advisory()).isEqualTo(1);

            assertThat(jdbcTemplate.queryForObject("SELECT pg_terminate_backend(?)", Boolean.class, holderPid))
                    .isTrue();
            sync.get(30, TimeUnit.SECONDS);
        }
    }

    @Test
    void lockIsReleasedWhenSyncFails() throws Exception {
        String code = Permission.AUDIT_VIEW.code();
        int originalBit = Permission.AUDIT_VIEW.bitIndex();
        jdbcTemplate.update("UPDATE identity.permission SET bit_index = 997 WHERE code = ?", code);
        try {
            assertThatThrownBy(permissionCatalogSync::sync).hasMessageContaining("bit_index");
            try (Connection other = openConnection()) {
                assertThat(queryBoolean(other, "SELECT " + TRY_SYNC_LOCK)).isTrue();
            }
        } finally {
            jdbcTemplate.update("UPDATE identity.permission SET bit_index = ? WHERE code = ?", originalBit, code);
        }
    }

    private LockWaits raceTwoSyncsBehindGate() throws Exception {
        try (Connection gate = openConnection()) {
            gate.setAutoCommit(false);
            execute(gate, "LOCK TABLE identity.permission IN ACCESS EXCLUSIVE MODE");
            List<Future<?>> syncs = List.of(
                    processes.submit(permissionCatalogSync::sync),
                    processes.submit(permissionCatalogSync::sync));
            LockWaits waits = awaitUngrantedLocks(2);
            gate.commit();
            for (Future<?> sync : syncs) {
                sync.get(30, TimeUnit.SECONDS);
            }
            return waits;
        }
    }

    private LockWaits awaitUngrantedLocks(int expected) throws Exception {
        long deadline = System.nanoTime() + GATE_WAIT.toNanos();
        try (Connection observer = openConnection()) {
            while (true) {
                LockWaits waits = ungrantedLocks(observer);
                if (waits.total() >= expected) {
                    return waits;
                }
                assertThat(System.nanoTime())
                        .as("%d lock waits within %s, saw %s", expected, GATE_WAIT, waits)
                        .isLessThan(deadline);
                Thread.sleep(20);
            }
        }
    }

    private static LockWaits ungrantedLocks(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery(
                        """
                        SELECT count(*), count(*) FILTER (WHERE locktype = 'advisory')
                        FROM pg_locks
                        WHERE NOT granted
                          AND database = (SELECT oid FROM pg_database WHERE datname = current_database())
                        """)) {
            rs.next();
            return new LockWaits(rs.getInt(1), rs.getInt(2));
        }
    }

    private List<String> codesHeldOnlyBySystemRoles() {
        List<String> codes = CANDIDATE_CODES.stream()
                .filter(code -> Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                        """
                        SELECT NOT EXISTS (
                                   SELECT 1 FROM identity.role_permission rp
                                   JOIN identity.role r ON r.id = rp.role_id
                                   JOIN identity.permission p ON p.id = rp.permission_id
                                   WHERE p.code = ? AND NOT r.is_system)
                           AND NOT EXISTS (
                                   SELECT 1 FROM identity.user_permission up
                                   JOIN identity.permission p ON p.id = up.permission_id
                                   WHERE p.code = ?)
                        """,
                        Boolean.class, code, code)))
                .toList();
        assertThat(codes).as("candidate codes granted only to system roles").hasSizeGreaterThanOrEqualTo(2);
        return codes;
    }

    private void deletePermissions(List<String> codes) {
        String in = String.join(",", Collections.nCopies(codes.size(), "?"));
        Object[] args = codes.toArray();
        jdbcTemplate.update("DELETE FROM identity.user_permission WHERE permission_id IN"
                + " (SELECT id FROM identity.permission WHERE code IN (" + in + "))", args);
        jdbcTemplate.update("DELETE FROM identity.role_permission WHERE permission_id IN"
                + " (SELECT id FROM identity.permission WHERE code IN (" + in + "))", args);
        jdbcTemplate.update("DELETE FROM identity.permission WHERE code IN (" + in + ")", args);
    }

    private List<Map<String, Object>> grantsOf(List<String> codes) {
        String in = String.join(",", Collections.nCopies(codes.size(), "?"));
        return jdbcTemplate.queryForList(
                """
                SELECT r.code_normalized AS role, p.code AS permission
                FROM identity.role_permission rp
                JOIN identity.role r ON r.id = rp.role_id
                JOIN identity.permission p ON p.id = rp.permission_id
                WHERE r.is_system AND p.code IN (%s)
                ORDER BY 1, 2
                """.formatted(in),
                codes.toArray());
    }

    private CatalogState catalogState() {
        return new CatalogState(
                jdbcTemplate.queryForList(
                        "SELECT code, bit_index, scope, name, group_code, description"
                                + " FROM identity.permission ORDER BY code"),
                jdbcTemplate.queryForList(
                        """
                        SELECT r.code_normalized AS role, p.code AS permission
                        FROM identity.role_permission rp
                        JOIN identity.role r ON r.id = rp.role_id
                        JOIN identity.permission p ON p.id = rp.permission_id
                        ORDER BY 1, 2
                        """));
    }

    private static Connection openConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int queryInt(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static boolean queryBoolean(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getBoolean(1);
        }
    }

    private record CatalogState(List<Map<String, Object>> permissions, List<Map<String, Object>> grants) {
    }

    private record LockWaits(int total, int advisory) {
    }
}
