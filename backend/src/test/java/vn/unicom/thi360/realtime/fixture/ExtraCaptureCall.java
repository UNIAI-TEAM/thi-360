package vn.unicom.thi360.realtime.fixture;

import java.util.UUID;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;

public class ExtraCaptureCall {

    private final AttemptRepository attemptRepository;

    public ExtraCaptureCall(AttemptRepository attemptRepository) {
        this.attemptRepository = attemptRepository;
    }

    public void publish(UUID attemptId, UUID revisionId) {
        attemptRepository.captureOfficialGrade(attemptId, revisionId, "INITIAL", true, null);
        attemptRepository.captureOfficialGrade(attemptId, revisionId, "CORRECTION", false, null);
    }
}
