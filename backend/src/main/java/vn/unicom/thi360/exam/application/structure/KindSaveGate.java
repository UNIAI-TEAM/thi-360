package vn.unicom.thi360.exam.application.structure;

import java.util.List;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamStructureInvalidException;

/**
 * Save-time gate of the kind structure rules (plan B1, P-13), run by the structure PUT after the type checks on the
 * effective document and before the write; a rejection throws and rolls the transaction back.
 */
@Component
public class KindSaveGate {

    /** {@code stored} is null for an exam without a saved structure; {@code rules} null for a kind without rules. */
    public void check(ExamContext ctx, ExamStructureDocument stored, ExamStructureDocument effective,
            ExamKindStructureRules rules) {
        if (rules == null) return;
        // Only check-time rules read the knowledge tree.
        List<KindRuleViolation> violations = KindStructureRuleSet.check(ctx, rules, stored, effective, node -> null)
                .stream().filter(violation -> violation.severity() == KindRuleViolation.Severity.SAVE).toList();
        if (violations.isEmpty()) return;
        List<KindSections.Located> sections = KindSections.of(effective);
        throw new ExamStructureInvalidException("kind structure rules: " + violations, violations.stream()
                .map(violation -> new ExamStructureInvalidException.Detail(path(sections, violation.target()),
                        violation.code(), messageKey(violation), violation.args())).toList());
    }

    private static String messageKey(KindRuleViolation violation) {
        if ("ROW_COUNT_NOT_POSITIVE".equals(violation.code()) && violation.args().isEmpty()) {
            return "ROW_COUNT_NOT_POSITIVE_NO_TARGET";
        }
        return violation.code();
    }

    private static String path(List<KindSections.Located> sections, KindRuleViolation.Target target) {
        for (KindSections.Located located : sections) {
            ExamSection section = located.section();
            if (!section.id().equals(target.sectionId())) continue;
            for (int b = 0; b < section.blocks().size(); b++) {
                if (section.blocks().get(b).id().equals(target.blockId())) {
                    return located.path() + ".blocks[" + b + "]." + target.field();
                }
            }
            return located.path() + "." + target.field();
        }
        return target.field();
    }
}
