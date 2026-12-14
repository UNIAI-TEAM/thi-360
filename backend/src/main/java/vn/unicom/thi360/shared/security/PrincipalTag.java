package vn.unicom.thi360.shared.security;

import java.util.UUID;

public record PrincipalTag(String value) {

    public static final String HEADER_NAME = "Thi360-Principal";

    public static PrincipalTag of(Realm realm, UUID accountId, byte[] key) {
        return new PrincipalTag("");
    }

    public boolean matches(String candidate) {
        return false;
    }
}
