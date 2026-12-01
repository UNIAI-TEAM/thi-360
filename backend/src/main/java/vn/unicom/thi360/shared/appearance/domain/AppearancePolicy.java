package vn.unicom.thi360.shared.appearance.domain;

import java.util.Set;
import java.util.regex.Pattern;

public final class AppearancePolicy {

    public static final String SETTING_KEY = "appearance";
    public static final String DEFAULT_PRESET_ID = "ocean-balanced";
    public static final String DEFAULT_MODE = "light";
    public static final String CUSTOM_PRESET_ID = "custom";

    /** 18 bộ phối màu UNI-2966: 6 tông × 3 nhóm (balanced, harmonious, tonal). */
    public static final Set<String> PRESET_IDS = Set.of(
            "ocean-balanced",
            "navy-balanced",
            "mint-balanced",
            "rose-balanced",
            "lavender-balanced",
            "amber-balanced",
            "ocean-harmonious",
            "navy-harmonious",
            "mint-harmonious",
            "rose-harmonious",
            "lavender-harmonious",
            "amber-harmonious",
            "ocean-tonal",
            "navy-tonal",
            "mint-tonal",
            "rose-tonal",
            "lavender-tonal",
            "amber-tonal"
    );

    public static final Set<String> MODES = Set.of("light", "dark");

    public static final Pattern HEX_COLOR_PATTERN = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    private AppearancePolicy() {
    }

    public static boolean isKnownPreset(String presetId) {
        return presetId != null && PRESET_IDS.contains(presetId);
    }

    public static boolean isCustomPreset(String presetId) {
        return CUSTOM_PRESET_ID.equals(presetId);
    }

    public static boolean isValidPresetOrCustom(String presetId) {
        return isKnownPreset(presetId) || isCustomPreset(presetId);
    }

    public static boolean isValidMode(String mode) {
        return mode != null && MODES.contains(mode);
    }

    public static boolean isValidHexColor(String hex) {
        return hex != null && HEX_COLOR_PATTERN.matcher(hex).matches();
    }
}
