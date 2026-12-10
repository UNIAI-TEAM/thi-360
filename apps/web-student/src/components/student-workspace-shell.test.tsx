import { onlineManager } from "@tanstack/react-query";
import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { StudentHomeView } from "@/features/home/student-home-view";
import type { MyExamsResponse } from "@/features/my-exams/api";
import { renderWithProviders } from "@/test/render";
import { StudentWorkspaceShell, StudentWorkspaceSkeleton } from "./student-workspace-shell";

const nav = vi.hoisted(() => ({ pathname: "/home" }));
vi.mock("next/navigation", () => ({
  usePathname: () => nav.pathname,
  useRouter: () => ({ replace: vi.fn(), push: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));

const STUDENT = {
  id: "u-stu",
  username: "student01",
  fullName: "Học viên 01",
  realm: "APP" as const,
  access: "EXAM" as const,
  permissions: [],
  homeUrl: "http://localhost:3000/home",
};

const ADMIN = {
  id: "u-adm",
  username: "ops.admin",
  fullName: "Vận hành",
  realm: "APP" as const,
  access: "MANAGE" as const,
  permissions: ["USER.VIEW"],
  homeUrl: "http://localhost:3001",
};

afterEach(() => {
  onlineManager.setOnline(true);
  nav.pathname = "/home";
});

describe("StudentWorkspaceShell", () => {
  it("giữ nguyên nút DOM của thanh đầu trang, không nháy tải lại và đổi aria-current ngay khi chuyển trang học viên", async () => {
    nav.pathname = "/home";
    const loadSession = vi.fn().mockResolvedValue(STUDENT);

    const view = renderWithProviders(
      <StudentWorkspaceShell loadCurrentSession={loadSession}>
        <h1>Trang bài thi</h1>
      </StudentWorkspaceShell>,
    );

    const bannerBefore = screen.getByRole("banner");
    const mainBefore = screen.getByRole("main");
    expect(mainBefore).toHaveAttribute("id", "student-work");
    expect(within(bannerBefore).getByRole("link", { name: "Đến nội dung" })).toHaveAttribute(
      "href",
      "#student-work",
    );

    const menuButtonBefore = await within(bannerBefore).findByRole("button", { name: "Menu tài khoản" });
    expect(within(bannerBefore).getByRole("link", { name: "Bài thi của tôi" })).toHaveAttribute("aria-current", "page");
    expect(within(bannerBefore).getByRole("link", { name: "Lịch sử" })).not.toHaveAttribute("aria-current");

    // Chuyển sang /history ở giai đoạn loading.tsx: header giữ nguyên node DOM, aria-current đổi ngay, skeleton chỉ nằm trong main.
    nav.pathname = "/history";
    view.rerender(
      <StudentWorkspaceShell loadCurrentSession={loadSession}>
        <StudentWorkspaceSkeleton />
      </StudentWorkspaceShell>,
    );

    expect(screen.getByRole("banner")).toBe(bannerBefore);
    expect(screen.getByRole("main")).toBe(mainBefore);
    expect(within(bannerBefore).getByRole("button", { name: "Menu tài khoản" })).toBe(menuButtonBefore);
    expect(screen.queryByTestId("user-menu-placeholder")).toBeNull();
    expect(within(bannerBefore).getByRole("link", { name: "Lịch sử" })).toHaveAttribute("aria-current", "page");
    expect(within(bannerBefore).getByRole("link", { name: "Bài thi của tôi" })).not.toHaveAttribute("aria-current");

    const skeletonStatus = within(mainBefore).getByRole("status", { name: "Đang tải" });
    expect(skeletonStatus).toHaveAttribute("aria-busy", "true");
    expect(bannerBefore).not.toContainElement(skeletonStatus);

    // Trang mới xong: nội dung thay thế skeleton, header vẫn nguyên vẹn và chỉ gọi /me đúng 1 lần.
    view.rerender(
      <StudentWorkspaceShell loadCurrentSession={loadSession}>
        <h1>Lịch sử luyện thi</h1>
      </StudentWorkspaceShell>,
    );

    expect(screen.getByRole("banner")).toBe(bannerBefore);
    expect(screen.getByRole("heading", { level: 1, name: "Lịch sử luyện thi" })).toBeInTheDocument();
    expect(loadSession).toHaveBeenCalledTimes(1);
  });

  it("dùng chung SESSION_QUERY_KEY với trang con: chỉ gọi tải phiên một lần và cập nhật header khi thử lại", async () => {
    const loadSession = vi.fn().mockRejectedValueOnce(new Error("boom")).mockResolvedValueOnce(STUDENT);
    const loadExams = vi.fn<() => Promise<MyExamsResponse>>().mockResolvedValue({ items: [] });

    renderWithProviders(
      <StudentWorkspaceShell loadCurrentSession={loadSession}>
        <StudentHomeView loadCurrentSession={loadSession} loadMyExams={loadExams} />
      </StudentWorkspaceShell>,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Không tải được trang" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Menu tài khoản" })).toBeNull();
    expect(loadSession).toHaveBeenCalledTimes(1);

    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));

    expect(await screen.findByRole("heading", { level: 1, name: "Bài thi của tôi" })).toBeInTheDocument();
    expect(within(screen.getByRole("banner")).getByRole("button", { name: "Menu tài khoản" })).toBeInTheDocument();
    expect(loadSession).toHaveBeenCalledTimes(2);
  });

  it("phiên đang tải hiện giữ chỗ trong header; offline đang tạm dừng không giữ mãi placeholder; tài khoản quản trị chỉ hiện menu tài khoản", async () => {
    const loadingView = renderWithProviders(
      <StudentWorkspaceShell loadCurrentSession={() => new Promise(() => {})}>
        <p>Đang chờ</p>
      </StudentWorkspaceShell>,
    );
    const placeholder = screen.getByTestId("user-menu-placeholder");
    expect(screen.getByRole("banner")).toContainElement(placeholder);
    expect(placeholder).toHaveClass("h-11", "w-12.5");
    expect(screen.queryByRole("button", { name: "Menu tài khoản" })).toBeNull();
    loadingView.unmount();

    onlineManager.setOnline(false);
    const offlineView = renderWithProviders(
      <StudentWorkspaceShell loadCurrentSession={vi.fn()}>
        <p>Ngoại tuyến</p>
      </StudentWorkspaceShell>,
    );
    expect(screen.queryByTestId("user-menu-placeholder")).toBeNull();
    expect(screen.queryByRole("button", { name: "Menu tài khoản" })).toBeNull();
    offlineView.unmount();
    onlineManager.setOnline(true);

    renderWithProviders(
      <StudentWorkspaceShell loadCurrentSession={async () => ADMIN}>
        <p>Quản trị</p>
      </StudentWorkspaceShell>,
    );
    const trigger = await screen.findByRole("button", { name: "Menu tài khoản" });
    expect(within(screen.getByRole("banner")).queryByRole("navigation")).toBeNull();
    await userEvent.click(trigger);
    expect(screen.getByRole("menuitem", { name: "Trang quản trị" })).toHaveAttribute("href", "http://localhost:3001");
  });
});
