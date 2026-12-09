import { render } from "@testing-library/react";
import { MOTION_DURATION_SPRING_SMOOTH_MS } from "@thi360/ui";
import { describe, expect, it } from "vitest";
import { SORTABLE_SMOOTH_TRANSITION } from "@/lib/motion";
import { StepTransition } from "./step-transition";

describe("StepTransition", () => {
  it("does not animate on initial render, then animates forward or backward by stepIndex", () => {
    const { container, rerender } = render(
      <StepTransition stepKey="general" stepIndex={0}>
        <p>Bước 1</p>
      </StepTransition>,
    );
    let wrapper = container.firstElementChild as HTMLElement;
    expect(wrapper).toHaveAttribute("data-step-direction", "none");
    expect(wrapper.className).not.toContain("admin-step-in-");

    rerender(
      <StepTransition stepKey="structure" stepIndex={1}>
        <p>Bước 2</p>
      </StepTransition>,
    );
    wrapper = container.firstElementChild as HTMLElement;
    expect(wrapper).toHaveAttribute("data-step-direction", "forward");
    expect(wrapper.className).toContain("admin-step-in-forward");

    rerender(
      <StepTransition stepKey="general" stepIndex={0}>
        <p>Bước 1</p>
      </StepTransition>,
    );
    wrapper = container.firstElementChild as HTMLElement;
    expect(wrapper).toHaveAttribute("data-step-direction", "backward");
    expect(wrapper.className).toContain("admin-step-in-backward");
  });
});

describe("SORTABLE_SMOOTH_TRANSITION", () => {
  it("exports smooth spring transition for @dnd-kit/sortable", () => {
    expect(SORTABLE_SMOOTH_TRANSITION).toEqual({
      duration: MOTION_DURATION_SPRING_SMOOTH_MS,
      easing: "var(--ease-spring-smooth)",
    });
  });
});
