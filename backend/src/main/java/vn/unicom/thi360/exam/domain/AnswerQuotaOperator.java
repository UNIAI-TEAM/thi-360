package vn.unicom.thi360.exam.domain;

/** How an answer-type quota counts: exactly N, or at least N. A missing operator is {@code EXACT}. */
public enum AnswerQuotaOperator {
    EXACT,
    AT_LEAST
}
