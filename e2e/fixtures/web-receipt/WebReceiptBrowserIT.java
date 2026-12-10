package vn.unicom.thi360.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.convention.TestBean;
import vn.unicom.thi360.support.evidence.EvidenceInspection;

/** Disposable web-only receipt run. Never include this source in a shipping application. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "server.address=127.0.0.1","thi360.web-url=http://localhost:39362","thi360.cookie.secure=false"})
class WebReceiptBrowserIT extends EvidenceHttpFixture {
    static final String ctx=UUID.randomUUID().toString()+UUID.randomUUID();
    @org.springframework.test.context.DynamicPropertySource
    static void contextKey(org.springframework.test.context.DynamicPropertyRegistry r){r.add("thi360.ctx.secret",()->ctx);}
    static final Instant until=Instant.now().plusSeconds(900);
    @LocalServerPort int port;
    @TestBean(name="fixtureInspection",methodName="onlySamples",enforceOverride=true)
    EvidenceInspection samples;
    static EvidenceInspection onlySamples() throws Exception {
        Path dir=Path.of("../contracts/mobile/evidence").toRealPath();
        byte[] pdf=Files.readAllBytes(dir.resolve("sample.pdf")),png=Files.readAllBytes(dir.resolve("sample.png"));
        return (type,data)-> Instant.now().isBefore(until) && (("application/pdf".equals(type)&&Arrays.equals(pdf,data))
            ||("image/png".equals(type)&&Arrays.equals(png,data)))?EvidenceInspection.Verdict.SAFE:EvidenceInspection.Verdict.UNAVAILABLE;
    }
    @Test void webWriter() throws Exception {
        releases(WEB);
        String a=account.getUsername();UUID aid=account.getId();
        newAccount();releases(WEB);String b=account.getUsername();UUID bid=account.getId();assertNotEquals(aid,bid);
        Path root=Path.of("..").toRealPath(),out=Files.createTempDirectory(Path.of("target").toRealPath(),"receipt-");
        var child=new ProcessBuilder("node","e2e/fixtures/web-receipt/run.mjs").directory(root.toFile())
                .redirectErrorStream(true).redirectOutput(out.resolve("browser.log").toFile());
        var e=child.environment();e.put("RECEIPT_API","http://127.0.0.1:"+port);
        e.put("THI360_CTX_SECRET",ctx);e.put("RECEIPT_OUT",out.toString());e.put("HT_A_USER",a);e.put("HT_B_USER",b);e.put("HT_A_PASSWORD",PASSWORD);e.put("HT_B_PASSWORD",PASSWORD);
        var proc=child.start();
        try{
            assertTrue(proc.waitFor(5,TimeUnit.MINUTES));assertEquals(0,proc.exitValue(),"See private browser log");
            var ids=mapper.readTree(out.resolve("receipt.json").toFile());
            assertEquals(aid.toString(),ids.required("ownerId").asText());assertEquals(bid.toString(),ids.required("secondOwnerId").asText());
            assertNotEquals(ids.required("file1Id"),ids.required("file2Id"));
        }finally{if(proc.isAlive()){proc.descendants().forEach(ProcessHandle::destroyForcibly);proc.destroyForcibly();}}
    }
}
