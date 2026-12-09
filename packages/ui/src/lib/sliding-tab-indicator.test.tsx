import { act, render, waitFor } from "@testing-library/react";
import { useRef } from "react";
import { describe, expect, it } from "vitest";
import { useSlidingTabIndicator } from "./sliding-tab-indicator";

function VerticalList({ activeId }: { activeId: string | null }) {
  const listRef = useRef<HTMLUListElement>(null);
  const indicatorRef = useRef<HTMLLIElement>(null);
  useSlidingTabIndicator(listRef, indicatorRef, '[aria-current="page"]', "aria-current", "vertical");

  return (
    <ul ref={listRef}>
      <li ref={indicatorRef} aria-hidden="true" data-tab-indicator="" data-animated="false" />
      <li>
        <a href="/users" aria-current={activeId === "users" ? "page" : undefined}>
          Users
        </a>
      </li>
      <li>
        <a href="/classes" aria-current={activeId === "classes" ? "page" : undefined}>
          Classes
        </a>
      </li>
    </ul>
  );
}

describe("useSlidingTabIndicator (vertical mode)", () => {
  it("đặt vạch dọc tức thời ở lần đầu, trượt khi đổi mục, đo lại không nảy khi đổi cỡ và ẩn khi bỏ chọn", async () => {
    const { container, rerender } = render(<VerticalList activeId="users" />);
    const list = container.querySelector("ul")!;
    const indicator = container.querySelector<HTMLLIElement>("[data-tab-indicator]")!;
    const links = container.querySelectorAll<HTMLAnchorElement>("a");

    let firstHeight = 52;
    list.getBoundingClientRect = () =>
      ({ left: 0, right: 200, top: 0, bottom: 140, width: 200, height: 140 }) as DOMRect;
    links[0]!.getBoundingClientRect = () =>
      ({ left: 30, right: 190, top: 2, bottom: 2 + firstHeight, width: 160, height: firstHeight }) as DOMRect;
    links[1]!.getBoundingClientRect = () =>
      ({ left: 30, right: 190, top: 58, bottom: 90, width: 160, height: 32 }) as DOMRect;

    // Lần đầu đo hợp lệ: không chạy hiệu ứng, thụt 8px trên/dưới (52 - 16 = 36px).
    act(() => {
      window.dispatchEvent(new Event("resize"));
    });
    await waitFor(() => expect(list).toHaveAttribute("data-indicator-ready", "true"));
    expect(indicator).toHaveAttribute("data-animated", "false");
    expect(indicator.style.width).toBe("2px");
    expect(indicator.style.height).toBe("36px");
    expect(indicator.style.transform).toBe("translate3d(30px, 10px, 0px)");

    // Đổi kích thước dòng từ 2 hàng (52px) về 1 hàng (32px): đo lại tức thời (32 - 16 = 16px), không bật animated.
    firstHeight = 32;
    act(() => {
      window.dispatchEvent(new Event("resize"));
    });
    expect(indicator.style.height).toBe("16px");
    expect(indicator).toHaveAttribute("data-animated", "false");

    // Chuyển sang mục thứ hai: trượt dọc theo snappy.
    rerender(<VerticalList activeId="classes" />);
    await waitFor(() => expect(indicator).toHaveAttribute("data-animated", "true"));
    expect(indicator.style.transform).toBe("translate3d(30px, 66px, 0px)");
    expect(indicator.style.height).toBe("16px");

    // Khi không còn mục nào đang mở trong nhóm: ẩn vạch và bỏ data-indicator-ready.
    rerender(<VerticalList activeId={null} />);
    await waitFor(() => expect(indicator.style.opacity).toBe("0"));
    expect(list).not.toHaveAttribute("data-indicator-ready");
  });
});
