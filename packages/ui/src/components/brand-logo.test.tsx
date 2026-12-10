import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { BrandLogo, BrandWordmark } from "./brand-logo";

describe("BrandLogo", () => {
  it("is decorative by default and draws the blue ring and orange tick", () => {
    const { container } = render(<BrandLogo />);
    const svg = container.querySelector("svg");
    expect(svg).toHaveAttribute("aria-hidden", "true");
    expect(svg).not.toHaveAttribute("role");
    expect([...container.querySelectorAll("path")].map((path) => path.getAttribute("fill"))).toEqual([
      "#058AFC",
      "#FB7409",
    ]);
  });

  it("exposes role=img and aria-label when label is provided", () => {
    render(<BrandLogo label="Thi360" />);
    const logo = screen.getByRole("img", { name: "Thi360" });
    expect(logo).not.toHaveAttribute("aria-hidden");
  });
});

describe("BrandWordmark", () => {
  it("renders the horizontal lockup inline with an accessible name", () => {
    render(<BrandWordmark alt="Thi360" />);
    const logo = screen.getByRole("img", { name: "Thi360" });
    expect(logo.tagName.toLowerCase()).toBe("svg");
    expect(logo).toHaveAttribute("viewBox", "0 0 1946 490");
    expect(logo).not.toHaveAttribute("aria-hidden");
  });

  it("switches the 'thi' letters to white under the dark theme instead of adding a light backing", () => {
    const { container } = render(<BrandWordmark alt="Thi360" />);
    const ink = container.querySelector("path[class]");
    expect(ink).toHaveClass("fill-[#071940]", "[[data-theme='dark']_&]:fill-white");
    expect(container.querySelector("svg")?.getAttribute("class")).not.toContain("bg-white");
  });

  it("keeps the 'thi' letters white on a fixed dark background", () => {
    const { container } = render(<BrandWordmark alt="Thi360" tone="onDark" />);
    const ink = container.querySelector("path[class]");
    expect(ink).toHaveClass("fill-white");
    expect(ink).not.toHaveClass("fill-[#071940]");
  });

  it("marks empty alt wordmarks as aria-hidden", () => {
    const { container } = render(<BrandWordmark alt="" />);
    const svg = container.querySelector("svg");
    expect(svg).toHaveAttribute("aria-hidden", "true");
    expect(svg).not.toHaveAttribute("role");
  });
});
