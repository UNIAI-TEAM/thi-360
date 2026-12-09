import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { NavTab, NavTabs } from "./nav-tabs";

function Example({ current }: { current: "roles" | "users" }) {
  return (
    <NavTabs aria-label="Phân quyền">
      <NavTab href="/rbac/roles" current={current === "roles"}>
        Vai trò
      </NavTab>
      <NavTab asChild current={current === "users"}>
        <a href="/rbac/users" data-app-link="true">
          Người dùng theo quyền
        </a>
      </NavTab>
    </NavTabs>
  );
}

describe("NavTabs", () => {
  it("là nhóm điều hướng gồm các liên kết, không dùng vai trò tablist/tab", () => {
    render(<Example current="roles" />);
    const nav = screen.getByRole("navigation", { name: "Phân quyền" });
    expect(within(nav).getAllByRole("link").map((link) => link.getAttribute("href"))).toEqual([
      "/rbac/roles",
      "/rbac/users",
    ]);
    expect(screen.queryByRole("tablist")).toBeNull();
    expect(screen.queryByRole("tab")).toBeNull();
  });

  it("chỉ mục của trang đang mở mang aria-current=page", () => {
    const { rerender } = render(<Example current="roles" />);
    expect(screen.getByRole("link", { name: "Vai trò" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Người dùng theo quyền" })).not.toHaveAttribute("aria-current");

    rerender(<Example current="users" />);
    expect(screen.getByRole("link", { name: "Vai trò" })).not.toHaveAttribute("aria-current");
    expect(screen.getByRole("link", { name: "Người dùng theo quyền" })).toHaveAttribute("aria-current", "page");
  });

  it("asChild giữ nguyên liên kết của ứng dụng và gắn trạng thái lên chính nó", () => {
    render(<Example current="users" />);
    const link = screen.getByRole("link", { name: "Người dùng theo quyền" });
    expect(link).toHaveAttribute("data-app-link", "true");
    expect(link).toHaveAttribute("aria-current", "page");
    expect(link.parentElement?.tagName).toBe("LI");
  });

  it("mục đang chọn và mục thường cùng độ đậm chữ, mục đang chọn có gạch chân bằng viền", () => {
    render(<Example current="roles" />);
    const current = screen.getByRole("link", { name: "Vai trò" });
    const other = screen.getByRole("link", { name: "Người dùng theo quyền" });
    for (const link of [current, other]) {
      expect(link).toHaveClass("font-medium");
      expect(link.className).not.toMatch(/font-semibold/);
      expect(link).toHaveClass("aria-[current=page]:after:border-b-2", "aria-[current=page]:after:border-current");
      // Không có viền (kể cả trong suốt) ở trạng thái thường: chế độ tương phản cao sẽ tô nó thành gạch chân.
      expect(link.className).not.toMatch(/(^|\s)after:border-(b-2|transparent)(\s|$)/);
    }
  });

  it("disabled dựng thẻ span tĩnh mang aria-disabled=true, bỏ qua href và không kích hoạt onClick (R-01, AC-01)", async () => {
    const user = userEvent.setup();
    const onDisabledClick = vi.fn();
    render(
      <NavTabs aria-label="Chi tiết đề thi">
        <NavTab href="/exams/1" current>
          Tổng quan
        </NavTab>
        <NavTab
          href="/exams/1/trial"
          disabled
          current
          onClick={onDisabledClick}
          data-testid="disabled-tab"
          title="Chưa sinh đề"
        >
          Làm thử
        </NavTab>
      </NavTabs>,
    );

    const nav = screen.getByRole("navigation", { name: "Chi tiết đề thi" });
    expect(within(nav).getAllByRole("link")).toHaveLength(1);
    expect(screen.queryByRole("link", { name: "Làm thử" })).toBeNull();

    const disabledEl = screen.getByTestId("disabled-tab");
    expect(disabledEl.tagName).toBe("SPAN");
    expect(disabledEl.parentElement?.tagName).toBe("LI");
    expect(disabledEl).toHaveTextContent("Làm thử");
    expect(disabledEl).toHaveAttribute("aria-disabled", "true");
    expect(disabledEl).toHaveAttribute("data-disabled", "");
    expect(disabledEl).toHaveAttribute("title", "Chưa sinh đề");
    expect(disabledEl).not.toHaveAttribute("href");
    expect(disabledEl).not.toHaveAttribute("aria-current");
    expect(disabledEl).toHaveClass(
      "h-10",
      "px-4",
      "text-text-muted/60",
      "cursor-not-allowed",
      "select-none",
    );

    await user.click(disabledEl);
    expect(onDisabledClick).not.toHaveBeenCalled();
  });

  it("disabled kết hợp asChild chặn trước Slot: không dựng thẻ <a>/<Link>, không có href và không gọi onClick", async () => {
    const user = userEvent.setup();
    const onTabClick = vi.fn();
    const onChildClick = vi.fn();
    render(
      <NavTabs aria-label="Chi tiết đề thi">
        <NavTab href="/exams/1" current>
          Tổng quan
        </NavTab>
        <NavTab disabled asChild onClick={onTabClick} data-testid="disabled-as-child">
          <a href="/exams/1/preview" onClick={onChildClick} data-app-link="true">
            Xem trước
          </a>
        </NavTab>
      </NavTabs>,
    );

    const nav = screen.getByRole("navigation", { name: "Chi tiết đề thi" });
    expect(nav.querySelectorAll("a")).toHaveLength(1);
    expect(screen.queryByRole("link", { name: "Xem trước" })).toBeNull();

    const disabledEl = screen.getByTestId("disabled-as-child");
    expect(disabledEl.tagName).toBe("SPAN");
    expect(disabledEl.querySelector("a")).toBeNull();
    expect(disabledEl).toHaveTextContent("Xem trước");
    expect(disabledEl).toHaveAttribute("aria-disabled", "true");
    expect(disabledEl).toHaveAttribute("data-disabled", "");
    expect(disabledEl).not.toHaveAttribute("href");
    expect(disabledEl).not.toHaveAttribute("data-app-link");

    await user.click(disabledEl);
    expect(onTabClick).not.toHaveBeenCalled();
    expect(onChildClick).not.toHaveBeenCalled();
  });

  describe("thanh không đủ chỗ", () => {
    const ids = ["t1", "t2", "t3", "t4", "t5"];

    function Many({ current }: { current: string }) {
      return (
        <NavTabs aria-label="Bài thi">
          {ids.map((id) => (
            <NavTab key={id} href={`/${id}`} current={id === current}>
              {`Mục ${id}`}
            </NavTab>
          ))}
        </NavTabs>
      );
    }

    /** Thanh rộng 300px từ x=100, mỗi mục rộng 120px xếp liền nhau, trừ phần đã cuộn. */
    function layout(list: HTMLElement) {
      list.getBoundingClientRect = () => ({ left: 100, right: 400, top: 0, bottom: 40, width: 300, height: 40 }) as DOMRect;
      within(list)
        .getAllByRole("link")
        .forEach((link, index) => {
          Object.defineProperty(link, "offsetHeight", { configurable: true, value: 40 });
          link.getBoundingClientRect = () => {
            const left = 100 + index * 120 - list.scrollLeft;
            return { left, right: left + 120, top: 0, bottom: 40, width: 120, height: 40 } as DOMRect;
          };
        });
    }

    function listOf(nav: HTMLElement): HTMLElement {
      const list = nav.querySelector("ul");
      if (!list) throw new Error("thiếu danh sách");
      return list;
    }

    it("chuyển sang mục bị khuất ở cuối thì chỉ thanh cuộn tới, lộ thêm một phần mục kế bên", async () => {
      const { rerender } = render(<Many current="t1" />);
      const list = listOf(screen.getByRole("navigation", { name: "Bài thi" }));
      layout(list);
      rerender(<Many current="t5" />);
      // Mục t5 chiếm x=580..700: cần cuộn 700 + 40 - 400 = 340.
      await waitFor(() => expect(list.scrollLeft).toBe(340));
    });

    it("chuyển về mục bị khuất ở đầu thì cuộn ngược lại", async () => {
      const { rerender } = render(<Many current="t5" />);
      const list = listOf(screen.getByRole("navigation", { name: "Bài thi" }));
      layout(list);
      list.scrollLeft = 300;
      rerender(<Many current="t2" />);
      // Với scrollLeft=300, mục t2 chiếm x=-80..40, nằm trước mép đầu x=100.
      await waitFor(() => expect(list.scrollLeft).toBe(80));
    });

    it("mục đang mở đã hiện trọn thì không cuộn", async () => {
      const { rerender } = render(<Many current="t1" />);
      const list = listOf(screen.getByRole("navigation", { name: "Bài thi" }));
      layout(list);
      list.scrollLeft = 60;
      rerender(<Many current="t2" />);
      await waitFor(() => expect(screen.getByRole("link", { name: "Mục t2" })).toHaveAttribute("aria-current", "page"));
      expect(list.scrollLeft).toBe(60);
    });

    it("gắn thêm tab mới đang chọn sau lần dựng đầu vẫn tự cuộn tới tab đó (R1-13)", async () => {
      function Dynamic({ appendActive }: { appendActive: boolean }) {
        return (
          <NavTabs aria-label="Bài thi">
            {ids.map((id) => (
              <NavTab key={id} href={`/${id}`} current={!appendActive && id === "t1"}>
                {`Mục ${id}`}
              </NavTab>
            ))}
            {appendActive && (
              <NavTab href="/t6" current>
                Mục t6
              </NavTab>
            )}
          </NavTabs>
        );
      }
      const { rerender } = render(<Dynamic appendActive={false} />);
      const list = listOf(screen.getByRole("navigation", { name: "Bài thi" }));
      layout(list);

      rerender(<Dynamic appendActive />);
      const added = screen.getByRole("link", { name: "Mục t6" });
      Object.defineProperty(added, "offsetHeight", { configurable: true, value: 40 });
      added.getBoundingClientRect = () => ({ left: 700 - list.scrollLeft, right: 820 - list.scrollLeft, top: 0, bottom: 40, width: 120, height: 40 }) as DOMRect;

      // Mục t6 chiếm x=700..820: cần cuộn 820 + 40 - 400 = 460.
      await waitFor(() => expect(list.scrollLeft).toBe(460));
    });
  });

  it("vạch chỉ báo trượt duy nhất cập nhật theo aria-current và đổi kích thước/ngôn ngữ, giữ ngữ nghĩa nav/link", async () => {
    function Demo({ current, firstLabel = "Vai trò" }: { current: "roles" | "users"; firstLabel?: string }) {
      return (
        <NavTabs aria-label="Phân quyền">
          <NavTab href="/rbac/roles" current={current === "roles"}>
            {firstLabel}
          </NavTab>
          <NavTab href="/rbac/users" current={current === "users"}>
            Người dùng
          </NavTab>
        </NavTabs>
      );
    }

    const { rerender } = render(<Demo current="roles" />);
    const nav = screen.getByRole("navigation", { name: "Phân quyền" });
    const list = nav.querySelector("ul")!;
    const indicators = list.querySelectorAll<HTMLElement>("[data-tab-indicator]");
    expect(indicators).toHaveLength(1);
    const indicator = indicators[0]!;
    expect(indicator).toHaveAttribute("aria-hidden", "true");
    expect(indicator).toHaveClass("tab-indicator-motion");

    const setGeometry = (w0: number, w1: number) => {
      list.getBoundingClientRect = () => ({ left: 0, right: w0 + w1 + 12, top: 0, bottom: 48, width: w0 + w1 + 12, height: 48 }) as DOMRect;
      const [first, second] = within(nav).getAllByRole("link");
      first!.getBoundingClientRect = () => ({ left: 4, right: 4 + w0, top: 4, bottom: 44, width: w0, height: 40 }) as DOMRect;
      second!.getBoundingClientRect = () =>
        ({ left: 8 + w0, right: 8 + w0 + w1, top: 4, bottom: 44, width: w1, height: 40 }) as DOMRect;
    };

    // Lần dựng đầu: không chạy hiệu ứng.
    setGeometry(100, 140);
    window.dispatchEvent(new Event("resize"));
    await waitFor(() => expect(list).toHaveAttribute("data-indicator-ready", "true"));
    expect(indicator).toHaveAttribute("data-animated", "false");
    expect(indicator.style.transform).toBe("translate3d(16px, 38px, 0px) scaleX(76)");

    // Đổi trang con -> trượt sang mục mới theo snappy.
    rerender(<Demo current="users" />);
    await waitFor(() => expect(indicator).toHaveAttribute("data-animated", "true"));
    expect(indicator.style.transform).toBe("translate3d(120px, 38px, 0px) scaleX(116)");

    // Đổi ngôn ngữ / kích thước: cập nhật ngay, không nảy.
    setGeometry(70, 90);
    rerender(<Demo current="users" firstLabel="Roles" />);
    window.dispatchEvent(new Event("resize"));
    await waitFor(() => expect(indicator.style.transform).toBe("translate3d(90px, 38px, 0px) scaleX(66)"));
    expect(indicator).toHaveAttribute("data-animated", "false");
  });
});
