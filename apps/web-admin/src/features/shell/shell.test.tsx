import { readFileSync } from "node:fs";
import path from "node:path";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import * as grading from "@/features/grading/api";
import type * as SessionApi from "@/features/session/api";
import { SessionProvider } from "@/features/session/session-provider";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import { AppShell } from "./app-shell";
import { useSetBreadcrumbLeaf } from "./breadcrumb-leaf";
import { readRememberedListHref, rememberListUrl } from "@/lib/list-return";
import { initialsOf } from "./user-menu";

const mocks = vi.hoisted(() => ({
  pathname: { current: "/" },
  logout: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  usePathname: () => mocks.pathname.current,
}));
vi.mock("@/features/session/api", async (importOriginal) => {
  const actual = await importOriginal<typeof SessionApi>();
  return { ...actual, logout: mocks.logout };
});
beforeEach(() => {
  window.localStorage.clear();
  mocks.pathname.current = "/";
});

afterEach(() => {
  mocks.logout.mockReset();
  vi.restoreAllMocks();
});

function LeafPage({ label }: { label: string | undefined }) {
  useSetBreadcrumbLeaf(label);
  return <p>Trang con</p>;
}

describe("initialsOf", () => {
  it("ghép chữ cái đầu của từ đầu và từ cuối (bỏ qua từ số), hoặc hai chữ cái đầu khi chỉ có một từ", () => {
    expect(initialsOf("Quản trị nội dung", "content.admin")).toBe("QD");
    expect(initialsOf("Vận hành", "ops.admin")).toBe("VH");
    expect(initialsOf("Vận hành CSKH", "ops.admin")).toBe("VC");
    expect(initialsOf("Học viên 01", "student01")).toBe("HV");
    expect(initialsOf("", "ops.admin")).toBe("OA");
    expect(initialsOf("", "platform")).toBe("PL");
  });
});

describe("AppShell", () => {
  it("hiện sidebar, breadcrumb Tổng quan › Bảng điều khiển, và menu avatar gồm Hồ sơ, Đổi mật khẩu, Đăng xuất", async () => {
    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>
          <p>Nội dung trang</p>
        </AppShell>
      </SessionProvider>,
    );

    const nav = screen.getByRole("navigation", { name: "Menu chính" });
    const dashboardLink = await waitFor(() => screen.getByRole("link", { name: "Bảng điều khiển" }));
    expect(nav).toContainElement(dashboardLink);
    expect(dashboardLink).toHaveAttribute("aria-current", "page");
    await userEvent.click(within(nav).getByRole("button", { name: "Mở rộng thanh menu" }));
    await userEvent.click(within(nav).getByRole("button", { name: "Người dùng" }));
    const usersGroup = within(nav).getByRole("list", { name: "Người dùng" });
    expect(within(usersGroup).getAllByRole("listitem")).toHaveLength(2);
    expect(within(usersGroup).getByRole("link", { name: "Tài khoản" })).not.toHaveAttribute("aria-current");

    const breadcrumb = screen.getByRole("navigation", { name: "Vị trí hiện tại" });
    expect(breadcrumb).toHaveTextContent("Tổng quan");
    expect(breadcrumb).toHaveTextContent("Bảng điều khiển");

    const banner = screen.getByRole("banner");
    const themeButton = within(banner).getByRole("button", { name: "Chuyển sang chế độ tối" });
    const localeButton = within(banner).getByRole("button", { name: "Chọn ngôn ngữ" });
    const trigger = within(banner).getByRole("button", { name: "Menu tài khoản" });
    expect(themeButton.compareDocumentPosition(localeButton) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(localeButton.compareDocumentPosition(trigger) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(themeButton.compareDocumentPosition(trigger) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(trigger).toHaveTextContent("ops.admin");
    expect(trigger).toHaveClass("focus-visible:ring-primary-text");
    expect(trigger.className).not.toContain("ring-primary-600/30");
    await userEvent.click(trigger);

    // Menu tài khoản không lặp mục điều hướng sidebar (Trang quản trị, Trang học viên); Hồ sơ ở đầu menu (UNI-3186).
    expect(screen.queryByRole("menuitem", { name: "Trang quản trị" })).toBeNull();
    expect(screen.queryByRole("menuitem", { name: "Trang học viên" })).toBeNull();
    expect(screen.getAllByRole("menuitem").map((item) => item.textContent)).toEqual([
      "Hồ sơ",
      "Đổi mật khẩu",
      "Đăng xuất",
    ]);
    expect(screen.getByRole("menuitem", { name: "Hồ sơ" })).toHaveAttribute("href", "/profile");
    expect(screen.getByRole("menuitem", { name: "Đổi mật khẩu" })).toHaveAttribute(
      "href",
      "http://localhost:3000/change-password?source=account-menu",
    );

    await userEvent.click(screen.getByRole("menuitem", { name: "Đăng xuất" }));

    await waitFor(() => expect(mocks.logout).toHaveBeenCalledTimes(1));
  });

  it("nút mở menu tài khoản hiện ảnh đại diện thật khi phiên có avatarUrl", async () => {
    renderWithProviders(
      <SessionProvider
        loadSession={async () => ({
          ...TEST_ADMIN_SESSION,
          avatarUrl: "/api/v1/avatars/0192f3a1-0000-7000-8000-000000000001",
        })}
      >
        <AppShell>
          <p>Nội dung trang</p>
        </AppShell>
      </SessionProvider>,
    );

    const trigger = await screen.findByRole("button", { name: "Menu tài khoản" });
    const img = trigger.querySelector("img");
    expect(img).not.toBeNull();
    expect(img).toHaveAttribute("src", "/api/v1/avatars/0192f3a1-0000-7000-8000-000000000001");
  });

  it("folds each group or all groups and shows only permitted links in the compact rail", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>Content</AppShell>
      </SessionProvider>,
    );
    const nav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    const users = await nav.findByRole("button", { name: "Người dùng" });
    expect(nav.queryAllByRole("list")).toHaveLength(0);
    expect(nav.queryByRole("button", { name: "Thương mại" })).toBeNull();
    await user.hover(users);
    const accounts = nav.getByRole("link", { name: "Tài khoản" });
    await user.hover(accounts);
    expect(accounts).toBeVisible();
    await user.unhover(accounts);
    await waitFor(() => expect(nav.queryAllByRole("list")).toHaveLength(0));
    users.focus();
    await user.keyboard("{ArrowRight}");
    expect(nav.getByRole("link", { name: "Tài khoản" })).toHaveFocus();
    await user.keyboard("{End}");
    expect(nav.getByRole("link", { name: "Lớp học" })).toHaveFocus();
    await user.keyboard("{Escape}");
    expect(users).toHaveFocus();
    expect(nav.queryAllByRole("list")).toHaveLength(0);
    await user.click(nav.getByRole("button", { name: "Mở rộng thanh menu" }));
    await user.hover(nav.getByRole("button", { name: "Người dùng" }));
    expect(nav.getByRole("link", { name: "Tài khoản" })).toBeVisible();
    await user.click(nav.getByRole("button", { name: "Mở rộng tất cả nhóm" }));
    expect(nav.getAllByRole("list")).toHaveLength(2);
    await user.click(nav.getByRole("button", { name: "Thu gọn tất cả nhóm" }));
    expect(nav.queryAllByRole("list")).toHaveLength(0);
    await user.hover(nav.getByRole("button", { name: "Thu gọn thanh menu" }));
    await new Promise((resolve) => setTimeout(resolve, 400));
    expect(screen.queryByRole("tooltip")).toBeNull();
    await user.click(nav.getByRole("button", { name: "Thu gọn thanh menu" }));
    expect(nav.queryByRole("button", { name: "Mở rộng tất cả nhóm" })).toBeNull();
  });

  it("remembers the expanded menu and open groups; shortcut ignores editable fields", async () => {
    const user = userEvent.setup();
    const matchMedia = window.matchMedia.bind(window);
    vi.spyOn(window, "matchMedia").mockImplementation((query) => ({
      ...matchMedia(query),
      matches: query === "(min-width: 801px)",
    }));
    const renderPage = () =>
      renderWithProviders(
        <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
          <AppShell>
            <input aria-label="Search" />
          </AppShell>
        </SessionProvider>,
      );
    const view = renderPage();
    const input = screen.getByRole("textbox");
    await user.click(input);
    await user.keyboard("[[");
    expect(input).toHaveValue("[");
    expect(screen.getByRole("button", { name: "Mở rộng thanh menu" })).toBeVisible();
    input.blur();
    await user.keyboard("[[");
    await user.click(await screen.findByRole("button", { name: "Người dùng" }));
    view.unmount();
    renderPage();
    expect(await screen.findByRole("link", { name: "Tài khoản" })).toBeVisible();
    expect(screen.getByRole("button", { name: "Thu gọn thanh menu" })).toBeVisible();
    expect(screen.getByRole("link", { name: "Chuyển tới nội dung chính" })).toHaveAttribute("href", "#main");
    expect(screen.getByRole("main")).toHaveAttribute("id", "main");
  });

  it("only fetches and announces the waiting count for a permitted session", async () => {
    const counts = vi
      .spyOn(grading, "getGradingItemCounts")
      .mockResolvedValue({ waiting: 7, inProgress: 1, done: 2, total: 10 });
    const mount = (permissions: string[]) =>
      renderWithProviders(
        <SessionProvider loadSession={async () => ({ ...TEST_ADMIN_SESSION, permissions })}>
          <AppShell>Nội dung</AppShell>
        </SessionProvider>,
      );
    const first = mount([]);
    await screen.findByRole("link", { name: "Bảng điều khiển" });
    expect(counts).not.toHaveBeenCalled();
    first.unmount();

    const viewOnly = mount(["GRADING.VIEW", "CATALOG.VIEW"]);
    const group = await screen.findByRole("button", { name: "Nội dung" });
    await waitFor(() => expect(group).toHaveAccessibleDescription("7 câu tự luận chờ chấm"));
    viewOnly.unmount();

    for (const singlePermission of ["GRADING.MODIFY", "GRADING.MANAGE"]) {
      const single = mount([singlePermission, "CATALOG.VIEW"]);
      const singleGroup = await screen.findByRole("button", { name: "Nội dung" });
      await waitFor(() => expect(singleGroup).toHaveAccessibleDescription("7 câu tự luận chờ chấm"));
      single.unmount();
    }
  });

  it("thanh trên ở 360px: breadcrumb chỉ còn trang hiện tại, menu avatar chỉ còn avatar và tên đăng nhập hiện trong menu", async () => {
    mocks.pathname.current = "/users";
    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>
          <p>Nội dung trang</p>
        </AppShell>
      </SessionProvider>,
    );

    const breadcrumb = await screen.findByRole("navigation", { name: "Vị trí hiện tại" });
    const [group, current] = within(breadcrumb).getAllByRole("listitem");
    expect(group).toHaveTextContent("Người dùng");
    expect(group).toHaveClass("max-sm:hidden");
    expect(current).toHaveTextContent("Tài khoản");
    expect(current).not.toHaveClass("max-sm:hidden");
    // Nhóm trái co được để breadcrumb cắt chữ thay vì đẩy các nút bên phải ra ngoài; nhóm phải không co.
    expect(breadcrumb.parentElement).toHaveClass("flex-1", "min-w-0");

    const banner = screen.getByRole("banner");
    const trigger = await within(banner).findByRole("button", { name: "Menu tài khoản" });
    expect(trigger.parentElement).toHaveClass("shrink-0");
    expect(within(trigger).getByText("ops.admin")).toHaveClass("hidden", "sm:inline");
    expect(trigger).toHaveClass("pointer-coarse:after:absolute", "relative");

    await userEvent.click(trigger);
    expect(screen.getByText("Tài khoản: ops.admin")).toHaveClass("sm:hidden");
  });

  it("dưới lg: nút menu mở ngăn kéo trái chứa cùng menu; bấm một mục thì đóng và focus về nút menu", async () => {
    mocks.pathname.current = "/";
    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>
          <p>Nội dung trang</p>
        </AppShell>
      </SessionProvider>,
    );

    const banner = screen.getByRole("banner");
    const menuButton = within(banner).getByRole("button", { name: "Mở menu điều hướng" });
    expect(menuButton).toHaveAttribute("aria-expanded", "false");
    expect(menuButton).toHaveAttribute("aria-haspopup", "dialog");
    expect(menuButton).not.toHaveAttribute("aria-controls");
    // Nút menu đứng đầu thanh trên, trước breadcrumb.
    const breadcrumb = screen.getByRole("navigation", { name: "Vị trí hiện tại" });
    expect(menuButton.compareDocumentPosition(breadcrumb) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    await waitFor(() => screen.getByRole("link", { name: "Bảng điều khiển" }));

    await userEvent.click(menuButton);
    const drawer = await screen.findByRole("dialog", { name: "Menu điều hướng" });
    expect(drawer).toHaveClass("left-0", "rounded-r-xl");
    expect(menuButton).toHaveAttribute("aria-expanded", "true");
    expect(menuButton).toHaveAttribute("aria-controls", drawer.id);

    // Cùng danh sách với sidebar: bốn nhóm, mục đang mở đánh dấu như nhau. Sidebar nằm sau lớp phủ (aria-hidden).
    const drawerNav = within(drawer).getByRole("navigation", { name: "Menu chính" });
    expect(screen.getAllByRole("navigation", { name: "Menu chính" })).toEqual([drawerNav]);
    expect(within(drawerNav).queryAllByRole("list")).toHaveLength(0);
    await userEvent.click(within(drawerNav).getByRole("button", { name: "Người dùng" }));
    expect(within(drawerNav).getByRole("link", { name: "Bảng điều khiển" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    expect(within(drawer).getByText("Thi360 · Quản trị")).toBeInTheDocument();

    // jsdom không có router của Next: chặn điều hướng tải lại trang (sau khi handler của React đã chạy).
    const stopDocumentNavigation = (event: MouseEvent) => event.preventDefault();
    document.addEventListener("click", stopDocumentNavigation);
    try {
      await userEvent.click(within(drawerNav).getByRole("link", { name: "Tài khoản" }));
    } finally {
      document.removeEventListener("click", stopDocumentNavigation);
    }
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await waitFor(() => expect(menuButton).toHaveFocus());
    expect(menuButton).toHaveAttribute("aria-expanded", "false");
  });

  it("ngăn menu đóng bằng Esc, bằng nút × và khi đổi trang; focus về nút menu", async () => {
    mocks.pathname.current = "/";
    const tree = () => (
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>
          <p>Nội dung trang</p>
        </AppShell>
      </SessionProvider>
    );
    const { rerender } = renderWithProviders(tree());
    const menuButton = screen.getByRole("button", { name: "Mở menu điều hướng" });

    await userEvent.click(menuButton);
    await screen.findByRole("dialog", { name: "Menu điều hướng" });
    await userEvent.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await waitFor(() => expect(menuButton).toHaveFocus());

    await userEvent.click(menuButton);
    const drawer = await screen.findByRole("dialog", { name: "Menu điều hướng" });
    await userEvent.click(within(drawer).getByRole("button", { name: "Đóng menu điều hướng" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await waitFor(() => expect(menuButton).toHaveFocus());

    // Đổi trang không qua menu (nút Lùi của trình duyệt): ngăn tự đóng.
    await userEvent.click(menuButton);
    await screen.findByRole("dialog", { name: "Menu điều hướng" });
    mocks.pathname.current = "/classes";
    rerender(tree());
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await waitFor(() => expect(menuButton).toHaveFocus());
    expect(menuButton).toHaveAttribute("aria-expanded", "false");
  });

  it("trang ngoài menu không có breadcrumb: menu avatar vẫn nằm bên phải thanh trên", async () => {
    mocks.pathname.current = "/trang-khong-co-trong-menu";
    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>
          <p>Nội dung trang</p>
        </AppShell>
      </SessionProvider>,
    );

    expect(screen.queryByRole("navigation", { name: "Vị trí hiện tại" })).not.toBeInTheDocument();
    const trigger = await screen.findByRole("button", { name: "Menu tài khoản" });
    expect(screen.getByRole("banner")).toContainElement(trigger);
  });

  it("trang con cung cấp mục cuối: breadcrumb Người dùng › Lớp học (liên kết) › mã lớp, gỡ mục cuối khi trang rời đi", async () => {
    mocks.pathname.current = "/classes/abc";
    const { rerender } = renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>
          <LeafPage label="LOP-A" />
        </AppShell>
      </SessionProvider>,
    );

    const breadcrumb = await screen.findByRole("navigation", { name: "Vị trí hiện tại" });
    await waitFor(() => expect(breadcrumb).toHaveTextContent("LOP-A"));
    expect(breadcrumb).toHaveTextContent("Người dùng");
    expect(within(breadcrumb).getByRole("link", { name: "Lớp học" })).toHaveAttribute("href", "/classes");
    expect(within(breadcrumb).getByText("LOP-A")).toHaveAttribute("aria-current", "page");

    rerender(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>
          <LeafPage label={undefined} />
        </AppShell>
      </SessionProvider>,
    );
    await waitFor(() => expect(breadcrumb).not.toHaveTextContent("LOP-A"));
    expect(within(breadcrumb).queryByRole("link", { name: "Lớp học" })).toBeNull();
    expect(within(breadcrumb).getByText("Lớp học")).toHaveAttribute("aria-current", "page");
  });

  it("chỉ có một vùng cuộn dọc ở #main: .shell và .main đặt position:relative để sr-only không làm trình duyệt sinh thanh cuộn thứ hai", () => {
    const css = readFileSync(path.join(import.meta.dirname, "shell.module.css"), "utf8");
    const shellBlock = css.match(/\.shell\s*\{[^}]*\}/)?.[0] ?? "";
    const mainBlock = css.match(/\.main\s*\{[^}]*\}/)?.[0] ?? "";
    expect(shellBlock).toMatch(/position:\s*relative/);
    expect(shellBlock).toMatch(/overflow:\s*clip/);
    expect(shellBlock).toMatch(/height:\s*100dvh/);
    expect(mainBlock).toMatch(/position:\s*relative/);
    expect(mainBlock).toMatch(/overflow:\s*auto/);
    expect(mainBlock).toMatch(/overscroll-behavior:\s*contain/);
    expect(mainBlock).toMatch(/scrollbar-gutter:\s*stable/);
    expect(css).toMatch(/:global\(html\):has\(\.shell\)\s*\{[^}]*scrollbar-gutter:\s*auto/);
  });

  it("đo lại chiều cao và vị trí vạch chỉ mục thanh bên khi danh sách đổi kích thước (mở rộng thanh bên)", async () => {
    const originalResizeObserver = globalThis.ResizeObserver;
    const observers = new Map<Element, ResizeObserverCallback>();

    class MockResizeObserver {
      private cb: ResizeObserverCallback;
      constructor(cb: ResizeObserverCallback) {
        this.cb = cb;
      }
      observe(target: Element) {
        observers.set(target, this.cb);
      }
      unobserve(target: Element) {
        observers.delete(target);
      }
      disconnect() {
        for (const [el, cb] of Array.from(observers.entries())) {
          if (cb === this.cb) observers.delete(el);
        }
      }
    }

    globalThis.ResizeObserver = MockResizeObserver as unknown as typeof ResizeObserver;
    try {
      mocks.pathname.current = "/users";
      const { container } = renderWithProviders(
        <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
          <AppShell>
            <p>Nội dung trang</p>
          </AppShell>
        </SessionProvider>,
      );

      await waitFor(() => {
        expect(container.querySelector('a[aria-current="page"]')).not.toBeNull();
      });
      const activeLink = container.querySelector<HTMLAnchorElement>('a[aria-current="page"]')!;
      const tree = activeLink.closest("ul")!;
      const indicator = tree.querySelector<HTMLLIElement>("[data-active-indicator]")!;

      let treeWidth = 44;
      let linkHeight = 52; // Mô phỏng chữ xuống dòng khi thanh bên thu gọn 64px.
      tree.getBoundingClientRect = () =>
        ({ left: 0, right: treeWidth, top: 0, bottom: 140, width: treeWidth, height: 140 }) as DOMRect;
      activeLink.getBoundingClientRect = () =>
        ({ left: 30, right: treeWidth, top: 2, bottom: 2 + linkHeight, width: Math.max(10, treeWidth - 30), height: linkHeight }) as DOMRect;

      const cb = observers.get(tree);
      expect(cb).toBeDefined();

      // Lần đo lúc thu gọn: vạch cao 52 - 16 = 36px.
      act(() => {
        cb?.([], {} as ResizeObserver);
      });
      expect(tree).toHaveAttribute("data-indicator-ready", "true");
      expect(indicator.style.height).toBe("36px");

      // Mở rộng thanh bên: dòng còn 1 hàng (32px), ResizeObserver tự đo lại thành 32 - 16 = 16px.
      treeWidth = 228;
      linkHeight = 32;
      act(() => {
        cb?.([], {} as ResizeObserver);
      });
      expect(indicator.style.height).toBe("16px");
      expect(indicator).toHaveAttribute("data-animated", "false");
    } finally {
      globalThis.ResizeObserver = originalResizeObserver;
    }
  });

  it("chuyển mục menu giữ nguyên node DOM của sidebar và topbar, đóng flyout, đổi mục đang chọn và hiện skeleton trong #main (UNI-3116)", async () => {
    const user = userEvent.setup();
    const loadSession = vi.fn().mockResolvedValue(TEST_ADMIN_SESSION);
    mocks.pathname.current = "/";

    const tree = (content: React.ReactNode) => (
      <SessionProvider loadSession={loadSession}>
        <AppShell>{content}</AppShell>
      </SessionProvider>
    );

    const view = renderWithProviders(tree(<h1>Bảng điều khiển</h1>));

    const bannerBefore = screen.getByRole("banner");
    const navBefore = screen.getByRole("navigation", { name: "Menu chính" });
    const mainBefore = screen.getByRole("main");
    expect(screen.getByRole("link", { name: "Chuyển tới nội dung chính" })).toHaveAttribute("href", "#main");

    // Mở flyout ở chế độ rail rồi chuyển sang /users: flyout đóng nhưng node DOM của thanh bên vẫn giữ nguyên.
    const usersTriggerBefore = await within(navBefore).findByRole("button", { name: "Người dùng" });
    await user.hover(usersTriggerBefore);
    expect(within(navBefore).getByRole("link", { name: "Tài khoản" })).toBeVisible();

    mocks.pathname.current = "/users";
    view.rerender(tree(<ShellContentSkeleton />));

    expect(screen.getByRole("banner")).toBe(bannerBefore);
    expect(screen.getByRole("navigation", { name: "Menu chính" })).toBe(navBefore);
    expect(screen.getByRole("main")).toBe(mainBefore);
    expect(within(navBefore).getByRole("button", { name: "Người dùng" })).toBe(usersTriggerBefore);
    expect(usersTriggerBefore).toHaveAttribute("data-active", "true");
    expect(within(navBefore).queryAllByRole("list")).toHaveLength(0);

    const breadcrumb = screen.getByRole("navigation", { name: "Vị trí hiện tại" });
    expect(breadcrumb).toHaveTextContent("Người dùng");
    expect(breadcrumb).toHaveTextContent("Tài khoản");

    const skeletonStatus = within(mainBefore).getByRole("status", { name: "Đang tải" });
    expect(skeletonStatus).toHaveAttribute("aria-busy", "true");
    expect(bannerBefore).not.toContainElement(skeletonStatus);
    expect(navBefore).not.toContainElement(skeletonStatus);
    expect(loadSession).toHaveBeenCalledTimes(1);
  });

  it("breadcrumb trang chi tiết dùng URL danh sách đã ghi nhớ, còn menu bên trái mở danh sách sạch và xóa URL cũ", async () => {
    const user = userEvent.setup();
    mocks.pathname.current = "/classes/class-1";
    rememberListUrl("/classes", "/classes?status=ACTIVE&q=12A");

    function LeafPage() {
      useSetBreadcrumbLeaf("LOP-12A");
      return <p>Chi tiết lớp</p>;
    }

    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AppShell>
          <LeafPage />
        </AppShell>
      </SessionProvider>,
    );

    const breadcrumb = await screen.findByRole("navigation", { name: "Vị trí hiện tại" });
    await waitFor(() => expect(breadcrumb).toHaveTextContent("LOP-12A"));
    expect(within(breadcrumb).getByRole("link", { name: "Lớp học" })).toHaveAttribute(
      "href",
      "/classes?status=ACTIVE&q=12A",
    );

    // Menu bên trái luôn trỏ tới `/classes` sạch và xóa URL ghi nhớ khi bấm.
    const nav = screen.getByRole("navigation", { name: "Menu chính" });
    const usersGroup = await within(nav).findByRole("button", { name: "Người dùng" });
    await user.hover(usersGroup);
    const sidebarClassesLink = within(nav).getByRole("link", { name: "Lớp học" });
    expect(sidebarClassesLink).toHaveAttribute("href", "/classes");
    await user.click(sidebarClassesLink);
    expect(readRememberedListHref("/classes")).toBeNull();
  });
});
