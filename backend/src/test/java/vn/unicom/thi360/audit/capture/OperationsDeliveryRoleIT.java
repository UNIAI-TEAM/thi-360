package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.application.AuditOutboxHandler;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager;
import vn.unicom.thi360.audit.infrastructure.AuditStoreRepository;
import vn.unicom.thi360.audit.infrastructure.capture.OperationTransitions;
import vn.unicom.thi360.shared.outbox.OutboxEvent;
import vn.unicom.thi360.shared.outbox.OutboxEventRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.support.PublishedExamSetSupport;

class OperationsDeliveryRoleIT extends AbstractIntegrationTest {
    @Autowired JdbcTemplate admin;
    @Autowired ObjectMapper mapper;

    @Test
    void normalAppLoginRestoresRoleOnCommittedAndRolledBackLateDelivery() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String app = "event_app_" + suffix;
        String password = UUID.randomUUID().toString();
        admin.execute("CREATE ROLE " + app + " LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + password + "'");
        String url = PublishedExamSetSupport.createDatabase(POSTGRES, "event_roles_" + suffix);
        var migrator = new SimpleDriverDataSource(new org.postgresql.Driver(), url, POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(migrator).defaultSchema("shared").schemas(
                "shared", "identity", "catalog", "audit", "classroom", "questionbank", "exam",
                "commerce", "attempt", "support", "reporting")
                .locations("classpath:db/migration").placeholders(Map.of("auditAppRole", app)).outOfOrder(false)
                .load().migrate();
        var seed = new JdbcTemplate(migrator);
        seed.execute("GRANT USAGE ON SCHEMA shared TO " + app);
        seed.execute("GRANT SELECT, UPDATE ON shared.outbox_event TO " + app);
        UUID delivery = UUID.randomUUID(), event = UUID.randomUUID();
        Instant at = Instant.parse("2009-02-15T02:00:00Z");
        seed.update("""
                INSERT INTO shared.outbox_event(id,topic,payload,created_at,next_attempt_at)
                VALUES (?,'audit',jsonb_build_object('id',CAST(? AS text),'occurredAt',CAST(? AS text),
                    'module','EXAM','action','EXAM.PUBLISH'),?,?)
                """, delivery, event, at.toString(), Timestamp.from(at), Timestamp.from(at));

        try (var source = new SingleConnectionDataSource(url, app, password, true)) {
            var jdbc = new JdbcTemplate(source);
            var named = new NamedParameterJdbcTemplate(source);
            var partitions = new AuditPartitionManager(jdbc, named);
            var before = role(jdbc);
            assertThat(before).containsEntry("principal", app).containsEntry("setting", "none");
            assertThat(jdbc.queryForObject("SELECT rolsuper OR rolcreaterole OR rolcreatedb FROM pg_roles WHERE rolname=current_user",
                    Boolean.class)).isFalse();
            assertThat(partitions.isQuarterPartitionAttached(2009, 1)).isFalse();
            var factoryBean = new LocalContainerEntityManagerFactoryBean();
            factoryBean.setDataSource(source);
            factoryBean.setManagedTypes(PersistenceManagedTypes.of(OutboxEvent.class.getName()));
            factoryBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factoryBean.afterPropertiesSet();
            try {
                var factory = factoryBean.getObject();
                var manager = new JpaTransactionManager(factory);
                var entities = SharedEntityManagerCreator.createSharedEntityManager(factory);
                var outbox = new JpaRepositoryFactory(entities).getRepository(OutboxEventRepository.class);
                var relay = new OutboxRelay(outbox, manager, Clock.systemUTC());
                var handler = new AuditOutboxHandler(relay, new AuditStoreRepository(named, partitions, mapper),
                        mapper, new OperationTransitions(jdbc), partitions);
                relay.register("audit", row -> {
                    assertThat(row.getId()).isEqualTo(delivery);
                    assertThat(role(jdbc)).isEqualTo(before);
                    handler.handle(row);
                    assertRestored(jdbc, before);
                });
                new TransactionTemplate(manager).executeWithoutResult(status -> {
                    var row = outbox.findById(delivery).orElseThrow();
                    try {
                        handler.handle(row);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    assertRestored(jdbc, before);
                    assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event WHERE id=?", UUID.class, event))
                            .containsExactly(event);
                    status.setRollbackOnly();
                });
                assertThat(role(jdbc)).isEqualTo(before);
                assertThat(partitions.isQuarterPartitionAttached(2009, 1)).isFalse();
                assertThat(jdbc.queryForObject("SELECT processed_at IS NULL FROM shared.outbox_event WHERE id=?",
                        Boolean.class, delivery)).isTrue();
                assertThat(relay.relayBatch(1)).isOne();
                assertThat(role(jdbc)).isEqualTo(before);
                assertThat(jdbc.queryForObject("SELECT processed_at IS NOT NULL AND attempts=0 FROM shared.outbox_event WHERE id=?",
                        Boolean.class, delivery)).isTrue();
                assertThatThrownBy(() -> jdbc.update("UPDATE audit.audit_event_2009q1 SET reason='unused' WHERE id=?", event))
                        .isInstanceOf(DataAccessException.class).rootCause().isInstanceOfSatisfying(java.sql.SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("42501"));
                assertThatThrownBy(() -> jdbc.update("DELETE FROM audit.audit_event_2009q1 WHERE id=?", event))
                        .isInstanceOf(DataAccessException.class).rootCause().isInstanceOfSatisfying(java.sql.SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("42501"));
                assertThat(jdbc.queryForList("SELECT id FROM audit.audit_event WHERE id=?", UUID.class, event)).containsExactly(event);
            } finally {
                factoryBean.destroy();
            }
        }
    }

    private Map<String,Object> role(JdbcTemplate jdbc) {
        return jdbc.queryForMap("SELECT current_user AS principal,current_setting('role') AS setting,pg_backend_pid() AS pid");
    }

    private void assertRestored(JdbcTemplate jdbc, Map<String,Object> before) {
        assertThat(role(jdbc)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT relowner::regrole::text FROM pg_class WHERE oid='audit.audit_event_2009q1'::regclass",
                String.class)).isEqualTo("thi360_audit_maint");
        assertThat(jdbc.queryForObject("""
                SELECT has_table_privilege(current_user,'audit.audit_event_2009q1','UPDATE')
                    OR has_table_privilege(current_user,'audit.audit_event_2009q1','DELETE')
                """, Boolean.class)).isFalse();
    }
}
