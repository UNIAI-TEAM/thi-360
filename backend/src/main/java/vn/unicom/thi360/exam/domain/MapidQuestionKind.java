package vn.unicom.thi360.exam.domain;

/**
 * The kind of question a MAPID rule may target instead of one block (uniworkos UNI-1770): {@code SINGLE} every
 * single-question block of the section, {@code SET} every set block ({@link BlockCounts#isSet}).
 */
public enum MapidQuestionKind {
    SINGLE,
    SET;

    /** Whether {@code block} is a drawing block of this kind. */
    public boolean covers(QuestionBlock block) {
        return BlockCounts.isSet(block) == (this == SET);
    }
}
