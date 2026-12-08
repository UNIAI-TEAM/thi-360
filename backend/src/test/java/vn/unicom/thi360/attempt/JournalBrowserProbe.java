package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;

final class JournalBrowserProbe {
    private JournalBrowserProbe() {}
    static String origin(){try(var s=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){return "http://localhost:"+s.getLocalPort();}catch(Exception e){throw new IllegalStateException(e);}}
    static Map<String,Object> reader(JdbcTemplate jdbc,KeycloakIdentityClient identity,String password,String... rights){
        var name="intake."+UUID.randomUUID().toString().substring(0,12);
        var principal=identity.createUser(new KeycloakIdentityClient.CreateUserCommand(name,null,"Journal","Reader",password,true,false,true));
        var role=UUID.randomUUID();
        jdbc.update("INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status) VALUES (?,?,?,?,?,1,2)",principal,name,name,name,"Journal reader");
        jdbc.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",role,name,name,name);
        jdbc.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)",principal,role);
        for(String right:rights)assertThat(jdbc.update("INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission WHERE code=?",role,right)).isOne();
        return Map.of("id",principal,"username",name);
    }
    static void run(ObjectMapper mapper,String origin,int port,Map<String,?> envelope) throws Exception {
        var root=Path.of(System.getenv("JOURNAL_STAGE")).toRealPath();
        var p=new ProcessBuilder("node","tests/helpers/journal-browser/launch.mjs").directory(root.resolve("e2e").toFile())
                .redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(ProcessBuilder.Redirect.INHERIT);
        p.environment().put("THI360_API_URL","http://localhost:"+port);
        p.environment().put("THI360_ADMIN_URL",origin);
        p.environment().put("JOURNAL_OWNER_PID",Long.toString(ProcessHandle.current().pid()));
        var child=p.start();
        try{
            try(var input=child.getOutputStream()){mapper.writeValue(input,envelope);}
            assertThat(child.waitFor(4,TimeUnit.MINUTES)).as("bounded trace browser").isTrue();
            assertThat(child.exitValue()).as("ordinary reader trace").isZero();
        }finally{if(child.isAlive()){child.descendants().toList().reversed().forEach(ProcessHandle::destroyForcibly);child.destroyForcibly();}}
    }
}
