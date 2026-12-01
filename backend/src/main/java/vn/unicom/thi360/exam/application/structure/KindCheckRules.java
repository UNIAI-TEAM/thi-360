package vn.unicom.thi360.exam.application.structure;

import java.util.List;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;

/**
 * Check-time rules of the exam kind (plan B1, P-13), asked once per check by {@code ExamCheckRules}; every violation is
 * a blocking issue of the check and so of the publish, never of the preview. The rules live in T6.
 */
@Component
public class KindCheckRules {

    public List<KindRuleViolation> check(ExamContext ctx, ExamStructureDocument doc, ExamKindStructureRules rules) {
        return List.of();
    }
}
