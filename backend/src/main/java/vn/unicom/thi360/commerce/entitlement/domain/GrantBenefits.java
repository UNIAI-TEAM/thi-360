package vn.unicom.thi360.commerce.entitlement.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Active benefit keys carried on newly issued entitlement grants and API benefit maps.
 * Unknown or retired keys from historical JSONB sources are dropped while preserving {@code note}.
 */
public record GrantBenefits(boolean aiExplanation, boolean strengthWeakness, String note) {

    public static final String KEY_AI_EXPLANATION = "aiExplanation";
    public static final String KEY_STRENGTH_WEAKNESS = "strengthWeakness";
    public static final String KEY_NOTE = "note";

    public GrantBenefits {
        note = normalizeNote(note);
    }

    public static GrantBenefits of(boolean aiExplanation, boolean strengthWeakness, String note) {
        return new GrantBenefits(aiExplanation, strengthWeakness, note);
    }

    public static GrantBenefits fromSource(Map<String, ?> source) {
        if (source == null || source.isEmpty()) {
            return new GrantBenefits(false, false, null);
        }
        boolean aiExplanation = readBoolean(source.get(KEY_AI_EXPLANATION));
        boolean strengthWeakness = readBoolean(source.get(KEY_STRENGTH_WEAKNESS));
        String note = readString(source.get(KEY_NOTE));
        return new GrantBenefits(aiExplanation, strengthWeakness, note);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>(3);
        map.put(KEY_AI_EXPLANATION, aiExplanation);
        map.put(KEY_STRENGTH_WEAKNESS, strengthWeakness);
        if (note != null) {
            map.put(KEY_NOTE, note);
        }
        return Collections.unmodifiableMap(map);
    }

    private static boolean readBoolean(Object raw) {
        if (raw instanceof Boolean b) {
            return b;
        }
        if (raw instanceof String s) {
            return Boolean.parseBoolean(s.trim());
        }
        return false;
    }

    private static String readString(Object raw) {
        if (raw instanceof String s) {
            return normalizeNote(s);
        }
        return null;
    }

    private static String normalizeNote(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
