package vn.unicom.thi360.attempt.domain.grading;

public sealed interface ItemAccess permits ItemAccess.Hidden, ItemAccess.ReadOnly, ItemAccess.Gradable {

    Hidden HIDDEN = new Hidden();
    ReadOnly READ_ONLY = new ReadOnly();
    Gradable GRADABLE = new Gradable();

    default boolean canRead() {
        return !(this instanceof Hidden);
    }

    default boolean canGrade() {
        return this instanceof Gradable;
    }

    record Hidden() implements ItemAccess {}

    record ReadOnly() implements ItemAccess {}

    record Gradable() implements ItemAccess {}
}
