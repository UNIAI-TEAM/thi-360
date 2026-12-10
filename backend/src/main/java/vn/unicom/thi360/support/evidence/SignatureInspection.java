package vn.unicom.thi360.support.evidence;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Kiểm tra tối thiểu khi chưa có dịch vụ quét: nội dung tệp phải đúng chữ ký của định dạng đã khai
 * (PDF, PNG, JPEG), sai thì từ chối. Bật bằng {@code thi360.support.evidence.inspection=signature}.
 */
@Component
@ConditionalOnProperty(name = "thi360.support.evidence.inspection", havingValue = "signature")
class SignatureInspection implements EvidenceInspection {
    private static final byte[] PDF = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    @Override
    public Verdict inspect(String mediaType, byte[] bytes) {
        byte[] signature =
                switch (mediaType == null ? "" : mediaType) {
                    case "application/pdf" -> PDF;
                    case "image/png" -> PNG;
                    case "image/jpeg" -> JPEG;
                    default -> null;
                };
        if (signature == null || bytes == null || bytes.length < signature.length) return Verdict.UNSAFE;
        return Arrays.equals(bytes, 0, signature.length, signature, 0, signature.length)
                ? Verdict.SAFE
                : Verdict.UNSAFE;
    }
}
