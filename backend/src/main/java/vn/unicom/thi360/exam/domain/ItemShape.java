package vn.unicom.thi360.exam.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** {@code statementsIn} and {@code optionsIn} accept a set of values and exclude the single-value field of the same name. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ItemShape(Integer statements, Integer leftItems, Integer rightItems, Integer options,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Integer> statementsIn,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Integer> optionsIn) {
    public ItemShape {
        statementsIn = statementsIn == null ? List.of() : List.copyOf(statementsIn);
        optionsIn = optionsIn == null ? List.of() : List.copyOf(optionsIn);
    }

    public ItemShape(Integer statements, Integer leftItems, Integer rightItems, Integer options) {
        this(statements, leftItems, rightItems, options, null, null);
    }

    public ItemShape(Integer statements, Integer leftItems, Integer rightItems) {
        this(statements, leftItems, rightItems, null);
    }
}
