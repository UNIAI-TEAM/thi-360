import { focusManager, useQuery } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Toaster, toast } from "@thi360/ui";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { AppShell } from "@/features/shell/app-shell";
import en from "@/messages/en.json";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import {
  isSupportQueuePath,
  SUPPORT_NEW_COUNT_KEY_PREFIX,
  SUPPORT_NEW_COUNT_POLL_MS,
  SUPPORT_NEW_QUEUE_HREF,
} from "./notifications";

const mocks = vi.hoisted(() => ({
  pathname: { current: "/users" },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => mocks.pathname.current,
}));

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

const ENTRIES_PATH = "/api/v1/admin/operations/entries";
const SEARCH_PATH = "/api/v1/admin/support/tickets/search";

function supportSession(overrides: Partial<Session> = {}): Session {
  return {
    ...TEST_ADMIN_SESSION,
    permissions: ["ATTEMPT.VIEW", "SUPPORT.VIEW"],
    ...overrides,
  };
}

function searchCalls() {
  return fakeApi.calls.filter((call) => call.path === SEARCH_PATH);
}

beforeEach(() => {
  window.localStorage.clear();
  mocks.pathname.current = "/users";
  focusManager.setFocused(true);
});

afterEach(() => {
  act(() => {
    toast.dismiss();
  });
  focusManager.setFocused(undefined);
  vi.restoreAllMocks();
});

describe("isSupportQueuePath", () => {
  it("chỉ khớp đúng màn hàng chờ /support, không khớp trang chi tiết", () => {
    expect(isSupportQueuePath("/support")).toBe(true);
    expect(isSupportQueuePath("/support/")).toBe(true);
    expect(isSupportQueuePath("/support/01a25e58-ad44-7cbd-8fa7-214d0075be90")).toBe(false);
    expect(isSupportQueuePath("/support/incidents/123")).toBe(false);
    expect(isSupportQueuePath("/users")).toBe(false);
  });
});

describe("Thông báo yêu cầu hỗ trợ mới (sidebar badge + toast)", () => {
  it("không gọi API đếm khi thiếu quyền SUPPORT.VIEW hoặc thiếu phạm vi hàng chờ", async () => {
    // Thiếu quyền SUPPORT.VIEW
    fakeApi.get(ENTRIES_PATH, ok({ desk: false, reports: false, journal: true }));
    const first = renderWithProviders(
      <SessionProvider loadSession={async () => ({ ...TEST_ADMIN_SESSION, permissions: ["USER.VIEW"] })}>
        <AppShell>Nội dung</AppShell>
      </SessionProvider>,
    );
    await screen.findByRole("link", { name: "Bảng điều khiển" });
    expect(searchCalls()).toHaveLength(0);
    first.unmount();

    // Có SUPPORT.VIEW nhưng backend không cấp phạm vi hàng chờ (desk: false)
    fakeApi.reset();
    fakeApi.get(ENTRIES_PATH, ok({ desk: false, reports: false, journal: false }));
    fakeApi.get(SEARCH_PATH, ok({ items: [], total: 4 }));
    renderWithProviders(
      <SessionProvider loadSession={async () => supportSession({ permissions: ["SUPPORT.VIEW", "USER.VIEW"] })}>
        <AppShell>Nội dung</AppShell>
      </SessionProvider>,
    );
    await screen.findByRole("link", { name: "Bảng điều khiển" });
    await waitFor(() =>
      expect(fakeApi.calls.some((call) => call.path === ENTRIES_PATH)).toBe(true),
    );
    expect(searchCalls()).toHaveLength(0);
    expect(screen.queryByRole("link", { name: "Hỗ trợ" })).toBeNull();
  });

  it("ẩn badge khi số phiếu Mới là 0", async () => {
    const user = userEvent.setup();
    fakeApi.get(ENTRIES_PATH, ok({ desk: true, reports: false, journal: false }));
    fakeApi.get(SEARCH_PATH, ok({ items: [], total: 0 }));

    renderWithProviders(
      <SessionProvider loadSession={async () => supportSession()}>
        <AppShell>Nội dung</AppShell>
      </SessionProvider>,
    );

    const nav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    const opsGroup = await nav.findByRole("button", { name: "Vận hành" });
    await waitFor(() => expect(searchCalls()).toHaveLength(1));
    expect(searchCalls()[0]?.options).toMatchObject({
      params: { query: { filterVersion: 1, state: "NEW", size: 1 } },
    });
    expect(opsGroup).not.toHaveAttribute("aria-description");
    expect(within(opsGroup).queryByLabelText(/yêu cầu mới/)).toBeNull();

    // Mở rộng sidebar và nhóm Vận hành: mục Hỗ trợ cũng không có badge
    await user.click(nav.getByRole("button", { name: "Mở rộng thanh menu" }));
    await user.click(nav.getByRole("button", { name: "Vận hành" }));
    const supportLink = nav.getByRole("link", { name: "Hỗ trợ" });
    expect(supportLink).not.toHaveAttribute("aria-description");
    expect(within(supportLink).queryByLabelText(/yêu cầu mới/)).toBeNull();
  });

  it("hiện badge số phiếu Mới ở menu cả khi nhóm Vận hành thu gọn và mở rộng (kể cả khi chỉ có SUPPORT.VIEW) kèm nhãn trình đọc màn hình", async () => {
    const user = userEvent.setup();
    fakeApi.get(ENTRIES_PATH, ok({ desk: true, reports: false, journal: false }));
    fakeApi.get(SEARCH_PATH, ok({ items: [], total: 3 }));

    const view = renderWithProviders(
      <SessionProvider loadSession={async () => supportSession()}>
        <AppShell>Nội dung</AppShell>
      </SessionProvider>,
    );

    const nav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    const opsGroup = await nav.findByRole("button", { name: "Vận hành" });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("3 yêu cầu mới"));
    expect(within(opsGroup).getByLabelText("3 yêu cầu mới")).toHaveTextContent("3");

    await user.click(nav.getByRole("button", { name: "Mở rộng thanh menu" }));
    const collapsedOpsGroup = nav.getByRole("button", { name: "Vận hành" });
    expect(collapsedOpsGroup).toHaveAttribute("aria-expanded", "false");
    expect(collapsedOpsGroup).toHaveAccessibleDescription("3 yêu cầu mới");
    expect(within(collapsedOpsGroup).getByLabelText("3 yêu cầu mới")).toHaveTextContent("3");

    await user.click(collapsedOpsGroup);
    const supportLink = nav.getByRole("link", { name: /Hỗ trợ/ });
    expect(supportLink).toHaveAttribute("href", "/support");
    expect(supportLink).toHaveAccessibleDescription("3 yêu cầu mới");
    expect(within(supportLink).getByLabelText("3 yêu cầu mới")).toHaveTextContent("3");

    await user.click(nav.getByRole("button", { name: "Vận hành" }));
    expect(nav.getByRole("button", { name: "Vận hành" })).toHaveAccessibleDescription("3 yêu cầu mới");
    expect(within(nav.getByRole("button", { name: "Vận hành" })).getByLabelText("3 yêu cầu mới")).toHaveTextContent("3");
    view.unmount();

    // Chỉ có SUPPORT.VIEW vẫn thấy hai mục (Hỗ trợ + Ngày nghỉ lễ), nên nhóm Vận hành là nhóm thu/mở.
    fakeApi.reset();
    window.localStorage.clear();
    fakeApi.get(ENTRIES_PATH, ok({ desk: true, reports: false, journal: false }));
    fakeApi.get(SEARCH_PATH, ok({ items: [], total: 5 }));
    renderWithProviders(
      <SessionProvider
        loadSession={async () =>
          supportSession({ realm: "MASTER", permissions: ["SUPPORT.VIEW"] })
        }
      >
        <AppShell>Nội dung</AppShell>
      </SessionProvider>,
    );
    const supportOnlyNav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    const railOpsGroup = await supportOnlyNav.findByRole("button", { name: "Vận hành" });
    await waitFor(() => expect(railOpsGroup).toHaveAccessibleDescription("5 yêu cầu mới"));
    expect(within(railOpsGroup).getByLabelText("5 yêu cầu mới")).toHaveTextContent("5");

    await user.click(supportOnlyNav.getByRole("button", { name: "Mở rộng thanh menu" }));
    const expandedRailCollapsedGroup = supportOnlyNav.getByRole("button", { name: "Vận hành" });
    expect(expandedRailCollapsedGroup).toHaveAttribute("aria-expanded", "false");
    expect(expandedRailCollapsedGroup).toHaveAccessibleDescription("5 yêu cầu mới");
    expect(within(expandedRailCollapsedGroup).getByLabelText("5 yêu cầu mới")).toHaveTextContent("5");

    await user.click(expandedRailCollapsedGroup);
    const masterSupportLink = supportOnlyNav.getByRole("link", { name: /Hỗ trợ/ });
    expect(masterSupportLink).toHaveAttribute("href", "/support");
    expect(masterSupportLink).toHaveAccessibleDescription("5 yêu cầu mới");
    expect(within(masterSupportLink).getByLabelText("5 yêu cầu mới")).toHaveTextContent("5");
    const holidaysLink = supportOnlyNav.getByRole("link", { name: "Ngày nghỉ lễ" });
    expect(holidaysLink).toHaveAttribute("href", "/support/holidays");
    expect(holidaysLink).not.toHaveAttribute("aria-description");

    await user.click(supportOnlyNav.getByRole("button", { name: "Vận hành" }));
    const recollapsedGroup = supportOnlyNav.getByRole("button", { name: "Vận hành" });
    expect(recollapsedGroup).toHaveAttribute("aria-expanded", "false");
    expect(recollapsedGroup).toHaveAccessibleDescription("5 yêu cầu mới");
    expect(within(recollapsedGroup).getByLabelText("5 yêu cầu mới")).toHaveTextContent("5");
  });

  it("không báo toast ở lần tải đầu; chỉ báo khi số phiếu Mới tăng (kèm nút Mở hàng chờ → /support?state=NEW)", async () => {
    fakeApi.get(ENTRIES_PATH, ok({ desk: true, reports: false, journal: false }));
    let total = 2;
    fakeApi.get(SEARCH_PATH, () => ok({ items: [], total }));

    const { client } = renderWithProviders(
      <SessionProvider loadSession={async () => supportSession()}>
        <AppShell>Nội dung</AppShell>
        <Toaster />
      </SessionProvider>,
    );

    const nav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    const opsGroup = await nav.findByRole("button", { name: "Vận hành" });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("2 yêu cầu mới"));
    expect(screen.queryByText("Có yêu cầu hỗ trợ mới")).toBeNull();

    // Số phiếu giữ nguyên: không báo toast
    await act(async () => {
      await client.refetchQueries({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
    });
    expect(screen.queryByText("Có yêu cầu hỗ trợ mới")).toBeNull();

    // Số phiếu giảm (2 -> 1): cập nhật badge, không báo toast
    total = 1;
    await act(async () => {
      await client.refetchQueries({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
    });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("1 yêu cầu mới"));
    expect(screen.queryByText("Có yêu cầu hỗ trợ mới")).toBeNull();

    // Số phiếu tăng trở lại (1 -> 3): báo toast kèm nút Mở hàng chờ → /support?state=NEW
    total = 3;
    await act(async () => {
      await client.refetchQueries({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
    });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("3 yêu cầu mới"));
    expect(await screen.findByText("Có yêu cầu hỗ trợ mới")).toBeInTheDocument();
    const openLink = screen.getByRole("link", { name: "Mở hàng chờ" });
    expect(openLink).toHaveAttribute("href", SUPPORT_NEW_QUEUE_HREF);
  });

  it("không báo toast khi đang đứng ở màn hàng chờ /support mà tự làm mới danh sách; có báo ở màn chi tiết phiếu", async () => {
    mocks.pathname.current = "/support";
    fakeApi.get(ENTRIES_PATH, ok({ desk: true, reports: false, journal: false }));
    let total = 1;
    fakeApi.get(SEARCH_PATH, () => ok({ items: [], total }));
    const queueFetcher = vi.fn().mockResolvedValue({ items: [], total: 1 });

    function QueueObserver() {
      useQuery({
        queryKey: ["desk-queue", "APP", TEST_ADMIN_SESSION.id, ""],
        queryFn: queueFetcher,
      });
      return <p>Hàng chờ</p>;
    }

    const { client, rerender } = renderWithProviders(
      <SessionProvider loadSession={async () => supportSession()}>
        <AppShell>
          <QueueObserver />
        </AppShell>
        <Toaster />
      </SessionProvider>,
    );

    const nav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    const opsGroup = await nav.findByRole("button", { name: "Vận hành" });
    await waitFor(() => expect(queueFetcher).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("1 yêu cầu mới"));

    // Đang ở /support: tăng 1 -> 2 không bắn toast, nhưng làm mới ["desk-queue"]
    total = 2;
    await act(async () => {
      await client.refetchQueries({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
    });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("2 yêu cầu mới"));
    await waitFor(() => expect(queueFetcher).toHaveBeenCalledTimes(2));
    expect(screen.queryByText("Có yêu cầu hỗ trợ mới")).toBeNull();

    // Rời sang trang chi tiết phiếu /support/<id>: tăng 2 -> 3 thì bắn toast
    mocks.pathname.current = "/support/01a25e58-ad44-7cbd-8fa7-214d0075be90";
    rerender(
      <SessionProvider loadSession={async () => supportSession()}>
        <AppShell>
          <p>Chi tiết phiếu</p>
        </AppShell>
        <Toaster />
      </SessionProvider>,
    );
    total = 3;
    await act(async () => {
      await client.refetchQueries({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
    });
    expect(await screen.findByText("Có yêu cầu hỗ trợ mới")).toBeInTheDocument();
  });

  it("cấu hình polling 60 giây, dừng khi tab ẩn và hỏi lại ngay khi tab hiện lại", async () => {
    fakeApi.get(ENTRIES_PATH, ok({ desk: true, reports: false, journal: false }));
    fakeApi.get(SEARCH_PATH, ok({ items: [], total: 1 }));

    const { client } = renderWithProviders(
      <SessionProvider loadSession={async () => supportSession()}>
        <AppShell>Nội dung</AppShell>
      </SessionProvider>,
    );

    const nav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    const opsGroup = await nav.findByRole("button", { name: "Vận hành" });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("1 yêu cầu mới"));

    const queries = client.getQueryCache().findAll({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
    const activeQuery = queries.find((q) => q.observers.length > 0);
    expect(activeQuery).toBeDefined();
    const observerOptions = activeQuery?.observers[0]?.options;
    expect(observerOptions?.refetchInterval).toBe(SUPPORT_NEW_COUNT_POLL_MS);
    expect(observerOptions?.refetchIntervalInBackground).toBe(false);
    expect(observerOptions?.refetchOnWindowFocus).toBe("always");

    // Ẩn tab rồi hiện lại: TanStack Query gọi lại ngay
    const callsBefore = searchCalls().length;
    act(() => {
      focusManager.setFocused(false);
    });
    act(() => {
      focusManager.setFocused(true);
    });
    await waitFor(() => expect(searchCalls().length).toBeGreaterThan(callsBefore));
  });

  it("hỗ trợ tiếng Anh đúng khóa i18n cho badge và toast", async () => {
    fakeApi.get(ENTRIES_PATH, ok({ desk: true, reports: false, journal: false }));
    let total = 1;
    fakeApi.get(SEARCH_PATH, () => ok({ items: [], total }));

    const { client } = renderWithProviders(
      <SessionProvider loadSession={async () => supportSession()}>
        <AppShell>Content</AppShell>
        <Toaster />
      </SessionProvider>,
      { locale: "en", messages: en },
    );

    const nav = within(screen.getByRole("navigation", { name: "Main menu" }));
    const opsGroup = await nav.findByRole("button", { name: "Operations" });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("New support requests: 1"));

    total = 4;
    await act(async () => {
      await client.refetchQueries({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
    });
    expect(await screen.findByText("New support request")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Open queue" })).toHaveAttribute(
      "href",
      SUPPORT_NEW_QUEUE_HREF,
    );
  });

  it("AC-1 & AC-7: tín hiệu desk.tickets refetch ngay; 403 ẩn badge cũ qua 503 cho đến khi 200 mới", async () => {
    const hub = createControllableRealtimeHub("healthy");
    fakeApi.get(ENTRIES_PATH, ok({ desk: true, reports: false, journal: false }));
    let mode: "ok1" | "ok3" | "403" | "503" | "ok2" = "ok1";
    fakeApi.get(SEARCH_PATH, () => {
      if (mode === "403") return fail(403, { code: "FORBIDDEN", message: "no" });
      if (mode === "503") return fail(503, { code: "INTERNAL_ERROR", message: "down" });
      if (mode === "ok3") return ok({ items: [], total: 3 });
      if (mode === "ok2") return ok({ items: [], total: 2 });
      return ok({ items: [], total: 1 });
    });

    renderWithProviders(
      <RealtimeProvider hub={hub}>
        <SessionProvider loadSession={async () => supportSession()}>
          <AppShell>Nội dung</AppShell>
          <Toaster />
        </SessionProvider>
      </RealtimeProvider>,
    );

    const nav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    const opsGroup = await nav.findByRole("button", { name: "Vận hành" });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("1 yêu cầu mới"));
    expect(hub.listenerCount("desk.tickets")).toBeGreaterThanOrEqual(1);

    mode = "ok3";
    act(() => {
      hub.emit("desk.tickets");
    });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("3 yêu cầu mới"));

    mode = "403";
    act(() => {
      hub.emit("desk.tickets");
    });
    await waitFor(() => expect(opsGroup).not.toHaveAccessibleDescription());

    mode = "503";
    act(() => {
      hub.emit("desk.tickets");
    });
    expect(opsGroup).not.toHaveAccessibleDescription();

    mode = "ok2";
    act(() => {
      hub.emit("desk.tickets");
    });
    await waitFor(() => expect(opsGroup).toHaveAccessibleDescription("2 yêu cầu mới"));
  });
});
