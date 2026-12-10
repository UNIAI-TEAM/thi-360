import { afterEach, expect, it, vi } from "vitest";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import * as api from "@thi360/api-client";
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
          queueCode: "NH-EB5AD7",
          defaultIntakeQueue: true,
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
          queueCode: "NH-9F2C10",
          defaultIntakeQueue: false,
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
    expect(rowA).toHaveTextContent("Nhóm tiếp nhận mặc định");
    expect(rowA).toHaveTextContent("4 phiếu");
    expect(rowA).toHaveTextContent("Phạm Minh Anh");
    expect(rowA).toHaveTextContent("anh.pm");
    expect(rowA).not.toHaveTextContent(idA);

    const linkB = within(area).getByRole("link", { name: "Lỗi đăng nhập đồng loạt" });
    expect(linkB).toHaveAttribute("href", `/support/incidents/${idB}`);
    const rowB = linkB.closest(width === 320 ? "li" : "tr")!;
    expect(rowB).toHaveTextContent("SC261210LGN002");
    expect(rowB).toHaveTextContent("Nhóm hỗ trợ NH-9F2C10");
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
        queueCode: "NH-EB5AD7",
        defaultIntakeQueue: true,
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
      queueCode: "NH-EB5AD7",
      defaultIntakeQueue: true,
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
  expect(screen.getByText("Nhóm tiếp nhận mặc định")).toBeVisible();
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
