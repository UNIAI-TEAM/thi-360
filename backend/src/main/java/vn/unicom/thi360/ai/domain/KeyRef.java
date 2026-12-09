package vn.unicom.thi360.ai.domain;

public record KeyRef(String encryptedValue, String last4) {

    @Override
    public String toString() {
        return "KeyRef[last4=" + last4 + "]";
    }
}
