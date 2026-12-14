package vn.unicom.thi360.identity.opsscope;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

public final class SupportGroupTestFixture {

    private static final String CREATE_TABLE_DDL = """
            CREATE TABLE IF NOT EXISTS identity.support_group (
                id uuid PRIMARY KEY,
                name_vi text NOT NULL CHECK (char_length(btrim(name_vi)) BETWEEN 1 AND 80),
                name_en text NOT NULL CHECK (char_length(btrim(name_en)) BETWEEN 1 AND 80),
                name_vi_norm text NOT NULL CHECK (btrim(name_vi_norm) <> ''),
                name_en_norm text NOT NULL CHECK (btrim(name_en_norm) <> ''),
                status text NOT NULL CHECK (status IN ('ACTIVE', 'INACTIVE')),
                intake boolean NOT NULL DEFAULT false,
                version int NOT NULL DEFAULT 0 CHECK (version >= 0),
                created_at timestamptz NOT NULL DEFAULT now(),
                created_by uuid,
                updated_at timestamptz NOT NULL DEFAULT now(),
                updated_by uuid,
                CONSTRAINT uq_support_group_name_vi_norm UNIQUE (name_vi_norm),
                CONSTRAINT uq_support_group_name_en_norm UNIQUE (name_en_norm),
                CHECK (NOT intake OR status = 'ACTIVE')
            )
            """;

    private static final Set<DataSource> INITIALIZED = ConcurrentHashMap.newKeySet();

    private SupportGroupTestFixture() {}

    public static void ensureTable(JdbcTemplate jdbc) {
        DataSource dataSource = jdbc.getDataSource();
        if (dataSource == null || INITIALIZED.add(dataSource)) {
            jdbc.execute(CREATE_TABLE_DDL);
        }
    }

    public static UUID createGroup(JdbcTemplate jdbc, String nameVi, String nameEn, boolean active) {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 8);
        return insertGroupExact(jdbc, id, nameVi + " " + suffix, nameEn + " " + suffix, active);
    }

    public static UUID insertGroupExact(
            JdbcTemplate jdbc, UUID id, String nameVi, String nameEn, boolean active) {
        ensureTable(jdbc);
        jdbc.update("""
                INSERT INTO identity.support_group (id, name_vi, name_en, name_vi_norm, name_en_norm, status, intake)
                VALUES (?, ?, ?, ?, ?, ?, false)
                """,
                id,
                nameVi,
                nameEn,
                nameVi.strip().toLowerCase(Locale.ROOT),
                nameEn.strip().toLowerCase(Locale.ROOT),
                active ? "ACTIVE" : "INACTIVE");
        return id;
    }
}
