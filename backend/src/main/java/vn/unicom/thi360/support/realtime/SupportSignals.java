package vn.unicom.thi360.support.realtime;

import java.util.UUID;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

@Component
public class SupportSignals {

    public void deskTickets() {}

    public void ticketThread(UUID ticketId, @Nullable UUID ownerId) {}

    public void ticketUpload(UUID ticketId, @Nullable UUID ownerId) {}

    public void ticketThreadAndUpload(UUID ticketId, @Nullable UUID ownerId) {}

    public void draftUpload(String messageKey, @Nullable UUID uploaderId) {}
}
