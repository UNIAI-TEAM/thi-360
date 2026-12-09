package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.Exam;

/**
 * Resolves the exam kind code for check rules. Template-driven publish bans and omitted-block locks are no longer
 * enforced (UNI-3060 / 1769): template data serves as reference defaults only.
 */
@Component
public class ExamCheckTemplateFacts {
    private final CatalogLookup catalog;

    public ExamCheckTemplateFacts(CatalogLookup catalog, ExamTemplateService templates, ObjectMapper mapper) {
        this.catalog = catalog;
    }

    ExamCheckRules.TemplateFacts of(Exam exam) {
        return ExamCheckRules.TemplateFacts.NONE;
    }

    /** Catalog code of the exam's kind, or null when the exam has no known kind; the per-subject limits read it. */
    String kindCode(Exam exam) {
        if (exam.getKindItemId() == null) return null;
        return catalog.findItem(exam.getKindItemId()).map(item -> item.code()).orElse(null);
    }

    ExamCheckRules.TemplateFacts forSections(Exam exam) {
        return ExamCheckRules.TemplateFacts.NONE;
    }
}
