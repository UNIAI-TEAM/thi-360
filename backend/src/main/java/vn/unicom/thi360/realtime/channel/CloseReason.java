package vn.unicom.thi360.realtime.channel;

public enum CloseReason {
    EXPIRED,
    SESSION_GONE,
    INELIGIBLE,
    EVICTED,
    STORE_ERROR,
    BUS_LOST,
    CLIENT_GONE,
    WRITE_STALLED
}
