import { screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { installContainerWidth, PHONE_CONTENT_WIDTH } from "@/test/container-width";
import { renderWithProviders } from "@/test/render";
import type { AuditEvent, UsersApiDeps } from "../api";
import { UserHistoryTab } from "../components/user-history-tab";

const USER_ID = "00000000-0000-4000-8000-000000000101";

const EVENTS: AuditEvent[] = [
  {
    id: "evt-1",
    occurredAt: "2026-11-12T08:35:00Z",
    actorUsername: "ops.admin",
    actorRoles: ["OPERATIONS"],
    actorType: "USER",
    module: "IDENTITY",
    action: "USER_DEACTIVATED",
    targetType: "USER",
    targetId: USER_ID,
    outcome: "SUCCESS",
    reason: "Nghỉ học",
  },
  {
    id: "evt-2",
    occurredAt: "2026-11-11T07:00:00Z",
    actorRoles: [],
    actorType: "SYSTEM",
    module: "IDENTITY",
    action: "LOGIN_FAILED",
    targetType: "USER",
    targetId: USER_ID,
    outcome: "FAILURE",
  },
];

function renderTab() {
  const listUserAuditEvents = vi.fn<UsersApiDeps["listUserAuditEvents"]>(async () => ({
    items: EVENTS,
    page: 0,
    size: 20,
    totalItems: EVENTS.length,
    totalPages: 1,
  }));
  return renderWithProviders(<UserHistoryTab userId={USER_ID} listUserAuditEvents={listUserAuditEvents} />);
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("UserHistoryTab: khung hẹp thành danh sách thẻ (UNI-2587)", () => {
  it("khung 358px: mỗi sự kiện một thẻ: hành động, thời gian, chip kết quả, người thực hiện và lý do", async () => {
    installContainerWidth(PHONE_CONTENT_WIDTH);
    renderTab();

    const list = await screen.findByRole("list", { name: "Lịch sử thay đổi tài khoản" });
    await within(list).findByText("Ngừng hoạt động tài khoản");
    expect(screen.queryByRole("table")).toBeNull();
    const [first, second] = within(list).getAllByRole("listitem");

    // Sự kiện không có trang chi tiết: tiêu đề là chữ, thẻ không có liên kết hay nút.
    expect(within(first!).queryByRole("link")).toBeNull();
    expect(within(first!).queryByRole("button")).toBeNull();
    expect(within(first!).getByText("Ngừng hoạt động tài khoản")).toHaveClass("line-clamp-2");
    expect(first).toHaveTextContent("12/11/2026");
    expect(within(first!).getByText("Thành công").closest("[data-tone]")).toHaveAttribute("data-tone", "success");
    expect(first).toHaveTextContent("Người thực hiện: ops.admin · Lý do: Nghỉ học");

    // Không có người thực hiện thì là Hệ thống; không có lý do thì bỏ mục Lý do.
    expect(within(second!).getByText("Thất bại").closest("[data-tone]")).toHaveAttribute("data-tone", "danger");
    expect(second).toHaveTextContent("Người thực hiện: Hệ thống");
    expect(second).not.toHaveTextContent("Lý do");
  });

  it("khung rộng: vẫn là bảng năm cột như trước", async () => {
    installContainerWidth(900);
    renderTab();

    const table = await screen.findByRole("table", { name: "Lịch sử thay đổi tài khoản" });
    await within(table).findByText("Ngừng hoạt động tài khoản");
    expect(within(table).getAllByRole("columnheader").map((header) => header.textContent)).toEqual([
      "Thời gian",
      "Người thực hiện",
      "Hành động",
      "Kết quả",
      "Lý do",
    ]);
    expect(screen.queryByRole("list", { name: "Lịch sử thay đổi tài khoản" })).toBeNull();
  });

  it("dịch đầy đủ 8 mã audit thương mại trong lịch sử tài khoản (AC-23, R1-67)", async () => {
    installContainerWidth(900);
    const commerceActions = [
      ["REFUND_REQUESTED", "Yêu cầu hoàn tiền"],
      ["REFUND_SUCCEEDED", "Hoàn tiền thành công"],
      ["REFUND_FAILED", "Hoàn tiền thất bại"],
      ["REFUND_RECORDED_MANUALLY", "Ghi nhận hoàn tiền thủ công"],
      ["ENTITLEMENT_REVOKED", "Thu hồi lượt sử dụng"],
      ["ORDER_FULFILLED_MANUALLY", "Tiếp tục cấp quyền thủ công"],
      ["PAYMENT_LATE_SUCCESS_ACCEPTED", "Chấp nhận tiền về muộn và cấp quyền"],
      ["PAYMENT_LATE_SUCCESS_REJECTED", "Chuyển tiền về muộn sang hoàn tiền"],
    ] as const;

    const events: AuditEvent[] = commerceActions.map(([action], idx) => ({
      id: `commerce-evt-${idx}`,
      occurredAt: `2026-11-21T0${idx}:00:00Z`,
      actorUsername: "ops.admin",
      actorRoles: ["ADMIN"],
      actorType: "USER",
      module: "COMMERCE",
      action,
      targetType: "ORDER",
      targetId: USER_ID,
      outcome: action === "REFUND_FAILED" ? "FAILURE" : "SUCCESS",
    }));

    const listUserAuditEvents = vi.fn<UsersApiDeps["listUserAuditEvents"]>(async () => ({
      items: events,
      page: 0,
      size: 20,
      totalItems: events.length,
      totalPages: 1,
    }));

    renderWithProviders(
      <UserHistoryTab userId={USER_ID} listUserAuditEvents={listUserAuditEvents} />,
    );

    await screen.findByText("Yêu cầu hoàn tiền");
    const table = screen.getByRole("table", { name: "Lịch sử thay đổi tài khoản" });
    for (const [action, label] of commerceActions) {
      expect(within(table).getByText(label)).toBeInTheDocument();
      expect(within(table).queryByText(action)).toBeNull();
    }
  });

  it("hiện bốn nhãn sự kiện phạm vi vận hành kèm tên nhóm lúc ghi theo ngôn ngữ, không UUID (AC-6)", async () => {
    installContainerWidth(900);
    const teamId = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
    const opsEvents: AuditEvent[] = [
      {
        id: "ops-1",
        occurredAt: "2026-12-14T08:00:00Z",
        actorUsername: "ha.pt",
        actorRoles: ["SYSTEM_ADMIN"],
        actorType: "USER",
        module: "identity",
        action: "OPS_SCOPE_GRANT",
        targetType: "USER",
        targetId: USER_ID,
        outcome: "SUCCESS",
        reason: "Nhận ca thanh toán từ 15/12",
        after: {
          kind: "QUEUE",
          groupId: teamId,
          groupNameVi: "Hỗ trợ thanh toán",
          groupNameEn: "Payment support",
        } as unknown as AuditEvent["after"],
      },
      {
        id: "ops-2",
        occurredAt: "2026-12-14T09:00:00Z",
        actorUsername: "ha.pt",
        actorRoles: ["SYSTEM_ADMIN"],
        actorType: "USER",
        module: "identity",
        action: "OPS_SCOPE_REVOKE",
        targetType: "USER",
        targetId: USER_ID,
        outcome: "SUCCESS",
        reason: "Chuyển sang ca kỹ thuật",
        before: {
          kind: "QUEUE",
          groupId: teamId,
          groupNameVi: "Hỗ trợ thanh toán",
          groupNameEn: "Payment support",
        } as unknown as AuditEvent["before"],
        after: {
          kind: "QUEUE",
          groupId: teamId,
          groupNameVi: "Hỗ trợ thanh toán",
          groupNameEn: "Payment support",
        } as unknown as AuditEvent["after"],
      },
      {
        id: "ops-3",
        occurredAt: "2026-12-14T10:00:00Z",
        actorUsername: "platform",
        actorRoles: [],
        actorType: "PLATFORM",
        module: "identity",
        action: "OPS_SCOPE_GRANT",
        targetType: "USER",
        targetId: USER_ID,
        outcome: "SUCCESS",
        reason: "Nhận báo cáo AI hằng tuần",
        after: {
          kind: "METRIC",
          metricGroup: "AI",
          groupNameVi: "Tác vụ AI",
          groupNameEn: "AI tasks",
        } as unknown as AuditEvent["after"],
      },
      {
        id: "ops-4",
        occurredAt: "2026-12-14T11:00:00Z",
        actorUsername: "platform",
        actorRoles: [],
        actorType: "PLATFORM",
        module: "identity",
        action: "OPS_SCOPE_REVOKE",
        targetType: "USER",
        targetId: USER_ID,
        outcome: "SUCCESS",
        reason: "Thôi phụ trách báo cáo thương mại",
        after: {
          kind: "METRIC",
          metricGroup: "COMMERCE",
          groupNameVi: "Giao dịch và cấp lượt",
          groupNameEn: "Sales and grants",
        } as unknown as AuditEvent["after"],
      },
    ];

    const listUserAuditEvents = vi.fn<UsersApiDeps["listUserAuditEvents"]>(async () => ({
      items: opsEvents,
      page: 0,
      size: 20,
      totalItems: opsEvents.length,
      totalPages: 1,
    }));

    const { unmount } = renderWithProviders(
      <UserHistoryTab userId={USER_ID} listUserAuditEvents={listUserAuditEvents} />,
      { locale: "vi" },
    );

    const tableVi = await screen.findByRole("table", { name: "Lịch sử thay đổi tài khoản" });
    expect(await within(tableVi).findByText("Thêm vào nhóm hỗ trợ")).toBeInTheDocument();
    expect(within(tableVi).getByText("Gỡ khỏi nhóm hỗ trợ")).toBeInTheDocument();
    expect(within(tableVi).getByText("Bật nhóm báo cáo")).toBeInTheDocument();
    expect(within(tableVi).getByText("Tắt nhóm báo cáo")).toBeInTheDocument();
    expect(within(tableVi).getAllByText("Hỗ trợ thanh toán")).toHaveLength(2);
    expect(within(tableVi).getByText("Tác vụ AI")).toBeInTheDocument();
    expect(within(tableVi).getByText("Giao dịch và cấp lượt")).toBeInTheDocument();
    expect(within(tableVi).getByText("Nhận ca thanh toán từ 15/12")).toBeInTheDocument();
    expect(tableVi.textContent).not.toContain(teamId);
    expect(tableVi.textContent).not.toContain("NH-");
    unmount();

    renderWithProviders(
      <UserHistoryTab userId={USER_ID} listUserAuditEvents={listUserAuditEvents} />,
      { locale: "en", messages: enMessages },
    );

    const tableEn = await screen.findByRole("table", { name: "Account change history" });
    expect(await within(tableEn).findByText("Added to support team")).toBeInTheDocument();
    expect(within(tableEn).getByText("Removed from support team")).toBeInTheDocument();
    expect(within(tableEn).getByText("Report group turned on")).toBeInTheDocument();
    expect(within(tableEn).getByText("Report group turned off")).toBeInTheDocument();
    expect(within(tableEn).getAllByText("Payment support")).toHaveLength(2);
    expect(within(tableEn).getByText("AI tasks")).toBeInTheDocument();
    expect(within(tableEn).getByText("Sales and grants")).toBeInTheDocument();
    expect(tableEn.textContent).not.toContain(teamId);
  });
});
