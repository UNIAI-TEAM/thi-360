package vn.unicom.thi360.support.evidence;

import vn.unicom.thi360.shared.api.ValidationException;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

record EvidencePayload(String mediaType, byte[] bytes, byte[] digest) {
    static final int LIMIT = 10 * 1024 * 1024;

    static EvidencePayload receive(String declared, InputStream stream) throws IOException {
        byte[] bytes = stream.readNBytes(LIMIT + 1);
        if (bytes.length > LIMIT) throw new ValidationException("FILE_SIZE");
        String detected;
        if (starts(bytes, 0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10)) detected = "image/png";
        else if (starts(bytes, 0xff, 0xd8, 0xff)) detected = "image/jpeg";
        else if (starts(bytes, 0x25, 0x50, 0x44, 0x46, 0x2d)) detected = "application/pdf";
        else throw new ValidationException("FILE_FORMAT");
        if (!detected.equals(declared)) throw new ValidationException("FILE_FORMAT");
        try {
            return new EvidencePayload(
                    detected, bytes, MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static boolean starts(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++)
            if (Byte.toUnsignedInt(bytes[i]) != prefix[i]) return false;
        return true;
    }

    boolean same(byte[] other) {
        return Arrays.equals(digest, other);
    }
}
