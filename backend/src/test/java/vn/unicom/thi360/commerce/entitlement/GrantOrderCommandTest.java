package vn.unicom.thi360.commerce.entitlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;

class GrantOrderCommandTest {

    @Test
    void acceptsSameExamOnDifferentOrderLines() {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID examA = UUID.randomUUID();
        UUID line1 = UUID.randomUUID();
        UUID line2 = UUID.randomUUID();

        GrantOrderCommand command = new GrantOrderCommand(
                orderId,
                "DH261212MULTI1",
                userId,
                List.of(
                        new GrantLine(line1, examA, 1, 2, List.of("OPT-1"), Map.of("aiExplanation", true)),
                        new GrantLine(line2, examA, 1, 2, List.of("OPT-2"), Map.of("aiExplanation", false))));

        assertThat(command.lines()).hasSize(2);
        assertThat(command.lines().get(0).orderLineId()).isEqualTo(line1);
        assertThat(command.lines().get(1).orderLineId()).isEqualTo(line2);
    }

    @Test
    void rejectsDuplicatePairOfOrderLineAndExam() {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID examA = UUID.randomUUID();
        UUID line1 = UUID.randomUUID();

        assertThatThrownBy(() -> new GrantOrderCommand(
                orderId,
                "DH261212DUP001",
                userId,
                List.of(
                        new GrantLine(line1, examA, 1, 2, List.of(), Map.of()),
                        new GrantLine(line1, examA, 1, 1, List.of(), Map.of()))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(examA.toString())
                .hasMessageContaining(line1.toString());
    }

    @Test
    void rejectsDuplicateExamWhenOrderLineIdIsNull() {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID examA = UUID.randomUUID();

        assertThatThrownBy(() -> new GrantOrderCommand(
                orderId,
                "DH261212LEG001",
                userId,
                List.of(
                        new GrantLine(null, examA, 1, 2, List.of(), Map.of()),
                        new GrantLine(null, examA, 1, 1, List.of(), Map.of()))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exam " + examA + " appears twice in the order");
    }

    @Test
    void rejectsMixingNullAndNonNullOrderLineIdForSameExam() {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID examA = UUID.randomUUID();
        UUID line1 = UUID.randomUUID();

        assertThatThrownBy(() -> new GrantOrderCommand(
                orderId,
                "DH261212MIX001",
                userId,
                List.of(
                        new GrantLine(null, examA, 1, 1, List.of(), Map.of()),
                        new GrantLine(line1, examA, 1, 1, List.of(), Map.of()))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exam " + examA + " appears twice in the order");

        assertThatThrownBy(() -> new GrantOrderCommand(
                orderId,
                "DH261212MIX002",
                userId,
                List.of(
                        new GrantLine(line1, examA, 1, 1, List.of(), Map.of()),
                        new GrantLine(null, examA, 1, 1, List.of(), Map.of()))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exam " + examA + " appears twice in the order");
    }

    @Test
    void unsignedUuidOrderMatchesPostgresAcrossHighBitSignBoundary() {
        UUID msbLow = UUID.fromString("7fffffff-0000-4000-8000-000000000001");
        UUID msbHigh = UUID.fromString("80000000-0000-4000-8000-000000000002");
        assertThat(msbLow.compareTo(msbHigh)).isPositive();
        assertThat(EntitlementGrantService.UNSIGNED_UUID_ORDER.compare(msbLow, msbHigh)).isNegative();
        assertThat(List.of(msbHigh, msbLow).stream()
                .sorted(EntitlementGrantService.UNSIGNED_UUID_ORDER)
                .toList()).containsExactly(msbLow, msbHigh);

        UUID lsbLow = UUID.fromString("10000000-0000-4000-7fff-ffffffffffff");
        UUID lsbHigh = UUID.fromString("10000000-0000-4000-8000-000000000000");
        assertThat(lsbLow.compareTo(lsbHigh)).isPositive();
        assertThat(EntitlementGrantService.UNSIGNED_UUID_ORDER.compare(lsbLow, lsbHigh)).isNegative();
    }
}
