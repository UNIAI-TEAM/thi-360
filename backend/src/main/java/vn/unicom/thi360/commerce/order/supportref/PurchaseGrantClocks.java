package vn.unicom.thi360.commerce.order.supportref;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder.CountedPayment;
import vn.unicom.thi360.support.intake.spi.PurchaseGrantClock;
import vn.unicom.thi360.support.intake.spi.PurchaseGrantClock.State;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines.*;

@Component
public class PurchaseGrantClocks {
    private final JdbcClient db;
    private final BusinessDeadlines deadlines;
    private final ObjectMapper json;
    private final Clock clock;

    public PurchaseGrantClocks(JdbcClient db, BusinessDeadlines deadlines, ObjectMapper json, Clock clock) {
        this.db=db; this.deadlines=deadlines; this.json=json; this.clock=clock;
    }

    @EventListener
    @Transactional(propagation=Propagation.MANDATORY)
    public void freeze(CountedPayment paid) throws JsonProcessingException {
        var rule=Rule.VERIFIED_PAYMENT_48H_V1;
        var result=deadlines.calculate(rule,new Milestone(paid.paymentId(),paid.receivedAt()));
        var known=result instanceof Known k?k:null;
        db.sql("""
            INSERT INTO commerce.purchase_grant_clock(order_id,payment_id,received_at,rule_version,due_at,calendars,missing_year)
            VALUES (?,?,?,?,?,?::jsonb,?) ON CONFLICT (order_id) DO NOTHING
            """).params(paid.orderId(),paid.paymentId(),Timestamp.from(paid.receivedAt()),rule.name(),
                known==null?null:Timestamp.from(known.dueAt()),json.writeValueAsString(known==null?Map.of():known.calendars()),
                result instanceof MissingYear missing?missing.year():null).update();
    }

    public Optional<PurchaseGrantClock> forOwner(UUID owner, UUID order) {
        return db.sql("""
            SELECT c.received_at,c.due_at,c.rule_version,c.calendars,c.missing_year,o.state,
                   count(i.id) AS items,count(g.id) AS granted,max(g.granted_at) AS last_grant,
                   min(g.granted_at) AS first_grant
            FROM commerce.purchase_order o
            LEFT JOIN commerce.purchase_grant_clock c ON c.order_id=o.id
            LEFT JOIN commerce.purchase_order_item i ON i.order_id=o.id
            LEFT JOIN commerce.entitlement_grant g ON g.order_id=o.id AND g.exam_id=i.exam_id
                AND g.order_line_id IS NOT DISTINCT FROM i.order_line_id AND g.kind='PURCHASE'
                AND EXISTS (SELECT FROM commerce.entitlement e WHERE e.id=g.entitlement_id AND e.user_id=o.user_id)
            WHERE o.id=? AND o.user_id=?
            GROUP BY o.id,c.order_id
            """).params(order,owner).query((rs,index)->{
                Instant start=instant(rs.getTimestamp("received_at")), due=instant(rs.getTimestamp("due_at"));
                int items=rs.getInt("items"), grants=rs.getInt("granted");
                Instant first=instant(rs.getTimestamp("first_grant"));
                Instant last=items>0 && grants==items?instant(rs.getTimestamp("last_grant")):null;
                State state=State.UNKNOWN;
                if (start!=null && items>0 && (first==null || !first.isBefore(start))) {
                    if (last!=null && due!=null) state=last.isAfter(due)?State.GRANTED_LATE:State.GRANTED_ON_TIME;
                    else if (grants==0 && "REFUNDED".equals(rs.getString("state"))) state=State.REFUNDED_WITHOUT_GRANT;
                    else if (last==null && due!=null && "PAID".equals(rs.getString("state")))
                        state=clock.instant().isBefore(due)?State.PENDING_GRANT:State.DUE_UNGRANTED;
                }
                return new PurchaseGrantClock(state,start,due,last,rs.getString("rule_version"),
                    calendarRefs(rs.getString("calendars")),rs.getObject("missing_year",Integer.class));
            }).optional();
    }

    private static Instant instant(Timestamp ts) { return ts==null?null:ts.toInstant(); }

    private Map<Integer,CalendarRef> calendarRefs(String value) {
        if (value==null) return Map.of();
        try { return json.readValue(value,new TypeReference<>() {}); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Invalid frozen business calendar",e); }
    }
}
