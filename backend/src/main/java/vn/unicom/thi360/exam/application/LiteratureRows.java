package vn.unicom.thi360.exam.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamStructureInvalidException;
import vn.unicom.thi360.exam.domain.QuestionBlock;

/** FTM R-17: an omitted row of Ngữ văn cannot be removed; what was already missing is not asked back. */
final class LiteratureRows {
    private static final String CODE = "OMITTED_BLOCK_LOCKED";

    private LiteratureRows() { }

    /** Rows match by id; an omitted row with an id the saved structure does not have stands for one of the missing. */
    static void requireOmittedKept(ExamStructureDocument stored, ExamStructureDocument incoming) {
        if (stored == null) return;
        Set<String> storedIds = new HashSet<>();
        for (ExamPart part : stored.parts()) {
            for (ExamSection section : sections(part)) section.blocks().forEach(block -> storedIds.add(block.id()));
        }
        Set<String> kept = new HashSet<>();
        int renamed = 0;
        for (ExamPart part : incoming.parts()) for (ExamSection section : sections(part)) {
            for (QuestionBlock block : section.blocks()) {
                kept.add(block.id());
                if (omitted(section, block) && !storedIds.contains(block.id())) renamed++;
            }
        }
        List<ExamStructureInvalidException.Detail> details = new ArrayList<>();
        for (int p = 0; p < stored.parts().size(); p++) {
            List<ExamSection> sections = sections(stored.parts().get(p));
            for (int s = 0; s < sections.size(); s++) {
                for (QuestionBlock block : sections.get(s).blocks()) {
                    if (!omitted(sections.get(s), block) || kept.contains(block.id()) || renamed-- > 0) continue;
                    details.add(new ExamStructureInvalidException.Detail("parts[" + p + "].sections[" + s + "].blocks",
                            CODE, CODE, List.of()));
                }
            }
        }
        if (!details.isEmpty()) throw new ExamStructureInvalidException("an omitted literature row is missing", details);
    }

    private static boolean omitted(ExamSection section, QuestionBlock block) {
        return LiteratureScale.SUBJECT.equals(section.subjectCode()) && Boolean.TRUE.equals(block.omitted());
    }

    private static List<ExamSection> sections(ExamPart part) {
        List<ExamSection> sections = new ArrayList<>(part.sections());
        sections.addAll(part.subjectPool());
        part.options().forEach(option -> sections.addAll(option.sections()));
        return sections;
    }
}
