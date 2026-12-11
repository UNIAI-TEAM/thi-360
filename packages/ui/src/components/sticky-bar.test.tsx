import { act, render, screen } from "@testing-library/react";
import { createRef } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { StickyBar } from "./sticky-bar";

interface FakeIOInstance {
  callback: IntersectionObserverCallback;
  options: IntersectionObserverInit | undefined;
  observed: Element[];
  disconnected: boolean;
}

function installFakeIntersectionObserver() {
  const instances: FakeIOInstance[] = [];

  class FakeIntersectionObserver implements IntersectionObserver {
    readonly root: Element | Document | null;
    readonly rootMargin: string;
    readonly thresholds: ReadonlyArray<number>;
    private readonly record: FakeIOInstance;

    constructor(callback: IntersectionObserverCallback, options?: IntersectionObserverInit) {
      this.root = options?.root ?? null;
      this.rootMargin = options?.rootMargin ?? "";
      this.thresholds = Array.isArray(options?.threshold)
        ? options.threshold
        : options?.threshold !== undefined
          ? [options.threshold]
          : [0];
      this.record = { callback, options, observed: [], disconnected: false };
      instances.push(this.record);
    }

    observe(target: Element) {
      this.record.observed.push(target);
    }
    unobserve() {}
    disconnect() {
      this.record.disconnected = true;
    }
    takeRecords(): IntersectionObserverEntry[] {
      return [];
    }
  }

  vi.stubGlobal("IntersectionObserver", FakeIntersectionObserver);
  return {
    instances,
    trigger(
      instanceIndex: number,
      partial: {
        intersectionRatio: number;
        boundingTop?: number;
        rootTop?: number | null;
      },
    ) {
      const inst = instances[instanceIndex]!;
      const target = inst.observed[0]!;
      const entry = {
        target,
        intersectionRatio: partial.intersectionRatio,
        isIntersecting: partial.intersectionRatio > 0,
        boundingClientRect: { top: partial.boundingTop ?? 0 } as DOMRectReadOnly,
        rootBounds:
          partial.rootTop === null
            ? null
            : ({ top: partial.rootTop ?? 1 } as DOMRectReadOnly),
      } as IntersectionObserverEntry;
      act(() => {
        inst.callback([entry], {} as IntersectionObserver);
      });
    },
  };
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("StickyBar", () => {
  it("dựng thẻ nổi nền đặc bg-surface, viền 4 cạnh border-border-strong, bo góc rounded-lg, top mặc định 8px, phẳng khi chưa dính", () => {
    render(
      <StickyBar
        data-testid="bar"
        start={<span>Bước 1/5</span>}
        end={<button type="button">Tiếp tục</button>}
        footer={<p>Ghi chú</p>}
      />,
    );

    const outer = screen.getByTestId("bar");
    const inner = outer.querySelector('[data-slot="sticky-bar-inner"]') as HTMLElement;

    expect(outer).toHaveAttribute("data-slot", "sticky-bar");
    expect(outer).toHaveAttribute("data-stuck", "false");
    expect(outer).toHaveClass("sticky", "sticky-bar-shell", "z-20");
    expect(outer.className).not.toMatch(/-mx-/);
    expect(outer.style.top).toBe("8px");

    expect(inner).toHaveClass(
      "bg-surface",
      "rounded-lg",
      "border",
      "border-border-strong",
      "px-4",
      "sm:px-5",
      "shadow-none",
      "motion-reduce:transition-none",
    );
    expect(inner.className).not.toMatch(/bg-surface\/\d+|backdrop-blur/);
    expect(inner).not.toHaveClass("shadow-md");

    expect(outer.querySelector('[data-slot="sticky-bar-start"]')).toHaveTextContent("Bước 1/5");
    expect(outer.querySelector('[data-slot="sticky-bar-start"]')).not.toHaveClass("flex-1");
    expect(outer.querySelector('[data-slot="sticky-bar-end"]')).toHaveTextContent("Tiếp tục");
    expect(outer).toHaveTextContent("Ghi chú");
  });

  it("chỉ bật shadow-md khi đang dính ở mép trên (không bật khi bị cắt ở mép dưới) và gọi onStuckChange", () => {
    const io = installFakeIntersectionObserver();
    const onStuckChange = vi.fn();

    render(
      <StickyBar
        data-testid="bar"
        topOffset={64}
        onStuckChange={onStuckChange}
        start={<span>Ngữ cảnh</span>}
        end={<button type="button">Lưu</button>}
      />,
    );

    const outer = screen.getByTestId("bar");
    const inner = outer.querySelector('[data-slot="sticky-bar-inner"]') as HTMLElement;

    expect(outer.style.top).toBe("64px");
    expect(io.instances).toHaveLength(1);
    expect(io.instances[0]!.options?.rootMargin).toBe("-65px 0px 0px 0px");
    expect(io.instances[0]!.options?.threshold).toEqual([1]);

    // Bị cắt ở đáy vùng cuộn (top của thanh lớn hơn top của rootBounds): KHÔNG tính là đang dính.
    io.trigger(0, { intersectionRatio: 0.5, boundingTop: 520, rootTop: 65 });
    expect(outer).toHaveAttribute("data-stuck", "false");
    expect(inner).toHaveClass("shadow-none");
    expect(onStuckChange).not.toHaveBeenCalled();

    // Đã dính mép trên (top <= rootBounds.top): bật bóng shadow-md.
    io.trigger(0, { intersectionRatio: 0.98, boundingTop: 64, rootTop: 65 });
    expect(outer).toHaveAttribute("data-stuck", "true");
    expect(inner).toHaveClass("shadow-md");
    expect(onStuckChange).toHaveBeenCalledWith(true);

    // Cuộn ngược lên hết: phẳng trở lại.
    io.trigger(0, { intersectionRatio: 1, boundingTop: 180, rootTop: 65 });
    expect(outer).toHaveAttribute("data-stuck", "false");
    expect(inner).toHaveClass("shadow-none");
    expect(onStuckChange).toHaveBeenCalledWith(false);
  });

  it("tìm đúng phần tử cha có overflow-y: auto và cộng padding-top của scrollport với top mặc định 8px vào ngưỡng dính", () => {
    const io = installFakeIntersectionObserver();

    render(
      <div data-testid="scrollport" style={{ overflowY: "auto", paddingTop: "24px" }}>
        <StickyBar data-testid="bar" start={<span>Trái</span>} />
      </div>,
    );

    const bar = screen.getByTestId("bar");
    const probe = bar.querySelector('[data-slot="sticky-bar-probe"]') as HTMLElement;
    expect(io.instances[0]!.options?.root).toBe(screen.getByTestId("scrollport"));
    expect(io.instances[0]!.observed[0]).toBe(probe);
    expect(probe.style.top).toBe("0px");
    // padding-top 24px + top 8px => dính tại y=32px => rootMargin -33px.
    expect(io.instances[0]!.options?.rootMargin).toBe("-33px 0px 0px 0px");
  });

  it("hồi quy R1: offset âm trong scrollport có padding dời đầu dò xuống đúng điểm dính thực (-36 + 24 = -12)", () => {
    const io = installFakeIntersectionObserver();

    render(
      <div data-testid="scrollport" style={{ overflowY: "auto", paddingTop: "24px" }}>
        <StickyBar data-testid="bar" topOffset={-36} start={<span>Đầu trang</span>} />
      </div>,
    );

    const bar = screen.getByTestId("bar");
    const probe = bar.querySelector('[data-slot="sticky-bar-probe"]') as HTMLElement;
    expect(probe.style.top).toBe("12px");
    expect(io.instances[0]!.options?.rootMargin).toBe("-1px 0px 0px 0px");
  });

  it("hỗ trợ surface=page, padding=compact, topOffset dạng biến CSS/null, as=header, controlled stuck và ref", () => {
    const ref = createRef<HTMLElement>();
    const { rerender } = render(
      <StickyBar
        as="header"
        ref={ref}
        data-testid="hdr"
        surface="page"
        padding="compact"
        topOffset="calc(var(--review-sticky-top, 0px) + 16px)"
        stuck
      >
        <h1>Tiêu đề</h1>
      </StickyBar>,
    );

    const outer = screen.getByTestId("hdr");
    const inner = outer.querySelector('[data-slot="sticky-bar-inner"]') as HTMLElement;

    expect(outer.tagName).toBe("HEADER");
    expect(ref.current).toBe(outer);
    expect(outer.className).not.toMatch(/-mx-/);
    expect(outer).toHaveAttribute("data-stuck", "true");
    expect(outer.style.top).toBe("calc(var(--review-sticky-top, 0px) + 16px)");

    expect(inner).toHaveClass("bg-page", "rounded-lg", "border", "border-border-strong", "px-4", "sm:px-5", "py-2", "shadow-md");
    expect(outer).toHaveTextContent("Tiêu đề");

    rerender(
      <StickyBar data-testid="hdr" topOffset={null} stuck={false} className="-top-9">
        <span>Nội dung</span>
      </StickyBar>,
    );
    const updated = screen.getByTestId("hdr");
    expect(updated.style.top).toBe("");
    expect(updated).toHaveClass("-top-9");
    expect(updated).toHaveAttribute("data-stuck", "false");
  });
});
