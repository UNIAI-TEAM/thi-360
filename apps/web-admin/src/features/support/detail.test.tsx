import { act, screen, waitFor } from "@testing-library/react";
import * as api from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { afterEach, expect, it, vi } from "vitest";
import { BreadcrumbLeafProvider, useBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { getPrincipalGuard } from "@/lib/api/client";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { renderWithProviders } from "@/test/render";
import { Detail } from "./detail";

function BreadcrumbProbe() {
  const leaf = useBreadcrumbLeaf();
  return <span data-testid="breadcrumb-leaf">{leaf ?? ""}</span>;
}

const user = {
  id: "staff-1",
  realm: "APP",
  username: "desk.staff",
  homeUrl: "/",
  permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY", "AUDIT.VIEW"],
};

vi.mock("@/features/session/session-provider", () => ({
  useSession: () => ({ status: "ready", session: user }),
}));
vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(),
}));

const TICKET_ID = "8e012faf-b142-4eeb-bc41-d3a440da894d";

afterEach(() => {
  vi.restoreAllMocks();
  sessionStorage.clear();
  getPrincipalGuard().reset();
});

it("messages 404 then ticket 503 keeps ticket hidden", async () => {
  const ticketRow = {
    version: 4,
    queueId: "team-1",
    ownerId: "student-1",
    ownerName: "Minh An",
    ticket: {
      ticketId: TICKET_ID,
      code: "HT261214RED01",
      state: "IN_PROGRESS" as const,
      category: "OTHER" as const,
      receivedAt: "2026-12-14T02:00:00Z",
    },
  };

  const getTicket = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue(ticketRow);
  const getMessages = vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [
      { kind: "INITIAL", messageId: "m-1", text: "Secret learner message" },
    ],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });

  const { client } = renderWithProviders(
    <BreadcrumbLeafProvider>
      <BreadcrumbProbe />
      <Detail id={TICKET_ID} />
    </BreadcrumbLeafProvider>,
  );
  expect(await screen.findByRole("heading", { name: /HT261214RED01/ })).toBeVisible();
  expect(screen.getByText("Secret learner message")).toBeVisible();
  expect(screen.getByTestId("breadcrumb-leaf")).toHaveTextContent("HT261214RED01");

  // Turn 1: ticket 200, then /messages 404 denies the shared ticket-view gate.
  getTicket.mockResolvedValueOnce(ticketRow);
  getMessages.mockRejectedValueOnce(new api.DeskHttpError(404));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(await screen.findByRole("heading", { name: "Không tìm thấy trang" })).toBeVisible();

  // Turn 2: ticket 503 must keep ticket code, body, and breadcrumb hidden.
  getTicket.mockRejectedValueOnce(new api.DeskHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
    await new Promise((resolve) => setTimeout(resolve, 0));
  });

  expect(getTicket).toHaveBeenCalledTimes(3);
  expect(screen.queryByRole("heading", { name: /HT261214RED01/ })).toBeNull();
  expect(screen.queryByText("Secret learner message")).toBeNull();
  expect(screen.getByTestId("breadcrumb-leaf")).toBeEmptyDOMElement();
});

it("AC-1 & AC-2: hub healthy 60s + signal refetch, unhealthy 4s; 200 muộn không mở lại; ticket 200 mở lại phiếu còn /messages chỉ mở khi /messages 200; đổi phiên xóa denial", async () => {
  const hub = createControllableRealtimeHub("healthy");
  const guard = getPrincipalGuard();
  guard.reset();
  guard.bind("APP:staff-A");

  const makeTicket = (code = "HT261214AC2", version = 4) => ({
    version,
    queueId: "team-1",
    ownerId: "student-1",
    ownerName: "Minh An",
    ticket: {
      ticketId: TICKET_ID,
      code,
      state: "IN_PROGRESS" as const,
      category: "OTHER" as const,
      receivedAt: "2026-12-14T02:00:00Z",
    },
  });

  const getTicket = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue(makeTicket("HT261214AC2", 4));
  const getMessages = vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [{ kind: "INITIAL", messageId: "m-1", text: "Tin nhắn ban đầu" }],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });

  const { client } = renderWithProviders(
    <RealtimeProvider hub={hub}>
      <BreadcrumbLeafProvider>
        <BreadcrumbProbe />
        <Detail id={TICKET_ID} />
      </BreadcrumbLeafProvider>
    </RealtimeProvider>,
  );

  expect(await screen.findByRole("heading", { name: /HT261214AC2/ })).toBeVisible();
  expect(screen.getByText("Tin nhắn ban đầu")).toBeVisible();
  expect(hub.listenerCount("desk.tickets")).toBeGreaterThanOrEqual(1);

  const ticketQuery = client
    .getQueryCache()
    .findAll({ queryKey: ["desk-ticket"] })
    .find((q) => q.observers.length > 0);
  expect(ticketQuery?.observers[0]?.options.refetchInterval).toBe(60_000);

  // Tín hiệu SSE cập nhật phiếu ngay lập tức
  getTicket.mockResolvedValue(makeTicket("HT261214SSE", 5));
  act(() => {
    hub.emit("desk.tickets");
  });
  expect(await screen.findByRole("heading", { name: /HT261214SSE/ })).toBeVisible();

  // Mất kênh -> chuyển về 4s
  act(() => {
    hub.setHealth("unhealthy");
  });
  await waitFor(() => {
    expect(ticketQuery?.observers[0]?.options.refetchInterval).toBe(4_000);
  });
  act(() => {
    hub.setHealth("healthy");
  });

  // Lượt GET /messages trả 404 trong khi /tickets đang treo và về 200 muộn -> vẫn ẩn phiếu.
  const hangingTicket = Promise.withResolvers<Awaited<ReturnType<typeof api.getSupportDeskTicket>>>();
  getTicket.mockReturnValueOnce(hangingTicket.promise);
  getMessages.mockRejectedValueOnce(new api.DeskHttpError(404));
  const refetchTurn = client.refetchQueries({ queryKey: ["desk-ticket"] });

  await waitFor(() => {
    expect(screen.queryByRole("heading", { name: /HT261214SSE/ })).toBeNull();
  });
  await act(async () => {
    hangingTicket.resolve(makeTicket("HT261214LATE", 6));
    await refetchTurn;
  });
  expect(screen.queryByRole("heading", { name: /HT261214LATE/ })).toBeNull();
  expect(screen.queryByText("Tin nhắn ban đầu")).toBeNull();

  // Lượt mới: ticket trả 200 nhưng /messages trả 503 -> phiếu mở lại, còn /messages giữ ẩn.
  getTicket.mockResolvedValueOnce(makeTicket("HT261214REOPEN", 7));
  getMessages.mockRejectedValueOnce(new api.DeskHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(await screen.findByRole("heading", { name: /HT261214REOPEN/ })).toBeVisible();
  expect(screen.queryByText("Tin nhắn ban đầu")).toBeNull();

  // Lượt mới: chính /messages trả 200 -> tin nhắn mở lại.
  getTicket.mockResolvedValueOnce(makeTicket("HT261214REOPEN", 7));
  getMessages.mockResolvedValueOnce({
    publicMessages: [{ kind: "INITIAL", messageId: "m-2", text: "Tin nhắn mới khôi phục" }],
    internalNotes: [],
    nextCursor: undefined,
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(await screen.findByText("Tin nhắn mới khôi phục")).toBeVisible();

  // Đổi tài khoản (epoch mới) xóa trạng thái từ chối của phiên trước.
  getMessages.mockRejectedValueOnce(new api.DeskHttpError(404));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  await waitFor(() => expect(screen.queryByRole("heading", { name: /HT261214REOPEN/ })).toBeNull());

  act(() => {
    guard.bind("APP:staff-B");
  });
  getTicket.mockResolvedValue(makeTicket("HT261214STAFFB", 8));
  getMessages.mockResolvedValue({
    publicMessages: [{ kind: "INITIAL", messageId: "m-3", text: "Tin nhắn của staff B" }],
    internalNotes: [],
    nextCursor: undefined,
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(await screen.findByRole("heading", { name: /HT261214STAFFB/ })).toBeVisible();
  expect(screen.getByText("Tin nhắn của staff B")).toBeVisible();
});

it("AC-3: /history 404 ẩn thao tác sửa (chỉ đọc) và lịch sử cũ qua 503 tới khi /history trả 200; đối chứng 200 -> 503 giữ nguyên dữ liệu", async () => {
  const hub = createControllableRealtimeHub("healthy");
  const ticketRow = {
    version: 4,
    queueId: "team-1",
    ownerId: "student-1",
    ownerName: "Minh An",
    assignee: { realm: "APP" as const, id: "staff-1", displayName: "Staff", username: "desk.staff" },
    ticket: {
      ticketId: TICKET_ID,
      code: "HT261214HIST",
      state: "IN_PROGRESS" as const,
      category: "OTHER" as const,
      receivedAt: "2026-12-14T02:00:00Z",
    },
  };

  const getTicket = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue(ticketRow);
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [{ kind: "INITIAL", messageId: "m-1", text: "Nội dung phiếu đọc được" }],
    internalNotes: [],
    nextCursor: undefined,
  });
  const getHistory = vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({
    items: [
      {
        transitionId: "tr-hist-1",
        action: "ASSIGN",
        occurredAt: "2026-12-14T02:10:00Z",
        reason: "Điều phối ban đầu",
      },
    ],
  });

  const { client } = renderWithProviders(
    <RealtimeProvider hub={hub}>
      <Detail id={TICKET_ID} />
    </RealtimeProvider>,
  );

  expect(await screen.findByRole("heading", { name: /HT261214HIST/ })).toBeVisible();
  expect(await screen.findByRole("button", { name: "Đóng phiếu" })).toBeVisible();
  expect(screen.getByText(/Điều phối ban đầu/)).toBeVisible();

  // Đối chứng 200 -> 503 trên /history: vẫn giữ lịch sử cũ và quyền sửa.
  getTicket.mockResolvedValueOnce(ticketRow);
  getHistory.mockRejectedValueOnce(new api.DeskHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(screen.getByText(/Điều phối ban đầu/)).toBeVisible();
  expect(screen.getByRole("button", { name: "Đóng phiếu" })).toBeVisible();

  // /history trả 404: ngay khi GET kiểm lại phiếu đang treo, lịch sử và thao tác sửa (editable) đã bị ẩn.
  const pendingRecheck = Promise.withResolvers<typeof ticketRow>();
  getTicket
    .mockResolvedValueOnce(ticketRow)
    .mockImplementationOnce(() => pendingRecheck.promise);
  getHistory.mockRejectedValueOnce(new api.DeskHttpError(404));
  const pendingRefetch = client.refetchQueries({ queryKey: ["desk-ticket"] });
  await waitFor(() => expect(screen.queryByRole("button", { name: "Đóng phiếu" })).toBeNull());
  expect(screen.queryByText(/Điều phối ban đầu/)).toBeNull();
  expect(screen.getByRole("heading", { name: /HT261214HIST/ })).toBeVisible();
  expect(screen.getByText("Nội dung phiếu đọc được")).toBeVisible();

  // GET kiểm lại phiếu trả 503: vẫn giữ phiếu chỉ đọc, lịch sử cũ vẫn ẩn.
  await act(async () => {
    pendingRecheck.reject(new api.DeskHttpError(503));
    await pendingRefetch;
  });
  expect(screen.queryByRole("button", { name: "Đóng phiếu" })).toBeNull();
  expect(screen.queryByText(/Điều phối ban đầu/)).toBeNull();
  expect(screen.getByRole("heading", { name: /HT261214HIST/ })).toBeVisible();

  // Lượt sau ticket 200 và /history tiếp tục 404 rồi 503: vẫn chỉ đọc và ẩn lịch sử cũ.
  getTicket.mockResolvedValue(ticketRow);
  getHistory.mockRejectedValueOnce(new api.DeskHttpError(404));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(screen.queryByRole("button", { name: "Đóng phiếu" })).toBeNull();
  expect(screen.queryByText(/Điều phối ban đầu/)).toBeNull();

  getHistory.mockRejectedValueOnce(new api.DeskHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(screen.queryByRole("button", { name: "Đóng phiếu" })).toBeNull();
  expect(screen.queryByText(/Điều phối ban đầu/)).toBeNull();

  // Lượt mới /history trả 200: khôi phục thao tác sửa và lịch sử mới.
  getHistory.mockResolvedValueOnce({
    items: [
      {
        transitionId: "tr-hist-2",
        action: "ASSIGN",
        occurredAt: "2026-12-14T02:20:00Z",
        reason: "Điều phối mới",
      },
    ],
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(await screen.findByText(/Điều phối mới/)).toBeVisible();
  expect(await screen.findByRole("button", { name: "Đóng phiếu" })).toBeVisible();
});

it("R1-9 & R1-10: Detail đăng ký hub.subscribe trước GET đầu và gộp tín hiệu chồng qua SyncGate (maxConcurrent === 1)", async () => {
  const order: string[] = [];
  const baseHub = createControllableRealtimeHub("healthy");
  const wrappedHub = {
    ...baseHub,
    subscribe(
      topic: Parameters<typeof baseHub.subscribe>[0],
      key: Parameters<typeof baseHub.subscribe>[1],
      onSync: Parameters<typeof baseHub.subscribe>[2],
    ) {
      order.push("hub.subscribe");
      return baseHub.subscribe(topic, key, onSync);
    },
  };

  let inFlight = 0;
  let maxConcurrent = 0;
  let hold = false;
  const resolvers: Array<() => void> = [];
  const row = {
    version: 1,
    queueId: "team-1",
    ownerId: "student-1",
    ownerName: "Minh An",
    ticket: {
      ticketId: TICKET_ID,
      code: "HT261215SYNC",
      state: "IN_PROGRESS" as const,
      category: "OTHER" as const,
      receivedAt: "2026-12-15T01:00:00Z",
    },
  };

  vi.spyOn(api, "getSupportDeskTicket").mockImplementation(async () => {
    if (order.length < 2) order.push("getTicket.start");
    inFlight += 1;
    maxConcurrent = Math.max(maxConcurrent, inFlight);
    try {
      if (hold) {
        await new Promise<void>((resolve) => resolvers.push(resolve));
      }
      return row;
    } finally {
      inFlight -= 1;
    }
  });
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [{ kind: "INITIAL", messageId: "m-sync", text: "Sync OK" }],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });

  renderWithProviders(
    <RealtimeProvider hub={wrappedHub}>
      <Detail id={TICKET_ID} />
    </RealtimeProvider>,
  );

  expect(await screen.findByRole("heading", { name: /HT261215SYNC/ })).toBeVisible();
  expect(order.slice(0, 2)).toEqual(["hub.subscribe", "getTicket.start"]);

  hold = true;
  maxConcurrent = 0;
  act(() => {
    baseHub.emit("desk.tickets");
  });
  await waitFor(() => expect(resolvers.length).toBe(1));
  act(() => {
    baseHub.emit("desk.tickets");
    baseHub.emit("desk.tickets");
  });
  await act(async () => {
    await new Promise((r) => setTimeout(r, 20));
  });
  expect(maxConcurrent).toBe(1);

  hold = false;
  await act(async () => {
    while (resolvers.length > 0) {
      resolvers.shift()?.();
      await new Promise((r) => setTimeout(r, 10));
    }
  });
  await waitFor(() => expect(inFlight).toBe(0));
  expect(maxConcurrent).toBe(1);
});

it("R2-3 (red-first): /history 404 rồi recheck phiếu 503 phải xóa dữ liệu history/editable cũ khỏi QueryCache", async () => {
  const ticketRow = {
    version: 4,
    queueId: "team-1",
    ownerId: "student-1",
    ownerName: "Minh An",
    assignee: { realm: "APP" as const, id: "staff-1", displayName: "Staff", username: "desk.staff" },
    ticket: {
      ticketId: TICKET_ID,
      code: "HT261215HISTCACHE",
      state: "IN_PROGRESS" as const,
      category: "OTHER" as const,
      receivedAt: "2026-12-15T02:00:00Z",
    },
  };

  const getTicket = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue(ticketRow);
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [{ kind: "INITIAL", messageId: "m-1", text: "Nội dung đọc được" }],
    internalNotes: [],
    nextCursor: undefined,
  });
  const getHistory = vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({
    items: [
      {
        transitionId: "tr-hist-secret",
        action: "ASSIGN",
        occurredAt: "2026-12-15T02:10:00Z",
        reason: "Lịch sử cần xóa khỏi cache",
      },
    ],
  });

  const { client } = renderWithProviders(<Detail id={TICKET_ID} />);
  expect(await screen.findByText(/Lịch sử cần xóa khỏi cache/)).toBeVisible();

  const detailKey = ["desk-ticket", user.realm, user.id, true, TICKET_ID] as const;
  expect(client.getQueryData(detailKey)).toBeDefined();

  // /history trả 404 và lượt recheck ticket trả 503 -> QueryCache của detailKey không còn giữ history/editable cũ.
  getTicket
    .mockResolvedValueOnce(ticketRow)
    .mockRejectedValueOnce(new api.DeskHttpError(503));
  getHistory.mockRejectedValueOnce(new api.DeskHttpError(404));

  await act(async () => {
    await client.refetchQueries({ queryKey: detailKey });
  });

  expect(screen.queryByText(/Lịch sử cần xóa khỏi cache/)).toBeNull();
  expect(client.getQueryData(detailKey)).toBeUndefined();
});

it("R3-4 (red-first): phiếu chỉ đọc (/ticket 200, /messages 200, /history 403, recheck /ticket 200) vẫn giữ dữ liệu chỉ đọc hợp lệ trong QueryCache", async () => {
  const ticketRow = {
    version: 4,
    queueId: "team-readonly",
    ownerId: "student-1",
    ownerName: "Minh An",
    ticket: {
      ticketId: TICKET_ID,
      code: "HT261215READONLY",
      state: "IN_PROGRESS" as const,
      category: "OTHER" as const,
      receivedAt: "2026-12-15T02:00:00Z",
    },
  };

  vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue(ticketRow);
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [{ kind: "INITIAL", messageId: "m-ro-1", text: "Nội dung chỉ đọc" }],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockRejectedValue(new api.DeskHttpError(403));

  const { client, gatedStore } = renderWithProviders(<Detail id={TICKET_ID} />);
  expect(await screen.findByRole("heading", { name: /HT261215READONLY/ })).toBeVisible();
  expect(screen.getByText("Nội dung chỉ đọc")).toBeVisible();
  expect(screen.queryByRole("button", { name: "Đóng phiếu" })).toBeNull();

  const detailKey = ["desk-ticket", user.realm, user.id, true, TICKET_ID] as const;
  const state = client.getQueryState(detailKey);
  expect(client.getQueryData(detailKey)).toMatchObject({
    record: ticketRow,
    history: [],
    editable: false,
  });
  expect(state?.dataUpdatedAt).toBeGreaterThan(0);
  expect(gatedStore.isQueryKeyAccepted(detailKey)).toBe(true);
});
