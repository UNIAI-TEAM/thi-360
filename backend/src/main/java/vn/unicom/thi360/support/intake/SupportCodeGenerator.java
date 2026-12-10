package vn.unicom.thi360.support.intake;

import java.time.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.shared.ids.ShortCodeGenerator;

/** Sinh mã ngắn duy nhất cho phiếu hỗ trợ ({@code HT…}) và sự cố ({@code SC…}). */
@Component
public class SupportCodeGenerator {

    private final JdbcClient db;
    private final Clock clock;

    SupportCodeGenerator(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public String nextTicketCode() {
        return ShortCodeGenerator.generate("HT", clock, this::ticketCodeExists);
    }

    public String nextIncidentCode() {
        return ShortCodeGenerator.generate("SC", clock, this::incidentCodeExists);
    }

    private boolean ticketCodeExists(String code) {
        return Boolean.TRUE.equals(
                db.sql("SELECT EXISTS (SELECT 1 FROM support.ticket WHERE code = ?)")
                        .param(code)
                        .query(Boolean.class)
                        .single());
    }

    private boolean incidentCodeExists(String code) {
        return Boolean.TRUE.equals(
                db.sql("SELECT EXISTS (SELECT 1 FROM support.incident WHERE code = ?)")
                        .param(code)
                        .query(Boolean.class)
                        .single());
    }
}
