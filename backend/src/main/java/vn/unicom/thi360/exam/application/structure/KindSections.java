package vn.unicom.thi360.exam.application.structure;

import java.util.ArrayList;
import java.util.List;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;

/** Every section of a document with its JSON path and the target its counts are resolved on. */
final class KindSections {
    /** {@code count} is the section count, or the largest count of the subject-choice option; null when unknown. */
    record Located(ExamSection section, String path, Integer count) {
    }

    private KindSections() {
    }

    static List<Located> of(ExamStructureDocument document) {
        List<Located> found = new ArrayList<>();
        for (int p = 0; p < document.parts().size(); p++) {
            ExamPart part = document.parts().get(p);
            String path = "parts[" + p + "]";
            add(found, part.sections(), path + ".sections", null);
            add(found, part.subjectPool(), path + ".subjectPool", null);
            for (int o = 0; o < part.options().size(); o++) {
                ExamPartOption option = part.options().get(o);
                String optionPath = path + ".options[" + o + "]";
                Integer largest = option.countsByPick() == null ? null
                        : option.countsByPick().stream().max(Integer::compare).orElse(null);
                add(found, option.sections(), optionPath + ".sections", largest);
                if (!option.blocks().isEmpty()) {
                    found.add(new Located(new ExamSection(option.id() + ":blocks", null, null, null, null, null, null,
                            option.blocks()), optionPath, null));
                }
            }
        }
        return found;
    }

    private static void add(List<Located> found, List<ExamSection> sections, String path, Integer fallback) {
        for (int s = 0; s < sections.size(); s++) {
            ExamSection section = sections.get(s);
            found.add(new Located(section, path + "[" + s + "]",
                    section.questionCount() != null ? section.questionCount() : fallback));
        }
    }
}
