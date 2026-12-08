package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.shared.security.*;
import vn.unicom.thi360.shared.storage.ObjectStorage;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"thi360.reporting.export.scheduling-enabled=false","thi360.reporting.ledger.scheduling.enabled=false"})
abstract class ExportHttpFixture extends AbstractKeycloakIntegrationTest {
    static final String ROOT="/api/v1/admin/reports", EXPORT=ROOT+"/exports";
    static final String BUCKET="export-"+UUID.randomUUID(), USER="export-test", SECRET=UUID.randomUUID().toString();
    static final GenericContainer<?> MINIO=new GenericContainer<>("cgr.dev/chainguard/minio:latest")
            .withEnv("MINIO_ROOT_USER",USER).withEnv("MINIO_ROOT_PASSWORD",SECRET)
            .withCommand("server","/data").withExposedPorts(9000).waitingFor(Wait.forHttp("/minio/health/live").forPort(9000));
    static final URI endpoint;
    static final S3Client s3;
    static {
        MINIO.start();
        endpoint=URI.create("http://"+MINIO.getHost()+":"+MINIO.getMappedPort(9000));
        s3=S3Client.builder().endpointOverride(endpoint).region(Region.US_EAST_1).forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(USER,SECRET))).build();
        s3.createBucket(b->b.bucket(BUCKET));
    }
    @DynamicPropertySource static void storage(DynamicPropertyRegistry r) {
        r.add("thi360.s3.endpoint",endpoint::toString); r.add("thi360.s3.access-key",()->USER);
        r.add("thi360.s3.secret-key",()->SECRET); r.add("thi360.s3.bucket",()->"ordinary-assets");
        r.add("thi360.reporting.export.bucket",()->BUCKET);
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired SecurityProperties security;
    @Autowired KeycloakIdentityClient keycloak;
    @MockitoSpyBean ReportExports jobs;
    @MockitoSpyBean(name="reportExportStorage") ObjectStorage storage;
    final HttpClient http=HttpClient.newHttpClient();

    record Actor(UUID id,UUID role,String cookies) {}
    HttpResponse<byte[]> req(String method,String path,Actor actor,Object body,UUID key) throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(35))
                .header("Origin",security.adminOrigins().getFirst());
        if (actor!=null) {
            b.header("Cookie",actor.cookies());
            for (var c:actor.cookies().split("; ")) if (c.startsWith(AuthCookieService.XSRF_COOKIE+"="))
                b.header(AuthCookieService.XSRF_HEADER,c.substring(c.indexOf('=')+1));
        }
        if (key!=null) b.header("Idempotency-Key",key.toString());
        if (body!=null) b.header("Content-Type","application/json");
        b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
        return http.send(b.build(),HttpResponse.BodyHandlers.ofByteArray());
    }
    Actor actor(String... permissions) throws Exception {
        return actorWithLogin("export."+UUID.randomUUID(),"Q7!"+UUID.randomUUID(),permissions);
    }
    Actor actorWithLogin(String name,String password,String... permissions) throws Exception {
        var id=keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(name,null,"Export","Fixture",password,true,false,true));
        db.update("INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status) VALUES (?,?,?,?,'Export fixture',1,2)",id,name,name,name);
        var role=UUID.randomUUID();
        db.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",role,name,name,name);
        db.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)",id,role);
        for (var p:permissions) grant(role,p);
        db.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'METRIC','COMMERCE')",id);
        return login(id,role,name,password);
    }
    Actor login(UUID id,UUID role,String name,String password) throws Exception {
        var login=req("POST","/api/v1/auth/login",null,Map.of("identifier",name,"password",password),null);
        assertEquals(200,login.statusCode());
        return new Actor(id,role,login.headers().allValues("Set-Cookie").stream().map(c->c.split(";",2)[0]).collect(Collectors.joining("; ")));
    }
    void grant(UUID role,String code) {
        assertEquals(1,db.update("INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission WHERE code=?",role,code));
    }
    void remove(Actor a,String code) {
        assertEquals(1,db.update("DELETE FROM identity.role_permission WHERE role_id=? AND permission_id=(SELECT id FROM identity.permission WHERE code=?)",a.role(),code));
    }
    Actor owner() throws Exception {return actor("REPORT.VIEW","REPORT.EXPORT");}
    JsonNode snapshot(Actor a,Map<String,Object> filter) throws Exception {
        var r=req("POST",ROOT+"/snapshots",a,Map.of("filterVersion",1,"filter",filter),null);
        assertEquals(200,r.statusCode()); return json.readTree(r.body());
    }
    UUID snapshot(Actor a) throws Exception {
        return UUID.fromString(snapshot(a,Map.of("group","COMMERCE","fromDate","2003-01-01","toDate","2003-01-02")).required("snapshotId").asText());
    }
    UUID queue(Actor a,UUID snap,UUID key) throws Exception {
        var r=req("POST",EXPORT,a,Map.of("snapshotId",snap,"detail","TOTALS"),key);
        assertEquals(202,r.statusCode(),new String(r.body(),StandardCharsets.UTF_8));
        return UUID.fromString(json.readTree(r.body()).required("jobId").asText());
    }
    String path(UUID job) {return EXPORT+"/"+job;}
    String stage(UUID id) {return db.queryForObject("SELECT stage FROM reporting.export_job WHERE id=?",String.class,id);}
    String objectKey(UUID id) {return db.queryForObject("SELECT 'reports/'||object_id::text FROM reporting.export_job WHERE id=?",String.class,id);}
    void denied(Actor actor,UUID id,int code) throws Exception {
        for (var method:List.of("GET","HEAD")) for (var suffix:List.of("","/download","/download?format=description")) {
            var r=req(method,path(id)+suffix,actor,null,null); assertEquals(code,r.statusCode(),method+suffix);
            assertEquals(0,r.body().length); assertTrue(r.headers().firstValue("Content-Disposition").isEmpty());
        }
    }
}
