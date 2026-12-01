package vn.unicom.thi360.exam.application;

import java.util.Set;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;

/**
 * Turns the MAPID codes a template names ({@code unresolved}) into the node ids of this environment, within the trees
 * of the template subjects (plan B1, P-4). Called once by {@code ExamTemplateService.templateDocument} for every path
 * that takes a template as the working document; never on a stored document. The lookup lives in T8.
 */
@Component
public class TemplateMapidResolver {

    public ExamStructureDocument resolve(ExamStructureDocument doc, Set<String> kindSubjects) {
        return doc;
    }
}
