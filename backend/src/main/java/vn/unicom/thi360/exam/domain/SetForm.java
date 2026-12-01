package vn.unicom.thi360.exam.domain;

/**
 * How a set row states its shape: {@code setCount x setSize}, only a total of children ({@code questionCount}), or
 * ranges of set count and set size with the total in {@code questionCount} (spec R-5).
 */
public enum SetForm {
    FIXED,
    FLEXIBLE,
    RANGED
}
