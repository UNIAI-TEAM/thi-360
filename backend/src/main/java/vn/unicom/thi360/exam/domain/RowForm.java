package vn.unicom.thi360.exam.domain;

/**
 * How a single-question row states its count (spec R-3 "Hình thức dữ liệu của dòng câu đơn"): a question count, a
 * share of the subject target, or neither (a legacy "take the remainder" row).
 */
public enum RowForm {
    COUNT,
    PERCENT,
    REMAINDER
}
