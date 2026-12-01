package vn.unicom.thi360.exam.application.structure;

import org.springframework.stereotype.Component;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;

/**
 * Save-time gate of the kind structure rules (plan B1, P-13), run by the structure PUT after the type checks on the
 * effective document and before the write; a rejection throws and rolls the transaction back. The rules live in T6.
 */
@Component
public class KindSaveGate {

    /** {@code stored} is null for an exam without a saved structure; {@code rules} null for a kind without rules. */
    public void check(ExamContext ctx, ExamStructureDocument stored, ExamStructureDocument effective,
            ExamKindStructureRules rules) {
    }
}
