package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

class RefundCreditUnavailableIT extends RefundCreditFixture {
    @Test
    void unavailableCalendarAndUnattestedDocumentNeverCreateVerification() throws Exception {
        staff(QUEUE, "ORDER.VIEW", "ORDER.REFUND");
        var session = login(true, null);
        var src = recordedRefund(account.getId());
        delegate(account.getId(), src);
        var before = ok(read(session, src.path()));
        assertThat(before.required("status").asText()).isEqualTo("DEADLINE_UNAVAILABLE");
        assertThat(before.required("dueAt").isNull()).isTrue();
        assertThat(before.required("recordedAt").isNull()).isFalse();
        send(session, null, src.path(), Map.of("documentId", UUID.randomUUID()))
                .andExpect(status().isUnprocessableEntity());
        assertThat(ok(read(session, src.path()))).isEqualTo(before);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM commerce.refund_credit_verification WHERE"
                                    + " refund_id=?",
                                Integer.class,
                                src.refund()))
                .isZero();
    }
}
