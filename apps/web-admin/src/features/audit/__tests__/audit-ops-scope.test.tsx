import { afterEach, describe, expect, it, vi } from "vitest";
import { screen, within } from "@testing-library/react";
import * as api from "@thi360/api-client";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { EventFields } from "../event-fields";
import { Search } from "../search";

const mocks = vi.hoisted(() => ({
  push: vi.fn(),
  replace: vi.fn(),
  back: vi.fn(),
  session: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: mocks.push, replace: mocks.replace, back: mocks.back }),
}));

vi.mock("@/features/session/api", () => ({
  SESSION_QUERY_KEY: ["session", "me"],
  loadSession: mocks.session,
}));

const USER_B_ID = "00000000-0000-4000-8000-000000000302";
const PAY_GROUP_ID = "e25691d1-54c0-42b9-a3e8-dc44167a0d96";
const TICKET_ID = "05d69396-9182-43ce-bb90-815947b80302";

function payload(record: Record<string, unknown>): Record<string, Record<string, never>> {
  return record as Record<string, Record<string, never>>;
}

afterEach(() => {
  vi.restoreAllMocks();
  mocks.push.mockReset();
  mocks.replace.mockReset();
  mocks.back.mockReset();
  mocks.session.mockReset();
  history.replaceState(null, "", "/");
});

describe("Audit screen operations scope & ticket group names (AC-6, AC-4)", () => {
  it("renders all four ops-scope labels with recorded group names and ticket team names in vi and en without UUIDs", async () => {
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
      new DOMRect(0, 0, 1280, 600),
    );
    mocks.session.mockResolvedValue({
      id: "auditor-1",
      permissions: ["AUDIT.VIEW", "USER.VIEW"],
    });
    const listSpy = vi.spyOn(api, "listAuditEvents").mockResolvedValue({
      items: [
        {
          id: "evt-grant-q",
          action: "OPS_SCOPE_GRANT",
          module: "identity",
          actorType: "PLATFORM",
          actorRoles: [],
          actorUsername: "platform.admin",
          targetType: "USER",
          targetId: USER_B_ID,
          targetLabel: "khoa.nm",
          after: payload({
            kind: "QUEUE",
            groupId: PAY_GROUP_ID,
            groupNameVi: "Hỗ trợ thanh toán",
            groupNameEn: "Payment support",
          }),
          reason: "Nhận ca thanh toán từ 15/12",
          occurredAt: "2026-12-15T01:00:00Z",
          outcome: "SUCCESS",
        },
        {
          id: "evt-revoke-q",
          action: "OPS_SCOPE_REVOKE",
          module: "identity",
          actorType: "PLATFORM",
          actorRoles: [],
          actorUsername: "platform.admin",
          targetType: "USER",
          targetId: USER_B_ID,
          targetLabel: "khoa.nm",
          before: payload({
            kind: "QUEUE",
            groupId: PAY_GROUP_ID,
            groupNameVi: "Hỗ trợ thanh toán",
            groupNameEn: "Payment support",
          }),
          reason: "Chuyển ca khác",
          occurredAt: "2026-12-15T02:00:00Z",
          outcome: "SUCCESS",
        },
        {
          id: "evt-grant-m",
          action: "OPS_SCOPE_GRANT",
          module: "identity",
          actorType: "PLATFORM",
          actorRoles: [],
          actorUsername: "platform.admin",
          targetType: "USER",
          targetId: USER_B_ID,
          targetLabel: "khoa.nm",
          after: payload({
            kind: "METRIC",
            metricGroup: "COMMERCE",
            groupNameVi: "Giao dịch và cấp lượt",
            groupNameEn: "Sales and grants",
          }),
          reason: "Xem báo cáo doanh thu",
          occurredAt: "2026-12-15T03:00:00Z",
          outcome: "SUCCESS",
        },
        {
          id: "evt-revoke-m",
          action: "OPS_SCOPE_REVOKE",
          module: "identity",
          actorType: "PLATFORM",
          actorRoles: [],
          actorUsername: "platform.admin",
          targetType: "USER",
          targetId: USER_B_ID,
          targetLabel: "khoa.nm",
          before: payload({
            kind: "METRIC",
            metricGroup: "COMMERCE",
            groupNameVi: "Giao dịch và cấp lượt",
            groupNameEn: "Sales and grants",
          }),
          reason: "Kết thúc đối soát",
          occurredAt: "2026-12-15T04:00:00Z",
          outcome: "SUCCESS",
        },
        {
          id: "evt-ticket",
          action: "TICKET_TRANSFERRED",
          module: "support",
          actorType: "USER",
          actorRoles: [],
          actorUsername: "ops.staff",
          targetType: "TICKET",
          targetId: TICKET_ID,
          targetLabel: "Hỗ trợ thanh toán",
          after: payload({
            queueNameVi: "Hỗ trợ thanh toán",
            queueNameEn: "Payment support",
          }),
          occurredAt: "2026-12-15T05:00:00Z",
          outcome: "SUCCESS",
        },
      ],
      totalItems: 5,
      totalPages: 1,
      page: 0,
      size: 20,
    });

    const { unmount } = renderWithProviders(
      <Search search={`targetType=USER&targetId=${USER_B_ID}`} />,
    );
    const table = await screen.findByRole("table", { name: "Nhật ký" });
    expect(listSpy).toHaveBeenCalledWith(
      expect.anything(),
      expect.objectContaining({ targetType: "USER", targetId: USER_B_ID }),
    );
    expect(
      await within(table).findByRole("link", { name: "Thêm vào nhóm hỗ trợ" }),
    ).toBeVisible();
    expect(within(table).getByRole("link", { name: "Gỡ khỏi nhóm hỗ trợ" })).toBeVisible();
    expect(within(table).getByRole("link", { name: "Bật nhóm báo cáo" })).toBeVisible();
    expect(within(table).getByRole("link", { name: "Tắt nhóm báo cáo" })).toBeVisible();
    expect(within(table).getAllByText("Hỗ trợ thanh toán").length).toBeGreaterThanOrEqual(3);
    expect(within(table).getAllByText("Giao dịch và cấp lượt")).toHaveLength(2);
    expect(table.textContent).not.toContain(PAY_GROUP_ID);
    expect(table.textContent).not.toMatch(/NH-[0-9A-F]{6}/i);
    unmount();

    renderWithProviders(<Search search={`targetType=USER&targetId=${USER_B_ID}`} />, {
      locale: "en",
      messages: enMessages,
    });
    const enTable = await screen.findByRole("table", { name: "Audit log" });
    expect(
      await within(enTable).findByRole("link", { name: "Added to support team" }),
    ).toBeVisible();
    expect(within(enTable).getByRole("link", { name: "Removed from support team" })).toBeVisible();
    expect(within(enTable).getByRole("link", { name: "Report group turned on" })).toBeVisible();
    expect(within(enTable).getByRole("link", { name: "Report group turned off" })).toBeVisible();
    expect(within(enTable).getAllByText("Payment support").length).toBeGreaterThanOrEqual(3);
    expect(within(enTable).getAllByText("Sales and grants")).toHaveLength(2);
    expect(enTable.textContent).not.toContain(PAY_GROUP_ID);
    expect(enTable.textContent).not.toMatch(/NH-[0-9A-F]{6}/i);
  });

  it("denies /audit access when viewer has USER.VIEW and USER.ASSIGN but lacks AUDIT.VIEW", async () => {
    mocks.session.mockResolvedValue({
      id: "manager-no-audit",
      permissions: ["USER.VIEW", "USER.ASSIGN"],
    });
    const listSpy = vi.spyOn(api, "listAuditEvents");

    renderWithProviders(<Search search={`targetType=USER&targetId=${USER_B_ID}`} />);
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Không hiển thị trong phạm vi quyền",
    );
    expect(listSpy).not.toHaveBeenCalled();
  });

  it("shows recorded scope group and rename before/after names in EventFields", async () => {
    vi.spyOn(api, "listAuditEvents").mockResolvedValue({
      items: [
        {
          id: "evt-rename-1",
          action: "SUPPORT_GROUP_RENAME",
          module: "identity",
          actorType: "PLATFORM",
          actorRoles: [],
          actorUsername: "platform.admin",
          targetType: "SUPPORT_GROUP",
          targetId: PAY_GROUP_ID,
          before: payload({ nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support" }),
          after: payload({ nameVi: "Thanh toán & hoàn tiền", nameEn: "Payments & refunds" }),
          occurredAt: "2026-12-15T06:00:00Z",
          outcome: "SUCCESS",
        },
      ],
      totalItems: 1,
      totalPages: 1,
      page: 0,
      size: 100,
    });

    renderWithProviders(
      <EventFields
        scope="auditor"
        row={{
          id: "evt-rename-1",
          action: "SUPPORT_GROUP_RENAME",
          module: "identity",
          actorType: "PLATFORM",
          targetType: "SUPPORT_GROUP",
          targetId: PAY_GROUP_ID,
          occurredAt: "2026-12-15T06:00:00Z",
          outcome: "SUCCESS",
        }}
      />,
    );

    expect(await screen.findByText("Hỗ trợ thanh toán / Payment support")).toBeVisible();
    expect(screen.getByText("Thanh toán & hoàn tiền / Payments & refunds")).toBeVisible();
  });
});
