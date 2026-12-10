package vn.unicom.thi360.identity;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import vn.unicom.thi360.mobilecontract.MobileFixtureCertifier;

import java.util.Map;
import java.util.Set;

public class SupportMobileFixtureIT extends SupportHttpFixture {
    public static final class Fixtures {
        private Fixtures() {}
        public static final Set<String> SET =
            Set.of(
                    "api/support-addMySupportMessage-200.json",
                    "api/support-createSupportTicket-200.json",
                    "api/support-createSupportTicket-403-closed-channel.json",
                    "api/support-createSupportTicket-409-intent-conflict.json",
                    "api/support-getMySupportIntakeState-200-closed.json",
                    "api/support-getMySupportIntakeState-200.json",
                    "api/support-getMySupportIntakeState-401-unauthenticated.json",
                    "api/support-getMySupportMessageReceipt-200-missing.json",
                    "api/support-getMySupportMessageReceipt-200.json",
                    "api/support-getMySupportReceipt-200-missing.json",
                    "api/support-getMySupportReceipt-200.json",
                    "api/support-getMySupportTicket-200.json",
                    "api/support-getMySupportTicket-404-unknown.json",
                    "api/support-listMySupportMessages-200-attached.json",
                    "api/support-listMySupportMessages-200.json",
                    "api/support-listMySupportReceipts-200.json",
                    "api/support-listMySupportSources-200-owned.json",
                    "api/support-listMySupportSources-200.json",
                    "api/support-listMySupportTickets-200.json",
                    "api/support-listMySupportTickets-400-invalid-size.json");

    }

    @Test
    void learnerOperationsMatchIndexedMobileFixtures() throws Exception {
        var s = login(false, ANDROID);
        var certifier = new MobileFixtureCertifier(mapper);
        certify(certifier, "getMySupportIntakeState", intakeState(s, ANDROID));
        fixture(certifier, "getMySupportIntakeState-401-unauthenticated", 401,
                mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(ROOT + "/intake-state")));
        var created =
                send(
                        s,
                        ANDROID,
                        TICKETS,
                        Map.of(
                                "requestKey",
                                "mobile-ticket",
                                "category",
                                "OTHER",
                                "description",
                                "Mobile contract"));
        certify(certifier, "createSupportTicket", created);
        String ticket = ok(created).required("ticketId").asText(), detail = TICKETS + "/" + ticket;
        certify(certifier, "listMySupportTickets", read(s, TICKETS));
        certify(certifier, "getMySupportTicket", read(s, detail));
        certify(certifier, "listMySupportReceipts", read(s, ROOT + "/receipts"));
        certify(certifier, "getMySupportReceipt", read(s, ROOT + "/receipts/mobile-ticket"));
        certify(certifier, "listMySupportMessages", read(s, detail + "/messages"));
        certify(
                certifier,
                "addMySupportMessage",
                send(
                        s,
                        ANDROID,
                        detail + "/messages",
                        Map.of("messageKey", "mobile-message", "text", "Supplement")));
        certify(
                certifier,
                "getMySupportMessageReceipt",
                read(s, detail + "/receipts/mobile-message"));
        certify(certifier, "listMySupportSources", read(s, ROOT + "/sources?kind=OTHER"));
        fixture(
                certifier,
                "getMySupportReceipt-200-missing",
                200,
                read(s, ROOT + "/receipts/absent"));
        fixture(
                certifier,
                "getMySupportMessageReceipt-200-missing",
                200,
                read(s, detail + "/receipts/absent"));
        var source = java.util.UUID.randomUUID();
        results.scoreOnlyOwners.put(source, account.getId());
        fixture(
                certifier,
                "listMySupportSources-200-owned",
                200,
                read(s, ROOT + "/sources?kind=RESULT"));
        var attachment = uploads.upload(account.getId(), "with-file", "fixture.pdf");
        ok(
                send(
                        s,
                        ANDROID,
                        detail + "/messages",
                        Map.of(
                                "messageKey",
                                "with-file",
                                "text",
                                "With file",
                                "fileIds",
                                java.util.List.of(attachment))));
        fixture(
                certifier,
                "listMySupportMessages-200-attached",
                200,
                read(s, detail + "/messages?size=1"));
        fixture(
                certifier,
                "listMySupportTickets-400-invalid-size",
                400,
                read(s, TICKETS + "?size=0"));
        fixture(
                certifier,
                "getMySupportTicket-404-unknown",
                404,
                read(s, TICKETS + "/" + java.util.UUID.randomUUID()));
        fixture(
                certifier,
                "createSupportTicket-409-intent-conflict",
                409,
                send(s, ANDROID, TICKETS, createBody("mobile-ticket")));
        releases();
        fixture(certifier, "getMySupportIntakeState-200-closed", 200, intakeState(s, ANDROID));
        fixture(
                certifier,
                "createSupportTicket-403-closed-channel",
                403,
                send(s, ANDROID, TICKETS, createBody(key())));
        certifier.assertCertifiedExactly(Fixtures.SET);
    }

    private void fixture(MobileFixtureCertifier c, String stem, int status, ResultActions result)
            throws Exception {
        c.certify(
                "api/support-" + stem + ".json",
                status,
                result.andReturn(),
                Set.of("id", "ticketId", "messageId", "receivedAt", "traceId", "nextCursor"));
    }

    private void certify(MobileFixtureCertifier c, String operation, ResultActions result)
            throws Exception {
        c.certify(
                "api/support-" + operation + "-200.json",
                200,
                result.andReturn(),
                Set.of("ticketId", "code", "messageId", "receivedAt", "latestVisibleAt"));
    }
}
