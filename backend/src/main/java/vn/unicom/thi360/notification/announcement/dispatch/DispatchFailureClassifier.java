package vn.unicom.thi360.notification.announcement.dispatch;

import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

final class DispatchFailureClassifier {

    private static final Set<String> TRANSIENT_SQL_STATES = Set.of("40001", "40P01", "55P03", "57014");

    record FailureAnalysis(boolean transientFailure, String failureCode) {}

    private DispatchFailureClassifier() {}

    static FailureAnalysis analyze(String phase, Throwable error) {
        String normalizedPhase = (phase == null || phase.isBlank()) ? "DISPATCH" : phase;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        String firstNonTransientSqlState = null;
        boolean sawSpringTransient = false;

        Throwable cursor = error;
        while (cursor != null && visited.add(cursor)) {
            if (cursor instanceof SQLException sqlEx) {
                for (SQLException current = sqlEx; current != null; current = current.getNextException()) {
                    String sqlState = current.getSQLState();
                    if (isTransientSqlState(sqlState)) {
                        return new FailureAnalysis(true, normalizedPhase + "_SQL_" + sanitizeCode(sqlState));
                    }
                    if (sqlState != null && !sqlState.isBlank() && firstNonTransientSqlState == null) {
                        firstNonTransientSqlState = sqlState;
                    }
                    if (current == current.getNextException()) {
                        break;
                    }
                }
            }
            if (cursor instanceof TransientDataAccessException
                    || cursor instanceof CannotGetJdbcConnectionException
                    || cursor instanceof SQLTransientException
                    || cursor instanceof SQLRecoverableException) {
                sawSpringTransient = true;
            }
            cursor = cursor.getCause();
        }

        if (firstNonTransientSqlState != null) {
            return new FailureAnalysis(false, normalizedPhase + "_SQL_" + sanitizeCode(firstNonTransientSqlState));
        }
        if (sawSpringTransient) {
            return new FailureAnalysis(true, normalizedPhase + "_TRANSIENT");
        }
        return new FailureAnalysis(false, normalizedPhase + "_FAILED");
    }

    static boolean isTransientSqlState(String sqlState) {
        if (sqlState == null || sqlState.isBlank()) {
            return false;
        }
        return TRANSIENT_SQL_STATES.contains(sqlState) || sqlState.startsWith("08");
    }

    private static String sanitizeCode(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                sb.append(Character.toUpperCase(c));
            }
        }
        return sb.isEmpty() ? "UNKNOWN" : sb.toString();
    }
}
