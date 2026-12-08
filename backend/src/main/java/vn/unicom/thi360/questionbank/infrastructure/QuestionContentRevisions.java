package vn.unicom.thi360.questionbank.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.questionbank.domain.QuestionAssetRefCollector;
import vn.unicom.thi360.questionbank.domain.QuestionSnapshot;
import vn.unicom.thi360.shared.ids.Ids;

@Repository
public class QuestionContentRevisions {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public QuestionContentRevisions(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public record Ref(UUID id, String fingerprint) {}

    public Optional<QuestionSnapshot> find(UUID questionId, UUID revisionId) {
        return jdbc.query("""
                SELECT snapshot::text FROM questionbank.question_content_revision WHERE question_id=? AND id=?
                """, (rs, row) -> {
                    try {
                        return mapper.readValue(rs.getString(1), QuestionSnapshot.class);
                    } catch (JsonProcessingException ex) {
                        throw new IllegalStateException("Invalid stored question revision");
                    }
                }, questionId, revisionId).stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Ref capture(UUID questionId, QuestionSnapshot snapshot) {
        String json;
        String fingerprint;
        try {
            json = mapper.writeValueAsString(snapshot);
            fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Cannot capture question content revision");
        }
        UUID id = Ids.newId();
        int inserted = jdbc.update("""
                INSERT INTO questionbank.question_content_revision (id,question_id,fingerprint,snapshot)
                VALUES (?,?,?,CAST(? AS jsonb)) ON CONFLICT (question_id,fingerprint) DO NOTHING
                """, id, questionId, fingerprint, json);
        if (inserted == 0) {
            return new Ref(jdbc.queryForObject("""
                    SELECT id FROM questionbank.question_content_revision WHERE question_id=? AND fingerprint=?
                    """, UUID.class, questionId, fingerprint), fingerprint);
        }
        for (UUID asset : QuestionAssetRefCollector.revisionAssetIdsOf(snapshot)) {
            jdbc.update("INSERT INTO questionbank.question_content_revision_asset(revision_id,asset_id) VALUES (?,?)",
                    id, asset);
        }
        return new Ref(id, fingerprint);
    }
}
