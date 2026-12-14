package vn.unicom.thi360.identity.spi;

import vn.unicom.thi360.shared.api.ConflictException;

public class SupportGroupInactiveException extends ConflictException {

    public static final String CODE = "SUPPORT_GROUP_INACTIVE";

    public SupportGroupInactiveException() {
        super(CODE);
    }
}
