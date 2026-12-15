import { fireEvent } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { FULL_CARD } from "@/test/storefront-fixtures";
import { ProductCover } from "./product-cover";
import type { FocusPoint } from "./types";

function cover(
  code: string,
  format: string,
  coverUrl?: string | null,
  options: { coverFocus?: FocusPoint | null; detail?: boolean } = {},
) {
  return (
    <ProductCover
      product={{
        ...FULL_CARD,
        examKind: { ...FULL_CARD.examKind, code },
        format,
        coverUrl,
        coverFocus: options.coverFocus,
      }}
      detail={options.detail}
    />
  );
}

describe("ProductCover", () => {
  it.each([
    ["HSA", "FULL", "HSA"], [" qda ", "FULL", "QDA"], ["THPTQG", "FULL", "THPTQG"],
    ["hsa", " part ", "HSA/PART"], ["BCA", "FULL", "BCA"], ["VACT", "FULL", "VACT"],
    ["SPT", "SUBJECT", "SPT"], ["SP2E", "FULL", "SP2E"], ["HSCA", "FULL", "HSCA"], ["VSAT", "PART", "VSAT"],
    ["TSA", "FULL", "TSA"],
  ])("%s/%s uses the approved print %s when there is no upload", (kind, format, preset) => {
    const { container } = renderWithProviders(cover(kind, format, null));
    const print = container.querySelector("svg")!;
    expect(print).toHaveAttribute("data-cover-preset", preset);
    expect(print.querySelector("text")).toHaveTextContent(kind.trim().toUpperCase());
    expect(print.closest('[aria-hidden="true"]')).not.toBeNull();
    expect(container.querySelector("img")).toBeNull();
  });

  it("an unrecognised exam and a bundle use distinct localized covers", () => {
    const { container, rerender } = renderWithProviders(cover("UNLISTED", "FULL", "   "), {
      locale: "en", messages: enMessages,
    });
    expect(container.querySelector('[data-cover-preset="DEFAULT"] text')).toHaveTextContent("Exam");
    rerender(cover("UNLISTED", "BUNDLE"));
    expect(container.querySelector('[data-cover-preset="BUNDLE"] text')).toHaveTextContent("Exam bundle");
  });

  it("prefers a trimmed upload URL and tries a replacement after the previous image fails", () => {
    const { container, rerender } = renderWithProviders(cover("HSA", "PART", "  /covers/first  "));
    const image = container.querySelector("img")!;
    expect(image).toHaveAttribute("src", "/covers/first");
    expect(image).toHaveAttribute("alt", "");
    expect(image).toHaveAttribute("loading", "lazy");
    expect(container.querySelector("svg")).toBeNull();

    fireEvent.error(image);
    expect(container.querySelector('[data-cover-preset="HSA/PART"]')).toBeInTheDocument();
    expect(container.querySelector("img")).toBeNull();
    rerender(cover("HSA", "PART", "/covers/replacement"));
    expect(container.querySelector("img")).toHaveAttribute("src", "/covers/replacement");
    expect(container.querySelector("svg")).toBeNull();
  });

  it("falls back to the printed cover immediately when the image already failed before hydration", () => {
    const complete = vi.spyOn(HTMLImageElement.prototype, "complete", "get").mockReturnValue(true);
    const naturalWidth = vi.spyOn(HTMLImageElement.prototype, "naturalWidth", "get").mockReturnValue(0);
    try {
      const { container } = renderWithProviders(cover("HSA", "PART", "/covers/broken-before-hydrate"));
      expect(container.querySelector("img")).toBeNull();
      expect(container.querySelector('[data-cover-preset="HSA/PART"]')).toBeInTheDocument();
    } finally {
      complete.mockRestore();
      naturalWidth.mockRestore();
    }
  });

  it("applies saved focus to card and detail covers and defaults to center when missing", () => {
    const { container, rerender } = renderWithProviders(
      cover("HSA", "FULL", "/covers/focus-1", { coverFocus: { x: 0.25, y: 0.8 } }),
    );
    const cardImage = container.querySelector("img")!;
    expect(cardImage.style.objectPosition).toBe("25% 80%");
    expect(cardImage).toHaveAttribute("loading", "lazy");

    rerender(cover("HSA", "FULL", "/covers/focus-1", { coverFocus: { x: 0.5, y: 0 }, detail: true }));
    const detailImage = container.querySelector("img")!;
    expect(detailImage.style.objectPosition).toBe("50% 0%");
    expect(detailImage).toHaveAttribute("loading", "eager");

    rerender(cover("HSA", "FULL", "/covers/focus-1", { coverFocus: { x: 0.5, y: 1 }, detail: true }));
    expect(container.querySelector("img")!.style.objectPosition).toBe("50% 100%");

    rerender(cover("HSA", "FULL", "/covers/focus-1", { coverFocus: null }));
    expect(container.querySelector("img")!.style.objectPosition).toBe("50% 50%");

    rerender(cover("HSA", "FULL", "/covers/focus-1"));
    expect(container.querySelector("img")!.style.objectPosition).toBe("50% 50%");
  });

  it("keeps printed fallback and error recovery unchanged when coverFocus is provided", () => {
    const { container, rerender } = renderWithProviders(
      cover("HSA", "FULL", null, { coverFocus: { x: 0.1, y: 0.9 } }),
    );
    expect(container.querySelector("img")).toBeNull();
    expect(container.querySelector('[data-cover-preset="HSA"]')).toBeInTheDocument();

    rerender(cover("HSA", "FULL", "/covers/broken-focus", { coverFocus: { x: 0.1, y: 0.9 } }));
    const image = container.querySelector("img")!;
    expect(image.style.objectPosition).toBe("10% 90%");
    fireEvent.error(image);
    expect(container.querySelector("img")).toBeNull();
    expect(container.querySelector('[data-cover-preset="HSA"]')).toBeInTheDocument();
  });
});
