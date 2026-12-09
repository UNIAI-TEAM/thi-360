package vn.unicom.thi360.ai.domain;

import java.util.Arrays;
import java.util.Objects;

public final class SecretKey {

    private final char[] value;

    public SecretKey(String raw) {
        Objects.requireNonNull(raw, "raw must not be null");
        if (raw.isBlank()) {
            throw new IllegalArgumentException("SecretKey must not be blank");
        }
        this.value = raw.toCharArray();
    }

    public SecretKey(char[] raw) {
        Objects.requireNonNull(raw, "raw must not be null");
        if (raw.length == 0) {
            throw new IllegalArgumentException("SecretKey must not be empty");
        }
        this.value = Arrays.copyOf(raw, raw.length);
    }

    public char[] chars() {
        return Arrays.copyOf(value, value.length);
    }

    public String expose() {
        return new String(value);
    }

    public String last4() {
        if (value.length <= 4) {
            return new String(value);
        }
        return new String(value, value.length - 4, 4);
    }

    @Override
    public String toString() {
        return "****";
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SecretKey that)) {
            return false;
        }
        return Arrays.equals(this.value, that.value);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(value);
    }
}
