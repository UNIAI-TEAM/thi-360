package vn.unicom.thi360.exam.domain;

/** Inclusive range {@code min..max}; a fixed value has {@code min = max}. */
public record CountRange(Integer min, Integer max) {
}
