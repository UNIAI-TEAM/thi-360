package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.*;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.shared.security.TestSecurity;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class ExportProcessRestartIT extends ExportHttpFixture {
    @Autowired ConfigurableEnvironment env;
    final List<Process> children=new ArrayList<>();
    @org.junit.jupiter.api.io.TempDir Path proof;
    final Instant t=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    Process start(String mode) throws Exception {
        var args=proof.resolve(mode+"-classpath.args");
        String cp=System.getProperty("surefire.test.class.path").replace('\\','/');
        Files.writeString(args,"-cp\n\""+cp+"\"\n");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
            "-Xmx512m","-XX:ActiveProcessorCount=2","@"+args,WorkerProcess.class.getName(),mode,proof.toString(),t.toString())
            .redirectErrorStream(true).redirectOutput(proof.resolve(mode+".log").toFile()).start();
        children.add(p);
        var cfg=new Properties();
        for(String k:List.of("spring.datasource.url","spring.datasource.username","spring.datasource.password","spring.data.redis.host","spring.data.redis.port","thi360.keycloak.url","thi360.s3.endpoint","thi360.s3.access-key","thi360.s3.secret-key","thi360.s3.bucket","thi360.reporting.export.bucket"))
            cfg.setProperty(k,env.getRequiredProperty(k));
        try(var out=p.getOutputStream()){cfg.store(out,null);}
        return p;
    }
    int exit(Process p) throws Exception {
        assertTrue(p.waitFor(100,TimeUnit.SECONDS),"worker timeout "+p.pid());
        return p.exitValue();
    }
    @Test void stagedWriteSurvivesProcessDeathAndTwoFreshWorkersRespectOwnerAndDeadline() throws Exception {
        var owner=owner(); var other=owner(); var snap=snapshot(owner); var id=queue(owner,snap,UUID.randomUUID());
        assertEquals(0,s3.listObjectsV2(b->b.bucket(BUCKET)).keyCount());
        try {
            var crash=start("stage"); assertEquals(73,exit(crash));
            assertEquals("RUNNING",stage(id)); assertTrue(storage.exists(objectKey(id)));
            assertEquals(409,req("GET",path(id)+"/download",owner,null,null).statusCode());
            var a=start("worker-a"); var b=start("worker-b");
            var timeout=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
            while(!Files.exists(proof.resolve("worker-a.ready")) || !Files.exists(proof.resolve("worker-b.ready"))) {
                assertTrue(a.isAlive() && b.isAlive() && System.nanoTime()<timeout,
                        () -> "fresh workers failed to rendezvous (a.alive=" + a.isAlive() + ", b.alive=" + b.isAlive()
                                + ", a.log=" + tailLog("worker-a.log") + ", b.log=" + tailLog("worker-b.log") + ")");
                Thread.sleep(100);
            }
            Files.createFile(proof.resolve("go")); int ea=exit(a),eb=exit(b);
            Files.writeString(proof.resolve("process-exits.txt"),"stage "+crash.pid()+" 73\na "+a.pid()+" "+ea+"\nb "+b.pid()+" "+eb+"\n");
            assertEquals(Set.of(0,10),new HashSet<>(List.of(ea,eb))); assertEquals("READY",stage(id));
            assertEquals(List.of(objectKey(id)),s3.listObjectsV2(q->q.bucket(BUCKET)).contents().stream().map(o->o.key()).toList());
            var deadline=t.plusSeconds(3600+86400);
            assertEquals(deadline,db.queryForObject("select expires_at from reporting.export_job where id=?",java.sql.Timestamp.class,id).toInstant());
            env.getPropertySources().addFirst(new MapPropertySource("restart-intake",Map.of("thi360.reporting.export.creation-enabled",false)));
            doReturn(deadline.minusNanos(1)).when(jobs).now();
            assertEquals(422,req("POST",EXPORT,owner,Map.of("snapshotId",snap,"detail","TOTALS"),UUID.randomUUID()).statusCode());
            denied(other,id,404);
            String url=path(id)+"/download";
            var first=req("GET",url,owner,null,null); var again=req("GET",url,owner,null,null);
            assertEquals(200,first.statusCode()); assertEquals(200,again.statusCode()); assertTrue(first.body().length>0); assertArrayEquals(first.body(),again.body());
            Files.write(proof.resolve("private-original.csv"),first.body());
            for(var at:List.of(deadline,deadline.plusSeconds(1))) {
                doReturn(at).when(jobs).now(); denied(owner,id,410); assertTrue(storage.exists(objectKey(id)));
            }
            while(jobs.cleanOne()) {} assertEquals(0,s3.listObjectsV2(q->q.bucket(BUCKET)).keyCount());
        } finally {
            env.getPropertySources().remove("restart-intake");
            for(var p:children) if(p.isAlive()){p.destroyForcibly();assertTrue(p.waitFor(10,TimeUnit.SECONDS));}
        }
    }

    private String tailLog(String name) {
        try {
            var file = proof.resolve(name);
            if (!Files.exists(file)) return "<missing>";
            String content = Files.readString(file);
            return content.length() > 1000 ? content.substring(content.length() - 1000) : content;
        } catch (Exception ex) {
            return "<unreadable: " + ex + ">";
        }
    }
}

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"thi360.reporting.export.scheduling-enabled=false","thi360.reporting.ledger.scheduling.enabled=false"})
@ActiveProfiles({"api","test"})
@Import(TestSecurity.class)
class WorkerProcess {
    @MockitoSpyBean ReportExports jobs;
    @MockitoSpyBean(name="reportExportStorage") ObjectStorage storage;
    public static void main(String[] args) throws Exception {
        var config=new Properties();config.load(System.in);config.forEach((k,v)->System.setProperty(k.toString(),v.toString()));
        var test=new WorkerProcess(); new TestContextManager(WorkerProcess.class).prepareTestInstance(test);
        var mode=args[0];var proof=Path.of(args[1]);var t=Instant.parse(args[2]);
        if(mode.equals("stage")){
            doReturn(t).when(test.jobs).now();
            doAnswer(i->{i.callRealMethod();System.out.println("PRIVATE_PUT_COMPLETED pid="+ProcessHandle.current().pid());System.out.flush();Runtime.getRuntime().halt(73);return null;}).when(test.storage).put(anyString(),any(),anyString());
        } else {
            doReturn(t.plusSeconds(3600)).when(test.jobs).now();
            Files.writeString(proof.resolve(mode+".ready"),Long.toString(ProcessHandle.current().pid()));
            var timeout=System.nanoTime()+TimeUnit.SECONDS.toNanos(95);
            while(!Files.exists(proof.resolve("go"))){if(System.nanoTime()>timeout)throw new IllegalStateException("rendezvous timeout");Thread.sleep(50);}
        }
        System.exit(test.jobs.runOne()?0:10);
    }
}
