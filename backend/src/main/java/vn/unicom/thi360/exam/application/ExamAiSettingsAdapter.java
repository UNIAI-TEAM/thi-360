package vn.unicom.thi360.exam.application;

import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.infrastructure.ExamRepository;
import vn.unicom.thi360.exam.spi.ExamAiSettingsPort;

@Service
@Transactional(readOnly = true)
public class ExamAiSettingsAdapter implements ExamAiSettingsPort {

    private final ExamRepository examRepository;

    public ExamAiSettingsAdapter(ExamRepository examRepository) {
        this.examRepository = Objects.requireNonNull(examRepository, "examRepository must not be null");
    }

    @Override
    public boolean essayDraftEnabled(UUID examId) {
        if (examId == null) {
            return false;
        }
        return examRepository.findById(examId)
                .map(Exam::isAiEssayDraft)
                .orElse(false);
    }
}
