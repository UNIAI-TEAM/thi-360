import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { notify, toast, Toaster } from "./toaster";

async function advance(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

describe("Toaster", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    act(() => {
      toast.dismiss();
    });
    vi.useRealTimers();
  });

  it("toast thành công hiện rồi tự ẩn sau 4 giây", async () => {
    render(<Toaster />);
    act(() => {
      notify.success("Đã lưu");
    });
    await advance(100);
    expect(screen.getByText("Đã lưu")).toBeInTheDocument();

    await advance(6000);
    expect(screen.queryByText("Đã lưu")).toBeNull();
  });

  it("toast lỗi không tự ẩn", async () => {
    render(<Toaster />);
    act(() => {
      notify.error("Không lưu được");
    });
    await advance(100);
    expect(screen.getByText("Không lưu được")).toBeInTheDocument();

    await advance(60_000);
    expect(screen.getByText("Không lưu được")).toBeInTheDocument();
  });

  it("truyền containerAriaLabel và closeButtonAriaLabel cho sonner", async () => {
    render(
      <Toaster
        containerAriaLabel="Thông báo"
        closeButtonAriaLabel="Đóng thông báo"
      />,
    );
    act(() => {
      notify.success("Đã lưu");
    });
    await advance(100);
    expect(screen.getByRole("region", { name: /Thông báo/ })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Đóng thông báo" })).toBeInTheDocument();
  });

  /*
   * S-24. sonner chỉ đọc `--error-*` (và `--success-*`…) khi toast mang `data-rich-colors="true"`:
   *   [data-rich-colors='true'][data-sonner-toast][data-type='error'] { background: var(--error-bg); … }
   * (sonner 2.0.8, styles.css). jsdom không áp CSS của sonner, nên kiểm hai vế của hợp đồng đó: thuộc tính trên
   * toast và giá trị biến trên vùng chứa.
   */
  it("toast lỗi mang màu danger của token: bật rich colors và nối biến của sonner vào token", async () => {
    render(<Toaster />);
    act(() => {
      notify.error("Không lưu được");
    });
    await advance(100);
    const toastElement = screen.getByText("Không lưu được").closest("[data-sonner-toast]") as HTMLElement;
    expect(toastElement).toHaveAttribute("data-type", "error");
    expect(toastElement).toHaveAttribute("data-rich-colors", "true");

    const container = toastElement.closest("[data-sonner-toaster]") as HTMLElement;
    expect(container.style.getPropertyValue("--error-bg")).toBe("var(--color-danger-bg)");
    expect(container.style.getPropertyValue("--error-text")).toBe("var(--color-danger)");
    expect(container.style.getPropertyValue("--error-border")).toBe("var(--color-danger)");
  });

  it("mọi loại toast có màu đều lấy từ token, không rơi về màu viết sẵn của sonner", async () => {
    render(<Toaster />);
    act(() => {
      notify.info("Đang xử lý");
    });
    await advance(100);
    const container = screen.getByText("Đang xử lý").closest("[data-sonner-toaster]") as HTMLElement;
    for (const [type, token] of [
      ["success", "success"],
      ["info", "info"],
      ["warning", "warning"],
      ["error", "danger"],
    ] as const) {
      expect(container.style.getPropertyValue(`--${type}-bg`)).toBe(`var(--color-${token}-bg)`);
      expect(container.style.getPropertyValue(`--${type}-text`)).toBe(`var(--color-${token})`);
      expect(container.style.getPropertyValue(`--${type}-border`)).toBe(`var(--color-${token})`);
    }
  });

  it("nút đóng toast rộng 24×24, vùng chạm nới ra 44×44 trên thiết bị trỏ thô", async () => {
    render(<Toaster />);
    act(() => {
      notify.error("Không lưu được");
    });
    await advance(100);
    const close = screen.getByRole("button", { name: "Đóng thông báo" });
    // `!`: CSS của sonner không nằm trong layer nên chỉ lớp important mới thắng được 20×20 mặc định.
    expect(close).toHaveClass("size-6!");
    expect(close).toHaveClass("pointer-coarse:after:absolute", "pointer-coarse:after:-inset-2.5");
  });

  it("giữ nguyên API: classNames của nơi gọi được gộp, richColors tắt được", async () => {
    render(
      <Toaster
        richColors={false}
        toastOptions={{ classNames: { closeButton: "opacity-80", toast: "shadow-md" } }}
      />,
    );
    act(() => {
      notify.error("Không lưu được");
    });
    await advance(100);
    const toastElement = screen.getByText("Không lưu được").closest("[data-sonner-toast]") as HTMLElement;
    expect(toastElement).toHaveAttribute("data-rich-colors", "false");
    expect(toastElement).toHaveClass("shadow-md");
    const close = screen.getByRole("button", { name: "Đóng thông báo" });
    expect(close).toHaveClass("size-6!", "opacity-80");
    // Nhãn mặc định của nút đóng vẫn có khi nơi gọi chỉ truyền classNames.
    expect(close).toHaveAccessibleName("Đóng thông báo");
  });

  it("xếp chồng thụt 8px, tối đa 3 toast thấy được, dùng token snappy/smooth/ease-in trong motion-safe và giữ aria-live", async () => {
    render(<Toaster />);
    act(() => {
      notify.info("Thông báo 1");
      notify.info("Thông báo 2");
      notify.info("Thông báo 3");
      notify.info("Thông báo 4");
    });
    await advance(100);

    const region = screen.getByRole("region");
    expect(region).toHaveAttribute("aria-live", "polite");

    const list = region.querySelector("[data-sonner-toaster]") as HTMLElement;
    expect(list.style.getPropertyValue("--gap")).toBe("8px");

    const items = Array.from(list.querySelectorAll<HTMLElement>("[data-sonner-toast]"));
    expect(items).toHaveLength(4);
    expect(items.slice(0, 3).every((item) => item.getAttribute("data-visible") === "true")).toBe(true);
    expect(items[3]).toHaveAttribute("data-visible", "false");
    expect(items[0]).toHaveAttribute("data-front", "true");
    expect(items[1]).toHaveAttribute("data-front", "false");
    expect(items[1]).toHaveAttribute("data-expanded", "false");

    const toastClasses = items[0]!.className.split(/\s+/).filter((name) => name.includes("transition") || name.includes("duration"));
    expect(toastClasses.length).toBeGreaterThan(0);
    for (const cls of toastClasses) {
      expect(cls).toMatch(/^motion-safe:/);
    }
    expect(items[0]!.className).toContain("var(--duration-spring-snappy)");
    expect(items[0]!.className).toContain("var(--duration-spring-smooth)");
    expect(items[0]!.className).toContain("var(--ease-in)");
  });

  it("mở chồng thành danh sách khi focus bàn phím hoặc chạm, và thu lại khi rời focus/bấm Escape/chạm ra ngoài", async () => {
    render(
      <>
        <button type="button">Bên ngoài</button>
        <Toaster />
      </>,
    );
    act(() => {
      notify.info("Tin A");
      notify.info("Tin B");
    });
    await advance(100);

    const toasts = () => Array.from(document.querySelectorAll<HTMLElement>("[data-sonner-toast]"));
    expect(toasts().every((item) => item.getAttribute("data-expanded") === "false")).toBe(true);

    // Focus vào toast -> mở thành danh sách.
    fireEvent.focusIn(toasts()[0]!);
    expect(toasts().every((item) => item.getAttribute("data-expanded") === "true")).toBe(true);

    // Rời focus ra nút ngoài -> thu lại thành chồng.
    const outside = screen.getByRole("button", { name: "Bên ngoài" });
    fireEvent.focusOut(toasts()[0]!, { relatedTarget: outside });
    expect(toasts().every((item) => item.getAttribute("data-expanded") === "false")).toBe(true);

    // Chạm trên màn cảm ứng -> mở thành danh sách; Escape thu lại.
    const touchEvent = new Event("pointerdown", { bubbles: true });
    Object.defineProperty(touchEvent, "pointerType", { value: "touch" });
    act(() => {
      toasts()[0]!.dispatchEvent(touchEvent);
    });
    expect(toasts().every((item) => item.getAttribute("data-expanded") === "true")).toBe(true);

    fireEvent.keyDown(toasts()[0]!, { key: "Escape" });
    expect(toasts().every((item) => item.getAttribute("data-expanded") === "false")).toBe(true);

    // Chạm lại mở rồi chạm ra ngoài -> thu lại.
    act(() => {
      toasts()[0]!.dispatchEvent(touchEvent);
    });
    expect(toasts().every((item) => item.getAttribute("data-expanded") === "true")).toBe(true);
    act(() => {
      outside.dispatchEvent(new Event("pointerdown", { bubbles: true }));
    });
    expect(toasts().every((item) => item.getAttribute("data-expanded") === "false")).toBe(true);
  });
});
