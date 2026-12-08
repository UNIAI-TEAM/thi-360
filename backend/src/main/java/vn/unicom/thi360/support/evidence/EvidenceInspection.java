package vn.unicom.thi360.support.evidence;

/**
 * A configured provider checks the complete format and content for safety, separately from privacy
 * reporting.
 */
public interface EvidenceInspection {
    enum Verdict {
        SAFE,
        UNSAFE,
        UNAVAILABLE
    }

    Verdict inspect(String mediaType, byte[] bytes);
}
