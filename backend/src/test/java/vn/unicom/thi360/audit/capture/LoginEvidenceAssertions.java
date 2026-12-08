package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jwt.JWTParser;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

public final class LoginEvidenceAssertions {
    private LoginEvidenceAssertions() {}

    public static UUID assertSessionEvidence(JdbcTemplate jdbc, UUID actor, String realm, String channel,
            String access, String refresh, String... privateMarkers) throws Exception {
        String sid = JWTParser.parse(access).getJWTClaimsSet().getStringClaim("sid");
        assertThat(sid != null && !sid.isBlank()).isTrue();
        var transition = UUID.nameUUIDFromBytes(("thi360:identity:LOGIN:" + realm + ":" + sid)
                .getBytes(StandardCharsets.UTF_8));
        var row = jdbc.queryForMap("""
                SELECT e.id AS event,o.id AS delivery,e.actor_id,e.actor_type,e.target_type,e.outcome,
                       e.after->>'realm' AS realm,e.after->>'channel' AS channel,e.trace_id,
                       e.actor_username IS NULL AND e.target_label IS NULL AND e.ip IS NULL AS projected,
                       to_jsonb(o)::text || to_jsonb(e)::text || to_jsonb(t)::text AS evidence
                FROM audit.operation_transition t
                JOIN audit.audit_event e ON e.id=t.event_id AND e.target_id=t.target_id::text
                JOIN shared.outbox_event o ON o.topic='audit' AND o.payload->>'id'=e.id::text
                WHERE t.target_id=? AND t.transition_key=? AND e.module='identity' AND e.action='LOGIN'
                  AND o.processed_at IS NOT NULL AND o.attempts=0 AND o.trace_id=e.trace_id
                """, actor, "LOGIN:" + transition);
        assertThat(row.get("actor_id")).isEqualTo(actor);
        assertThat(((Number) row.get("actor_type")).intValue()).isEqualTo("MASTER".equals(realm) ? 2 : 1);
        assertThat(row.get("target_type")).isEqualTo("MASTER".equals(realm) ? "PLATFORM_ADMIN" : "USER");
        assertThat(((Number) row.get("outcome")).intValue()).isOne();
        assertThat(row.get("realm")).isEqualTo(realm);
        assertThat(row.get("channel")).isEqualTo(channel);
        assertThat(row.get("projected")).isEqualTo(true);
        assertThat(row.get("delivery")).isNotEqualTo(row.get("event"));
        String evidence = (String) row.get("evidence");
        for (String marker : new String[]{sid, access, refresh}) {
            assertThat(evidence.contains(marker)).as("raw session or token in permanent evidence").isFalse();
        }
        for (String marker : privateMarkers) {
            assertThat(evidence.contains(marker)).as("private source marker in permanent evidence").isFalse();
        }
        return (UUID) row.get("event");
    }
}
