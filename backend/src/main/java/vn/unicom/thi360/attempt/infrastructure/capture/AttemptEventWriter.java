package vn.unicom.thi360.attempt.infrastructure.capture;

import java.util.List;
import vn.unicom.thi360.attempt.domain.AttemptEvent;

public interface AttemptEventWriter {
    <S extends AttemptEvent> S save(S event);

    <S extends AttemptEvent> List<S> saveAll(Iterable<S> events);
}
