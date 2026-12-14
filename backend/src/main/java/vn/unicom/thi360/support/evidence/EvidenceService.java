package vn.unicom.thi360.support.evidence;

import static vn.unicom.thi360.audit.spi.AuditEvent.Operation.*;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Fallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.*;
import vn.unicom.thi360.shared.api.*;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.support.intake.spi.SupportFileAccess;
import vn.unicom.thi360.support.realtime.SupportSignals;

import java.io.IOException;
import java.io.InputStream;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@Fallback
class EvidenceService implements SupportFileAccess {
    @io.swagger.v3.oas.annotations.media.Schema(name = "EvidenceFileState")
    enum State {
        PENDING,
        READY,
        REJECTED,
        QUARANTINED,
        REVOKED
    }

    @io.swagger.v3.oas.annotations.media.Schema(name = "SupportUploadStatus")
    record Status(
            @jakarta.validation.constraints.NotNull UUID fileId,
            @jakarta.validation.constraints.NotNull State state) {}

    record Item(
            UUID id,
            UUID uploader,
            String intent,
            byte[] digest,
            State state,
            String type,
            long size,
            UUID message,
            UUID ticket,
            UUID owner,
            UUID queue,
            boolean internal,
            boolean hidden,
            boolean held,
            Instant due) {
        String name() {
            return switch (type) {
                case "application/pdf" -> "evidence.pdf";
                case "image/jpeg" -> "evidence.jpg";
                case "image/png" -> "evidence.png";
                default -> throw new IllegalStateException();
            };
        }

        Status status() {
            return new Status(id, state);
        }
    }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final OperationsAccess access;
    private final AccountDeletionState accounts;
    private final VerifiedChannelProvider policy;
    private final ObjectProvider<EvidenceInspection> inspection;
    private final ObjectProvider<ObjectStorage> objects;
    private final Clock clock;
    private final AuditRecorder audit;
    private final SupportSignals signals;

    EvidenceService(
            JdbcTemplate db,
            TransactionTemplate tx,
            OperationsAccess access,
            AccountDeletionState accounts,
            VerifiedChannelProvider policy,
            ObjectProvider<EvidenceInspection> inspection,
            @org.springframework.beans.factory.annotation.Qualifier("supportEvidenceStore")
                    ObjectProvider<ObjectStorage> objects,
            Clock clock,
            AuditRecorder audit,
            SupportSignals signals) {
        this.db = db;
        this.tx = tx;
        this.access = access;
        this.accounts = accounts;
        this.policy = policy;
        this.inspection = inspection;
        this.objects = objects;
        this.clock = clock;
        this.audit = audit;
        this.signals = signals;
    }

    private UUID learner() {
        var session = access.currentSession();
        if (session.realm() != Realm.APP) throw new ForbiddenException();
        return session.principalId();
    }

    private void admit() {
        if (!policy.permitsIntake()) throw new ForbiddenException();
    }

    ObjectStorage storage() {
        var adapter = objects.getIfAvailable();
        if (adapter == null) throw new ForbiddenException();
        return adapter;
    }

    Status upload(String intent, String key, String declared, InputStream stream)
            throws IOException {
        UUID owner = learner();
        admit();
        storage();
        if (!intent.matches("[A-Za-z0-9._-]{1,128}") || !key.matches("[A-Za-z0-9._-]{1,128}"))
            throw new ValidationException("FILE_KEY");
        var payload = EvidencePayload.receive(declared, stream);
        UUID id =
                tx.execute(
                        s -> {
                            admit();
                            if (accounts.lockAndIsDeleted(owner)) throw missing();
                            db.queryForList(
                                    "SELECT pg_advisory_xact_lock(hashtextextended(?,0))",
                                    owner + ":" + intent);
                            var prior = find(owner, intent, key);
                            if (prior.isPresent()) {
                                var item = lock(prior.get());
                                if (!payload.same(item.digest()))
                                    throw new ConflictException("SUPPORT_INTENT_CONFLICT");
                                if (!alive(item) || item.state() == State.REVOKED) throw missing();
                                return item.id();
                            }
                            if (db.queryForObject(
                                            "SELECT count(*) FROM support.evidence WHERE owner_id=?"
                                                    + " AND intent_key=? AND state NOT IN"
                                                    + " ('REVOKED','REJECTED')",
                                            Long.class,
                                            owner,
                                            intent)
                                    >= 3) throw new ConflictException("SUPPORT_FILE_LIMIT");
                            UUID file = Ids.newId();
                            if (db.update(
                                            """
INSERT INTO support.evidence(id,owner_id,intent_key,file_key,digest,media_type,byte_count,received_at,state)
VALUES(?,?,?,?,?,?,?,?,'PENDING')
""",
                                            file,
                                            owner,
                                            intent,
                                            key,
                                            payload.digest(),
                                            declared,
                                            payload.bytes().length,
                                            Timestamp.from(clock.instant()))
                                    > 0) {
                                signals.draftUpload(intent, owner);
                            }
                            event(FILE_PROCESSED, file);
                            return file;
                        });
        // Commit the opaque key before touching S3 so a failed write/commit can always be
        // reclaimed.
        return tx.execute(
                s -> {
                    admit();
                    if (accounts.lockAndIsDeleted(owner)) throw missing();
                    var item = lock(id);
                    if (!alive(item) || item.held() || item.state() == State.REVOKED)
                        throw missing();
                    if (item.state() != State.PENDING) return item.status();
                    var scanner = inspection.getIfAvailable();
                    var verdict =
                            scanner == null
                                    ? EvidenceInspection.Verdict.UNAVAILABLE
                                    : scanner.inspect(declared, payload.bytes());
                    if (verdict == EvidenceInspection.Verdict.UNSAFE) {
                        change(id, State.REJECTED);
                        enqueue(id);
                        event(FILE_REVOKED, id);
                        return new Status(id, State.REJECTED);
                    }
                    storage().put(EvidenceObjects.key(id), payload.bytes(), declared);
                    if (verdict != EvidenceInspection.Verdict.SAFE) return item.status();
                    change(id, State.READY);
                    event(FILE_PROCESSED, id);
                    return new Status(id, State.READY);
                });
    }

    private Optional<UUID> find(UUID owner, String intent, String key) {
        return db
                .queryForList(
                        "SELECT id FROM support.evidence WHERE owner_id=? AND intent_key=? AND"
                                + " file_key=?",
                        UUID.class,
                        owner,
                        intent,
                        key)
                .stream()
                .findFirst();
    }

    private Item own(String intent, String key) {
        UUID owner = learner();
        if (accounts.lockAndIsDeleted(owner)) throw missing();
        var item = lock(find(owner, intent, key).orElseThrow(EvidenceService::missing));
        if (!alive(item) || item.held() || item.state() == State.REVOKED) throw missing();
        return item;
    }

    @Transactional
    Status status(String intent, String key) {
        return own(intent, key).status();
    }

    @Transactional
    void discard(String intent, String key) {
        var item = own(intent, key);
        if (item.message() != null) throw new ConflictException("SUPPORT_FILE_BOUND");
        revoke(item.id());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void bind(Context ctx, UUID message, UUID id) {
        var item = lock(id);
        if (!item.uploader().equals(ctx.authorId())
                || !item.intent().equals(ctx.messageKey())
                || item.message() != null
                || item.state() != State.READY
                || item.held()
                || !alive(item)
                || (ctx.ownerId() != null && accounts.lockAndIsDeleted(ctx.ownerId()))) throw missing();
        if (db.update(
                        "UPDATE support.evidence SET message_id=?,version=version+1 WHERE id=?",
                        message,
                        id)
                > 0) {
            if (ctx.internal()) signals.deskTickets();
            else signals.ticketUpload(ctx.ticketId(), ctx.ownerId());
        }
        event(FILE_PROCESSED, id);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<VisibleFile> read(UUID viewer, UUID ticket, UUID message, UUID id) {
        var item = lock(id);
        var session = access.currentSession();
        if (!session.principalId().equals(viewer)
                || !message.equals(item.message())
                || !ticket.equals(item.ticket())
                || !readable(item)) return Optional.empty();
        boolean owner =
                session.realm() == Realm.APP && viewer.equals(item.owner()) && !item.internal();
        if (!owner
                && !access.queues(session, OperationsAccess.QueueAction.VIEW)
                        .contains(item.queue())) return Optional.empty();
        return Optional.of(new VisibleFile(id, item.name()));
    }

    record Content(String type, long size, byte[] bytes) {}

    @Transactional
    Content content(UUID id, boolean desk, boolean head) {
        var session = access.currentSession();
        var item = lock(id);
        if (!readable(item)) throw missing();
        if (desk) {
            if (!access.queues(session, OperationsAccess.QueueAction.VIEW).contains(item.queue()))
                throw missing();
        } else if (session.realm() != Realm.APP
                || !session.principalId().equals(item.owner())
                || item.internal()) throw missing();
        return new Content(item.type(), item.size(), head ? null : bytes(id));
    }

    byte[] bytes(UUID id) {
        return storage().get(EvidenceObjects.key(id)).orElseThrow(EvidenceService::missing);
    }

    boolean alive(Item item) {
        return clock.instant().isBefore(item.due());
    }

    private boolean readable(Item item) {
        return item.message() != null
                && item.state() == State.READY
                && !item.hidden()
                && !item.held()
                && alive(item)
                && (item.owner() == null || !accounts.lockAndIsDeleted(item.owner()));
    }

    Item lock(UUID id) {
        // Take the row lock before projecting related rows, so a wait cannot reuse an old
        // hold/message snapshot.
        if (db.queryForList("SELECT id FROM support.evidence WHERE id=? FOR UPDATE", UUID.class, id)
                .isEmpty()) throw missing();
        return db.queryForObject(
                """
SELECT e.*, m.ticket_id,t.owner_id ticket_owner,t.queue_id,m.kind='NOTE' internal,
       (m.hidden OR m.body IS NULL OR support.evidence_due(m.received_at,t.closed_at,true)<=?) hidden,
       h.file_id IS NOT NULL held,support.evidence_due(e.received_at,t.closed_at,e.message_id IS NOT NULL) due
FROM support.evidence e LEFT JOIN support.message m ON m.id=e.message_id
LEFT JOIN support.ticket t ON t.id=m.ticket_id LEFT JOIN support.evidence_hold h ON h.file_id=e.id WHERE e.id=?
""",
                EvidenceService::item,
                Timestamp.from(clock.instant()),
                id);
    }

    private static Item item(ResultSet r, int row) throws SQLException {
        return new Item(
                r.getObject("id", UUID.class),
                r.getObject("owner_id", UUID.class),
                r.getString("intent_key"),
                r.getBytes("digest"),
                State.valueOf(r.getString("state")),
                r.getString("media_type"),
                r.getLong("byte_count"),
                r.getObject("message_id", UUID.class),
                r.getObject("ticket_id", UUID.class),
                r.getObject("ticket_owner", UUID.class),
                r.getObject("queue_id", UUID.class),
                r.getBoolean("internal"),
                r.getBoolean("hidden"),
                r.getBoolean("held"),
                r.getTimestamp("due").toInstant());
    }

    void change(UUID id, State state) {
        if (db.update(
                        "UPDATE support.evidence SET state=?,version=version+1 WHERE id=?",
                        state.name(),
                        id)
                > 0) {
            emitForEvidence(id);
        }
    }

    void enqueue(UUID id) {
        if (db.update(
                        "INSERT INTO support.evidence_erasure(file_id) VALUES(?) ON CONFLICT DO NOTHING",
                        id)
                > 0) {
            emitForEvidence(id);
        }
    }

    private void emitForEvidence(UUID id) {
        record Target(UUID uploader, String intent, UUID ticket, UUID owner, boolean internal) {}
        var rows =
                db.query(
                        """
                        SELECT e.owner_id, e.intent_key, m.ticket_id, t.owner_id AS ticket_owner,
                               COALESCE(m.kind = 'NOTE', false) AS internal
                        FROM support.evidence e
                        LEFT JOIN support.message m ON m.id = e.message_id
                        LEFT JOIN support.ticket t ON t.id = m.ticket_id
                        WHERE e.id = ?
                        """,
                        (r, i) ->
                                new Target(
                                        r.getObject("owner_id", UUID.class),
                                        r.getString("intent_key"),
                                        r.getObject("ticket_id", UUID.class),
                                        r.getObject("ticket_owner", UUID.class),
                                        r.getBoolean("internal")),
                        id);
        if (rows.isEmpty()) return;
        Target target = rows.getFirst();
        if (target.ticket() == null) {
            signals.draftUpload(target.intent(), target.uploader());
        } else if (target.internal()) {
            signals.deskTickets();
        } else {
            signals.ticketThreadAndUpload(target.ticket(), target.owner());
        }
    }

    void revoke(UUID id) {
        change(id, State.REVOKED);
        enqueue(id);
        event(FILE_REVOKED, id);
    }

    void event(AuditEvent.Operation operation, UUID id) {
        audit.record(operation.on(id, Ids.newId()).build());
    }

    static NotFoundException missing() {
        return new NotFoundException(null);
    }
}
