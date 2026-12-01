package vn.unicom.thi360.exam.domain;

import java.math.BigDecimal;

/**
 * Facts of the exam row a kind rule needs and the structure document does not carry (plan B1 "Điểm móc"):
 * two exams with the same document but another scope or duration are different contexts.
 */
public record ExamContext(String kindCode, String scope, String partCode, String subjectCode, String timing,
        Integer durationMinutes, String buildMode, BigDecimal maxScore) {

    public static ExamContext of(Exam exam, String kindCode, String subjectCode) {
        return new ExamContext(kindCode, exam.getScope(), exam.getPartCode(), subjectCode, exam.getTiming(),
                exam.getDurationMinutes(), exam.getBuildMode(), exam.getMaxScore());
    }
}
