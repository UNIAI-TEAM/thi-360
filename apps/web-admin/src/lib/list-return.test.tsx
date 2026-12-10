import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  clearRememberedListUrl,
  readRememberedListHref,
  readRememberedListState,
  rememberListUrl,
  useListBackHref,
  useRememberListUrl,
} from "./list-return";
import { useDebouncedSearch, useListUrlState } from "./list-url-state";

const nav = vi.hoisted(() => ({
  pathname: "/users",
  search: "",
}));

vi.mock("next/navigation", () => ({
  usePathname: () => nav.pathname,
  useSearchParams: () => new URLSearchParams(nav.search),
}));

beforeEach(() => {
  nav.pathname = "/users";
  nav.search = "";
  window.sessionStorage.clear();
  window.history.replaceState(null, "", "/users");
});

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe("list-return storage helpers", () => {
  it("lưu, đọc và xóa URL danh sách theo đường dẫn đã chuẩn hóa", () => {
    expect(readRememberedListHref("/users")).toBeNull();

    rememberListUrl("/users/", "/users?q=an&status=ACTIVE&page=2", 240);
    expect(readRememberedListHref("/users")).toBe("/users?q=an&status=ACTIVE&page=2");
    expect(readRememberedListState("/users")).toEqual({
      href: "/users?q=an&status=ACTIVE&page=2",
      scrollTop: 240,
    });

    // Cập nhật cùng href giữ lại scrollTop nếu không truyền scrollTop mới.
    rememberListUrl("/users", "/users?q=an&status=ACTIVE&page=2");
    expect(readRememberedListState("/users")?.scrollTop).toBe(240);

    // Đổi bộ lọc xóa scrollTop cũ.
    rememberListUrl("/users", "/users?status=INACTIVE");
    expect(readRememberedListState("/users")).toEqual({ href: "/users?status=INACTIVE" });

    clearRememberedListUrl("/users");
    expect(readRememberedListHref("/users")).toBeNull();
  });

  it("từ chối URL khác tuyến, open-redirect hoặc dữ liệu hỏng trong sessionStorage", () => {
    rememberListUrl("/users", "/orders?q=1");
    expect(readRememberedListHref("/users")).toBeNull();

    rememberListUrl("/users", "//evil.example/users?q=1");
    expect(readRememberedListHref("/users")).toBeNull();

    rememberListUrl("/users", "/users-extra?q=1");
    expect(readRememberedListHref("/users")).toBeNull();

    window.sessionStorage.setItem("thi360:list-return:/users", "{invalid json");
    expect(readRememberedListHref("/users")).toBeNull();

    window.sessionStorage.setItem(
      "thi360:list-return:/users",
      JSON.stringify({ href: "https://evil.example/users" }),
    );
    expect(readRememberedListHref("/users")).toBeNull();
  });

  it("bọc try/catch khi sessionStorage ném lỗi (getItem/setItem/removeItem)", () => {
    vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new DOMException("Blocked", "SecurityError");
    });
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new DOMException("Quota exceeded", "QuotaExceededError");
    });
    vi.spyOn(Storage.prototype, "removeItem").mockImplementation(() => {
      throw new DOMException("Blocked", "SecurityError");
    });

    expect(() => rememberListUrl("/users", "/users?q=an")).not.toThrow();
    expect(readRememberedListHref("/users")).toBeNull();
    expect(() => clearRememberedListUrl("/users")).not.toThrow();
  });
});

describe("useRememberListUrl và useListBackHref", () => {
  function BackLinkProbe({ listPath }: { listPath: string }) {
    const href = useListBackHref(listPath);
    return <a href={href}>Quay lại</a>;
  }

  function ListProbe({ listPath, ready = true }: { listPath: string; ready?: boolean }) {
    useRememberListUrl(listPath, { ready });
    return <div>List</div>;
  }

  it("trả về listPath mặc định khi chưa lưu và tự cập nhật khi có URL ghi nhớ", () => {
    render(<BackLinkProbe listPath="/users" />);
    expect(screen.getByRole("link", { name: "Quay lại" })).toHaveAttribute("href", "/users");

    act(() => {
      rememberListUrl("/users", "/users?q=minh&status=ACTIVE");
    });
    expect(screen.getByRole("link", { name: "Quay lại" })).toHaveAttribute(
      "href",
      "/users?q=minh&status=ACTIVE",
    );

    act(() => {
      clearRememberedListUrl("/users");
    });
    expect(screen.getByRole("link", { name: "Quay lại" })).toHaveAttribute("href", "/users");
  });

  it("lưu vị trí cuộn của #main khi rời danh sách và khôi phục khi quay lại sau lúc ready", () => {
    const rafSpy = vi
      .spyOn(window, "requestAnimationFrame")
      .mockImplementation((cb: FrameRequestCallback) => {
        cb(0);
        return 1;
      });
    const main = document.createElement("main");
    main.id = "main";
    document.body.appendChild(main);

    try {
      nav.pathname = "/users";
      nav.search = "status=ACTIVE";
      window.history.replaceState(null, "", "/users?status=ACTIVE");

      const first = render(<ListProbe listPath="/users" ready />);
      main.scrollTop = 360;
      fireEvent.scroll(main);
      first.unmount();

      expect(readRememberedListState("/users")).toEqual({
        href: "/users?status=ACTIVE",
        scrollTop: 360,
      });

      // Quay lại danh sách: ban đầu chưa có dữ liệu nên chưa cuộn; khi ready=true thì khôi phục 360.
      main.scrollTop = 0;
      const second = render(<ListProbe listPath="/users" ready={false} />);
      expect(main.scrollTop).toBe(0);

      second.rerender(<ListProbe listPath="/users" ready />);
      expect(rafSpy).toHaveBeenCalled();
      expect(main.scrollTop).toBe(360);
      second.unmount();
    } finally {
      main.remove();
    }
  });
});

describe("useListUrlState và useDebouncedSearch", () => {
  interface DemoFilter {
    q: string;
    status: "ALL" | "ACTIVE" | "INACTIVE";
    page: number;
  }

  function parseDemo(search: string): DemoFilter {
    const p = new URLSearchParams(search);
    const rawStatus = p.get("status");
    const status = rawStatus === "ACTIVE" || rawStatus === "INACTIVE" ? rawStatus : "ALL";
    const page = Number.parseInt(p.get("page") ?? "", 10);
    return {
      q: p.get("q")?.trim() ?? "",
      status,
      page: Number.isFinite(page) && page > 0 ? page : 1,
    };
  }

  function serializeDemo(state: DemoFilter, baseSearch: string): string {
    const p = new URLSearchParams(baseSearch);
    p.delete("q");
    p.delete("status");
    p.delete("page");
    if (state.q) p.set("q", state.q);
    if (state.status !== "ALL") p.set("status", state.status);
    if (state.page > 1) p.set("page", String(state.page));
    return p.toString();
  }

  function DemoList({ remember = true }: { remember?: boolean }) {
    const { state, update, replace } = useListUrlState<DemoFilter>({
      listPath: "/users",
      parse: parseDemo,
      serialize: serializeDemo,
      applyPatch: (cur, patch) => ({
        ...cur,
        ...patch,
        page: patch.page !== undefined ? patch.page : 1,
      }),
      remember,
    });
    const search = useDebouncedSearch(state.q, (q) => update({ q }));

    return (
      <div>
        <input
          aria-label="Tìm kiếm"
          value={search.value}
          onChange={(e) => search.onChange(e.target.value)}
        />
        <button type="button" onClick={() => update({ status: "ACTIVE" })}>
          Lọc hoạt động
        </button>
        <button type="button" onClick={() => update({ page: 3 })}>
          Trang 3
        </button>
        <button
          type="button"
          onClick={() => {
            search.reset();
            replace({ q: "", status: "ALL", page: 1 });
          }}
        >
          Xóa lọc
        </button>
        <output data-testid="state">{JSON.stringify(state)}</output>
      </div>
    );
  }

  it("đọc URL ban đầu, dùng history.replaceState (không pushState), debounce tìm kiếm và ghi nhớ URL", () => {
    vi.useFakeTimers();
    const pushSpy = vi.spyOn(window.history, "pushState");
    const replaceSpy = vi.spyOn(window.history, "replaceState");

    nav.pathname = "/users";
    nav.search = "tab=extra";
    window.history.replaceState(null, "", "/users?tab=extra");

    render(<DemoList />);

    // Đổi trạng thái -> cập nhật URL ngay và giữ tham số ngoài bộ lọc (`tab=extra`).
    fireEvent.click(screen.getByRole("button", { name: "Lọc hoạt động" }));
    expect(window.location.search).toBe("?tab=extra&status=ACTIVE");
    expect(readRememberedListHref("/users")).toBe("/users?tab=extra&status=ACTIVE");
    expect(pushSpy).not.toHaveBeenCalled();

    // Sang trang 3
    fireEvent.click(screen.getByRole("button", { name: "Trang 3" }));
    expect(window.location.search).toBe("?tab=extra&status=ACTIVE&page=3");

    // Gõ tìm kiếm -> chờ 300ms mới ghi URL, đồng thời về trang 1.
    const input = screen.getByRole("textbox", { name: "Tìm kiếm" });
    fireEvent.change(input, { target: { value: "  nguyen  " } });
    expect(window.location.search).toBe("?tab=extra&status=ACTIVE&page=3");

    act(() => {
      vi.advanceTimersByTime(300);
    });
    expect(window.location.search).toBe("?tab=extra&q=nguyen&status=ACTIVE");
    expect(readRememberedListHref("/users")).toBe("/users?tab=extra&q=nguyen&status=ACTIVE");

    // Xóa rỗng ô tìm kiếm -> cập nhật ngay không chờ 300ms.
    fireEvent.change(input, { target: { value: "" } });
    expect(window.location.search).toBe("?tab=extra&status=ACTIVE");
    expect(replaceSpy).toHaveBeenCalled();
    expect(pushSpy).not.toHaveBeenCalled();
  });

  it("theo dõi điều hướng ngoài (menu bên trái mở sạch) và popstate của trình duyệt", () => {
    nav.pathname = "/users";
    nav.search = "q=linh&status=ACTIVE&page=2";
    window.history.replaceState(null, "", "/users?q=linh&status=ACTIVE&page=2");

    const view = render(<DemoList />);
    expect(screen.getByTestId("state")).toHaveTextContent(
      JSON.stringify({ q: "linh", status: "ACTIVE", page: 2 }),
    );

    // Giả lập bấm mục menu trái mở `/users` sạch -> useSearchParams đổi về rỗng.
    nav.search = "";
    window.history.replaceState(null, "", "/users");
    view.rerender(<DemoList />);
    expect(screen.getByTestId("state")).toHaveTextContent(
      JSON.stringify({ q: "", status: "ALL", page: 1 }),
    );
    expect(screen.getByRole("textbox", { name: "Tìm kiếm" })).toHaveValue("");

    // Giả lập bấm Back trình duyệt -> popstate khôi phục bộ lọc cũ.
    window.history.replaceState(null, "", "/users?q=an&status=INACTIVE&page=4");
    act(() => {
      window.dispatchEvent(new PopStateEvent("popstate"));
    });
    expect(screen.getByTestId("state")).toHaveTextContent(
      JSON.stringify({ q: "an", status: "INACTIVE", page: 4 }),
    );
  });

  it("không ghi đè sessionStorage khi remember=false (bảng con trong chi tiết)", () => {
    rememberListUrl("/users", "/users?status=ACTIVE");
    nav.pathname = "/users";
    nav.search = "";
    window.history.replaceState(null, "", "/users");

    render(<DemoList remember={false} />);
    fireEvent.click(screen.getByRole("button", { name: "Lọc hoạt động" }));
    expect(readRememberedListHref("/users")).toBe("/users?status=ACTIVE");
  });
});
