import { afterEach, expect, it, vi } from "vitest";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import type { ReactNode } from "react";
import * as api from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { Search } from "./search";
import { auditSessionOptions, clearAuditNavigationHistory } from "./shared";

const routerMocks = vi.hoisted(() => ({
  push: vi.fn(),
  replace: vi.fn(),
  back: vi.fn(),
}));

vi.mock("next/navigation", () => ({ useRouter: () => routerMocks }));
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

const UUID_1 = "d664badc-9001-4000-8000-000000000001";
const UUID_2 = "3bfe2b17-c13a-4000-8000-000000000002";
const ACTOR_PLATFORM = "d664badc-90d8-452b-b517-e9166b3058d1";
const ACTOR_USER = "3bfe2b17-c13a-4000-8000-000000000099";

it.each([320, 1280])(
  "shows readable action labels, dd/MM/yyyy HH:mm:ss time, actor username for every account actor, target, status chips, and focus return at %i",
  async (width) => {
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
      new DOMRect(0, 0, width, 600),
    );
    const items = [
      {
        id: "first-event",
        action: "EXAM.UPDATE",
        module: "EXAM",
        actorId: ACTOR_PLATFORM,
        actorRoles: ["CONTENT_ADMIN"],
        actorType: "PLATFORM" as const,
        actorUsername: "platform.admin",
        targetId: UUID_1,
        targetType: "EXAM",
        targetLabel: "HSA-2026-01",
        occurredAt: "2026-12-04T04:05:09Z",
        outcome: "SUCCESS" as const,
      },
      {
        id: "second-event",
        action: "LOGIN_FAILED",
        module: "identity",
        actorRoles: [],
        actorType: "SYSTEM" as const,
        targetId: UUID_2,
        targetType: "USER",
        targetLabel: "student04",
        occurredAt: "2026-12-08T08:35:51Z",
        outcome: "FAILURE" as const,
      },
      {
        id: "third-event",
        action: "ORDER_PAID",
        module: "commerce",
        actorId: ACTOR_USER,
        actorRoles: [],
        actorType: "USER" as const,
        actorUsername: "student04",
        targetId: UUID_2,
        targetType: "ORDER",
        targetLabel: "DH-20261208-0001",
        occurredAt: "2026-12-08T09:15:00Z",
        outcome: "SUCCESS" as const,
      },
    ];
    const response = { items, totalItems: 3, totalPages: 1, page: 0, size: 20 };
    const read = vi.spyOn(api, "listAuditEvents").mockResolvedValue(response);
    history.replaceState(
      { journalRow: { scope: "reader", id: "event-second-event" } },
      "",
      "/audit?action=LOGIN_FAILED",
    );

    const { client } = renderWithProviders(<Search search="action=LOGIN_FAILED" />);
    const results = await screen.findByRole(width === 320 ? "list" : "table", {
      name: "Nhật ký",
    });

    if (width === 1280) {
      expect(
        within(results)
          .getAllByRole("columnheader")
          .map((header) => header.textContent),
      ).toEqual(["Thời điểm", "Người thực hiện", "Hành động", "Đối tượng", "Kết quả"]);
    }

    const firstLink = await within(results).findByRole("link", { name: "Cập nhật bài thi" });
    const secondLink = within(results).getByRole("link", { name: "Đăng nhập thất bại" });
    const thirdLink = within(results).getByRole("link", { name: "Đơn hàng đã thanh toán" });
    expect(firstLink).not.toHaveClass("underline");
    expect(secondLink).not.toHaveClass("underline");

    const firstRow = firstLink.closest(width === 320 ? "li" : "tr")!;
    const secondRow = secondLink.closest(width === 320 ? "li" : "tr")!;
    const thirdRow = thirdLink.closest(width === 320 ? "li" : "tr")!;

    // Thời điểm dạng dd/MM/yyyy HH:mm:ss theo giờ VN, không hiện GMT+07:00
    const firstTime = firstRow.querySelector("time");
    expect(firstTime).toHaveAttribute("datetime", items[0]!.occurredAt);
    expect(firstTime).toHaveTextContent("04/12/2026 11:05:09");
    expect(firstTime?.textContent).not.toContain("GMT+07:00");

    const secondTime = secondRow.querySelector("time");
    expect(secondTime).toHaveAttribute("datetime", items[1]!.occurredAt);
    expect(secondTime).toHaveTextContent("08/12/2026 15:35:51");

    // Người thực hiện & Đối tượng đọc được, bỏ hẳn UUID
    expect(firstRow).toHaveTextContent("platform.admin");
    expect(firstRow).toHaveTextContent("Quản trị nền tảng");
    expect(firstRow).toHaveTextContent("HSA-2026-01");
    expect(firstRow).toHaveTextContent("Bài thi");
    expect(firstRow).not.toHaveTextContent(UUID_1);
    expect(firstRow).not.toHaveTextContent("EXAM.UPDATE");

    expect(secondRow).toHaveTextContent("Hệ thống");
    expect(secondRow).toHaveTextContent("student04");
    expect(secondRow).toHaveTextContent("Tài khoản");
    expect(secondRow).not.toHaveTextContent(UUID_2);
    expect(secondRow).not.toHaveTextContent("LOGIN_FAILED");

    expect(thirdRow).toHaveTextContent("student04");
    expect(thirdRow).toHaveTextContent("Người dùng");
    expect(thirdRow).toHaveTextContent("DH-20261208-0001");
    expect(thirdRow).toHaveTextContent("Đơn hàng");

    // Chip kết quả dùng StatusChip (success / danger)
    expect(within(firstRow).getByText("Thành công").closest("[data-tone]")).toHaveAttribute(
      "data-tone",
      "success",
    );
    expect(within(secondRow).getByText("Thất bại").closest("[data-tone]")).toHaveAttribute(
      "data-tone",
      "danger",
    );

    // Liên kết giữ nguyên query lọc khi mở chi tiết
    for (const [i, link] of [firstLink, secondLink, thirdLink].entries()) {
      const url = new URL(link.getAttribute("href")!, location.origin);
      expect(url.pathname).toBe("/audit/events/" + items[i]!.id);
      expect(url.searchParams.get("action")).toBe("LOGIN_FAILED");
    }

    // Trả focus về đúng dòng khi quay lại, và không cướp focus ô lọc khi refetch
    expect(secondLink).toHaveFocus();
    const filter = screen.getByRole("textbox", { name: "Mã đối tượng" });
    filter.focus();
    read.mockResolvedValue({ ...response, items: [items[1]!] });
    await act(async () => {
      await client.invalidateQueries({ queryKey: ["journal", "reader", "list"] });
    });
    expect(filter).toHaveFocus();
  },
);

it("translates actions/targets in English, formats unknown codes readably, and opens detail via router.push on row click", async () => {
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
    new DOMRect(0, 0, 1280, 600),
  );
  vi.spyOn(api, "listAuditEvents").mockResolvedValue({
    items: [
      {
        id: "evt-en-1",
        action: "LOGIN",
        module: "identity",
        actorId: ACTOR_USER,
        actorRoles: [],
        actorType: "USER",
        actorUsername: "learner01",
        targetId: UUID_1,
        targetType: "USER",
        targetLabel: UUID_1,
        occurredAt: "2026-12-08T01:02:03Z",
        outcome: "SUCCESS",
      },
      {
        id: "evt-en-2",
        action: "FUTURE_MODULE.CUSTOM_ACTION",
        module: "custom",
        actorRoles: [],
        actorType: "SYSTEM",
        targetId: UUID_2,
        targetType: "RESULT",
        occurredAt: "2026-12-08T02:03:04Z",
        outcome: "FAILURE",
      },
    ],
    totalItems: 2,
    totalPages: 1,
    page: 0,
    size: 20,
  });

  history.replaceState(null, "", "/audit");
  renderWithProviders(<Search search="" />, { locale: "en", messages: en });
  const table = await screen.findByRole("table", { name: "Audit log" });

  const loginLink = await within(table).findByRole("link", { name: "Sign in" });
  const loginRow = loginLink.closest("tr")!;
  expect(loginRow).toHaveTextContent("08/12/2026 08:02:03");
  expect(loginRow).toHaveTextContent("learner01");
  expect(loginRow).toHaveTextContent("Account");
  expect(loginRow).not.toHaveTextContent(UUID_1);

  // Mã hành động chưa có nhãn hiện dạng dễ đọc thay vì mã thô ALL_CAPS
  const unknownLink = within(table).getByRole("link", { name: "Future module custom action" });
  const unknownRow = unknownLink.closest("tr")!;
  expect(unknownRow).not.toHaveTextContent("FUTURE_MODULE.CUSTOM_ACTION");
  expect(unknownRow).toHaveTextContent("Exam result");
  expect(unknownRow).not.toHaveTextContent(UUID_2);

  // Bấm cả dòng (vào ô chữ khác cột Hành động) điều hướng bằng router.push (không tải lại trang)
  const beforePath = location.pathname;
  fireEvent.click(within(loginRow).getByText("learner01"));
  expect(routerMocks.push).toHaveBeenCalledTimes(1);
  expect(routerMocks.push).toHaveBeenCalledWith(
    expect.stringContaining("/audit/events/evt-en-1?"),
  );
  expect(location.pathname).toBe(beforePath);
  expect(history.state?.journalRow).toEqual({ scope: "reader", id: "event-evt-en-1" });

  // Bấm thẳng vào link hành động cũng gọi router.push
  routerMocks.push.mockClear();
  fireEvent.click(loginLink);
  expect(routerMocks.push).toHaveBeenCalledTimes(1);
  expect(routerMocks.push).toHaveBeenCalledWith(
    expect.stringContaining("/audit/events/evt-en-1?"),
  );

  // Ctrl+click trên dòng mở tab mới qua rowHref
  const openSpy = vi.spyOn(window, "open").mockImplementation(() => null);
  fireEvent.click(within(loginRow).getByText("learner01"), { ctrlKey: true });
  expect(openSpy).toHaveBeenCalledWith(
    expect.stringContaining("/audit/events/evt-en-1?"),
    "_blank",
    "noopener,noreferrer",
  );
});

it("uses searchable selects for action, module, and targetType filters and translates AI_TASK_* and ATTEMPT_SUBMITTED (UNI-3326 #6)", async () => {
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
    new DOMRect(0, 0, 1280, 600),
  );
  vi.spyOn(api, "listAuditEvents").mockResolvedValue({
    items: [
      {
        id: "evt-ai-1",
        action: "AI_TASK_FAILED",
        module: "ai",
        actorRoles: [],
        actorType: "SYSTEM",
        targetId: UUID_1,
        targetType: "AI_TASK",
        occurredAt: "2026-12-08T01:00:00Z",
        outcome: "FAILURE",
      },
      {
        id: "evt-att-1",
        action: "ATTEMPT_SUBMITTED",
        module: "attempt",
        actorId: ACTOR_USER,
        actorRoles: [],
        actorType: "USER",
        actorUsername: "student01",
        targetId: UUID_2,
        targetType: "ATTEMPT",
        occurredAt: "2026-12-08T01:05:00Z",
        outcome: "SUCCESS",
      },
    ],
    totalItems: 2,
    totalPages: 1,
    page: 0,
    size: 20,
  });

  renderWithProviders(<Search search="" />);
  const table = await screen.findByRole("table", { name: "Nhật ký" });
  expect(await within(table).findByRole("link", { name: "Tác vụ AI thất bại" })).toBeInTheDocument();
  expect(within(table).getByRole("link", { name: "Nộp bài thi" })).toBeInTheDocument();

  // Hành động, Phân hệ, Loại đối tượng đều là combobox có tìm kiếm, không phải textbox thô
  const actionSelect = screen.getByRole("combobox", { name: "Hành động" });
  expect(actionSelect).toBeInTheDocument();
  fireEvent.click(screen.getByRole("button", { name: /Bộ lọc khác/ }));
  expect(screen.getByRole("combobox", { name: "Phân hệ" })).toBeInTheDocument();
  expect(screen.getByRole("combobox", { name: "Loại đối tượng" })).toBeInTheDocument();

  // Mở ô chọn Hành động -> tìm theo nhãn tiếng Việt và chọn -> gửi form đẩy đúng mã kỹ thuật lên URL
  fireEvent.click(actionSelect);
  const filterInput = await screen.findByRole("combobox", { name: "Lọc danh sách" });
  fireEvent.change(filterInput, { target: { value: "nop bai thi" } });
  fireEvent.click(await screen.findByRole("option", { name: "Nộp bài thi" }));
  fireEvent.click(screen.getByRole("button", { name: "Tra cứu" }));
  expect(routerMocks.push).toHaveBeenCalledWith(
    expect.stringContaining("action=ATTEMPT_SUBMITTED"),
    { scroll: false },
  );
});

it("AC-1: Search nghe audit.feed (60s healthy + signal refetch, 15s unhealthy); #33 auditSessionOptions giữ 15s không đổi", async () => {
  expect(auditSessionOptions.refetchInterval).toBe(15_000);
  const hub = createControllableRealtimeHub("healthy");
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
    new DOMRect(0, 0, 1280, 600),
  );
  const listSpy = vi.spyOn(api, "listAuditEvents").mockResolvedValue({
    items: [
      {
        id: "evt-rt-1",
        action: "LOGIN",
        module: "identity",
        actorRoles: [],
        actorType: "USER",
        actorUsername: "student01",
        targetId: UUID_1,
        targetType: "USER",
        occurredAt: "2026-12-14T01:00:00Z",
        outcome: "SUCCESS",
      },
    ],
    totalItems: 1,
    totalPages: 1,
    page: 0,
    size: 20,
  });

  const { client } = renderWithProviders(
    <RealtimeProvider hub={hub}>
      <Search search="" />
    </RealtimeProvider>,
  );

  expect(await screen.findByRole("link", { name: "Đăng nhập" })).toBeVisible();
  expect(hub.listenerCount("audit.feed")).toBe(1);

  const query = client
    .getQueryCache()
    .findAll({ queryKey: ["journal", "reader", "list"] })
    .find((q) => q.observers.length > 0);
  expect(query?.observers[0]?.options.refetchInterval).toBe(60_000);

  listSpy.mockResolvedValue({
    items: [
      {
        id: "evt-rt-2",
        action: "ORDER_PAID",
        module: "commerce",
        actorRoles: [],
        actorType: "USER",
        actorUsername: "student02",
        targetId: UUID_2,
        targetType: "ORDER",
        occurredAt: "2026-12-14T01:05:00Z",
        outcome: "SUCCESS",
      },
    ],
    totalItems: 1,
    totalPages: 1,
    page: 0,
    size: 20,
  });
  act(() => {
    hub.emit("audit.feed");
  });
  expect(await screen.findByRole("link", { name: "Đơn hàng đã thanh toán" })).toBeVisible();

  act(() => {
    hub.setHealth("unhealthy");
  });
  await waitFor(() => {
    expect(query?.observers[0]?.options.refetchInterval).toBe(15_000);
  });

  // R1-4: 403 ẩn bảng nhật ký, 503 tiếp theo vẫn giữ ẩn cho đến 200 mới.
  listSpy.mockRejectedValueOnce(new api.AuditHttpError(403, undefined));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "reader", "list"] });
  });
  await waitFor(() => expect(screen.queryByRole("link", { name: "Đơn hàng đã thanh toán" })).toBeNull());

  listSpy.mockRejectedValueOnce(new api.AuditHttpError(503, undefined));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "reader", "list"] });
  });
  expect(screen.queryByRole("link", { name: "Đơn hàng đã thanh toán" })).toBeNull();

  listSpy.mockResolvedValue({
    items: [
      {
        id: "evt-rt-3",
        action: "LOGIN",
        module: "identity",
        actorRoles: [],
        actorType: "USER",
        actorUsername: "student03",
        targetId: UUID_1,
        targetType: "USER",
        occurredAt: "2026-12-14T01:10:00Z",
        outcome: "SUCCESS",
      },
    ],
    totalItems: 1,
    totalPages: 1,
    page: 0,
    size: 20,
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "reader", "list"] });
  });
  expect(await screen.findByRole("link", { name: "Đăng nhập" })).toBeVisible();
});

it("R2-2 (red-first): Audit Search Page 1 (200) -> Page 2 (200) -> Page 2 (403) -> quay lại Page 1 (503) vẫn giữ ẩn", async () => {
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
    new DOMRect(0, 0, 1280, 600),
  );
  let page0Mode: "200" | "pending" = "200";
  let page1Mode: "200" | "403" = "200";
  const pendingPage0 = Promise.withResolvers<Awaited<ReturnType<typeof api.listAuditEvents>>>();
  const listSpy = vi.spyOn(api, "listAuditEvents").mockImplementation(async (_client, query) => {
    if (query?.page === 1) {
      if (page1Mode === "403") throw new api.AuditHttpError(403, undefined);
      return {
        items: [
          {
            id: "evt-p2",
            action: "ORDER_PAID",
            module: "commerce",
            actorRoles: [],
            actorType: "USER",
            actorUsername: "audit-page-2-user",
            targetId: UUID_2,
            targetType: "ORDER",
            occurredAt: "2026-12-15T01:05:00Z",
            outcome: "SUCCESS",
          },
        ],
        totalItems: 40,
        totalPages: 2,
        page: 1,
        size: 20,
      };
    }
    if (page0Mode === "pending") return pendingPage0.promise;
    return {
      items: [
        {
          id: "evt-p1",
          action: "LOGIN",
          module: "identity",
          actorRoles: [],
          actorType: "USER",
          actorUsername: "audit-page-1-secret",
          targetId: UUID_1,
          targetType: "USER",
          occurredAt: "2026-12-15T01:00:00Z",
          outcome: "SUCCESS",
        },
      ],
      totalItems: 40,
      totalPages: 2,
      page: 0,
      size: 20,
    };
  });

  const { client, rerender } = renderWithProviders(<Search search="outcome=SUCCESS" />);
  expect(await screen.findByText("audit-page-1-secret")).toBeVisible();

  // Đi qua đúng href thật của nút "Trang tiếp" (có kèm sort=occurredAt,desc&size=20).
  const nextLink = screen.getByRole("link", { name: "Trang tiếp" });
  const nextHref = nextLink.getAttribute("href");
  expect(nextHref).toBeTruthy();
  const nextSearch = new URL(nextHref!, "http://localhost").search.slice(1);
  expect(nextSearch).toContain("page=1");
  expect(nextSearch).toContain("size=20");

  rerender(<Search search={nextSearch} />);
  expect(await screen.findByText("audit-page-2-user")).toBeVisible();

  page1Mode = "403";
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "reader", "list"] });
  });
  await waitFor(() => expect(screen.queryByText("audit-page-2-user")).toBeNull());

  page0Mode = "pending";
  rerender(<Search search="outcome=SUCCESS" />);
  await waitFor(() => expect(listSpy).toHaveBeenCalledTimes(4));
  // Khi Page 2 bị 403, quay lại Page 1 cùng bộ lọc phải thấy thẻ từ chối quyền ngay, không lộ phân trang/dữ liệu Page 1.
  expect(screen.queryByText("audit-page-1-secret")).toBeNull();
  expect(screen.queryByRole("link", { name: "Trang tiếp" })).toBeNull();
  expect(screen.getByRole("alert")).toBeVisible();

  await act(async () => {
    pendingPage0.reject(new api.AuditHttpError(503, undefined));
  });
  expect(screen.queryByText("audit-page-1-secret")).toBeNull();
  expect(screen.queryByRole("link", { name: "Trang tiếp" })).toBeNull();
});
