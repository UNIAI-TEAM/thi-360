package vn.unicom.thi360.exam.application.structure;

import java.util.List;

/**
 * One breach of a kind structure rule. {@code SAVE} rejects the structure PUT; {@code CHECK} blocks the check and the
 * publish but never the preview. {@code args} fill the message of {@code code}; they never carry a resolved count of a
 * list that failed before its conversion.
 */
public record KindRuleViolation(String code, Severity severity, Target target, List<String> args) {
    public KindRuleViolation {
        args = List.copyOf(args);
    }

    public KindRuleViolation(String code, Severity severity, Target target) {
        this(code, severity, target, List.of());
    }

    public enum Severity { SAVE, CHECK }

    public record Target(String sectionId, String blockId, String rowId, Integer position, String field) {
    }
}
