import { afterEach, expect, it, vi } from "vitest";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import type { ReactNode } from "react";
import * as api from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { BreadcrumbLeafProvider, useBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { Detail } from "./detail";
import { clearAuditNavigationHistory, recordAuditNavigation } from "./shared";
import { rememberListUrl } from "@/lib/list-return";

function AuditBreadcrumbProbe() {
  const leaf = useBreadcrumbLeaf();
  return <output data-testid="audit-breadcrumb">{leaf ?? ""}</output>;
}

const routerMocks = vi.hoisted(() => ({
  push: vi.fn(),
  replace: vi.fn(),
  back: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  useRouter: () => routerMocks,
}));

vi.mock("./shared", async (original) => ({
  ...(await original<typeof import("./shared")>()),
  Gate: ({ children }: { children: (scope: string) => ReactNode }) => children("reader"),
}));

afterEach(() => {
  vi.restoreAllMocks();
  routerMocks.push.mockReset();
  routerMocks.replace.mockReset();
  routerMocks.back.mockReset();
  clearAuditNavigationHistory();
  history.replaceState(null, "", "/");
});

const EVENT_ID = "01a25523-bc09-7d67-9441-70634ae25587";
const ACTOR_ID = "d664badc-90d8-452b-b517-e9166b3058d1";
const TARGET_ID = "01a25523-bc07-7f07-b207-1978d72ae54c";
const TRACE_ID = "96809e2a-cedd-41cf-923e-c35b71d2a7d7";

it("renders human-readable summary without leaking raw codes and groups technical IDs with copy buttons", async () => {
  vi.spyOn(api, "getAuditTraceEventDetail").mockResolvedValue({
    id: EVENT_ID,
    occurredAt: "2026-12-08T10:12:14Z",
    actorId: ACTOR_ID,
    actorUsername: "platform",
    actorType: "PLATFORM",
    module: "commerce",
    action: "CLASS_GRANT_CREATED",
    targetType: "GRANT",
    targetId: TARGET_ID,
    targetLabel: "HSA-01 · Đề thi HSA 01 · 12A1 · Lớp 12A1",
    outcome: "SUCCESS",
    traceId: TRACE_ID,
  });
  vi.spyOn(api, "listAuditEvents").mockResolvedValue({
    items: [],
    totalItems: 0,
    totalPages: 0,
    page: 0,
    size: 100,
  });
  const writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, "clipboard", {
    configurable: true,
    value: { writeText },
  });

  history.replaceState(null, "", "/audit?module=commerce");
  recordAuditNavigation(`/audit/events/${EVENT_ID}?module=commerce`);
  history.replaceState(null, "", `/audit/events/${EVENT_ID}?module=commerce`);

  renderWithProviders(<Detail id={EVENT_ID} search="module=commerce" />);

  const heading = await screen.findByRole("heading", {
    level: 1,
    name: "Cấp quyền làm bài theo lớp",
  });
  expect(heading).toBeVisible();

  // Summary card contains readable Vietnamese labels and zero raw codes or UUIDs.
  const summaryHeading = screen.getByRole("heading", { level: 2, name: "Thông tin sự kiện" });
  const summaryCard = summaryHeading.closest("div")!;
  expect(summaryCard).toHaveTextContent("Cấp quyền làm bài theo lớp");
  expect(summaryCard).toHaveTextContent("Thương mại & Đơn hàng");
  expect(summaryCard).toHaveTextContent("Quyền sử dụng");
  expect(summaryCard).toHaveTextContent("HSA-01 · Đề thi HSA 01 · 12A1 · Lớp 12A1");
  expect(summaryCard).toHaveTextContent("platform");
  expect(summaryCard).toHaveTextContent("Quản trị nền tảng");
  expect(summaryCard).toHaveTextContent("Thành công");
  expect(summaryCard).toHaveTextContent("08/12/2026 17:12:14");
  expect(summaryCard).not.toHaveTextContent("CLASS_GRANT_CREATED");
  expect(summaryCard).not.toHaveTextContent("commerce");
  expect(summaryCard).not.toHaveTextContent("GRANT");
  expect(summaryCard).not.toHaveTextContent(EVENT_ID);
  expect(summaryCard).not.toHaveTextContent(ACTOR_ID);
  expect(summaryCard).not.toHaveTextContent(TARGET_ID);
  expect(summaryCard).not.toHaveTextContent(TRACE_ID);

  // Technical section holds mono IDs with copy buttons.
  const techHeading = screen.getByRole("heading", { level: 2, name: "Thông tin kỹ thuật" });
  const techCard = techHeading.closest("div")!;
  expect(techCard).toHaveTextContent(EVENT_ID);
  expect(techCard).toHaveTextContent(TARGET_ID);
  expect(techCard).toHaveTextContent(TRACE_ID);
  expect(techCard).toHaveTextContent(ACTOR_ID);

  fireEvent.click(within(techCard).getByRole("button", { name: "Sao chép Mã sự kiện" }));
  expect(writeText).toHaveBeenCalledWith(EVENT_ID);

  // Header action buttons: Copy correlation ID + Trace link.
  fireEvent.click(screen.getByRole("button", { name: "Sao chép mã liên kết" }));
  expect(writeText).toHaveBeenCalledWith(TRACE_ID);

  const traceLink = screen.getByRole("link", { name: "Chuỗi truy vết" });
  expect(traceLink.getAttribute("href")).toContain(`/audit/trace?`);
  expect(traceLink.getAttribute("href")).toContain(`eventId=${EVENT_ID}`);

  // Back link uses client router instead of full page reload.
  const backLink = screen.getByRole("link", { name: "Danh sách nhật ký" });
  fireEvent.click(backLink);
  expect(routerMocks.back).toHaveBeenCalledTimes(1);
});

it("renders English labels and handles SYSTEM actor without leaking actor UUID", async () => {
  vi.spyOn(api, "getAuditTraceEventDetail").mockResolvedValue({
    id: EVENT_ID,
    occurredAt: "2026-12-08T01:02:03Z",
    actorType: "SYSTEM",
    module: "identity",
    action: "LOGIN_FAILED",
    targetType: "USER",
    targetId: TARGET_ID,
    targetLabel: "student01",
    outcome: "FAILURE",
    traceId: TRACE_ID,
  });
  vi.spyOn(api, "listAuditEvents").mockResolvedValue({
    items: [],
    totalItems: 0,
    totalPages: 0,
    page: 0,
    size: 100,
  });

  renderWithProviders(<Detail id={EVENT_ID} search="" />, { locale: "en", messages: en });

  await screen.findByRole("heading", { level: 1, name: "Failed sign-in" });
  const summaryCard = screen
    .getByRole("heading", { level: 2, name: "Event summary" })
    .closest("div")!;
  expect(summaryCard).toHaveTextContent("Identity & Access");
  expect(summaryCard).toHaveTextContent("System");
  expect(summaryCard).toHaveTextContent("Account");
  expect(summaryCard).toHaveTextContent("student01");
  expect(summaryCard).toHaveTextContent("Failure");
  expect(summaryCard).not.toHaveTextContent("LOGIN_FAILED");

  // Direct open without SPA origin uses router.replace on Back.
  fireEvent.click(screen.getByRole("link", { name: "Audit log" }));
  expect(routerMocks.replace).toHaveBeenCalledWith(
    expect.stringContaining(`/audit?`),
  );
  expect(routerMocks.replace).toHaveBeenCalledWith(
    expect.stringContaining(`#event-${EVENT_ID}`),
  );
});

it("falls back to remembered /audit URL when event detail is opened without query filters", async () => {
  rememberListUrl("/audit", "/audit?module=commerce&outcome=FAILURE");
  vi.spyOn(api, "getAuditTraceEventDetail").mockResolvedValue({
    id: EVENT_ID,
    occurredAt: "2026-12-08T01:02:03Z",
    actorType: "SYSTEM",
    module: "commerce",
    action: "ORDER_FAILED",
    outcome: "FAILURE",
  });

  renderWithProviders(<Detail id={EVENT_ID} search="" />, { locale: "en", messages: en });
  const backLink = await screen.findByRole("link", { name: "Audit log" });
  expect(backLink).toHaveAttribute(
    "href",
    `/audit?module=commerce&outcome=FAILURE#event-${EVENT_ID}`,
  );
});

it("AC-1 & AC-3: audit detail nghe audit.feed (60s healthy / 15s unhealthy); AuditHttpError(404) ẩn nhãn hành động trên breadcrumb và chi tiết qua 503 tới khi 200 mới; đối chứng 200 -> 503 giữ dữ liệu", async () => {
  const hub = createControllableRealtimeHub("healthy");
  const detailRow = (action: string) => ({
    id: EVENT_ID,
    occurredAt: "2026-12-08T10:12:14Z",
    actorId: ACTOR_ID,
    actorUsername: "platform",
    actorType: "PLATFORM" as const,
    module: "commerce",
    action,
    targetType: "GRANT",
    targetId: TARGET_ID,
    targetLabel: "HSA-01 · 12A1",
    outcome: "SUCCESS" as const,
    traceId: TRACE_ID,
  });

  const getDetail = vi
    .spyOn(api, "getAuditTraceEventDetail")
    .mockResolvedValue(detailRow("CLASS_GRANT_CREATED"));
  vi.spyOn(api, "listAuditEvents").mockResolvedValue({
    items: [],
    totalItems: 0,
    totalPages: 0,
    page: 0,
    size: 100,
  });

  const { client } = renderWithProviders(
    <RealtimeProvider hub={hub}>
      <BreadcrumbLeafProvider>
        <AuditBreadcrumbProbe />
        <Detail id={EVENT_ID} search="" />
      </BreadcrumbLeafProvider>
    </RealtimeProvider>,
  );

  expect(await screen.findByRole("heading", { level: 1, name: "Cấp quyền làm bài theo lớp" })).toBeVisible();
  expect(screen.getByTestId("audit-breadcrumb")).toHaveTextContent("Cấp quyền làm bài theo lớp");
  expect(hub.listenerCount("audit.feed")).toBeGreaterThanOrEqual(1);

  const query = client
    .getQueryCache()
    .findAll({ queryKey: ["journal", "reader", "detail", EVENT_ID] })
    .find((q) => q.observers.length > 0);
  expect(query?.observers[0]?.options.refetchInterval).toBe(60_000);

  // Tín hiệu SSE cập nhật ngay chi tiết
  getDetail.mockResolvedValue(detailRow("ORDER_PAID"));
  act(() => {
    hub.emit("audit.feed");
  });
  expect(await screen.findByRole("heading", { level: 1, name: "Đơn hàng đã thanh toán" })).toBeVisible();

  // Mất kênh -> chuyển về 15s
  act(() => {
    hub.setHealth("unhealthy");
  });
  await waitFor(() => {
    expect(query?.observers[0]?.options.refetchInterval).toBe(15_000);
  });
  act(() => {
    hub.setHealth("healthy");
  });

  // Đối chứng 200 -> 503: vẫn giữ chi tiết cũ và breadcrumb
  getDetail.mockRejectedValueOnce(new api.AuditHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "reader", "detail", EVENT_ID] });
  });
  expect(screen.getByRole("heading", { level: 1, name: "Đơn hàng đã thanh toán" })).toBeVisible();
  expect(screen.getByTestId("audit-breadcrumb")).toHaveTextContent("Đơn hàng đã thanh toán");

  // 404 che phạm vi: ẩn ngay chi tiết và xóa nhãn hành động trên breadcrumb
  getDetail.mockRejectedValueOnce(new api.AuditHttpError(404));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "reader", "detail", EVENT_ID] });
  });
  await waitFor(() => expect(screen.queryByRole("heading", { name: "Đơn hàng đã thanh toán" })).toBeNull());
  expect(screen.getByTestId("audit-breadcrumb")).toBeEmptyDOMElement();

  // 503 sau 404: giữ ẩn
  getDetail.mockRejectedValueOnce(new api.AuditHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "reader", "detail", EVENT_ID] });
  });
  expect(screen.queryByRole("heading", { name: "Đơn hàng đã thanh toán" })).toBeNull();
  expect(screen.getByTestId("audit-breadcrumb")).toBeEmptyDOMElement();

  // 200 mới mở lại chi tiết và breadcrumb
  getDetail.mockResolvedValueOnce(detailRow("CLASS_GRANT_CREATED"));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "reader", "detail", EVENT_ID] });
  });
  expect(await screen.findByRole("heading", { level: 1, name: "Cấp quyền làm bài theo lớp" })).toBeVisible();
  expect(screen.getByTestId("audit-breadcrumb")).toHaveTextContent("Cấp quyền làm bài theo lớp");
});
