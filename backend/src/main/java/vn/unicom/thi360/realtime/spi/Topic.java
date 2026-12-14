package vn.unicom.thi360.realtime.spi;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum Topic {
    ATTEMPT("attempt"),
    PRACTICE_COMMENTARY("practice.commentary"),
    LEARNER_BELL("learner.bell"),
    SUPPORT_THREAD("support.thread"),
    SUPPORT_UPLOAD("support.upload"),
    DESK_TICKETS("desk.tickets"),
    ORDER_STATUS("order.status"),
    OPS_QUEUES("ops.queues"),
    ADMIN_IMPORT_BATCH("admin.import-batch"),
    ADMIN_EXAM_CHECK("admin.exam-check"),
    AUDIT_FEED("audit.feed");

    private static final Map<String, Topic> BY_WIRE =
            Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(Topic::wireName, Function.identity()));

    private final String wireName;

    Topic(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static Optional<Topic> fromWireName(String wireName) {
        if (wireName == null || wireName.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_WIRE.get(wireName.trim()));
    }
}
