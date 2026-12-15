import { screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import AnnouncementsLayout from "@/app/(shell)/announcements/layout";
import NewAnnouncementLayout from "@/app/(shell)/announcements/new/layout";
import EditAnnouncementLayout from "@/app/(shell)/announcements/[id]/edit/layout";
import { DashboardView } from "@/features/dashboard/dashboard-view";
import { fakeApi, ok, withRealApi } from "@/test/fake-api";

import { AnnouncementDetailView } from "../components/announcement-detail-view";
import { AnnouncementListView } from "../components/announcement-list-view";
import {
  ANN_ID_1,
  ANNOUNCEMENT_DETAIL_PATH,
  ANNOUNCEMENTS_PATH,
  FULL_ANNOUNCEMENT_PERMISSIONS,
  VIEW_ONLY_ANNOUNCEMENT_PERMISSIONS,
  announcementDetailFixture,
  announcementSummaryFixture,
  renderWithAnnouncementSession,
} from "./announcement-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/announcements",
  useSearchParams: () => new URLSearchParams(),
}));

withRealApi();

beforeEach(() => {
  fakeApi.get(
    ANNOUNCEMENTS_PATH,
    ok({
      items: [announcementSummaryFixture({ status: "SCHEDULED" })],
      page: 0,
      size: 20,
      totalItems: 1,
      totalPages: 1,
    }),
  );
  fakeApi.get(
    ANNOUNCEMENT_DETAIL_PATH,
    ok(announcementDetailFixture({ status: "SCHEDULED" })),
  );
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe("Announcement permissions & platform admin bypass (AC-5: ĐT 49, A6.7)", () => {
  it("không quyền: mọi route /announcements, /new, /[id]/edit đều hiện ForbiddenView", async () => {
    const r1 = renderWithAnnouncementSession(
      <AnnouncementsLayout>
        <p>List content</p>
      </AnnouncementsLayout>,
      { permissions: [] },
    );
    expect(await screen.findByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeInTheDocument();
    expect(screen.queryByText("List content")).not.toBeInTheDocument();
    r1.unmount();

    const r2 = renderWithAnnouncementSession(
      <NewAnnouncementLayout>
        <p>New form</p>
      </NewAnnouncementLayout>,
      { permissions: [] },
    );
    expect(await screen.findByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeInTheDocument();
    r2.unmount();

    renderWithAnnouncementSession(
      <EditAnnouncementLayout>
        <p>Edit form</p>
      </EditAnnouncementLayout>,
      { permissions: [] },
    );
    expect(await screen.findByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeInTheDocument();
  });

  it("chỉ VIEW: xem danh sách & chi tiết được nhưng ẩn nút Tạo/Sửa/Hủy; vào /new và /[id]/edit hiện ForbiddenView", async () => {
    const listRender = renderWithAnnouncementSession(
      <AnnouncementsLayout>
        <AnnouncementListView />
      </AnnouncementsLayout>,
      { permissions: VIEW_ONLY_ANNOUNCEMENT_PERMISSIONS },
    );
    expect(await screen.findByText("Lịch mở đề thi thử ĐGNL HSA đợt 2")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Tạo thông báo" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Sửa thông báo/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Hủy lịch gửi/ })).not.toBeInTheDocument();
    listRender.unmount();

    const detailRender = renderWithAnnouncementSession(
      <AnnouncementsLayout>
        <AnnouncementDetailView announcementId={ANN_ID_1} />
      </AnnouncementsLayout>,
      { permissions: VIEW_ONLY_ANNOUNCEMENT_PERMISSIONS },
    );
    expect(await screen.findByText("Lịch mở đề thi thử ĐGNL HSA đợt 2")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Sửa" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Hủy lịch gửi" })).not.toBeInTheDocument();
    detailRender.unmount();

    const newRender = renderWithAnnouncementSession(
      <NewAnnouncementLayout>
        <p>New form</p>
      </NewAnnouncementLayout>,
      { permissions: VIEW_ONLY_ANNOUNCEMENT_PERMISSIONS },
    );
    expect(await screen.findByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeInTheDocument();
    newRender.unmount();

    renderWithAnnouncementSession(
      <EditAnnouncementLayout>
        <p>Edit form</p>
      </EditAnnouncementLayout>,
      { permissions: VIEW_ONLY_ANNOUNCEMENT_PERMISSIONS },
    );
    expect(await screen.findByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeInTheDocument();
  });

  it("MODIFY và quản trị viên nền tảng (realm MASTER, không cần mã quyền riêng) đều đủ quyền xem, tạo, sửa, hủy", async () => {
    for (const cfg of [
      { permissions: FULL_ANNOUNCEMENT_PERMISSIONS, realm: "APP" as const },
      { permissions: [], realm: "MASTER" as const },
    ]) {
      const listView = renderWithAnnouncementSession(
        <AnnouncementsLayout>
          <AnnouncementListView />
        </AnnouncementsLayout>,
        cfg,
      );
      expect(await screen.findByRole("link", { name: "Tạo thông báo" })).toHaveAttribute(
        "href",
        "/announcements/new",
      );
      listView.unmount();

      const newGate = renderWithAnnouncementSession(
        <NewAnnouncementLayout>
          <p>Allowed new form</p>
        </NewAnnouncementLayout>,
        cfg,
      );
      expect(await screen.findByText("Allowed new form")).toBeInTheDocument();
      newGate.unmount();

      const editGate = renderWithAnnouncementSession(
        <EditAnnouncementLayout>
          <p>Allowed edit form</p>
        </EditAnnouncementLayout>,
        cfg,
      );
      expect(await screen.findByText("Allowed edit form")).toBeInTheDocument();
      editGate.unmount();
    }
  });

  it("lối tắt DashboardView dùng NAVIGATION thật: chỉ có ANNOUNCEMENT.VIEW hiện mục Gửi thông báo (vi và en); không quyền thì ẩn", async () => {
    const viView = renderWithAnnouncementSession(<DashboardView />, {
      permissions: VIEW_ONLY_ANNOUNCEMENT_PERMISSIONS,
      locale: "vi",
    });
    const viLink = await screen.findByRole("link", { name: /Gửi thông báo/ });
    expect(viLink).toHaveAttribute("href", "/announcements");
    expect(viLink).toHaveTextContent("Soạn, hẹn giờ và theo dõi thông báo gửi tới học viên");
    viView.unmount();

    const enView = renderWithAnnouncementSession(<DashboardView />, {
      permissions: VIEW_ONLY_ANNOUNCEMENT_PERMISSIONS,
      locale: "en",
    });
    const enLink = await screen.findByRole("link", { name: /Send announcements/ });
    expect(enLink).toHaveAttribute("href", "/announcements");
    expect(enLink).toHaveTextContent("Compose, schedule, and track student announcements");
    enView.unmount();

    renderWithAnnouncementSession(<DashboardView />, {
      permissions: [],
      locale: "vi",
    });
    await waitFor(() => {
      expect(screen.getByRole("heading", { name: /Xin chào/ })).toBeInTheDocument();
    });
    expect(screen.queryByRole("link", { name: /Gửi thông báo/ })).not.toBeInTheDocument();
  });
});
