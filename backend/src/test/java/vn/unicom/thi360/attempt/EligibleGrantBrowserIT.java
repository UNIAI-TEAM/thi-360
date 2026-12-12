package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.attempt.ExamBrowserOrigins.origin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.commerce.support.OrderRequestBodies;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.shared.security.AuthCookieService;

import java.util.Set;
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="EXAM_PRIVATE_STAGE", matches=".+")
@org.springframework.boot.test.context.SpringBootTest(webEnvironment=org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"server.address=127.0.0.1"})
class EligibleGrantBrowserIT extends AbstractKeycloakIntegrationTest {
    @org.springframework.boot.test.web.server.LocalServerPort int port;
    @Autowired org.springframework.context.ApplicationContext ctx;
    @Autowired JdbcTemplate db; @Autowired ObjectMapper json; @Autowired KeycloakIdentityClient identities;

    @Autowired vn.unicom.thi360.commerce.spi.EntitlementPort entitlements;
    static final String CTX = UUID.randomUUID().toString()+UUID.randomUUID();
    static final String PASSWORD=UUID.randomUUID()+"aA1!";
    record Actor(UUID id,String token,String name) {}
    @org.springframework.test.context.DynamicPropertySource static void ds(org.springframework.test.context.DynamicPropertyRegistry r){
        vn.unicom.thi360.support.PublishedExamSetSupport.useDatabase(r,POSTGRES);
        r.add("thi360.ctx.secret",()->CTX);
        r.add("thi360.security.admin-origins[0]",()->origin("ADMIN"));
        r.add("thi360.security.admin-origins[1]",()->origin("WEB"));
    }
    JsonNode response(ResultActions result)throws Exception {return json.readTree(result.andReturn().getResponse().getContentAsByteArray());}
    record Purchase(UUID grant, UUID entitlement){}
    Purchase purchase(Actor buyer,UUID exam,String option)throws Exception {
        // Disposable offer inputs only; the normal order and fulfillment services write the purchase and grant.
        assertThat(db.update("""
            UPDATE commerce.storefront_product SET list_price_vnd=0,attempts_granted=1,
            detail=jsonb_set(detail,'{choices}',jsonb_build_array(jsonb_build_object('options',
            jsonb_build_array(jsonb_build_object('code',?::text))))) WHERE exam_id=? AND sale_state='ON_SALE'
            """,option,exam)).isOne();
        var offer=db.queryForMap("select code,version_no from commerce.storefront_product where exam_id=?",exam);
        var r=response(mockMvc.perform(post("/api/v1/me/orders").header(HttpHeaders.AUTHORIZATION,"Bearer "+buyer.token())
            .header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsBytes(OrderRequestBodies.plainSingle(
                    (String) offer.get("code"), ((Number) offer.get("version_no")).intValue(), 0L, buyer.id()))))
            .andExpect(status().isCreated()));
        assertThat(r.required("next").textValue()).isEqualTo("FULFILLED");
        assertThat(r.at("/order/paymentMethod").textValue()).isEqualTo("FREE");
        assertThat(r.at("/order/state").textValue()).isEqualTo("FULFILLED");
        return db.queryForObject("""
            select g.id,g.entitlement_id from commerce.entitlement_grant g join commerce.purchase_order o on o.id=g.order_id
            where o.id=? and o.user_id=? and g.exam_id=? and g.kind='PURCHASE' and g.attempts=1
            and g.option_codes=ARRAY[?]::text[]
            """,(rs,i)->new Purchase(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),
            UUID.fromString(r.at("/order/id").textValue()),buyer.id(),exam,option);
    }
    @Test void eligibleGrantPreparation()throws Exception {
        var root=java.nio.file.Path.of(System.getenv("EXAM_PRIVATE_STAGE")).toRealPath();
        var box=java.nio.file.Files.createTempDirectory(root.resolve("backend/target"), "eligible-grant-");
        vn.unicom.thi360.support.PublishedExamSetSupport.ensureBuilt(ctx);
        Actor buyer=actor(), reader=actor("ATTEMPT.VIEW");
        UUID exam=AttemptTestFixtures.dsExamId(db,"DS-SPT-INFORMATICS-MINI");
        // The exam builder publishes the version; this test profile does not run the outbox worker.
        ctx.getBean(vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService.class).project(exam);
        var a=purchase(buyer,exam,"CS");UUID used=UUID.randomUUID();
        assertThat(entitlements.reserve(buyer.id(),a.entitlement(),used).grantId()).isEqualTo(a.grant());entitlements.confirmUse(used);
        var b=purchase(buyer,exam,"ICT");assertThat(b.entitlement()).isEqualTo(a.entitlement());assertThat(b.grant()).isNotEqualTo(a.grant());
        assertThat(db.queryForObject("select attempts_used from commerce.entitlement_grant where id=?",Integer.class,a.grant())).isOne();
        UUID cardExam=PurchaseCardSample.create(db,json,ctx.getBean(vn.unicom.thi360.exam.spi.PublishedExamPort.class),exam);
        ctx.getBean(vn.unicom.thi360.commerce.storefront.application.StorefrontProjectionService.class).project(cardExam);
        var first=purchase(buyer,cardExam,"CS");
        var last=purchase(buyer,cardExam,"ICT");
        assertThat(last.entitlement()).isEqualTo(first.entitlement());
        assertThat(last.grant()).isNotEqualTo(first.grant());
        var pb=new ProcessBuilder("node","e2e/prepare-runner.mjs").directory(root.toFile())
            .redirectErrorStream(true).redirectOutput(box.resolve("runner.log").toFile());
        var env=pb.environment();env.keySet().removeIf(k->!Set.of("PATH","SYSTEMROOT","WINDIR","TEMP","TMP","USERPROFILE","LOCALAPPDATA","APPDATA","COMSPEC","PATHEXT","PLAYWRIGHT_BROWSERS_PATH").contains(k.toUpperCase(java.util.Locale.ROOT)));
        env.put("EXAM_BOX",box.toString());env.put("THI360_WEB_URL",origin("WEB"));
        env.put("THI360_ADMIN_URL",origin("ADMIN"));env.put("THI360_API_URL","http://127.0.0.1:"+port);
        env.put("EXAM_PREPARE_ENTITLEMENT",b.entitlement().toString());env.put("EXAM_PREPARE_ELIGIBLE_GRANT",b.grant().toString());
        env.put("EXAM_CARD_ENTITLEMENT",last.entitlement().toString());

        env.put("THI360_CTX_SECRET",CTX);env.put("EXAM_FIXTURE_PASSWORD",PASSWORD);
        env.put("EXAM_TEST_ID","6a9e531e0c73948b2878-7141f5935e4753252895");
        env.put("EXAM_LOGIN_BUYER",buyer.name());env.put("EXAM_LOGIN_READER",reader.name());
        var child=pb.start();
        try{
            var ready=box.resolve("available-card.json");
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MINUTES.toNanos(4);
            while(child.isAlive()&&!java.nio.file.Files.exists(ready)&&System.nanoTime()<deadline) Thread.sleep(150);
            assertThat(ready).as("Available card not observed; see %s",box.resolve("runner.log")).isRegularFile();
            assertThat(json.readTree(ready.toFile()).required("entitlement").asText()).isEqualTo(first.entitlement().toString());
            for (var g : List.of(first,last)) {
                UUID use=UUID.randomUUID();
                assertThat(entitlements.reserve(buyer.id(),g.entitlement(),use).grantId()).isEqualTo(g.grant());
                entitlements.confirmUse(use);
            }
            var usageSql="select id from commerce.entitlement_usage where grant_id in (?,?) order by id";
            var priorUsage=db.queryForList(usageSql,UUID.class,first.grant(),last.grant());
            assertThat(priorUsage).hasSize(2);
            java.nio.file.Files.writeString(box.resolve("both-used"),"ready",java.nio.file.StandardOpenOption.CREATE_NEW);
            assertThat(child.waitFor(5,java.util.concurrent.TimeUnit.MINUTES)).isTrue();
            assertThat(child.exitValue()).isZero();
            var actual=json.readTree(box.resolve("methods.json").toFile());
            assertThat(actual.required("status").asText()).isEqualTo("passed");
            var observed=actual.required("rows").required(0).required("observation");
            assertThat(observed.required("grant").asText()).isEqualTo(b.grant().toString());
            assertThat(observed.required("option").asText()).isEqualTo("ICT");
            assertThat(observed.required("entitlement").asText()).isEqualTo(b.entitlement().toString());
            assertThat(db.queryForObject("select grant_id from attempt.attempt where id=? and user_id=?",UUID.class,
                UUID.fromString(observed.required("attempt").asText()),buyer.id())).isEqualTo(b.grant());
            assertThat(db.queryForList(usageSql,UUID.class,first.grant(),last.grant())).isEqualTo(priorUsage);
            assertThat(db.queryForObject("select count(*) from attempt.attempt where user_id=? and exam_id=?",Integer.class,buyer.id(),cardExam)).isZero();
            java.nio.file.Files.write(box.resolve("card-db.json"),json.writeValueAsBytes(Map.of(
                    "owner",buyer.id(),"entitlement",last.entitlement(),"exam",cardExam,"first",first.grant(),"last",last.grant(),
                    "usageIds",priorUsage,"attempts",0)));
            if (System.getenv("EXAM_CALL_ID") != null)
                System.out.println("EXAM prepare verified " + UUID.fromString(System.getenv("EXAM_CALL_ID")));
        }finally{if(child.isAlive()){child.descendants().forEach(ProcessHandle::destroyForcibly);child.destroyForcibly();}}
    }
    private Actor actor(String... permissions) throws Exception {
        String username = "ex." + UUID.randomUUID();
        UUID id = identities.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "Exam", "Fixture", PASSWORD, true, false, true));
        db.update("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?,?,?,?,'Exam Fixture',1,2)
                """, id, username, username, username);
        UUID role = permissions.length==0 ? db.queryForObject("select id from identity.role where code='STUDENT' and access=2",UUID.class) : UUID.randomUUID();
        if(permissions.length>0) db.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,?)",
                role, username, username, username, 1);
        db.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", id, role);
        for (String permission : permissions) {
            assertThat(db.update("""
                    INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission
                    WHERE code=?
                    """, role, permission)).isOne();
        }
        var login = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("identifier", username, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Actor(id, login.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue(), username);
    }

}
