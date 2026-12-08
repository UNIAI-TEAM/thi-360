package vn.unicom.thi360.identity;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import jakarta.servlet.Filter;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.*;
import org.springframework.core.Ordered;
import org.springframework.test.context.bean.override.convention.TestBean;
import vn.unicom.thi360.identity.application.*;
import vn.unicom.thi360.shared.security.*;
import vn.unicom.thi360.support.evidence.EvidenceInspection;

/** Disposable web-only receipt run. Never include this source in a shipping application. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "server.address=127.0.0.1","thi360.web-url=http://localhost:39362","thi360.cookie.secure=false"})
@Import(WebReceiptBrowserIT.WebPeer.class)
class WebReceiptBrowserIT extends EvidenceHttpFixture {
    static final String LINK="X-Receipt-Fixture-Link", SUBJECT="X-Receipt-Fixture-Subject";
    static final String secret=UUID.randomUUID().toString()+UUID.randomUUID();
    static final String ctx=UUID.randomUUID().toString()+UUID.randomUUID();
    @org.springframework.test.context.DynamicPropertySource
    static void contextKey(org.springframework.test.context.DynamicPropertyRegistry r){r.add("thi360.ctx.secret",()->ctx);}
    static final Instant until=Instant.now().plusSeconds(900);
    static volatile Map<String,UUID> owners=Map.of();
    @LocalServerPort int port;
    @TestBean(name="fixtureInspection",methodName="onlySamples",enforceOverride=true)
    EvidenceInspection samples;
    static EvidenceInspection onlySamples() throws Exception {
        Path dir=Path.of("../contracts/mobile/evidence").toRealPath();
        byte[] pdf=Files.readAllBytes(dir.resolve("sample.pdf")),png=Files.readAllBytes(dir.resolve("sample.png"));
        return (type,data)-> Instant.now().isBefore(until) && (("application/pdf".equals(type)&&Arrays.equals(pdf,data))
            ||("image/png".equals(type)&&Arrays.equals(png,data)))?EvidenceInspection.Verdict.SAFE:EvidenceInspection.Verdict.UNAVAILABLE;
    }
    @TestConfiguration
    static class WebPeer {
        @Bean FilterRegistrationBean<Filter> receiptWebPeer(ClientChallenges challenges, SessionStore sessions, TwoIssuerJwtDecoder decoder) {
            var reg=new FilterRegistrationBean<Filter>();
            reg.setOrder(Ordered.HIGHEST_PRECEDENCE+24);
            reg.setFilter((request,response,chain)->{
                var r=(HttpServletRequest)request;String path=r.getRequestURI();String sid="";UUID owner=null;
                if(Instant.now().isBefore(until) && "127.0.0.1".equals(r.getRemoteAddr()) && r.getHeader("Authorization")==null
                  && MessageDigest.isEqual(secret.getBytes(StandardCharsets.US_ASCII),Objects.toString(r.getHeader(LINK),"").getBytes(StandardCharsets.US_ASCII))){
                    if(path.equals("/api/v1/auth/login") && r.getMethod().equals("POST"))owner=owners.get(Objects.toString(r.getHeader(SUBJECT),""));
                    else if(path.startsWith("/api/v1/me/support/") && r.getCookies()!=null){
                        var tokens=Arrays.stream(r.getCookies()).filter(c->AuthCookieService.ACCESS_TOKEN_COOKIE.equals(c.getName())).toList();
                        if(tokens.size()==1)try{
                            sid=decoder.decode(tokens.getFirst().getValue()).getClaimAsString("sid");
                            if(sid!=null){
                                var live=sessions.findSession(sid).orElse(null);
                                if(live!=null && live.channel()==LoginChannel.WEB && owners.containsValue(live.userId()))owner=live.userId();
                            }
                        }catch(org.springframework.security.oauth2.jwt.JwtException ignored){/* stock authentication decides */}
                    }
                }
                String value;
                try{value=owner==null?null:WEB.proof(owner,sid,r.getMethod(),path,challenges.issue());}
                catch(com.nimbusds.jose.JOSEException e){throw new ServletException(e);}
                chain.doFilter(new HttpServletRequestWrapper(r){
                    @Override public String getHeader(String k){return HEADER.equalsIgnoreCase(k)?value:LINK.equalsIgnoreCase(k)||SUBJECT.equalsIgnoreCase(k)?null:super.getHeader(k);}
                    @Override public Enumeration<String> getHeaders(String k){if(!HEADER.equalsIgnoreCase(k)&&!LINK.equalsIgnoreCase(k)&&!SUBJECT.equalsIgnoreCase(k))return super.getHeaders(k);String v=getHeader(k);return Collections.enumeration(v==null?List.of():List.of(v));}
                },response);
            });
            return reg;
        }
    }
    @Test void webWriter() throws Exception {
        releases(WEB);
        String a=account.getUsername();UUID aid=account.getId();
        newAccount();releases(WEB);String b=account.getUsername();UUID bid=account.getId();assertNotEquals(aid,bid);
        owners=Map.of(a,aid,b,bid);
        var ordinary=login(true,null);
        mockMvc.perform(ordinary.authorize(get(BASE+"/intake-state"))).andExpect(status().isOk()).andExpect(jsonPath("$.intakeAllowed").value(false));
        Path root=Path.of("..").toRealPath(),out=Files.createTempDirectory(Path.of("target").toRealPath(),"receipt-");
        var child=new ProcessBuilder("node","e2e/fixtures/web-receipt/run.mjs").directory(root.toFile())
                .redirectErrorStream(true).redirectOutput(out.resolve("browser.log").toFile());
        var e=child.environment();e.put("RECEIPT_API","http://127.0.0.1:"+port);e.put("RECEIPT_LINK",secret);
        e.put("THI360_CTX_SECRET",ctx);e.put("RECEIPT_OUT",out.toString());e.put("HT_A_USER",a);e.put("HT_B_USER",b);e.put("HT_A_PASSWORD",PASSWORD);e.put("HT_B_PASSWORD",PASSWORD);
        var proc=child.start();
        try{
            assertTrue(proc.waitFor(5,TimeUnit.MINUTES));assertEquals(0,proc.exitValue(),"See private browser log");
            var ids=mapper.readTree(out.resolve("receipt.json").toFile());
            assertEquals(aid.toString(),ids.required("ownerId").asText());assertEquals(bid.toString(),ids.required("secondOwnerId").asText());
            assertNotEquals(ids.required("file1Id"),ids.required("file2Id"));
        }finally{owners=Map.of();if(proc.isAlive()){proc.descendants().forEach(ProcessHandle::destroyForcibly);proc.destroyForcibly();}}
    }
}
