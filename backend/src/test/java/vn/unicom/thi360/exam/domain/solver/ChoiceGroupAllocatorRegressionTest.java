package vn.unicom.thi360.exam.domain.solver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChoiceGroupAllocatorRegressionTest {
    @Test
    void scienceGroupSplits() {
        SectionOnPath physics = section("PHY", "NATURAL");
        SectionOnPath chemistry = section("CHEM", "NATURAL");
        SectionOnPath biology = section("BIO", "NATURAL");
        SectionOnPath history = section("HIST", "SOCIAL");
        SectionOnPath geography = section("GEO", "SOCIAL");
        SubjectChoice choice = new SubjectChoice("science", List.of(physics, chemistry, biology,
                history, geography), 3, List.of(17, 17, 16));
        ChoiceGroupAllocator allocator = new ChoiceGroupAllocator();
        assertThat(allocator.allocations(choice, List.of(physics, chemistry, history)).getFirst())
                .containsExactly(17, 17, 17);
        assertThat(allocator.select(choice, List.of(physics, chemistry, history), 0))
                .containsExactly(17, 17, 16);
        assertThat(allocator.select(choice, List.of(biology, history, geography), 0))
                .containsExactly(16, 17, 17);
        assertThat(allocator.allocations(choice, List.of(physics, chemistry, biology)))
                .singleElement().satisfies(counts -> assertThat(counts).containsExactly(17, 17, 17));
        assertThat(choice.picks(allocator)).hasSize(10);
        assertThat(allocator.select(choice, List.of(physics, chemistry, biology), 42))
                .containsExactly(allocator.select(choice, List.of(physics, chemistry, biology), 42));
    }

    @Test
    void nullGroupActsAsOneSharedGroup() {
        // môn không khai báo choiceGroup: một nhóm chung, mọi môn một lượt nhận low (k bất kỳ)
        SectionOnPath cs0 = section("CS0", null);
        SectionOnPath cs1 = section("CS1", null);
        SectionOnPath cs2 = section("CS2", null);
        SubjectChoice choice = new SubjectChoice("opt-sc", List.of(cs0, cs1, cs2), 2, List.of(2, 1));
        ChoiceGroupAllocator allocator = new ChoiceGroupAllocator();
        List<int[]> all = allocator.allocations(choice, List.of(cs0, cs2));
        assertThat(all).singleElement().satisfies(counts -> assertThat(counts).containsExactly(2, 2));
        assertThat(allocator.select(choice, List.of(cs0, cs2), 7))
                .containsExactly(allocator.select(choice, List.of(cs0, cs2), 7));
    }

    @Test
    void nullMixedWithNamedGroupRejected() {
        SectionOnPath cs0 = section("CS0", null);
        SectionOnPath phy = section("PHY", "NATURAL");
        SubjectChoice choice = new SubjectChoice("opt-mix", List.of(cs0, phy), 2, List.of(2, 1));
        ChoiceGroupAllocator allocator = new ChoiceGroupAllocator();
        assertThatThrownBy(() -> allocator.allocations(choice, List.of(cs0, phy)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mixedNamedGroupsSupportEditedChooseSubjectsAndCounts() {
        SectionOnPath phy = section("PHY", "NATURAL");
        SectionOnPath chem = section("CHEM", "NATURAL");
        SectionOnPath bio = section("BIO", "NATURAL");
        SectionOnPath hist = section("HIST", "SOCIAL");
        SectionOnPath geo = section("GEO", "SOCIAL");
        ChoiceGroupAllocator allocator = new ChoiceGroupAllocator();

        // Chọn 2 môn (đều 25 câu hoặc lệch 1 câu [23, 22]) với nhóm NATURAL/SOCIAL
        SubjectChoice uniformTwo = new SubjectChoice("opt-2-even", List.of(phy, hist), 2, List.of(25, 25));
        assertThat(allocator.allocations(uniformTwo, List.of(phy, hist)))
                .singleElement().satisfies(counts -> assertThat(counts).containsExactly(25, 25));

        SubjectChoice splitTwo = new SubjectChoice("opt-2-split", List.of(phy, hist), 2, List.of(23, 22));
        assertThat(allocator.allocations(splitTwo, List.of(phy, hist)))
                .singleElement().satisfies(counts -> assertThat(counts).containsExactly(23, 23));
        int[] selectedTwo = allocator.select(splitTwo, List.of(phy, hist), 5);
        assertThat(selectedTwo[0] + selectedTwo[1]).isEqualTo(45);

        // Chọn 4 môn với 2 môn ít hơn ([13, 13, 12, 12]) và 1 môn ít hơn theo nhóm thiểu số ([13, 13, 13, 12])
        SubjectChoice fourEvenSplit = new SubjectChoice("opt-4-split",
                List.of(phy, chem, bio, hist, geo), 4, List.of(13, 13, 12, 12));
        assertThat(allocator.select(fourEvenSplit, List.of(phy, chem, hist, geo), 0))
                .hasSize(4);
        int sumFour = 0;
        for (int c : allocator.select(fourEvenSplit, List.of(phy, chem, hist, geo), 0)) sumFour += c;
        assertThat(sumFour).isEqualTo(50);

        SubjectChoice fourMinority = new SubjectChoice("opt-4-min",
                List.of(phy, chem, bio, hist, geo), 4, List.of(13, 13, 13, 12));
        // 3 NATURAL + 1 SOCIAL -> nhóm thiểu số (SOCIAL, cỡ 1 == lowCount 1) nhận 12
        assertThat(allocator.select(fourMinority, List.of(phy, chem, bio, hist), 0))
                .containsExactly(13, 13, 13, 12);

        // Chênh lệch > 1 câu giữa các lượt vẫn bị từ chối
        SubjectChoice gapTwo = new SubjectChoice("opt-gap", List.of(phy, hist), 2, List.of(26, 24));
        assertThatThrownBy(() -> allocator.allocations(gapTwo, List.of(phy, hist)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static SectionOnPath section(String code, String group) {
        return new SectionOnPath(code, code, null, SubjectQuota.NONE,
                List.of(GroupQuota.remainder(code)), group);
    }
}
