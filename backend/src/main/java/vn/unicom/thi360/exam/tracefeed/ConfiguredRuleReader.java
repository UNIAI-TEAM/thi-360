package vn.unicom.thi360.exam.tracefeed;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.exam.tracefeed.spi.ConfiguredRuleFeed;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;

@Repository
public class ConfiguredRuleReader implements ConfiguredRuleFeed {
    private final JdbcClient db;
    private final ObjectMapper mapper;
    private final OperationsAccess access;

    public ConfiguredRuleReader(JdbcClient db, ObjectMapper mapper, OperationsAccess access) {
        this.db = db;
        this.mapper = mapper;
        this.access = access;
    }

    @Override
    public Optional<Configuration> configured(UUID examId, int version, String partCode, String sectionId,
            String blockId, String confirmedOptionCode) {
        var session = access.currentSession();
        for (var p : List.of(Permission.AUDIT_VIEW, Permission.ATTEMPT_VIEW, Permission.EXAM_VIEW, Permission.CATALOG_VIEW)) {
            access.requirePermission(session, p);
        }
        var matches = db.sql("""
                WITH selected_part AS (
                  SELECT p FROM exam.exam_version v, jsonb_array_elements(v.parts->'parts') p
                  WHERE v.exam_id=:exam AND v.version_no=:version AND p->>'id'=:part
                ), sections AS (
                  SELECT s FROM selected_part, jsonb_array_elements(p->'sections') s UNION ALL
                  SELECT s FROM selected_part, jsonb_array_elements(p->'subjectPool') s UNION ALL
                  SELECT s FROM selected_part, jsonb_array_elements(p->'options') o, jsonb_array_elements(o->'sections') s
                  WHERE o->>'code'=:option
                ), locations AS (
                  SELECT s,b FROM sections, jsonb_array_elements(s->'blocks') b
                  WHERE s->>'id'=:section AND b->>'id'=:block
                )
                SELECT jsonb_typeof(s->'matrix')='object', jsonb_typeof(b->'matrix')='object',
                  COALESCE((SELECT jsonb_agg(jsonb_build_object('id',r->'id','groupId',r->'groupId','nodeIds',r->'nodeIds')
                                              ORDER BY n)
                    FROM jsonb_array_elements(s->'mapidRules') WITH ORDINALITY rule(r,n)
                    WHERE r->>'id' IS NOT NULL AND jsonb_typeof(r->'nodeIds')='array'
                      AND (r->>'groupId' IS NULL OR r->>'groupId'=:block)), '[]'::jsonb)::text
                FROM locations LIMIT 2
                """).param("exam", examId).param("version", version).param("part", partCode).param("section", sectionId)
                .param("block", blockId).param("option", confirmedOptionCode).query((rs, n) -> {
                    try {
                        List<Rule> rules = mapper.readerForListOf(Rule.class).readValue(rs.getString(3));
                        return new Configuration(rs.getBoolean(1), rs.getBoolean(2), rules);
                    } catch (JsonProcessingException ex) {
                        throw new SQLException("Invalid published rule metadata", ex);
                    }
                }).list();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }
}
