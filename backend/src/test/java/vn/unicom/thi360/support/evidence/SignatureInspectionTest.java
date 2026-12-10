package vn.unicom.thi360.support.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import vn.unicom.thi360.support.evidence.EvidenceInspection.Verdict;

import java.nio.charset.StandardCharsets;

class SignatureInspectionTest {
    private final SignatureInspection inspection = new SignatureInspection();

    @Test
    void acceptsFilesWhoseBytesMatchTheDeclaredType() {
        assertThat(inspection.inspect("application/pdf", "%PDF-1.7 body".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo(Verdict.SAFE);
        assertThat(inspection.inspect("image/png", new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0}))
                .isEqualTo(Verdict.SAFE);
        assertThat(inspection.inspect("image/jpeg", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00}))
                .isEqualTo(Verdict.SAFE);
    }

    @Test
    void rejectsMismatchedTruncatedOrUnknownContent() {
        assertThat(inspection.inspect("image/png", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo(Verdict.UNSAFE);
        assertThat(inspection.inspect("application/pdf", new byte[] {'%', 'P'})).isEqualTo(Verdict.UNSAFE);
        assertThat(inspection.inspect("text/plain", "%PDF-".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo(Verdict.UNSAFE);
    }
}
