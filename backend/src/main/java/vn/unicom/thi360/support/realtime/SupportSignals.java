package vn.unicom.thi360.support.realtime;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class SupportSignals {

    private static final Signal DESK_SIGNAL = new Signal(
            Topic.DESK_TICKETS,
            null,
            new Audience.Staff(Set.of(StaffPermissionCodes.SUPPORT_VIEW), null));

    private final RealtimePublisher publisher;

    public SupportSignals(RealtimePublisher publisher) {
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
    }

    public void deskTickets() {
        publisher.afterCommit(DESK_SIGNAL);
    }

    public void ticketThread(UUID ticketId, @Nullable UUID ownerId) {
        deskTickets();
        if (ticketId != null && ownerId != null) {
            String key = ticketId.toString();
            publisher.afterCommit(new Signal(
                    Topic.SUPPORT_THREAD,
                    key,
                    new Audience.Owner(ownerId, Realm.APP, new ResourceRef(TicketResourceAccess.KIND, key))));
        }
    }

    public void ticketUpload(UUID ticketId, @Nullable UUID ownerId) {
        deskTickets();
        if (ticketId != null && ownerId != null) {
            String key = ticketId.toString();
            publisher.afterCommit(new Signal(
                    Topic.SUPPORT_UPLOAD,
                    key,
                    new Audience.Owner(ownerId, Realm.APP, new ResourceRef(TicketResourceAccess.KIND, key))));
        }
    }

    public void ticketThreadAndUpload(UUID ticketId, @Nullable UUID ownerId) {
        ticketThread(ticketId, ownerId);
        ticketUpload(ticketId, ownerId);
    }

    public void hiddenMessage(UUID ticketId, @Nullable UUID ownerId, @Nullable String kind, boolean hasFiles) {
        if ("NOTE".equals(kind)) {
            deskTickets();
        } else if (hasFiles) {
            ticketThreadAndUpload(ticketId, ownerId);
        } else {
            ticketThread(ticketId, ownerId);
        }
    }

    public void draftUpload(String messageKey, @Nullable UUID uploaderId) {
        deskTickets();
        if (uploaderId != null && messageKey != null && !messageKey.isBlank()) {
            publisher.afterCommit(new Signal(
                    Topic.SUPPORT_UPLOAD,
                    messageKey,
                    new Audience.Owner(uploaderId, Realm.APP, null)));
        }
    }
}
