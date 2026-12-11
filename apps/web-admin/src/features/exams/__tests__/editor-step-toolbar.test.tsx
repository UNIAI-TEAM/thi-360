import { Button } from "@thi360/ui";
import { act, render, screen } from "@testing-library/react";
import { NextIntlClientProvider } from "next-intl";
import { APP_TIME_ZONE, INTL_FORMATS } from "@thi360/web-kit/preferences";
import type { ReactElement } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { EditorStepToolbar } from "../components/editor-step-toolbar";

function renderLocale(ui: ReactElement, locale: "vi" | "en" = "vi") {
  return render(
    <NextIntlClientProvider
      locale={locale === "en" ? "en-GB" : "vi"}
      messages={locale === "en" ? enMessages : viMessages}
      timeZone={APP_TIME_ZONE}
      formats={INTL_FORMATS}
    >
      {ui}
    </NextIntlClientProvider>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("EditorStepToolbar (UNI-3228)", () => {
  it("vi: hiện tên bước 'Bước n/5 · <tên bước>' và đầy đủ trạng thái lưu (đã lưu HH:mm, đã lưu không giờ, chưa lưu, đang lưu, bài mới)", () => {
    const { rerender } = renderLocale(
      <EditorStepToolbar
        testId="step-bar"
        step="general"
        // 07:35 UTC = 14:35 Asia/Ho_Chi_Minh
        saveStatus={{ state: "saved", savedAt: "2026-12-11T07:35:00Z" }}
      >
        <Button size="sm">Tiếp tục: Cấu trúc và ma trận</Button>
      </EditorStepToolbar>,
    );

    const bar = screen.getByTestId("step-bar");
    const inner = bar.querySelector('[data-slot="sticky-bar-inner"]') as HTMLElement;
    expect(bar).toHaveClass("sticky");
    expect(bar.className).not.toMatch(/-mx-/);
    expect(bar.style.top).toBe("8px");
    expect(inner).toHaveClass("bg-surface", "rounded-lg", "border", "border-border-strong", "px-4", "sm:px-5", "shadow-none");
    expect(inner.className).not.toMatch(/bg-surface\/\d+|backdrop-blur/);

    const context = screen.getByTestId("editor-step-context");
    expect(context).toHaveTextContent("Bước 1/5");
    expect(context).toHaveTextContent("Thông tin chung");

    const status = screen.getByTestId("editor-save-status");
    expect(status).toHaveAttribute("data-save-state", "saved");
    expect(status).toHaveTextContent("Đã lưu 14:35");

    // Không có thời điểm lưu -> chỉ hiện "Đã lưu", không bịa giờ.
    rerender(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE} formats={INTL_FORMATS}>
        <EditorStepToolbar testId="step-bar" step="scoring" saveStatus={{ state: "saved", savedAt: null }}>
          <Button size="sm">Tiếp tục</Button>
        </EditorStepToolbar>
      </NextIntlClientProvider>,
    );
    expect(screen.getByTestId("editor-step-context")).toHaveTextContent("Bước 3/5");
    expect(screen.getByTestId("editor-step-context")).toHaveTextContent("Thiết lập điểm");
    expect(screen.getByTestId("editor-save-status")).toHaveTextContent(/^Đã lưu$/);

    // Có thay đổi chưa lưu -> hiện chấm vàng + văn bản tương ứng.
    rerender(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE} formats={INTL_FORMATS}>
        <EditorStepToolbar testId="step-bar" step="listing" saveStatus={{ state: "unsaved" }}>
          <Button size="sm">Tiếp tục</Button>
        </EditorStepToolbar>
      </NextIntlClientProvider>,
    );
    expect(screen.getByTestId("editor-step-context")).toHaveTextContent("Bước 4/5");
    expect(screen.getByTestId("editor-step-context")).toHaveTextContent("Thông tin bán");
    expect(screen.getByTestId("editor-save-status")).toHaveAttribute("data-save-state", "unsaved");
    expect(screen.getByTestId("editor-save-status")).toHaveTextContent("Có thay đổi chưa lưu");

    // Đang lưu…
    rerender(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE} formats={INTL_FORMATS}>
        <EditorStepToolbar testId="step-bar" step="listing" saveStatus={{ state: "saving" }}>
          <Button size="sm">Tiếp tục</Button>
        </EditorStepToolbar>
      </NextIntlClientProvider>,
    );
    expect(screen.getByTestId("editor-save-status")).toHaveAttribute("data-save-state", "saving");
    expect(screen.getByTestId("editor-save-status")).toHaveTextContent("Đang lưu…");

    // Bản nháp tạo mới chưa từng lưu.
    rerender(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE} formats={INTL_FORMATS}>
        <EditorStepToolbar testId="step-bar" step="general" saveStatus={{ state: "new" }}>
          <Button size="sm">Tiếp tục</Button>
        </EditorStepToolbar>
      </NextIntlClientProvider>,
    );
    expect(screen.getByTestId("editor-save-status")).toHaveAttribute("data-save-state", "new");
    expect(screen.getByTestId("editor-save-status")).toHaveTextContent("Chưa lưu");
  });

  it("en: dịch đầy đủ tên bước và trạng thái lưu sang tiếng Anh, không trộn ngôn ngữ", () => {
    renderLocale(
      <EditorStepToolbar
        testId="step-bar"
        step="general"
        saveStatus={{ state: "saved", savedAt: "2026-12-11T02:05:00Z" }}
      >
        <Button size="sm">Continue</Button>
      </EditorStepToolbar>,
      "en",
    );

    const context = screen.getByTestId("editor-step-context");
    expect(context).toHaveTextContent("Step 1/5");
    expect(context).toHaveTextContent("General information");
    expect(screen.getByTestId("editor-save-status")).toHaveTextContent("Saved 09:05");
  });

  it("bật bóng shadow-md khi đang dính qua IntersectionObserver", () => {
    let observerCb: IntersectionObserverCallback | null = null;
    let observedTarget: Element | null = null;
    class FakeIO implements IntersectionObserver {
      readonly root = null;
      readonly rootMargin = "";
      readonly thresholds = [1];
      constructor(cb: IntersectionObserverCallback) {
        observerCb = cb;
      }
      observe(el: Element) {
        observedTarget = el;
      }
      unobserve() {}
      disconnect() {}
      takeRecords(): IntersectionObserverEntry[] {
        return [];
      }
    }
    vi.stubGlobal("IntersectionObserver", FakeIO);

    renderLocale(
      <EditorStepToolbar testId="step-bar" step="general" saveStatus={{ state: "saved" }}>
        <Button size="sm">Tiếp tục</Button>
      </EditorStepToolbar>,
    );

    const bar = screen.getByTestId("step-bar");
    const inner = bar.querySelector('[data-slot="sticky-bar-inner"]') as HTMLElement;
    expect(bar).toHaveAttribute("data-stuck", "false");
    expect(inner).toHaveClass("shadow-none");

    act(() => {
      observerCb?.(
        [
          {
            target: observedTarget!,
            intersectionRatio: 0.96,
            isIntersecting: true,
            boundingClientRect: { top: 0 } as DOMRectReadOnly,
            rootBounds: { top: 1 } as DOMRectReadOnly,
          } as IntersectionObserverEntry,
        ],
        {} as IntersectionObserver,
      );
    });

    expect(bar).toHaveAttribute("data-stuck", "true");
    expect(inner).toHaveClass("shadow-md");
  });

  it("hồi quy R1: bước 5 có tab trong vùng trái không bị flex-1 ép hẹp và giữ shrink-0 max-w-full cho nhóm tab", () => {
    renderLocale(
      <EditorStepToolbar
        testId="review-bar"
        step="review"
        start={
          <div role="tablist" aria-label="Review tabs">
            <button type="button" role="tab" aria-selected="true">
              Configuration check
            </button>
            <button type="button" role="tab" aria-selected="false">
              Preview paper
            </button>
          </div>
        }
      >
        <Button size="sm" variant="secondary">
          Back
        </Button>
        <Button size="sm">Publish exam</Button>
      </EditorStepToolbar>,
      "en",
    );

    const bar = screen.getByTestId("review-bar");
    const startSlot = bar.querySelector('[data-slot="sticky-bar-start"]') as HTMLElement;
    const tablist = screen.getByRole("tablist", { name: "Review tabs" });

    expect(startSlot).not.toHaveClass("flex-1");
    expect(tablist.parentElement).toHaveClass("shrink-0", "max-w-full");
  });
});
