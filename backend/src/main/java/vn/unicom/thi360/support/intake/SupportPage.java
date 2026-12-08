package vn.unicom.thi360.support.intake;

import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.support.intake.SupportIntake.Page;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

record SupportPage(String scope, UUID cursor, Instant at, int size) {
    static SupportPage parse(String scope, String token, int size) {
        return parse(scope, token, size, false);
    }

    static SupportPage timeline(String scope, String token, int size) {
        return parse(scope, token, size, true);
    }

    private static SupportPage parse(String scope, String token, int size, boolean timed) {
        if (size < 1 || size > 100) throw invalid();
        UUID id = null;
        Instant at = null;
        if (token != null) {
            try {
                byte[] raw = Base64.getUrlDecoder().decode(token);
                if (raw.length != (timed ? 44 : 32)) throw invalid();
                var buf = ByteBuffer.wrap(raw);
                id = new UUID(buf.getLong(), buf.getLong());
                if (timed) at = Instant.ofEpochSecond(buf.getLong(), buf.getInt());
                if (!new UUID(buf.getLong(), buf.getLong()).equals(binding(scope, id, at)))
                    throw invalid();
            } catch (IllegalArgumentException | DateTimeException ex) {
                throw invalid();
            }
        }
        return new SupportPage(scope, id, at, size);
    }

    private static UUID binding(String scope, UUID id, Instant at) {
        return UUID.nameUUIDFromBytes((scope + ":" + id + (at == null ? "" : ":" + at)).getBytes(StandardCharsets.UTF_8));
    }

    private static ValidationException invalid() {
        return new ValidationException(List.of());
    }

    <T, R> Page<R> project(List<T> rows, Function<T, UUID> idOf, Function<T, R> view) {
        return project(rows, idOf, ignored -> null, view);
    }

    <T, R> Page<R> project(List<T> rows, Function<T, UUID> idOf, Function<T, Instant> timeOf, Function<T, R> view) {
        String next = null;
        if (rows.size() > size) {
            T last = rows.get(size - 1);
            UUID id = idOf.apply(last);
            Instant time = timeOf.apply(last);
            UUID tag = binding(scope, id, time);
            var buf = ByteBuffer.allocate(time == null ? 32 : 44)
                    .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
            if (time != null) buf.putLong(time.getEpochSecond()).putInt(time.getNano());
            buf.putLong(tag.getMostSignificantBits()).putLong(tag.getLeastSignificantBits());
            next = Base64.getUrlEncoder().withoutPadding().encodeToString(buf.array());
        }
        return new Page<>(rows.stream().limit(size).map(view).toList(), next);
    }
}
