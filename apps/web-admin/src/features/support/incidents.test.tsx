import { afterEach, expect, it, vi } from "vitest";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import * as api from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { BreadcrumbLeafProvider, useBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { isActivePath, NAVIGATION, resolveBreadcrumb } from "@/lib/navigation";
import { renderWithProviders } from "@/test/render";
import { readRememberedListHref, rememberListUrl } from "@/lib/list-return";
import { Incident } from "./incident";
import { Incidents } from "./incidents";
import { Queue } from "./queue";

const nav = vi.hoisted(() => ({ pathname: "/support/incidents", search: "", replace: vi.fn() }));
const sessionState = vi.hoisted(() => ({
  status: "ready" as "loading" | "ready",
  session: { realm: "APP" as "APP" | "MASTER", id: "agent", permissions: ["SUPPORT.VIEW"] },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => nav.pathname,
  useSearchParams: () => new URLSearchParams(nav.search),
  useRouter: () => ({ replace: nav.replace }),
}));

vi.mock("@/features/session/session-provider", () => ({
  useSession: () => sessionState,
}));

function BreadcrumbLeafProbe() {
  const leaf = useBreadcrumbLeaf();
  return <output data-testid="breadcrumb-leaf">{leaf ?? ""}</output>;
}

afterEach(() => {
  vi.restoreAllMocks();
  nav.search = "";
  nav.replace.mockClear();
  sessionState.status = "ready";
  sessionState.session.realm = "APP";
  sessionState.session.id = "agent";
  sessionState.session.permissions = ["SUPPORT.VIEW"];
});

it.each([320, 1100])(
  "renders SC code with copy button, title, readable team, linked count, creator, time, and no raw UUIDs at width %i",
  async (width) => {
    vi.spyOn(Date, "now").mockReturnValue(Date.parse("2026-12-10T06:00:00Z"));
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
      new DOMRect(0, 0, width, 100),
    );
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, "clipboard", {
      configurable: true,
      value: { writeText },
    });

    const idA = "01a25ed2-0001-7000-8000-000000000001";
    const idB = "01a25ed2-0002-7000-8000-000000000002";

    vi.spyOn(api, "listSupportIncidents").mockResolvedValue({
      total: 2,
      items: [
        {
          incidentId: idA,
          code: "SC261210VNP001",
          title: "Gián đoạn cổng thanh toán VNPAY",
          createdAt: "2026-12-10T05:50:00Z",
          queueNameVi: "Tiếp nhận chung",
          queueNameEn: "General intake",
          linkedTicketCount: 4,
          creatorName: "Phạm Minh Anh",
          creatorUsername: "anh.pm",
          creatorRealm: "APP",
        },
        {
          incidentId: idB,
          code: "SC261210LGN002",
          title: "Lỗi đăng nhập đồng loạt",
          createdAt: "2026-12-10T04:00:00Z",
          queueNameVi: "Hỗ trợ thanh toán",
          queueNameEn: "Payment support",
          linkedTicketCount: 0,
          creatorName: "Quản trị hệ thống",
          creatorUsername: "sys.admin",
          creatorRealm: "MASTER",
        },
      ],
    });

    renderWithProviders(
      <BreadcrumbLeafProvider>
        <BreadcrumbLeafProbe />
        <Incidents />
      </BreadcrumbLeafProvider>,
    );

    const linkA = await screen.findByRole("link", { name: "Gián đoạn cổng thanh toán VNPAY" });
    expect(linkA).toHaveAttribute("href", `/support/incidents/${idA}`);

    const area = screen.getByRole(width === 320 ? "list" : "table", { name: "Danh sách sự cố" });
    expect(area).toContainElement(linkA);

    const rowA = linkA.closest(width === 320 ? "li" : "tr")!;
    expect(rowA).toHaveTextContent("SC261210VNP001");
    expect(rowA).toHaveTextContent("Tiếp nhận chung");
    expect(rowA).toHaveTextContent("4 phiếu");
    expect(rowA).toHaveTextContent("Phạm Minh Anh");
    expect(rowA).toHaveTextContent("anh.pm");
    expect(rowA).not.toHaveTextContent(idA);

    const linkB = within(area).getByRole("link", { name: "Lỗi đăng nhập đồng loạt" });
    expect(linkB).toHaveAttribute("href", `/support/incidents/${idB}`);
    const rowB = linkB.closest(width === 320 ? "li" : "tr")!;
    expect(rowB).toHaveTextContent("SC261210LGN002");
    expect(rowB).toHaveTextContent("Hỗ trợ thanh toán");
    expect(rowB).toHaveTextContent("0 phiếu");
    expect(rowB).toHaveTextContent("Quản trị hệ thống");
    expect(rowB).toHaveTextContent("Nền tảng");
    expect(rowB).not.toHaveTextContent(idB);

    // Zero raw UUIDs anywhere in visible text
    expect(document.body).not.toHaveTextContent(idA);
    expect(document.body).not.toHaveTextContent(idB);

    // Copy SC code button works
    fireEvent.click(within(rowA).getByRole("button", { name: "Sao chép Mã sự cố" }));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith("SC261210VNP001"));

    // Breadcrumb leaf is set to "Sự cố"
    expect(screen.getByTestId("breadcrumb-leaf")).toHaveTextContent("Sự cố");
  },
);

it("marks the active Support NavTab correctly on /support/incidents and /support", async () => {
  vi.spyOn(api, "listSupportIncidents").mockResolvedValue({ items: [], total: 0 });
  const { unmount } = renderWithProviders(<Incidents />);

  const incidentTabs = screen.getByRole("navigation", { name: "Điều hướng khu vực hỗ trợ" });
  const ticketsTabOnIncidents = within(incidentTabs).getByRole("link", { name: "Phiếu hỗ trợ" });
  const incidentsTabOnIncidents = within(incidentTabs).getByRole("link", { name: "Sự cố" });
  expect(ticketsTabOnIncidents).toHaveAttribute("href", "/support");
  expect(incidentsTabOnIncidents).toHaveAttribute("href", "/support/incidents");
  expect(incidentsTabOnIncidents).toHaveAttribute("aria-current", "page");
  expect(ticketsTabOnIncidents).not.toHaveAttribute("aria-current");
  unmount();

  vi.spyOn(api, "searchSupportQueue").mockResolvedValue({ items: [], total: 0 });
  renderWithProviders(<Queue />);
  const queueTabs = screen.getByRole("navigation", { name: "Điều hướng khu vực hỗ trợ" });
  const ticketsTabOnQueue = within(queueTabs).getByRole("link", { name: "Phiếu hỗ trợ" });
  const incidentsTabOnQueue = within(queueTabs).getByRole("link", { name: "Sự cố" });
  expect(ticketsTabOnQueue).toHaveAttribute("aria-current", "page");
  expect(incidentsTabOnQueue).not.toHaveAttribute("aria-current");
});

it("keeps sidebar Support item active and resolves Operations > Support breadcrumb for /support/incidents*", () => {
  const deskItem = NAVIGATION.flatMap((g) => g.items).find((item) => item.id === "desk")!;
  const access = {
    entries: new Set<"desk" | "reports" | "journal">(["desk"]),
    permissions: new Set(["SUPPORT.VIEW"]),
  };

  for (const path of ["/support/incidents", "/support/incidents/01a25ed2-0001-7000-8000-000000000001"]) {
    expect(isActivePath(deskItem, path), path).toBe(true);
    const trail = resolveBreadcrumb(NAVIGATION, path, access);
    expect(trail?.group.id, path).toBe("operations");
    expect(trail?.item.id, path).toBe("desk");
  }
});

it("handles loading, empty, error, and cursor pagination states", async () => {
  // Loading skeleton while request is pending
  let resolveFetch!: (value: Awaited<ReturnType<typeof api.listSupportIncidents>>) => void;
  const pending = new Promise<Awaited<ReturnType<typeof api.listSupportIncidents>>>((resolve) => {
    resolveFetch = resolve;
  });
  const spy = vi.spyOn(api, "listSupportIncidents").mockReturnValue(pending);
  const { client } = renderWithProviders(<Incidents />);
  expect(screen.getByRole("table", { name: "Danh sách sự cố" })).toHaveAttribute("aria-busy", "true");

  // Empty state
  await act(async () => {
    resolveFetch({ items: [], total: 0 });
  });
  expect(await screen.findByText("Chưa có sự cố nào")).toBeVisible();

  // Pagination cursor links
  nav.search = "cursor=page-1-cursor";
  spy.mockResolvedValue({
    total: 40,
    nextCursor: "page-2-cursor",
    items: [
      {
        incidentId: "01a25ed2-0003-7000-8000-000000000003",
        code: "SC261210PAG003",
        title: "Sự cố trang 2",
        createdAt: "2026-12-10T03:00:00Z",
        queueNameVi: "Tiếp nhận chung",
        queueNameEn: "General intake",
        linkedTicketCount: 1,
      },
    ],
  });
  await act(async () => {
    await client.invalidateQueries({ queryKey: ["desk-incidents"] });
  });
  expect(await screen.findByRole("link", { name: "Trang sau" })).toHaveAttribute(
    "href",
    "/support/incidents?cursor=page-2-cursor",
  );

  // Error state with retry
  spy.mockRejectedValue(new api.DeskHttpError(500));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-incidents"] });
  });
  expect(await screen.findByRole("alert")).toHaveTextContent("Không tải được dữ liệu.");
});

it("links back to /support/incidents from Incident detail and shows readable metadata without UUIDs", async () => {
  const incId = "01a25ed2-0009-7000-8000-000000000009";
  const ticketId = "01a25ed2-0009-7000-8000-000000000010";
  vi.spyOn(api, "getSupportIncident").mockResolvedValue({
    incident: {
      incidentId: incId,
      code: "SC261210DET009",
      title: "Sự cố hệ thống chấm điểm",
      createdAt: "2026-12-10T05:00:00Z",
      queueNameVi: "Tiếp nhận chung",
      queueNameEn: "General intake",
      linkedTicketCount: 1,
      creatorName: "Trần Thị Hỗ Trợ",
      creatorUsername: "support01",
      creatorRealm: "APP",
    },
    ticketIds: [ticketId],
    tickets: [
      {
        ticketId,
        code: "HT261210DET010",
        summary: "Chưa thấy điểm sau khi nộp bài",
        category: "RESULT",
        state: "IN_PROGRESS",
      },
    ],
  });

  renderWithProviders(<Incident id={incId} />);
  expect(await screen.findByRole("heading", { level: 1, name: "Sự cố hệ thống chấm điểm" })).toBeVisible();
  expect(screen.getByRole("link", { name: "Về danh sách sự cố" })).toHaveAttribute(
    "href",
    "/support/incidents",
  );
  expect(screen.getByText("Tiếp nhận chung")).toBeVisible();
  expect(screen.getByText("Trần Thị Hỗ Trợ")).toBeVisible();
  expect(screen.getByRole("link", { name: "Chưa thấy điểm sau khi nộp bài" })).toHaveAttribute(
    "href",
    `/support/${ticketId}`,
  );
  expect(document.body).not.toHaveTextContent(incId);
  expect(document.body).not.toHaveTextContent(ticketId);
});

it("remembers /support/incidents cursor URL and restores it in Incident detail back link", async () => {
  nav.pathname = "/support/incidents";
  nav.search = "cursor=page-2";
  vi.spyOn(api, "listSupportIncidents").mockResolvedValue({ total: 0, items: [] });

  const listView = renderWithProviders(<Incidents />);
  await waitFor(() => {
    expect(readRememberedListHref("/support/incidents")).toBe("/support/incidents?cursor=page-2");
  });
  listView.unmount();

  const incId = "01a25ed2-0009-7000-8000-000000000019";
  rememberListUrl("/support/incidents", "/support/incidents?cursor=page-2");
  vi.spyOn(api, "getSupportIncident").mockResolvedValue({
    incident: {
      incidentId: incId,
      code: "SC261210DET019",
      title: "Sự cố trang 2",
      createdAt: "2026-12-10T05:00:00Z",
    },
    ticketIds: [],
    tickets: [],
  });

  renderWithProviders(<Incident id={incId} />);
  expect(await screen.findByRole("link", { name: "Về danh sách sự cố" })).toHaveAttribute(
    "href",
    "/support/incidents?cursor=page-2",
  );
});

it("filters incidents by status, creates an incident via dialog, and remembers status filter", async () => {
  sessionState.session.permissions = ["SUPPORT.VIEW", "SUPPORT.MODIFY"];
  const listSpy = vi.spyOn(api, "listSupportIncidents").mockResolvedValue({
    total: 1,
    items: [
      {
        incidentId: "01a25ed2-0010-7000-8000-000000000010",
        code: "SC261211OPN001",
        title: "Sự cố đang mở",
        status: "OPEN",
        revision: 0,
        createdAt: "2026-12-11T01:00:00Z",
        lostAt: "2026-12-09T01:00:00Z",
        restoredAt: "2026-12-11T03:00:00Z",
        platformFaultConfirmed: true,
        queueNameVi: "Tiếp nhận chung",
        queueNameEn: "General intake",
        linkedTicketCount: 2,
        scopeCount: 1,
      },
    ],
  });
  vi.spyOn(api, "listSupportIncidentQueues").mockResolvedValue([
    {
      queueId: "01a25ed2-0010-7000-8000-000000000099",
      defaultIntake: true,
      nameVi: "Tiếp nhận chung",
      nameEn: "General intake",
    },
  ]);
  const createSpy = vi
    .spyOn(api, "createSupportIncident")
    .mockResolvedValue({ incidentId: "01a25ed2-0010-7000-8000-000000000088" });

  const user = userEvent.setup();
  renderWithProviders(<Incidents />);

  expect(await screen.findByText("Sự cố đang mở")).toBeVisible();
  expect(screen.getByText("Lỗi nền tảng")).toBeVisible();

  // Switch status filter to CLOSED
  await user.click(screen.getByRole("radio", { name: "Đã đóng" }));
  await waitFor(() =>
    expect(listSpy).toHaveBeenLastCalledWith(expect.anything(), { status: "CLOSED", size: 30 }),
  );
  expect(readRememberedListHref("/support/incidents")).toBe("/support/incidents?status=CLOSED");

  // Open Create Incident dialog and submit
  await user.click(screen.getByRole("button", { name: "Tạo sự cố" }));
  const dialog = await screen.findByRole("dialog");
  await user.type(within(dialog).getByLabelText(/Tiêu đề sự cố/), "Sự cố mới tạo từ danh sách");
  await user.click(within(dialog).getByRole("button", { name: "Tạo sự cố" }));

  await waitFor(() =>
    expect(createSpy).toHaveBeenCalledWith(expect.anything(), {
      queueId: "01a25ed2-0010-7000-8000-000000000099",
      title: "Sự cố mới tạo từ danh sách",
    }),
  );
});

it("manages incident details, searchable scope, platform fault confirmation, batch assess and history", async () => {
  sessionState.session.permissions = ["SUPPORT.VIEW", "SUPPORT.MODIFY"];
  const incId = "01a25ed2-0020-7000-8000-000000000020";
  const classId = "01a25ed2-0020-7000-8000-000000000021";
  const ticketId = "01a25ed2-0020-7000-8000-000000000022";

  const baseDetail: Awaited<ReturnType<typeof api.getSupportIncident>> = {
    incident: {
      incidentId: incId,
      code: "SC261211MGT020",
      title: "Gián đoạn hệ thống thi",
      status: "OPEN",
      revision: 1,
      createdAt: "2026-12-10T01:00:00Z",
      lostAt: "2026-12-08T01:00:00Z",
      restoredAt: "2026-12-10T03:00:00Z",
      platformFaultConfirmed: false,
      queueNameVi: "Tiếp nhận chung",
      queueNameEn: "General intake",
      linkedTicketCount: 1,
      scopeCount: 1,
      creatorName: "Nguyễn Văn Hỗ Trợ",
      creatorUsername: "support.vn",
      creatorRealm: "APP",
    },
    scopes: [
      {
        scopeId: classId,
        code: "HSA-K1",
        name: "Lớp luyện thi HSA K1",
        active: true,
        deleted: false,
        addedAt: "2026-12-10T02:00:00Z",
      },
    ],
    history: [
      {
        changeId: "01a25ed2-0020-7000-8000-000000000030",
        revision: 0,
        action: "CREATED",
        occurredAt: "2026-12-10T01:00:00Z",
        actorName: "Nguyễn Văn Hỗ Trợ",
        actorUsername: "support.vn",
        actorRealm: "APP",
        details: { title: "Gián đoạn hệ thống thi" } as unknown as Record<string, never>,
      },
    ],
    ticketIds: [ticketId],
    tickets: [
      {
        ticketId,
        code: "HT261210MGT022",
        summary: "Không vào được bài thi",
        category: "ATTEMPT",
        state: "IN_PROGRESS",
      },
    ],
  };

  const getSpy = vi.spyOn(api, "getSupportIncident").mockResolvedValue(baseDetail);
  vi.spyOn(api, "listSupportIncidentScopeOptions").mockResolvedValue([
    { scopeId: classId, code: "HSA-K1", name: "Lớp luyện thi HSA K1", active: true },
    {
      scopeId: "01a25ed2-0020-7000-8000-000000000023",
      code: "TSA-K2",
      name: "Lớp luyện thi TSA K2",
      active: true,
    },
  ]);

  const confirmSpy = vi.spyOn(api, "setSupportIncidentPlatformFault").mockResolvedValue({
    ...baseDetail,
    incident: {
      ...baseDetail.incident!,
      revision: 2,
      platformFaultConfirmed: true,
      platformFaultConfirmedAt: "2026-12-10T04:00:00Z",
      platformFaultConfirmedByName: "Nguyễn Văn Hỗ Trợ",
    },
  });

  const batchSpy = vi.spyOn(api, "assessIncidentOutageEntitlements").mockResolvedValue({
    incidentId: incId,
    incidentRevision: 3,
    totalLinkedTickets: 1,
    ticketsEvaluated: 1,
    ticketsSkippedResolved: 0,
    ticketsSkippedNoOwner: 0,
    ticketsWithNoGrants: 0,
    totalGrantsEvaluated: 2,
    appliedCount: 1,
    alreadyAppliedCount: 0,
    unchangedCount: 1,
    unchangedReasons: [{ reason: "UNBOUNDED", count: 1 }],
  });

  const user = userEvent.setup();
  renderWithProviders(<Incident id={incId} />);

  expect(await screen.findByRole("heading", { level: 1, name: "Gián đoạn hệ thống thi" })).toBeVisible();
  expect(screen.getByText("HSA-K1 · Lớp luyện thi HSA K1")).toBeVisible();
  expect(screen.getByText("Đã tạo sự cố")).toBeVisible();
  expect(document.body).not.toHaveTextContent(incId);
  expect(document.body).not.toHaveTextContent(classId);

  // Confirm platform fault via ConfirmDialog (never window.confirm)
  await user.click(screen.getByRole("button", { name: "Xác nhận lỗi nền tảng" }));
  const confirmDialog = await screen.findByRole("dialog");
  await user.click(within(confirmDialog).getByRole("button", { name: "Xác nhận lỗi nền tảng" }));

  await waitFor(() =>
    expect(confirmSpy).toHaveBeenCalledWith(expect.anything(), incId, {
      expectedRevision: 1,
      confirmed: true,
    }),
  );

  // Run batch assessment via ConfirmDialog and see summary
  getSpy.mockResolvedValue({
    ...baseDetail,
    incident: { ...baseDetail.incident!, revision: 3, platformFaultConfirmed: true },
  });
  await user.click(screen.getByRole("button", { name: "Xét gia hạn cho tất cả phiếu" }));
  const batchDialog = await screen.findByRole("dialog");
  await user.click(within(batchDialog).getByRole("button", { name: "Chạy xét gia hạn" }));

  await waitFor(() => expect(batchSpy).toHaveBeenCalledWith(expect.anything(), incId, 2));
  expect(await screen.findByText("Kết quả xét gia hạn hàng loạt")).toBeVisible();
  expect(
    screen.getByText(/Quyền thi không giới hạn thời hạn bắt đầu nên không cần gia hạn: 1 quyền/),
  ).toBeVisible();
});

it("AC-1 & AC-4: Incidents dùng 60s khi hub healthy + refetch theo tín hiệu, 4s khi unhealthy; 403 ẩn bảng tại chỗ; 400 cursor bỏ cursor giữ status", async () => {
  const hub = createControllableRealtimeHub("healthy");
  nav.search = "status=OPEN&cursor=bad-cursor";

  const listSpy = vi.spyOn(api, "listSupportIncidents").mockResolvedValue({
    total: 1,
    items: [
      {
        incidentId: "01a25ed2-0030-7000-8000-000000000030",
        code: "SC261214LIST01",
        title: "Sự cố ban đầu",
        status: "OPEN",
        createdAt: "2026-12-14T01:00:00Z",
        queueNameVi: "Tiếp nhận chung",
        queueNameEn: "General intake",
        linkedTicketCount: 1,
      },
    ],
  });

  const { client } = renderWithProviders(
    <RealtimeProvider hub={hub}>
      <Incidents />
    </RealtimeProvider>,
  );

  expect(await screen.findByText("Sự cố ban đầu")).toBeVisible();
  expect(hub.listenerCount("desk.tickets")).toBe(1);

  const query = client
    .getQueryCache()
    .findAll({ queryKey: ["desk-incidents"] })
    .find((q) => q.observers.length > 0);
  expect(query?.observers[0]?.options.refetchInterval).toBe(60_000);

  listSpy.mockResolvedValue({
    total: 1,
    items: [
      {
        incidentId: "01a25ed2-0030-7000-8000-000000000030",
        code: "SC261214LIST02",
        title: "Sự cố cập nhật SSE",
        status: "OPEN",
        createdAt: "2026-12-14T01:05:00Z",
        queueNameVi: "Tiếp nhận chung",
        queueNameEn: "General intake",
        linkedTicketCount: 2,
      },
    ],
  });
  act(() => {
    hub.emit("desk.tickets");
  });
  expect(await screen.findByText("Sự cố cập nhật SSE")).toBeVisible();

  act(() => {
    hub.setHealth("unhealthy");
  });
  await waitFor(() => {
    expect(query?.observers[0]?.options.refetchInterval).toBe(4_000);
  });
  act(() => {
    hub.setHealth("healthy");
  });

  // 403 ẩn danh sách cũ nhưng giữ thanh tab
  listSpy.mockRejectedValueOnce(new api.DeskHttpError(403));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-incidents"] });
  });
  await waitFor(() => expect(screen.queryByText("Sự cố cập nhật SSE")).toBeNull());
  expect(screen.getByRole("navigation", { name: "Điều hướng khu vực hỗ trợ" })).toBeVisible();

  // Phục hồi 200 trước khi thử 400 cursor (403 và 400 cùng bộ lọc dùng chung cổng list-incidents)
  listSpy.mockResolvedValue({
    total: 1,
    items: [
      {
        incidentId: "01a25ed2-0030-7000-8000-000000000032",
        code: "SC261214LIST03",
        title: "Sự cố phục hồi 200",
        status: "OPEN",
        createdAt: "2026-12-14T01:10:00Z",
        queueNameVi: "Tiếp nhận chung",
        queueNameEn: "General intake",
        linkedTicketCount: 1,
      },
    ],
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-incidents"] });
  });
  expect(await screen.findByText("Sự cố phục hồi 200")).toBeVisible();

  // 400 cursor bỏ cursor, giữ status=OPEN, hiện khối lỗi phân trang khi trang 1 cũng lỗi
  const callsBefore400 = listSpy.mock.calls.length;
  listSpy.mockRejectedValue(new api.DeskHttpError(400));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-incidents"] });
  });
  expect(await screen.findByRole("button", { name: "Tải lại trang đầu" })).toBeVisible();
  expect(listSpy).toHaveBeenLastCalledWith(expect.anything(), { status: "OPEN", size: 30 });
  expect(listSpy.mock.calls.length - callsBefore400).toBeLessThanOrEqual(2);
});

it("R1-2 (red-first): Incidents Filter A bị 403 rồi chuyển sang trang/cursor B đang tải không làm lộ dữ liệu cũ của Filter A qua placeholderData", async () => {
  nav.search = "status=OPEN&cursor=page-1";
  const pendingFilterB = Promise.withResolvers<Awaited<ReturnType<typeof api.listSupportIncidents>>>();
  const listSpy = vi.spyOn(api, "listSupportIncidents").mockImplementation(async (_client, query) => {
    if (query?.cursor === "page-2") {
      return pendingFilterB.promise;
    }
    return {
      total: 1,
      items: [
        {
          incidentId: "01a25ed2-0030-7000-8000-000000009901",
          code: "SC261215SECRET-A",
          title: "Sự cố bí mật bộ lọc A",
          status: "OPEN",
          createdAt: "2026-12-15T01:00:00Z",
          queueNameVi: "Tiếp nhận chung",
          queueNameEn: "General intake",
          linkedTicketCount: 1,
        },
      ],
    };
  });

  const { client, rerender } = renderWithProviders(<Incidents />);
  expect(await screen.findByText("Sự cố bí mật bộ lọc A")).toBeVisible();

  listSpy.mockImplementation(async (_client, query) => {
    if (query?.cursor === "page-2") {
      return pendingFilterB.promise;
    }
    throw new api.DeskHttpError(403);
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-incidents"] });
  });
  await waitFor(() => expect(screen.queryByText("Sự cố bí mật bộ lọc A")).toBeNull());

  nav.search = "status=OPEN&cursor=page-2";
  rerender(<Incidents />);
  await waitFor(() =>
    expect(listSpy).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ cursor: "page-2" })),
  );

  expect(screen.queryByText("Sự cố bí mật bộ lọc A")).toBeNull();
  expect(screen.queryByText("SC261215SECRET-A")).toBeNull();

  await act(async () => {
    pendingFilterB.resolve({ total: 0, items: [] });
  });
});

it("R1-12: đang hồi phục 400 cursor về trang 1 mà trang 1 trả 403 thì hiện thẻ từ chối quyền thay vì lỗi phân trang", async () => {
  nav.search = "status=OPEN&cursor=expired-cursor";
  const listSpy = vi.spyOn(api, "listSupportIncidents").mockImplementation(async (_client, query) => {
    if (query?.cursor) {
      throw new api.DeskHttpError(400);
    }
    throw new api.DeskHttpError(403);
  });

  renderWithProviders(<Incidents />);

  await waitFor(() => expect(listSpy).toHaveBeenCalledWith(expect.anything(), { status: "OPEN", size: 30 }));
  expect(await screen.findByText("Không có quyền xem danh sách sự cố")).toBeVisible();
  expect(screen.queryByRole("button", { name: "Tải lại trang đầu" })).toBeNull();
});

it("R2-2 (red-first): Page 1 (200) -> Page 2 (200) -> Page 2 (403) -> quay lại Page 1 (503) vẫn giữ ẩn", async () => {
  nav.search = "status=OPEN";
  let page1Mode: "200" | "503" = "200";
  let page2Mode: "200" | "403" = "200";
  const listSpy = vi.spyOn(api, "listSupportIncidents").mockImplementation(async (_client, query) => {
    if (query?.cursor === "c2") {
      if (page2Mode === "403") throw new api.DeskHttpError(403);
      return {
        total: 2,
        items: [
          {
            incidentId: "01a25ed2-0030-7000-8000-000000000222",
            code: "SC261215PAGE2",
            title: "Sự cố trang 2",
            status: "OPEN",
            createdAt: "2026-12-15T01:05:00Z",
            queueNameVi: "Tiếp nhận chung",
            queueNameEn: "General intake",
            linkedTicketCount: 1,
          },
        ],
      };
    }
    if (page1Mode === "503") throw new api.DeskHttpError(503);
    return {
      total: 2,
      nextCursor: "c2",
      items: [
        {
          incidentId: "01a25ed2-0030-7000-8000-000000000221",
          code: "SC261215PAGE1-SECRET",
          title: "Sự cố bí mật trang 1",
          status: "OPEN",
          createdAt: "2026-12-15T01:00:00Z",
          queueNameVi: "Tiếp nhận chung",
          queueNameEn: "General intake",
          linkedTicketCount: 1,
        },
      ],
    };
  });

  const { client, rerender } = renderWithProviders(<Incidents />);
  expect(await screen.findByText("Sự cố bí mật trang 1")).toBeVisible();

  const nextLink = screen.getByRole("link", { name: "Trang sau" });
  const nextHref = nextLink.getAttribute("href");
  expect(nextHref).toBeTruthy();
  nav.search = new URL(nextHref!, "http://localhost").search.slice(1);
  rerender(<Incidents />);
  expect(await screen.findByText("Sự cố trang 2")).toBeVisible();

  const firstPageLink = screen.getByRole("link", { name: "Trang đầu" });
  const firstPageHref = firstPageLink.getAttribute("href");
  expect(firstPageHref).toBeTruthy();

  page2Mode = "403";
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-incidents"] });
  });
  await waitFor(() => expect(screen.queryByText("Sự cố trang 2")).toBeNull());
  expect(await screen.findByText("Không có quyền xem danh sách sự cố")).toBeVisible();

  page1Mode = "503";
  nav.search = new URL(firstPageHref!, "http://localhost").search.slice(1);
  rerender(<Incidents />);
  await waitFor(() => expect(listSpy).toHaveBeenCalledWith(expect.anything(), { status: "OPEN", size: 30 }));
  await act(async () => {
    await new Promise((r) => setTimeout(r, 15));
  });
  expect(screen.queryByText("Sự cố bí mật trang 1")).toBeNull();
  expect(screen.getByText("Không có quyền xem danh sách sự cố")).toBeVisible();
});
