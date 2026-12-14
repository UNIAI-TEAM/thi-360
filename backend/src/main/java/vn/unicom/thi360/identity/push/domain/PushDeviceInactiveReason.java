package vn.unicom.thi360.identity.push.domain;

public enum PushDeviceInactiveReason {
    UNREGISTERED,
    LOGOUT,
    SESSION_ENDED,
    ACCOUNT_LOCKED,
    ACCOUNT_DELETED,
    TOKEN_INVALID,
    TOKEN_MOVED
}
