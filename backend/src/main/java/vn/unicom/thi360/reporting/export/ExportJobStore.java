package vn.unicom.thi360.reporting.export;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.Binding;
import vn.unicom.thi360.shared.api.NotFoundException;
import java.nio.charset.StandardCharsets;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.security.Realm;

@Repository
class ExportJobStore {
    record Job(UUID id,Binding binding,List<String> columns,String stage,long version,Instant createdAt,
               Instant readyAt,Instant expiresAt,String objectKey,long length,String failure) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final AuditRecorder audit;
    ExportJobStore(JdbcTemplate db,ObjectMapper json,AuditRecorder audit) {
        this.db=db; this.json=json; this.audit=audit;
    }
    private Job job(ResultSet r,int index) throws SQLException {
        try {
            return new Job(r.getObject("id",UUID.class),json.readValue(r.getString("binding"),Binding.class),
                    json.readValue(r.getString("columns"),new TypeReference<>(){}),r.getString("stage"),
                    r.getLong("version"),instant(r,"created_at"),instant(r,"ready_at"),instant(r,"expires_at"),
                    "reports/"+r.getObject("object_id",UUID.class),r.getLong("byte_length"),r.getString("failure"));
        } catch (JsonProcessingException e) { throw new IllegalStateException("Invalid stored export",e); }
    }
    private static Instant instant(ResultSet r,String field) throws SQLException {
        var value=r.getTimestamp(field);
        return value==null ? null : value.toInstant();
    }
    byte[] encode(Object value) {
        try {return json.writeValueAsBytes(value);} catch (JsonProcessingException e) {throw new IllegalStateException(e);}
    }
    String json(Object value) {return new String(encode(value),StandardCharsets.UTF_8);}
    Optional<Job> forOwner(UUID id,OperationsAccess.Session caller) {
        return db.query("""
                SELECT id,binding,columns,stage,version,created_at,ready_at,expires_at,object_id,byte_length,failure
                FROM reporting.export_job WHERE id=? AND creator_id=? AND realm=?
                """,this::job,id,caller.principalId(),caller.realm().name()).stream().findFirst();
    }
    void ready(Job j,Instant ready,Instant expires,int length,Map<String,Object> description) {
        db.update("""
                UPDATE reporting.export_job SET stage='READY',version=version+1,retry_at=NULL,ready_at=?,
                expires_at=?,byte_length=?,description=? WHERE id=?
                """,Timestamp.from(ready),Timestamp.from(expires),length,encode(description),j.id());
        event(j,"READY",true);
    }
    byte[] description(UUID id) {
        return db.queryForObject("SELECT description FROM reporting.export_job WHERE id=?",byte[].class,id);
    }
    long descriptionLength(UUID id) {
        return db.queryForObject("SELECT octet_length(description) FROM reporting.export_job WHERE id=?",Long.class,id);
    }
    Optional<UUID> nextCleanup(Instant now) {
        return db.queryForList("""
                SELECT id FROM reporting.export_job WHERE (stage='READY' AND expires_at<=?)
                OR (stage IN ('FAILED','REVOKED','EXPIRED') AND NOT cleaned)
                ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """,UUID.class,Timestamp.from(now)).stream().findFirst();
    }
    void cleaned(UUID id) {db.update("UPDATE reporting.export_job SET cleaned=true WHERE id=?",id);}
    Job locked(UUID id) {
        return db.query("SELECT id,binding,columns,stage,version,created_at,ready_at,expires_at,object_id,byte_length,failure FROM reporting.export_job WHERE id=? FOR UPDATE",this::job,id)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Export unavailable"));
    }
    Optional<Job> request(OperationsAccess.Session caller,UUID key) {
        return db.query("""
                SELECT id,binding,columns,stage,version,created_at,ready_at,expires_at,object_id,byte_length,failure
                FROM reporting.export_job WHERE creator_id=? AND realm=? AND request_key=?
                """,this::job,caller.principalId(),caller.realm().name(),key).stream().findFirst();
    }
    record Election(Job job,boolean inserted) {}
    Election create(Binding b,List<String> cols,UUID key,Instant now) {
        var owner=b.grant().owner();

        UUID id=UUID.randomUUID();
        int inserted=db.update("""
                INSERT INTO reporting.export_job(id,creator_id,realm,request_key,binding,columns,stage,created_at,object_id)
                VALUES (?,?,?,?,?::jsonb,?::jsonb,'QUEUED',?,?) ON CONFLICT(creator_id,realm,request_key) DO NOTHING
                """,id,owner.principalId(),owner.realm().name(),key,json(b),json(cols),Timestamp.from(now),UUID.randomUUID());
        var j=db.queryForObject("SELECT id,binding,columns,stage,version,created_at,ready_at,expires_at,object_id,byte_length,failure FROM reporting.export_job WHERE creator_id=? AND realm=? AND request_key=? FOR UPDATE",
                this::job,owner.principalId(),owner.realm().name(),key);
        if (inserted==1) event(j,"QUEUED",false);
        return new Election(j,inserted==1);
    }
    Optional<Job> claim(Instant now) {
        var candidates=db.query("""
                SELECT id,binding,columns,stage,version,created_at,ready_at,expires_at,object_id,byte_length,failure FROM reporting.export_job WHERE stage='QUEUED' OR (stage='RUNNING' AND retry_at<=?)
                ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """,this::job,Timestamp.from(now));
        if (candidates.isEmpty()) return Optional.empty();
        var j=candidates.getFirst();
        db.update("UPDATE reporting.export_job SET stage='RUNNING',retry_at=?,version=version+1 WHERE id=?",
                Timestamp.from(now.plusSeconds(300)),j.id());
        event(j,"RUNNING",true);
        return Optional.of(locked(j.id()));
    }
    void end(Job j,String stage,String failure,boolean worker) {
        db.update("UPDATE reporting.export_job SET stage=?,failure=?,description=NULL,version=version+1 WHERE id=?",
                stage,failure,j.id());
        event(j,stage,worker);
    }
    void event(Job j,String result,boolean worker) {
        var g=j.binding().grant();
        audit.record(AuditEvent.builder("reporting","REPORT_EXPORT_"+result).target("REPORT_EXPORT",j.id().toString(),null)
                .actor(g.owner().principalId(),null,List.of(),g.owner().realm()==Realm.MASTER ? AuditActorType.PLATFORM : AuditActorType.USER)
                .outcome(result.equals("FAILED") || result.equals("REVOKED")?AuditOutcome.FAILURE:AuditOutcome.SUCCESS)
                .after(Map.of("groups",g.groups(),"detail",g.detail().name(),"scopeVersion",g.scopeVersion(),
                        "executor",worker?"WORKER":"REQUEST","result",result)).build());
    }
}
