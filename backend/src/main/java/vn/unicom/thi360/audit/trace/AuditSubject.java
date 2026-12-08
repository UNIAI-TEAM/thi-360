package vn.unicom.thi360.audit.trace;

/** The event columns used to classify visibility; no payload or display fields are needed. */
interface AuditSubject {
    String module();
    String action();
    String targetType();
    String targetId();
}
