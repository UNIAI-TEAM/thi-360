package vn.unicom.thi360.attempt.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.unicom.thi360.attempt.domain.grading.GradingAccessPolicy;
import vn.unicom.thi360.attempt.domain.grading.GradingAccessPolicy.Actor;
import vn.unicom.thi360.attempt.domain.grading.GradingAccessPolicy.Assignment;
import vn.unicom.thi360.attempt.domain.grading.ItemAccess;
import vn.unicom.thi360.identity.spi.Permissions;

class GradingAccessPolicyTest {

    private static final UUID SELF_ID = UUID.fromString("00000000-0000-7000-8000-000000000101");
    private static final UUID OTHER_ID = UUID.fromString("00000000-0000-7000-8000-000000000202");

    private enum Slot {
        UNASSIGNED,
        SELF,
        OTHER
    }

    @ParameterizedTest(name = "{0} x {1} -> {2}")
    @MethodSource("r9Matrix")
    void evaluatesFullR9Matrix(String roleLabel, Actor actor, Slot slot, ItemAccess expected) {
        Assignment assignment = switch (slot) {
            case UNASSIGNED -> Assignment.UNASSIGNED;
            case SELF -> new Assignment(SELF_ID);
            case OTHER -> new Assignment(OTHER_ID);
        };

        ItemAccess actual = GradingAccessPolicy.of(actor, assignment);
        assertThat(actual).isEqualTo(expected);
        assertThat(actual.canRead()).isEqualTo(!(expected instanceof ItemAccess.Hidden));
        assertThat(actual.canGrade()).isEqualTo(expected instanceof ItemAccess.Gradable);

        if (slot == Slot.UNASSIGNED) {
            assertThat(GradingAccessPolicy.of(actor, null)).isEqualTo(expected);
        }
    }

    @Test
    void actorOfResolvesPermissionsFromCodes() {
        Actor modifyOnly = Actor.of(SELF_ID, false, List.of(Permissions.GRADING_MODIFY));
        assertThat(GradingAccessPolicy.of(modifyOnly, Assignment.UNASSIGNED)).isEqualTo(ItemAccess.GRADABLE);
        assertThat(GradingAccessPolicy.of(modifyOnly, new Assignment(SELF_ID))).isEqualTo(ItemAccess.GRADABLE);
        assertThat(GradingAccessPolicy.of(modifyOnly, new Assignment(OTHER_ID))).isEqualTo(ItemAccess.HIDDEN);

        Actor manageOnly = Actor.of(SELF_ID, false, List.of(Permissions.GRADING_MANAGE));
        assertThat(GradingAccessPolicy.of(manageOnly, new Assignment(OTHER_ID))).isEqualTo(ItemAccess.READ_ONLY);

        Actor platform = Actor.of(SELF_ID, true, List.of());
        assertThat(GradingAccessPolicy.of(platform, new Assignment(OTHER_ID))).isEqualTo(ItemAccess.GRADABLE);
    }

    private static Stream<Arguments> r9Matrix() {
        Actor none = new Actor(SELF_ID, false, false, false, false);
        Actor viewOnly = new Actor(SELF_ID, false, true, false, false);
        Actor modifyOnly = new Actor(SELF_ID, false, false, true, false);
        Actor viewAndModify = new Actor(SELF_ID, false, true, true, false);
        Actor manageOnly = new Actor(SELF_ID, false, false, false, true);
        Actor manageAndView = new Actor(SELF_ID, false, true, false, true);
        Actor manageAndModify = new Actor(SELF_ID, false, false, true, true);
        Actor allThree = new Actor(SELF_ID, false, true, true, true);
        Actor platformAdmin = new Actor(SELF_ID, true, false, false, false);

        return Stream.of(
                Arguments.of("NONE", none, Slot.UNASSIGNED, ItemAccess.HIDDEN),
                Arguments.of("NONE", none, Slot.SELF, ItemAccess.HIDDEN),
                Arguments.of("NONE", none, Slot.OTHER, ItemAccess.HIDDEN),

                Arguments.of("VIEW", viewOnly, Slot.UNASSIGNED, ItemAccess.READ_ONLY),
                Arguments.of("VIEW", viewOnly, Slot.SELF, ItemAccess.READ_ONLY),
                Arguments.of("VIEW", viewOnly, Slot.OTHER, ItemAccess.HIDDEN),

                Arguments.of("MODIFY_WITHOUT_VIEW", modifyOnly, Slot.UNASSIGNED, ItemAccess.GRADABLE),
                Arguments.of("MODIFY_WITHOUT_VIEW", modifyOnly, Slot.SELF, ItemAccess.GRADABLE),
                Arguments.of("MODIFY_WITHOUT_VIEW", modifyOnly, Slot.OTHER, ItemAccess.HIDDEN),

                Arguments.of("VIEW+MODIFY", viewAndModify, Slot.UNASSIGNED, ItemAccess.GRADABLE),
                Arguments.of("VIEW+MODIFY", viewAndModify, Slot.SELF, ItemAccess.GRADABLE),
                Arguments.of("VIEW+MODIFY", viewAndModify, Slot.OTHER, ItemAccess.HIDDEN),

                Arguments.of("MANAGE", manageOnly, Slot.UNASSIGNED, ItemAccess.READ_ONLY),
                Arguments.of("MANAGE", manageOnly, Slot.SELF, ItemAccess.READ_ONLY),
                Arguments.of("MANAGE", manageOnly, Slot.OTHER, ItemAccess.READ_ONLY),

                Arguments.of("MANAGE+VIEW", manageAndView, Slot.UNASSIGNED, ItemAccess.READ_ONLY),
                Arguments.of("MANAGE+VIEW", manageAndView, Slot.SELF, ItemAccess.READ_ONLY),
                Arguments.of("MANAGE+VIEW", manageAndView, Slot.OTHER, ItemAccess.READ_ONLY),

                Arguments.of("MANAGE+MODIFY", manageAndModify, Slot.UNASSIGNED, ItemAccess.GRADABLE),
                Arguments.of("MANAGE+MODIFY", manageAndModify, Slot.SELF, ItemAccess.GRADABLE),
                Arguments.of("MANAGE+MODIFY", manageAndModify, Slot.OTHER, ItemAccess.READ_ONLY),

                Arguments.of("VIEW+MODIFY+MANAGE", allThree, Slot.UNASSIGNED, ItemAccess.GRADABLE),
                Arguments.of("VIEW+MODIFY+MANAGE", allThree, Slot.SELF, ItemAccess.GRADABLE),
                Arguments.of("VIEW+MODIFY+MANAGE", allThree, Slot.OTHER, ItemAccess.READ_ONLY),

                Arguments.of("PLATFORM_ADMIN", platformAdmin, Slot.UNASSIGNED, ItemAccess.GRADABLE),
                Arguments.of("PLATFORM_ADMIN", platformAdmin, Slot.SELF, ItemAccess.GRADABLE),
                Arguments.of("PLATFORM_ADMIN", platformAdmin, Slot.OTHER, ItemAccess.GRADABLE));
    }
}
