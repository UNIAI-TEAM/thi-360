package vn.unicom.thi360.questionbank.tracefeed;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.questionbank.tracefeed.spi.QuestionTagsFeed;

@Repository
public class QuestionTagsReader implements QuestionTagsFeed {
    private final JdbcClient db;
    private final ObjectMapper mapper;
    private final OperationsAccess access;

    public QuestionTagsReader(JdbcClient db, ObjectMapper mapper, OperationsAccess access) {
        this.db = db;
        this.mapper = mapper;
        this.access = access;
    }

    @Override
    public Optional<List<Tag>> tags(UUID questionId, int issuedVersion) {
        var session = access.currentSession();
        for (var p : List.of(Permission.AUDIT_VIEW, Permission.ATTEMPT_VIEW, Permission.QUESTION_VIEW, Permission.CATALOG_VIEW)) {
            access.requirePermission(session, p);
        }
        return db.sql("""
                SELECT (snapshot->'knowledge')::text FROM questionbank.question_version
                WHERE question_id=? AND version_no=? AND jsonb_typeof(snapshot->'knowledge')='array'
                """).params(questionId, issuedVersion).<List<Tag>>query((rs, n) -> {
                    try {
                        return List.copyOf(mapper.readerForListOf(Tag.class).<List<Tag>>readValue(rs.getString(1)));
                    } catch (JsonProcessingException ex) {
                        throw new SQLException("Invalid versioned knowledge metadata", ex);
                    }
                }).optional();
    }
}
