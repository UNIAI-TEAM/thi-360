package vn.unicom.thi360.exam.spi;

import java.util.UUID;

public interface ExamAiSettingsPort {

    boolean essayDraftEnabled(UUID examId);
}
