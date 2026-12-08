package vn.unicom.thi360.support.workflow;

import static vn.unicom.thi360.support.workflow.WorkflowBindings.time;
import static vn.unicom.thi360.support.workflow.WorkflowBindings.uuid;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

import vn.unicom.thi360.support.workflow.spi.SupportResponseClockSource;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Repository
class ExternalClockBindings implements SupportResponseClockSource {
    private final JdbcClient db;

    ExternalClockBindings(JdbcClient db) {
        this.db = db;
    }

    public Map<UUID, ClockFact> externalClocks(Set<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return db.sql(
                        """
SELECT r.*,opened.occurred_at AS recorded_at,answered.occurred_at AS response_recorded_at
FROM support.channel_receipt r JOIN support.workflow_change opened ON opened.id=r.id
LEFT JOIN support.workflow_change answered ON answered.id=r.response_change_id
WHERE r.id=ANY(?) OR r.response_change_id=ANY(?)
""")
                .params(
                        new SqlArrayValue("uuid", ids.toArray()),
                        new SqlArrayValue("uuid", ids.toArray()))
                .query(
                        r -> {
                            var facts = new HashMap<UUID, ClockFact>();
                            while (r.next()) {
                                var fact =
                                        new ClockFact(
                                                uuid(r, "id"),
                                                uuid(r, "ticket_id"),
                                                r.getString("channel"),
                                                r.getString("rule_version"),
                                                time(r, "received_at"),
                                                time(r, "recorded_at"),
                                                time(r, "due_at"),
                                                uuid(r, "response_change_id"),
                                                time(r, "responded_at"),
                                                time(r, "response_recorded_at"));
                                if (ids.contains(fact.receiptId()))
                                    facts.put(fact.receiptId(), fact);
                                if (fact.responseChangeId() != null
                                        && ids.contains(fact.responseChangeId()))
                                    facts.put(fact.responseChangeId(), fact);
                            }
                            return Map.copyOf(facts);
                        });
    }
}
