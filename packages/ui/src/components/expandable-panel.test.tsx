import { act, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { CollapsibleChevron, ExpandablePanel } from "./expandable-panel";

describe("ExpandablePanel", () => {
  it("starts closed with hidden and inert, without initial-load animation", () => {
    render(
      <ExpandablePanel id="adv" open={false}>
        <p>Advanced filters</p>
      </ExpandablePanel>,
    );
    const panel = document.getElementById("adv")!;
    expect(panel).toHaveAttribute("hidden");
    expect(panel).toHaveAttribute("inert");
    expect(panel).toHaveAttribute("aria-hidden", "true");
    expect(panel).toHaveAttribute("data-open", "false");
    expect(panel).toHaveAttribute("data-state", "closed");
    expect(panel).toHaveAttribute("data-animated", "false");
    expect(screen.getByText("Advanced filters")).not.toBeVisible();
  });

  it("starts open without initial-load animation and leaves overflow visible when settled", () => {
    render(
      <ExpandablePanel id="adv" open>
        <p>Advanced filters</p>
      </ExpandablePanel>,
    );
    const panel = document.getElementById("adv")!;
    expect(panel).not.toHaveAttribute("hidden");
    expect(panel).not.toHaveAttribute("inert");
    expect(panel).toHaveAttribute("data-open", "true");
    expect(panel).toHaveAttribute("data-state", "open");
    expect(panel).toHaveAttribute("data-animated", "false");
    expect(panel).toHaveAttribute("data-settled", "true");
    expect(panel.className).not.toContain("starting:grid-rows-[0fr]");
    expect(panel.className).toContain("grid-cols-1");
    expect(panel.firstElementChild?.className).toContain("min-w-0");
    expect(screen.getByText("Advanced filters")).toBeVisible();
  });

  it("animates on toggle, hides cleanly on close, and supports interrupting mid-close", async () => {
    const { rerender } = render(
      <ExpandablePanel id="adv" open={false}>
        <button type="button">Action</button>
      </ExpandablePanel>,
    );
    const panel = document.getElementById("adv")!;

    rerender(
      <ExpandablePanel id="adv" open>
        <button type="button">Action</button>
      </ExpandablePanel>,
    );
    expect(panel).not.toHaveAttribute("hidden");
    expect(panel).toHaveAttribute("data-open", "true");
    expect(panel).toHaveAttribute("data-animated", "true");
    expect(panel.className).toContain("motion-safe:starting:grid-rows-[0fr]");
    expect(screen.getByRole("button", { name: "Action" })).toBeVisible();

    let resolveClose!: () => void;
    const finished = new Promise<void>((resolve) => {
      resolveClose = resolve;
    });
    panel.getAnimations = () => [{ playState: "running", finished } as unknown as Animation];

    // Close: immediately inert/aria-hidden, kept visible while CSS transition runs.
    rerender(
      <ExpandablePanel id="adv" open={false}>
        <button type="button">Action</button>
      </ExpandablePanel>,
    );
    expect(panel).toHaveAttribute("inert");
    expect(panel).toHaveAttribute("data-open", "false");
    expect(panel).toHaveAttribute("data-state", "closed");
    expect(panel).not.toHaveAttribute("hidden");

    // Interrupt mid-close by reopening before transition resolves.
    rerender(
      <ExpandablePanel id="adv" open>
        <button type="button">Action</button>
      </ExpandablePanel>,
    );
    await act(async () => {
      resolveClose();
      await Promise.resolve();
    });
    expect(panel).not.toHaveAttribute("hidden");
    expect(panel).toHaveAttribute("data-open", "true");
  });

  it("hides immediately on close when there are no running CSS animations (reduced motion / jsdom)", () => {
    const { rerender } = render(
      <ExpandablePanel id="adv" open>
        <p>Body</p>
      </ExpandablePanel>,
    );
    const panel = document.getElementById("adv")!;
    rerender(
      <ExpandablePanel id="adv" open={false}>
        <p>Body</p>
      </ExpandablePanel>,
    );
    expect(panel).toHaveAttribute("hidden");
    expect(screen.getByText("Body")).not.toBeVisible();
  });

  it("unmounts children when closed at rest with keepMounted={false} and skips lazy render callback", () => {
    const renderBody = vi.fn(() => <p>Lazy body</p>);
    const { rerender } = render(
      <ExpandablePanel id="lazy" open={false} keepMounted={false}>
        {renderBody}
      </ExpandablePanel>,
    );
    expect(renderBody).not.toHaveBeenCalled();
    expect(screen.queryByText("Lazy body")).toBeNull();
    expect(document.getElementById("lazy")).toHaveAttribute("hidden");

    rerender(
      <ExpandablePanel id="lazy" open keepMounted={false}>
        {renderBody}
      </ExpandablePanel>,
    );
    expect(renderBody).toHaveBeenCalled();
    expect(screen.getByText("Lazy body")).toBeVisible();
  });

  it("returns null when closed with unmountOnExit and preserves snapshot during close when preserveContentOnClose is enabled", async () => {
    const { rerender } = render(
      <ExpandablePanel id="branch" open={false} keepMounted={false} unmountOnExit preserveContentOnClose>
        {null}
      </ExpandablePanel>,
    );
    expect(document.getElementById("branch")).toBeNull();

    rerender(
      <ExpandablePanel id="branch" open keepMounted={false} unmountOnExit preserveContentOnClose>
        <p>Snapshot content</p>
      </ExpandablePanel>,
    );
    const panel = document.getElementById("branch")!;
    expect(screen.getByText("Snapshot content")).toBeVisible();

    let finishClose!: () => void;
    const finished = new Promise<void>((resolve) => {
      finishClose = resolve;
    });
    panel.getAnimations = () => [{ finished } as unknown as Animation];

    // Caller removes children at the same time it sets open={false}.
    rerender(
      <ExpandablePanel id="branch" open={false} keepMounted={false} unmountOnExit preserveContentOnClose>
        {null}
      </ExpandablePanel>,
    );
    expect(screen.getByText("Snapshot content")).toBeInTheDocument();

    await act(async () => {
      finishClose();
      await finished;
    });
    expect(document.getElementById("branch")).toBeNull();
  });
});

describe("CollapsibleChevron", () => {
  it("uses smooth spring tokens when open, fast ease-in when closed, and respects reduced motion", () => {
    const { container, rerender } = render(<CollapsibleChevron open={false} />);
    const svg = container.querySelector("svg")!;
    expect(svg.getAttribute("class")).toContain("transition-transform");
    expect(svg.getAttribute("class")).toContain("duration-(--duration-base)");
    expect(svg.getAttribute("class")).toContain("ease-(--ease-in)");
    expect(svg.getAttribute("class")).toContain("motion-reduce:transition-none");
    expect(svg.getAttribute("class")).not.toContain("rotate-180");

    rerender(<CollapsibleChevron open />);
    expect(svg.getAttribute("class")).toContain("rotate-180");
    expect(svg.getAttribute("class")).toContain("duration-(--duration-spring-smooth)");
    expect(svg.getAttribute("class")).toContain("ease-(--ease-spring-smooth)");

    rerender(<CollapsibleChevron open direction="right" />);
    expect(container.querySelector("svg")!.getAttribute("class")).toContain("rotate-90");
  });
});
