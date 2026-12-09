import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { StatusFilterTabs } from "./status-filter-tabs";

const OPTIONS = [
  { value: null, label: "Tất cả", count: 1200 },
  { value: "DRAFT", label: "Nháp", count: 3 },
  { value: "PUBLISHED", label: "Đang bán" },
] as const;

describe("StatusFilterTabs (UNI-3056)", () => {
  const originalResizeObserver = globalThis.ResizeObserver;

  afterEach(() => {
    globalThis.ResizeObserver = originalResizeObserver;
  });

  it("là nhóm radio có legend, hiện số đếm khi có và báo giá trị khi chọn", async () => {
    const onChange = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(
      <StatusFilterTabs legend="Trạng thái" options={OPTIONS} value={null} onChange={onChange} />,
    );

    const group = screen.getByRole("group", { name: "Trạng thái" });
    const radios = within(group).getAllByRole("radio");
    expect(radios).toHaveLength(3);
    expect(new Set(radios.map((radio) => radio.getAttribute("name"))).size).toBe(1);
    expect(within(group).getByRole("radio", { name: /^Tất cả\s*1\.200$/ })).toBeChecked();
    expect(within(group).getByRole("radio", { name: /^Nháp\s*3$/ })).not.toBeChecked();
    expect(within(group).getByRole("radio", { name: "Đang bán" })).not.toBeChecked();

    await user.click(within(group).getByRole("radio", { name: /^Nháp/ }));
    expect(onChange).toHaveBeenLastCalledWith("DRAFT");
  });

  it("dùng useSlidingTabIndicator: giữ data-animated=true khi đổi tab bất chấp ResizeObserver, chỉ tắt khi khung đổi cỡ", async () => {
    let observerCallback: ResizeObserverCallback | null = null;
    const observedTargets = new Set<Element>();

    class MockResizeObserver {
      constructor(cb: ResizeObserverCallback) {
        observerCallback = cb;
      }
      observe(target: Element) {
        observedTargets.add(target);
        // Mô phỏng hành vi thật của trình duyệt: bắn callback ngay sau observe().
        observerCallback?.([], this as unknown as ResizeObserver);
      }
      unobserve(target: Element) {
        observedTargets.delete(target);
      }
      disconnect() {
        observedTargets.clear();
      }
    }

    globalThis.ResizeObserver = MockResizeObserver as unknown as typeof ResizeObserver;

    const { container, rerender } = renderWithProviders(
      <StatusFilterTabs legend="Trạng thái" options={[...OPTIONS]} value={null} onChange={() => {}} />,
    );
    const list = container.querySelector<HTMLDivElement>("[class*='group/tabs']")!;
    const pill = container.querySelector<HTMLSpanElement>("[data-tab-indicator]")!;
    const labels = Array.from(container.querySelectorAll("label"));

    let listWidth = 320;
    let wrapped = false;
    list.getBoundingClientRect = () =>
      ({ left: 0, right: listWidth, top: 0, bottom: wrapped ? 92 : 48, width: listWidth, height: wrapped ? 92 : 48 }) as DOMRect;
    labels.forEach((label, index) => {
      label.getBoundingClientRect = () => {
        const left = wrapped && index === 1 ? 4 : 4 + index * 100;
        const top = wrapped && index === 1 ? 48 : 4;
        return { left, right: left + 96, top, bottom: top + 40, width: 96, height: 40 } as DOMRect;
      };
    });

    // Lần đầu đo hợp lệ khi ResizeObserver thông báo: không chạy hiệu ứng tải lần đầu.
    act(() => {
      observerCallback?.([], {} as ResizeObserver);
    });
    expect(list).toHaveAttribute("data-indicator-ready", "true");
    expect(pill).toHaveAttribute("data-animated", "false");
    expect(pill).toHaveClass("tab-indicator-motion");
    expect(pill.style.transform).toBe("translate3d(4px, 4px, 0px)");

    // Đổi tab (cùng mảng options mới): pill bật data-animated="true" và không bị ResizeObserver tắt.
    rerender(
      <StatusFilterTabs legend="Trạng thái" options={[...OPTIONS]} value="DRAFT" onChange={() => {}} />,
    );
    await waitFor(() => expect(pill).toHaveAttribute("data-animated", "true"));
    expect(pill.style.transform).toBe("translate3d(104px, 4px, 0px)");

    // Khi khung đổi kích thước thật (mục xuống dòng): đặt lại tức thời không trượt ngang lệch hàng.
    listWidth = 220;
    wrapped = true;
    act(() => {
      observerCallback?.([], {} as ResizeObserver);
    });
    expect(pill).toHaveAttribute("data-animated", "false");
    expect(pill.style.transform).toBe("translate3d(4px, 48px, 0px)");
  });
});
