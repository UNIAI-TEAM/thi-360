package vn.unicom.thi360.support.workflow.spi;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;

/** Internal, server-stored proof for one bounded set of original ticket detail references.
 * This grants neither report/export permission nor access to messages, attachments or storage.
 */
public interface TicketDetailDisclosure {
    int MAX_TICKETS = 500;
    int MAX_TEAMS = 500;

    record Row(UUID team, long scopeVersion) {
        public Row {
            if (team == null || scopeVersion < 0) throw new IllegalArgumentException("Invalid row proof");
        }
    }
    record Receipt(Session owner, long authorityVersion, Set<UUID> teams, Map<UUID, Row> rows) {
        public Receipt {
            teams = Set.copyOf(teams);
            rows = Map.copyOf(rows);
            if (owner == null || authorityVersion < 0 || teams.isEmpty() || teams.size() > MAX_TEAMS
                    || rows.size() > MAX_TICKETS || !teams.containsAll(rows.values().stream().map(Row::team).toList()))
                throw new IllegalArgumentException("Invalid ticket detail proof");
        }
    }

    /** Use the trusted originating request session/version and original, server-selected IDs only. */
    Receipt capture(Session owner, long authorityVersion, Set<UUID> selectedTeams, Set<UUID> exactTicketIds);

    /** Compare against the stored receipt; never refresh it to repair an old job. */
    void requireCurrent(Receipt saved, Set<UUID> originalTicketIds);
}
