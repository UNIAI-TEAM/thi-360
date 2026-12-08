package vn.unicom.thi360.support.intake;

import static vn.unicom.thi360.support.intake.SupportIntake.*;
import static vn.unicom.thi360.support.intake.SupportRecords.missing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.VerifiedChannelProvider;
import vn.unicom.thi360.shared.api.*;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.*;
import vn.unicom.thi360.support.intake.SupportRecords.Message;
import vn.unicom.thi360.support.intake.SupportRecords.Ticket;
import vn.unicom.thi360.support.intake.spi.*;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

@Service
@Transactional
class TicketIntake implements SupportCaseChanges {
    private final SupportRecords records;
    private final JdbcClient db;
    private final OperationsAccess access;
    private final VerifiedChannelProvider channel;
    private final AuditRecorder audit;
    private final Clock clock;
    private final ObjectMapper json;
    private final Map<Category, SupportReferenceSource> sources = new EnumMap<>(Category.class);
    private final ObjectProvider<SupportFileAccess> files;
    private final Optional<UUID> initialQueue;

    TicketIntake(
            SupportRecords records,
            JdbcClient db,
            OperationsAccess access,
            VerifiedChannelProvider channel,
            AuditRecorder audit,
            Clock clock,
            ObjectMapper json,
            List<SupportReferenceSource> sources,
            ObjectProvider<SupportFileAccess> files,
            @Value("${thi360.operations.intake.queue-id:}") Optional<UUID> initialQueue) {
        this.records = records;
        this.db = db;
        this.access = access;
        this.channel = channel;
        this.audit = audit;
        this.clock = clock;
        this.json = json;
        this.files = files;
        this.initialQueue = initialQueue;
        for (var source : sources) {
            if (this.sources.put(Category.valueOf(source.kind().name()), source) != null)
                throw new IllegalStateException("Duplicate support reference source");
        }
    }

    private UUID owner() {
        var session = access.currentSession();
        if (session.realm() != Realm.APP) throw new ForbiddenException();
        return session.principalId();
    }

    private void permit() {
        if (!channel.permitsIntake()) throw new ForbiddenException();
    }

    @Transactional(readOnly = true)
    SupportIntakeState intakeState() {
        owner();
        return new SupportIntakeState(channel.permitsIntake());
    }

    TicketReceipt create(CreateTicket cmd) {
        UUID owner = owner();
        permit();
        var ids = fileIds(cmd.fileIds());
        String body = cmd.description().strip();
        String app = cmd.appVersion() == null ? null : cmd.appVersion().strip();
        if (cmd.source() != null
                && (cmd.source().kind() != cmd.category() || !visible(owner, cmd.source())))
            throw missing();
        if (cmd.category() == Category.AI && cmd.source() == null) throw missing();
        if (cmd.relatedTicketId() != null
                && records.ticket(cmd.relatedTicketId(), owner, false).state() != State.RESOLVED)
            throw new ConflictException("SUPPORT_RELATED_NOT_RESOLVED");
        byte[] fingerprint =
                hash(cmd.category(), body, app, cmd.source(), cmd.relatedTicketId(), ids);
        UUID id = Ids.newId();
        Instant at = clock.instant();
        var existing = records.byKey(owner, cmd.requestKey());
        if (existing.isPresent()) return replayTicket(existing.get(), fingerprint);
        UUID queue = initialQueue.orElseThrow(ForbiddenException::new);
        permit();
        int inserted =
                db.sql(
                                """
INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,
    app_version,source_id,related_id,received_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)
ON CONFLICT(owner_id,request_key) DO NOTHING
""")
                        .params(
                                id,
                                owner,
                                cmd.requestKey(),
                                fingerprint,
                                queue,
                                cmd.category().name(),
                                channel.currentChannel().name(),
                                app,
                                cmd.source() == null ? null : cmd.source().id(),
                                cmd.relatedTicketId(),
                                Timestamp.from(at))
                        .update();
        Ticket saved = records.byKey(owner, cmd.requestKey()).orElseThrow();
        if (inserted == 1) {
            UUID message =
                    insertMessage(
                            saved,
                            owner,
                            cmd.requestKey(),
                            fingerprint,
                            MessageKind.INITIAL,
                            body,
                            ids,
                            at);
            event(AuditEvent.Operation.TICKET_RECEIVED, saved, message);
        }
        return replayTicket(saved, fingerprint);
    }

    private TicketReceipt replayTicket(Ticket ticket, byte[] digest) {
        permit();
        match(ticket.fingerprint(), digest);
        return ticket.receipt();
    }

    TicketReceipt receipt(String key) {
        return records.byKey(owner(), key)
                .map(Ticket::receipt)
                .orElse(new TicketReceipt(Lookup.NOT_RECORDED, key, null, null));
    }

    Page<TicketReceipt> receipts(String cursor, int size) {
        UUID owner = owner();
        var p = SupportPage.parse("receipts:" + owner, cursor, size);
        return p.project(
                records.tickets(owner, Set.of(), p.cursor(), size + 1),
                Ticket::id,
                Ticket::receipt);
    }

    Page<TicketView> mine(String cursor, int size, State state) {
        UUID owner = owner();
        String scope = "tickets:" + owner + (state == null ? "" : ":" + state.name());
        var p = SupportPage.timeline(scope, cursor, size);
        return p.project(records.learnerTickets(owner, p, clock.instant(), state),
                t -> t.ticket().id(), SupportRecords.LearnerTicket::latestVisibleAt,
                this::learnerView);
    }

    TicketView mine(UUID id) {
        var t = records.learnerTicket(owner(), id, clock.instant());
        return learnerView(t);
    }

    private boolean visible(UUID owner, SourceRef ref) {
        var source = sources.get(ref.kind());
        return source != null && source.visibleTo(owner, ref.id());
    }

    List<SourceRef> suggestions(Category kind) {
        UUID owner = owner();
        var source = sources.get(kind);
        if (source == null) return List.of();
        return source.suggestions(owner, 50).stream()
                .limit(50)
                .filter(id -> source.visibleTo(owner, id))
                .map(id -> new SourceRef(kind, id))
                .toList();
    }

    private TicketView learnerView(SupportRecords.LearnerTicket row) {
        var t = row.ticket();
        SourceRef ref = t.source() == null ? null : new SourceRef(t.category(), t.source());
        return view(t, ref != null && visible(t.owner(), ref) ? ref : null, row);
    }

    private static TicketView view(Ticket t, SourceRef source, SupportRecords.LearnerTicket timeline) {
        return new TicketView(
                t.id(),
                t.category(),
                t.state(),
                t.received(),
                t.related(),
                source,
                timeline == null ? null : timeline.latestVisibleAt(),
                null,
                timeline == null ? null : timeline.shortTitle());
    }

    MessageReceipt add(UUID id, AddMessage cmd) {
        UUID owner = owner();
        Ticket ticket = records.ticket(id, owner, true);
        permit();
        return submit(
                ticket,
                owner,
                cmd.messageKey(),
                cmd.text(),
                cmd.fileIds(),
                MessageKind.SUPPLEMENT,
                null);
    }

    MessageReceipt messageReceipt(UUID id, String key) {
        UUID owner = owner();
        records.ticket(id, owner, false);
        return records.sent(id, owner, key, clock.instant())
                .filter(m -> m.kind() == MessageKind.SUPPLEMENT || m.kind() == MessageKind.INITIAL)
                .map(m -> receipt(m, owner))
                .orElse(new MessageReceipt(Lookup.NOT_RECORDED, key, id, null, null, List.of()));
    }

    Page<PublicMessage> messages(UUID id, String cursor, int size) {
        UUID owner = owner();
        records.ticket(id, owner, false);
        var p = SupportPage.parse("messages:" + owner + ":" + id, cursor, size);
        return p.project(
                records.messages(id, false, p.cursor(), size + 1, clock.instant()),
                Message::id,
                m ->
                        new PublicMessage(
                                m.id(),
                                switch (m.kind()) {
                                    case INITIAL, SUPPLEMENT -> Author.LEARNER;
                                    case REPLY, CONCLUSION -> Author.STAFF;
                                    case NOTE ->
                                            throw new IllegalStateException(
                                                    "Internal message in public query");
                                },
                                m.received(),
                                m.text(),
                                readFiles(m, owner)));
    }

    Page<DeskTicket> queue(String cursor, int size) {
        var session = access.currentSession();
        var groups = access.queues(session, QueueAction.VIEW);
        var p =
                SupportPage.parse(
                        "desk:" + session.principalId() + ":" + new TreeSet<>(groups),
                        cursor,
                        size);
        return p.project(
                records.tickets(null, groups, p.cursor(), size + 1), Ticket::id, this::desk);
    }

    private DeskTicket desk(Ticket t) {
        return new DeskTicket(view(t, null, null), t.queue(), t.owner(), t.version(), null);
    }

    private Ticket staffTicket(OperationsAccess.Session session, UUID id, QueueAction action) {
        Set<UUID> groups = access.queues(session, action);
        Ticket t = records.ticket(id, null, action == QueueAction.MODIFY);
        if (!groups.contains(t.queue()) || !access.queues(session, action).contains(t.queue()))
            throw missing();
        return t;
    }

    DeskTicket detail(UUID id) {
        var session = access.currentSession();
        var ticket = staffTicket(session, id, QueueAction.VIEW);
        var destination = switch (ticket.category()) {
            case ORDER -> DeskDestinationKind.ORDER;
            case ATTEMPT, RESULT -> DeskDestinationKind.ATTEMPT;
            default -> null;
        };
        var source = sources.get(ticket.category());
        if (source == null || destination == null || ticket.source() == null) return desk(ticket);
        try {
            access.requirePermission(session, destination == DeskDestinationKind.ORDER ? Permission.ORDER_VIEW : Permission.ATTEMPT_VIEW);
        } catch (ForbiddenException unavailable) { return desk(ticket); }
        var found = source.deskKey(ticket.owner(), ticket.source()).map(key -> new DeskDestination(destination, key,
                destination==DeskDestinationKind.ORDER?source.purchaseGrantClock(ticket.owner(),ticket.source()).orElse(null):null));
        return new DeskTicket(view(ticket, null, null),ticket.queue(),ticket.owner(),ticket.version(),found.orElse(null));
    }

    Page<DeskMessage> deskMessages(UUID id, String cursor, int size) {
        var session = access.currentSession();
        Ticket t = staffTicket(session, id, QueueAction.VIEW);
        var p =
                SupportPage.parse(
                        "desk-messages:" + session.principalId() + ":" + t.queue() + ":" + id,
                        cursor,
                        size);
        return p.project(
                records.messages(id, true, p.cursor(), size + 1, clock.instant()),
                Message::id,
                m ->
                        new DeskMessage(
                                m.id(),
                                m.kind(),
                                m.received(),
                                m.text(),
                                readFiles(m, session.principalId())));
    }

    MessageReceipt staffMessage(UUID id, StaffMessage cmd, MessageKind kind) {
        var session = access.currentSession();
        Ticket t = staffTicket(session, id, QueueAction.MODIFY);
        return submit(
                t,
                session.principalId(),
                cmd.messageKey(),
                cmd.text(),
                cmd.fileIds(),
                kind,
                cmd.expectedVersion());
    }

    private MessageReceipt submit(
            Ticket t,
            UUID actor,
            String key,
            String text,
            List<UUID> requested,
            MessageKind kind,
            Long expectedVersion) {
        var ids = fileIds(requested);
        String body = text.strip();
        byte[] fingerprint = hash(kind, body, ids);
        var existing = records.sent(t.id(), actor, key, clock.instant());
        if (kind == MessageKind.SUPPLEMENT) permit();
        if (existing.isPresent()) {
            match(existing.get().fingerprint(), fingerprint);
            return receipt(existing.get(), actor);
        }
        if (t.state() == State.RESOLVED) throw new ConflictException("SUPPORT_TICKET_RESOLVED");
        if (expectedVersion != null && expectedVersion != t.version())
            throw new ConflictException("VERSION_CONFLICT");
        UUID message = insertMessage(t, actor, key, fingerprint, kind, body, ids, clock.instant());
        db.sql("UPDATE support.ticket SET version=version+1 WHERE id=?").param(t.id()).update();
        event(AuditEvent.Operation.TICKET_SUPPLEMENTED, t, message);
        return receipt(records.sent(t.id(), actor, key, clock.instant()).orElseThrow(), actor);
    }

    private UUID insertMessage(
            Ticket t,
            UUID author,
            String key,
            byte[] digest,
            MessageKind kind,
            String text,
            List<UUID> ids,
            Instant at) {
        UUID id = Ids.newId();
        db.sql(
                        """
INSERT INTO support.message(id,ticket_id,author_id,message_key,fingerprint,kind,body,received_at)
VALUES (?,?,?,?,?,?,?,?)
""")
                .params(id, t.id(), author, key, digest, kind.name(), text, Timestamp.from(at))
                .update();
        var context =
                new SupportFileAccess.Context(
                        t.owner(), author, t.id(), key, kind == MessageKind.NOTE);
        for (var file : ids) {
            var storage = files.getIfAvailable();
            if (storage == null) throw missing();
            storage.bind(context, id, file);
            if (db.sql(
                                    "INSERT INTO support.message_file(message_id,file_id) VALUES"
                                        + " (?,?) ON CONFLICT(file_id) DO NOTHING")
                            .params(id, file)
                            .update()
                    != 1) throw missing();
        }
        return id;
    }

    private List<SupportFileAccess.VisibleFile> readFiles(Message m, UUID viewer) {
        var storage = files.getIfAvailable();
        if (!m.visible() || storage == null) return List.of();
        return records.files(m.id()).stream()
                .flatMap(
                        f ->
                                storage
                                        .read(viewer, m.ticket(), m.id(), f)
                                        .filter(v -> v.id().equals(f))
                                        .stream())
                .toList();
    }

    private MessageReceipt receipt(Message m, UUID viewer) {
        return new MessageReceipt(
                Lookup.RECORDED,
                m.key(),
                m.ticket(),
                m.id(),
                m.received(),
                readFiles(m, viewer).stream().map(SupportFileAccess.VisibleFile::id).toList());
    }

    private void event(AuditEvent.Operation action, Ticket ticket, UUID transition) {
        audit.record(
                action.on(ticket.id(), transition)
                        .after(
                                Map.of(
                                        "ticketId",
                                        ticket.id().toString(),
                                        "teamId",
                                        ticket.queue().toString()))
                        .build());
    }

    private static List<UUID> fileIds(List<UUID> files) {
        if (files == null) return List.of();
        var sorted = new TreeSet<>(files);
        if (sorted.size() != files.size())
            throw new ValidationException(List.of(new FieldError("fileIds", "DUPLICATE", null)));
        return List.copyOf(sorted);
    }

    private byte[] hash(Object... parts) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(parts));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void match(byte[] saved, byte[] supplied) {
        if (!MessageDigest.isEqual(saved, supplied))
            throw new ConflictException("SUPPORT_INTENT_CONFLICT");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public CaseVersion lock(UUID id) {
        var t = records.ticket(id, null, true);
        return new CaseVersion(t.owner(), t.queue(), t.version(), t.state() == State.RESOLVED);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void startOrTransfer(UUID id, long version, UUID queue) {
        if (db.sql(
                                "UPDATE support.ticket SET"
                                    + " state='IN_PROGRESS',queue_id=?,version=version+1 WHERE id=?"
                                    + " AND version=? AND state<>'RESOLVED'")
                        .params(queue, id, version)
                        .update()
                != 1) throw new VersionConflictException();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolve(UUID id, long version, UUID actor, String key, String conclusion) {
        var t = records.ticket(id, null, true);
        if (t.state() == State.RESOLVED || t.version() != version)
            throw new VersionConflictException();
        if (conclusion == null || conclusion.isBlank() || conclusion.length() > 8000)
            throw new ValidationException(List.of());
        var now = clock.instant();
        insertMessage(
                t,
                actor,
                key,
                hash(MessageKind.CONCLUSION, conclusion.strip(), List.of()),
                MessageKind.CONCLUSION,
                conclusion.strip(),
                List.of(),
                now);
        db.sql(
                        "UPDATE support.ticket SET state='RESOLVED',version=version+1,closed_at=?"
                            + " WHERE id=?")
                .params(Timestamp.from(now), id)
                .update();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void hideMessage(UUID ticket, UUID message) {
        if (db.sql("UPDATE support.message SET hidden=true WHERE ticket_id=? AND id=?")
                        .params(ticket, message)
                        .update()
                != 1) throw missing();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseMessage(UUID ticket, UUID message) {
        if (db.sql("UPDATE support.message SET body=NULL,hidden=true WHERE ticket_id=? AND id=?")
                        .params(ticket, message)
                        .update()
                != 1) throw missing();
    }
}
