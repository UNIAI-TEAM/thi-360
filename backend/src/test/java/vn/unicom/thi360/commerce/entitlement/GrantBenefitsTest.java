package vn.unicom.thi360.commerce.entitlement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.entitlement.domain.GrantBenefits;

class GrantBenefitsTest {

    @Test
    void fromSourceKeepsOnlyActiveKeysAndPreservesTrimmedNote() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("aiExplanation", true);
        raw.put("strengthWeakness", false);
        raw.put("retiredFlag", true);
        raw.put("unknownKey", "ignored");
        raw.put("note", "  Ghi chú quyền lợi  ");

        GrantBenefits parsed = GrantBenefits.fromSource(raw);
        assertThat(parsed.aiExplanation()).isTrue();
        assertThat(parsed.strengthWeakness()).isFalse();
        assertThat(parsed.note()).isEqualTo("Ghi chú quyền lợi");

        Map<String, Object> map = parsed.toMap();
        assertThat(map).containsOnlyKeys("aiExplanation", "strengthWeakness", "note");
        assertThat(map).containsEntry("aiExplanation", true);
        assertThat(map).containsEntry("strengthWeakness", false);
        assertThat(map).containsEntry("note", "Ghi chú quyền lợi");
    }

    @Test
    void fromSourceHandlesNullEmptyAndBlankNote() {
        assertThat(GrantBenefits.fromSource(null).toMap())
                .containsExactlyInAnyOrderEntriesOf(Map.of("aiExplanation", false, "strengthWeakness", false));

        Map<String, Object> withBlankNote = new LinkedHashMap<>();
        withBlankNote.put("aiExplanation", false);
        withBlankNote.put("strengthWeakness", true);
        withBlankNote.put("note", "   ");
        withBlankNote.put("extra", 123);

        Map<String, Object> map = GrantBenefits.fromSource(withBlankNote).toMap();
        assertThat(map).containsOnlyKeys("aiExplanation", "strengthWeakness");
        assertThat(map).containsEntry("strengthWeakness", true);
    }
}
