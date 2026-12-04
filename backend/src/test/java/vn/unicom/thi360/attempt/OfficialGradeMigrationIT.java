package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.unicom.thi360.attempt.infrastructure.OfficialGradeSourceReader;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Testcontainers
class OfficialGradeMigrationIT {
    @Container static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void appReadsOnlyForwardGradesAfterCleanInstallOrPopulatedUpgrade(boolean populated) {
        String suffix = populated ? "upgrade" : "clean";
        String login = "grade_app_" + suffix;
        String password = UUID.randomUUID().toString();
        String url = PublishedExamSetSupport.createDatabase(PG, "grade_" + suffix);
        var migrator = new DriverManagerDataSource(url, PG.getUsername(), PG.getPassword());
        var owner = new JdbcTemplate(migrator);
        owner.execute("CREATE ROLE " + login + " LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '" + password + "'");
        var cfg = Flyway.configure().dataSource(migrator).outOfOrder(false).defaultSchema("shared")
                .schemas("shared","identity","catalog","audit","classroom","questionbank","exam","commerce","attempt","support","reporting")
                .placeholders(Map.of("auditAppRole", login));
        UUID attempt = UUID.randomUUID(), part = UUID.randomUUID(), leaf = UUID.randomUUID();
        Integer originalChecksum = null;
        if (populated) {
            cfg.target("202612031110").load().migrate();
            originalChecksum = checksum(owner);
            seed(owner, attempt, part, leaf, false);
        }
        var migration = cfg.target("202612031110.1").load();
        migration.migrate();
        migration.validate();
        assertThat(migration.migrate().migrationsExecuted).isZero();
        if (populated) assertThat(checksum(owner)).isEqualTo(originalChecksum);
        else seed(owner, attempt, part, leaf, true);

        owner.execute("GRANT SELECT, UPDATE ON attempt.attempt TO " + login);
        owner.execute("GRANT SELECT ON attempt.attempt_item, attempt.attempt_part TO " + login);
        var app = new JdbcTemplate(new DriverManagerDataSource(url, login, password));
        assertThat(app.queryForObject("SELECT current_user", String.class)).isEqualTo(login);
        assertThat(app.queryForObject("SELECT rolsuper OR rolcreatedb OR rolcreaterole FROM pg_roles WHERE rolname=current_user",
                Boolean.class)).isFalse();
        var source = new OfficialGradeSourceReader(app);
        Instant cutoff = Instant.parse("2026-01-01T00:00:00Z");
        assertThat(source.at(attempt, cutoff)).isEmpty();
        assertThat(source.pageAt(cutoff, null, 10)).isEmpty();
        app.update("UPDATE attempt.attempt SET version=version+1, graded_at='2026-01-02T00:00Z' WHERE id=?", attempt);
        UUID revisionId = capture(app, attempt, !populated);
        assertThat(capture(app, attempt, !populated)).isEqualTo(revisionId);
        var revision = source.revision(revisionId).orElseThrow();
        assertThat(revision.attemptVersion()).isOne();
        assertThat(revision.initialIssuance()).isEqualTo(!populated);
        assertThat(revision.displayScore()).isZero();
        assertThat(revision.scaleMax()).isEqualByComparingTo("10");
        assertThat(source.at(attempt, cutoff)).isEmpty();
        assertThat(source.pageAt(revision.effectiveAt(), null, 1)).containsExactly(revision);
        assertThat(source.pageAt(revision.effectiveAt(), attempt, 1)).isEmpty();
        assertThat(revision.items()).singleElement().satisfies(item -> {
            assertThat(item.itemId()).isEqualTo(leaf);
            assertThat(item.partCode()).isEqualTo("P");
            assertThat(item.outcome()).isEqualTo(OfficialGradeSource.Outcome.BLANK);
            if (populated) assertThat(item.knowledge()).isInstanceOf(OfficialGradeSource.Knowledge.Unobserved.class);
            else assertThat(item.knowledge()).isEqualTo(new OfficialGradeSource.Knowledge.Observed(java.util.List.of()));
        });
        assertThatThrownBy(() -> app.update("DELETE FROM attempt.official_grade_revision WHERE id=?", revisionId))
                .isInstanceOf(DataAccessException.class).rootCause().isInstanceOfSatisfying(SQLException.class,
                        e -> assertThat(e.getSQLState()).isEqualTo("42501"));
        assertThatThrownBy(() -> owner.update("UPDATE attempt.attempt_item SET issued_mapid_ids=ARRAY[gen_random_uuid()] WHERE id=?",leaf))
                .isInstanceOf(DataAccessException.class).rootCause().isInstanceOfSatisfying(SQLException.class,
                        e -> assertThat(e.getSQLState()).isEqualTo("55000"));
        assertThat(source.revision(revisionId)).contains(revision);
    }

    private static Integer checksum(JdbcTemplate db) {
        return db.queryForObject("SELECT checksum FROM shared.flyway_schema_history WHERE version='202612031110' AND success",
                Integer.class);
    }

    private static UUID capture(JdbcTemplate db, UUID attempt, boolean first) {
        return db.queryForObject("SELECT attempt.capture_official_grade(?,?, 'AUTOMATIC',?,NULL)", UUID.class,
                attempt, UUID.randomUUID(), first);
    }

    private static void seed(JdbcTemplate db, UUID attempt, UUID part, UUID leaf, boolean hasIssuedSource) {
        db.update("""
                INSERT INTO attempt.attempt(id,user_id,exam_id,exam_version_no,entitlement_id,grant_id,exam_name,
                   exam_kind_code,scope,timing,navigation_mode,seed,generation_token,state,result_view,practice_scoring,
                   max_score,raw_score,display_score,result,graded_at)
                VALUES (?,gen_random_uuid(),gen_random_uuid(),1,gen_random_uuid(),gen_random_uuid(),'Migration fixture',
                   'HSA','PART','SHARED','SEQUENTIAL',1,gen_random_uuid(),'SCORED','SCORE','LINEAR',1,0,0,
                   '{"practiceScoring":"LINEAR","scaleMax":10}','2026-01-01T00:00Z')
                """, attempt);
        db.update("""
                INSERT INTO attempt.attempt_part(id,attempt_id,part_code,part_name,ord,state,seed)
                VALUES (?,?,'P','Fixture',0,'CLOSED',1)
                """, part, attempt);
        String columns = hasIssuedSource ? ", issued_mapid_ids" : "";
        String values = hasIssuedSource ? ", ARRAY[]::uuid[]" : "";
        db.update("""
                INSERT INTO attempt.attempt_item(id,attempt_id,part_id,section_id,block_id,ord,unit_count,question_id,
                      question_version_no,question_type,points_max,outcome,earned_points%s)
                VALUES (?,?,?,'s','b',0,1,gen_random_uuid(),1,'SINGLE_CHOICE',1,'BLANK',0%s)
                """.formatted(columns, values), leaf, attempt, part);
    }
}
