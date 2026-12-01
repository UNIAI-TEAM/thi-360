package vn.unicom.thi360.exam.application.structure;

/**
 * One breach of a kind structure rule. {@code SAVE} rejects the structure PUT; {@code CHECK} blocks the check and the
 * publish but never the preview.
 */
public record KindRuleViolation(String code, Severity severity, Target target) {
    public enum Severity { SAVE, CHECK }

    public record Target(String sectionId, String blockId, String rowId, Integer position, String field) {
    }
}
