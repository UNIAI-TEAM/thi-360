package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

class ReportExportMigrationIT extends ExportHttpFixture {
    @Test void addsPrivateJobsToPreExportDatabaseWithoutChangingExistingSnapshot() throws Exception {
        // A separate database in this suite's disposable PostgreSQL container.
        String name="upgrade_"+UUID.randomUUID().toString().replace("-","");
        String server="jdbc:postgresql://"+POSTGRES.getHost()+":"+POSTGRES.getMappedPort(5432)+"/";
        String user=POSTGRES.getUsername(),secret=POSTGRES.getPassword();
        try (var conn=DriverManager.getConnection(server+"postgres",user,secret); var st=conn.createStatement()) {
            st.execute("CREATE DATABASE "+name+" TEMPLATE template0");
        }
        var config=Flyway.configure().dataSource(server+name,user,secret).defaultSchema("shared")
                .schemas("shared","identity","catalog","audit","classroom","questionbank","exam","commerce","attempt","support","reporting")
                .locations("classpath:db/migration").placeholders(Map.of("auditAppRole",user));
        config.target("202612031116").load().migrate();
        var id=UUID.randomUUID();
        try (var conn=DriverManager.getConnection(server+name,user,secret); var stmt=conn.prepareStatement("""
                INSERT INTO reporting.applied_snapshot(id,principal_id,realm,metric_group,has_order_details,summary)
                VALUES (?,?,'APP','COMMERCE',false,'{"fixture":true}'::jsonb)
                """)) {
            stmt.setObject(1,id); stmt.setObject(2,UUID.randomUUID()); assertEquals(1,stmt.executeUpdate());
        }
        var upgraded=config.target("202612031117").load();
        assertEquals(1,upgraded.migrate().migrationsExecuted);
        upgraded.validate();
        try (var conn=DriverManager.getConnection(server+name,user,secret); var stmt=conn.prepareStatement("""
                SELECT summary->>'fixture',(SELECT count(*) FROM reporting.export_job)
                FROM reporting.applied_snapshot WHERE id=?
                """)) {
            stmt.setObject(1,id);
            try (var rs=stmt.executeQuery()) {
                assertTrue(rs.next()); assertEquals("true",rs.getString(1)); assertEquals(0,rs.getLong(2));
            }
        }
    }
}
