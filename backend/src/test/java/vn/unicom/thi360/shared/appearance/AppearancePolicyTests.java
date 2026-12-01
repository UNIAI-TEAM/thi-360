package vn.unicom.thi360.shared.appearance;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import vn.unicom.thi360.shared.appearance.domain.AppearancePolicy;

class AppearancePolicyTests {

    @Test
    void validatesEighteenKnownPresetsAndCustom() {
        assertThat(AppearancePolicy.PRESET_IDS).containsExactlyInAnyOrder(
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
                "amber-tonal");
        assertThat(AppearancePolicy.DEFAULT_PRESET_ID).isEqualTo("ocean-balanced");

        for (String preset : AppearancePolicy.PRESET_IDS) {
            assertThat(AppearancePolicy.isKnownPreset(preset)).isTrue();
            assertThat(AppearancePolicy.isValidPresetOrCustom(preset)).isTrue();
        }
        assertThat(AppearancePolicy.isCustomPreset("custom")).isTrue();
        assertThat(AppearancePolicy.isValidPresetOrCustom("custom")).isTrue();
        assertThat(AppearancePolicy.isValidPresetOrCustom("unknown-preset")).isFalse();
        assertThat(AppearancePolicy.isValidPresetOrCustom("thi360-green")).as("bộ cũ đã bỏ").isFalse();
        assertThat(AppearancePolicy.isValidPresetOrCustom(null)).isFalse();
    }

    @Test
    void validatesHexColorsAndModes() {
        assertThat(AppearancePolicy.isValidHexColor("#059669")).isTrue();
        assertThat(AppearancePolicy.isValidHexColor("#aAbBcC")).isTrue();
        assertThat(AppearancePolicy.isValidHexColor("#12345")).isFalse();
        assertThat(AppearancePolicy.isValidHexColor("059669")).isFalse();
        assertThat(AppearancePolicy.isValidHexColor("#GGGGGG")).isFalse();
        assertThat(AppearancePolicy.isValidHexColor(null)).isFalse();

        assertThat(AppearancePolicy.isValidMode("light")).isTrue();
        assertThat(AppearancePolicy.isValidMode("dark")).isTrue();
        assertThat(AppearancePolicy.isValidMode("system")).isFalse();
        assertThat(AppearancePolicy.isValidMode(null)).isFalse();
    }
}
