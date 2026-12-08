package vn.unicom.thi360.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"thi360.web-url=http://localhost:39362", "thi360.cookie.secure=false"})
@EnabledIfEnvironmentVariable(named = "SUPPORT_FILTER_BROWSER_OUTPUT", matches = ".+")
class LearnerTicketFilterBrowserIT extends SupportHttpFixture {
    @LocalServerPort int port;
    @Autowired TransactionTemplate tx;
    @Autowired SupportCaseChanges cases;

    @Test void learnerFindsAnOlderResolvedTicketFromTheFirstPage() throws Exception {
        String owner = account.getUsername();
        UUID id = create(login(false, ANDROID), ANDROID);
        close(id);
        // One standard page of newer tickets hides the resolved row on the unfiltered list.
        assertEquals(30, jdbc.update("""
                INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at)
                SELECT gen_random_uuid(),t.owner_id,gen_random_uuid()::text,t.fingerprint,t.queue_id,t.category,
                       t.channel,greatest(t.received_at,(select max(m.received_at) from support.message m
                               where m.ticket_id=t.id)) + i*interval '1 second'
                FROM support.ticket t CROSS JOIN generate_series(1,30) i WHERE t.id=?
                """, id));
        newAccount();
        String peer = account.getUsername();
        UUID other = create(login(false, ANDROID), ANDROID);
        close(other);
        Path root = Path.of("..").toRealPath();
        Path output = Path.of(System.getenv("SUPPORT_FILTER_BROWSER_OUTPUT")).toRealPath();
        Path log = output.resolve("learner-browser.log");
        assertFalse(Files.exists(log));
        var child = new ProcessBuilder("node", "e2e/tests/helpers/learner-ticket-filter.mjs")
                .directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        child.environment().put("SUPPORT_FILTER_BACKEND", "http://127.0.0.1:" + port);
        child.environment().put("SUPPORT_FILTER_ACCOUNTS", mapper.writeValueAsString(Map.of(
                "owner",owner,"peer",peer,"password",PASSWORD,"ticket",id,"other",other)));
        var process = child.start();
        try {
            assertTrue(process.waitFor(8, TimeUnit.MINUTES), "browser fixture timed out");
            assertEquals(0, process.exitValue(), "see learner-browser.log");
            var receipt = mapper.readTree(output.resolve("learner-browser.json").toFile());
            assertEquals(id.toString(), receipt.path("ticket").asText());
            assertEquals(other.toString(), receipt.path("other").asText());
            assertEquals(2, receipt.path("viewports").size());
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }
    private void close(UUID id) {
        tx.executeWithoutResult(s -> cases.resolve(id, cases.lock(id).version(), UUID.randomUUID(), key(), "Completed"));
    }
}
