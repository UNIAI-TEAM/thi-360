package vn.unicom.thi360.support.intake;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.PermissionCatalog;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.spi.TicketDestinationReader;

@Service
class TicketDestinationReadAdapter implements TicketDestinationReader {
    private final OperationsAccess access;
    private final CurrentUserProvider current;
    private final PermissionCatalog catalog;
    private final SupportRecords records;
    private final Clock clock;

    TicketDestinationReadAdapter(OperationsAccess access, CurrentUserProvider current,
            PermissionCatalog catalog, SupportRecords records, Clock clock) {
        this.access = access;
        this.current = current;
        this.catalog = catalog;
        this.records = records;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Destination> visible(Surface surface, UUID ticketId, UUID messageId) {
        if (surface == null || ticketId == null) return Optional.empty();
        try {
            var session = access.currentSession();
            boolean desk = surface == Surface.DESK;
            if (desk) {
                var user = current.requireCurrentUser();
                if (user.access() != Access.MANAGE || !(user.permissions().isAllGranted()
                        || catalog.findBit(Permissions.SUPPORT_VIEW).stream().anyMatch(user.permissions()::hasBit)))
                    return Optional.empty();
            } else if (session.realm() != Realm.APP) return Optional.empty();
            var queues = desk ? access.queues(session, QueueAction.VIEW) : Set.<UUID>of();
            var rows = records.destination(ticketId, messageId, desk ? null : session.principalId(),
                    queues, clock.instant());
            if (rows.isEmpty() || (desk && !access.queues(session, QueueAction.VIEW).contains(rows.getFirst().queue())))
                return Optional.empty();
            return Optional.of(new Destination(ticketId, messageId,
                    rows.stream().map(SupportRecords.DestinationRow::file).filter(Objects::nonNull).toList()));
        } catch (ForbiddenException | UnauthenticatedException refused) {
            return Optional.empty();
        }
    }
}
