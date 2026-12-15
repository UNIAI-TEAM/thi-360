import { notify } from "@thi360/ui";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { UsersApiError } from "../api";
import {
  OpsScopeSection,
  type OpsScopeApiDeps,
  type OpsScopeView,
  type SupportGroupOption,
} from "../components/ops-scope-section";

const USER_ID = "00000000-0000-4000-8000-000000000201";
const INTAKE_ID = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
const PAY_ID = "e25691d1-54c0-42b9-a3e8-dc44167a0d96";
const SUSPENDED_ID = "f35691d1-54c0-42b9-a3e8-dc44167a0d97";

function baseScope(overrides: Partial<OpsScopeView> = {}): OpsScopeView {
  return {
    userId: USER_ID,
    targetActive: true,
    targetDeleted: false,
    supportGroups: [
      {
        id: INTAKE_ID,
        nameVi: "Tiếp nhận chung",
        nameEn: "General intake",
        active: true,
        intake: true,
        canRevoke: true,
      },
    ],
    metricGroups: ["SUPPORT"],
    manageableMetricGroups: ["COMMERCE", "EXAM_LEARNING", "AI", "SUPPORT"],
    canGrantSupportGroup: true,
    canRevokeSupportGroup: true,
    canGrantMetricGroup: true,
    canRevokeMetricGroup: true,
    ...overrides,
  };
}

function makeDeps(
  initialScope: OpsScopeView = baseScope(),
  grantable: SupportGroupOption[] = [
    {
      id: PAY_ID,
      nameVi: "Hỗ trợ thanh toán",
      nameEn: "Payment support",
      intake: false,
    },
  ],
  overrides: Partial<OpsScopeApiDeps> = {},
): OpsScopeApiDeps {
  return {
    getUserOpsScope: vi.fn(async () => initialScope),
    listGrantableSupportGroups: vi.fn(async () => grantable),
    grantUserOpsScope: vi.fn(async () => ({ changed: true, scope: initialScope })),
    revokeUserOpsScope: vi.fn(async () => ({ changed: true, scope: initialScope })),
    ...overrides,
  };
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe("OpsScopeSection reason validation", () => {
  it("empty reason keeps dialog open", async () => {
    const user = userEvent.setup();
    const deps = makeDeps(baseScope({ metricGroups: [] }));

    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        fullName="Nguyễn Minh Khoa"
        username="khoa.nm"
        effectivePermissionCodes={["SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW"]}
        deps={deps}
      />,
    );

    const commerceSwitch = await screen.findByRole("switch", {
      name: "Bật nhóm báo cáo Giao dịch và cấp lượt",
    });
    await user.click(commerceSwitch);

    const dialog = await screen.findByRole("dialog");
    const confirmBtn = within(dialog).getByRole("button", { name: "Bật" });
    expect(confirmBtn).toBeEnabled();

    await user.click(confirmBtn);

    expect(deps.grantUserOpsScope).not.toHaveBeenCalled();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    const reasonInput = within(dialog).getByLabelText(/Lý do/);
    expect(reasonInput).toHaveAttribute("aria-invalid", "true");
    expect(reasonInput).toHaveFocus();
    expect(within(dialog).getByText("Vui lòng nhập lý do.")).toBeInTheDocument();
  });

  it("whitespace-only and 501-character reason keep dialog open with field error and no request", async () => {
    const user = userEvent.setup();
    const deps = makeDeps(baseScope({ metricGroups: [] }));

    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        fullName="Nguyễn Minh Khoa"
        username="khoa.nm"
        effectivePermissionCodes={["SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW"]}
        deps={deps}
      />,
    );

    await user.click(
      await screen.findByRole("switch", { name: "Bật nhóm báo cáo Giao dịch và cấp lượt" }),
    );
    const dialog = await screen.findByRole("dialog");
    const reasonInput = within(dialog).getByLabelText(/Lý do/);
    const confirmBtn = within(dialog).getByRole("button", { name: "Bật" });

    await user.type(reasonInput, "     ");
    await user.click(confirmBtn);
    expect(deps.grantUserOpsScope).not.toHaveBeenCalled();
    expect(reasonInput).toHaveAttribute("aria-invalid", "true");
    expect(reasonInput).toHaveFocus();
    expect(within(dialog).getByText("Vui lòng nhập lý do.")).toBeInTheDocument();

    await user.clear(reasonInput);
    await user.click(reasonInput);
    await user.paste("a".repeat(501));
    await user.click(confirmBtn);
    expect(deps.grantUserOpsScope).not.toHaveBeenCalled();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    expect(reasonInput).toHaveAttribute("aria-invalid", "true");
    expect(reasonInput).toHaveFocus();
    expect(within(dialog).getByText("Lý do tối đa 500 ký tự.")).toBeInTheDocument();
  });
});

describe("OpsScopeSection grants, revocations, and states (AC-1, AC-3, AC-8)", () => {
  it("adds support group with search matching en/vi, revokes it, and toggles report groups immediately (AC-1)", async () => {
    const user = userEvent.setup();
    const initial = baseScope({ metricGroups: [] });
    const afterGrantGroup: OpsScopeView = {
      ...initial,
      supportGroups: [
        ...(initial.supportGroups ?? []),
        {
          id: PAY_ID,
          nameVi: "Hỗ trợ thanh toán",
          nameEn: "Payment support",
          active: true,
          intake: false,
          canRevoke: true,
        },
      ],
    };
    const afterGrantMetric: OpsScopeView = {
      ...afterGrantGroup,
      metricGroups: ["COMMERCE"],
    };

    const grantMock = vi
      .fn<OpsScopeApiDeps["grantUserOpsScope"]>()
      .mockResolvedValueOnce({ changed: true, scope: afterGrantGroup })
      .mockResolvedValueOnce({ changed: true, scope: afterGrantMetric });
    const revokeMock = vi
      .fn<OpsScopeApiDeps["revokeUserOpsScope"]>()
      .mockResolvedValueOnce({ changed: true, scope: { ...afterGrantMetric, supportGroups: initial.supportGroups } })
      .mockResolvedValueOnce({ changed: true, scope: { ...initial, metricGroups: [] } });

    const deps = makeDeps(initial, [
      { id: PAY_ID, nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support", intake: false },
    ], {
      grantUserOpsScope: grantMock,
      revokeUserOpsScope: revokeMock,
    });

    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        fullName="Nguyễn Minh Khoa"
        username="khoa.nm"
        effectivePermissionCodes={["SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW"]}
        deps={deps}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Thêm nhóm" }));
    const searchInput = await screen.findByRole("combobox", { name: "Tìm nhóm hỗ trợ" });
    await user.type(searchInput, "Payment");
    await user.click(await screen.findByRole("option", { name: /Hỗ trợ thanh toán/ }));

    let dialog = await screen.findByRole("dialog", { name: "Thêm vào nhóm hỗ trợ?" });
    await user.type(within(dialog).getByLabelText(/Lý do/), "  Nhận ca thanh toán từ 15/12  ");
    await user.click(within(dialog).getByRole("button", { name: "Thêm vào nhóm" }));

    await waitFor(() => {
      expect(grantMock).toHaveBeenCalledWith(USER_ID, {
        kind: "QUEUE",
        groupId: PAY_ID,
        reason: "Nhận ca thanh toán từ 15/12",
      });
    });
    expect(await screen.findByText("Hỗ trợ thanh toán")).toBeInTheDocument();

    // Turn on COMMERCE report group
    await user.click(
      screen.getByRole("switch", { name: "Bật nhóm báo cáo Giao dịch và cấp lượt" }),
    );
    dialog = await screen.findByRole("dialog", { name: "Bật nhóm báo cáo?" });
    await user.type(within(dialog).getByLabelText(/Lý do/), "Theo dõi doanh thu");
    await user.click(within(dialog).getByRole("button", { name: "Bật" }));

    await waitFor(() => {
      expect(grantMock).toHaveBeenCalledWith(USER_ID, {
        kind: "METRIC",
        metricGroup: "COMMERCE",
        reason: "Theo dõi doanh thu",
      });
    });

    // Revoke Payment support group
    await user.click(screen.getByRole("button", { name: "Gỡ khỏi nhóm Hỗ trợ thanh toán" }));
    dialog = await screen.findByRole("dialog", { name: "Gỡ khỏi nhóm hỗ trợ?" });
    await user.type(within(dialog).getByLabelText(/Lý do/), "Chuyển ca khác");
    await user.click(within(dialog).getByRole("button", { name: "Gỡ khỏi nhóm" }));

    await waitFor(() => {
      expect(revokeMock).toHaveBeenCalledWith(USER_ID, {
        kind: "QUEUE",
        groupId: PAY_ID,
        reason: "Chuyển ca khác",
      });
    });
    expect(screen.queryByText("Hỗ trợ thanh toán")).not.toBeInTheDocument();

    // Turn off COMMERCE report group
    await user.click(
      screen.getByRole("switch", { name: "Tắt nhóm báo cáo Giao dịch và cấp lượt" }),
    );
    dialog = await screen.findByRole("dialog", { name: "Tắt nhóm báo cáo?" });
    await user.type(within(dialog).getByLabelText(/Lý do/), "Thôi theo dõi");
    await user.click(within(dialog).getByRole("button", { name: "Tắt" }));

    await waitFor(() => {
      expect(revokeMock).toHaveBeenCalledWith(USER_ID, {
        kind: "METRIC",
        metricGroup: "COMMERCE",
        reason: "Thôi theo dõi",
      });
    });
  });

  it("handles 409 SUPPORT_GROUP_INACTIVE by showing friendly error in dialog and reloading grantable groups (AC-8)", async () => {
    const user = userEvent.setup();
    const listGrantable = vi
      .fn<OpsScopeApiDeps["listGrantableSupportGroups"]>()
      .mockResolvedValueOnce([
        { id: PAY_ID, nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support", intake: false },
      ])
      .mockResolvedValue([]);
    const grantMock = vi
      .fn<OpsScopeApiDeps["grantUserOpsScope"]>()
      .mockRejectedValueOnce(new UsersApiError(409, "raw", "SUPPORT_GROUP_INACTIVE"));
    const toastError = vi.spyOn(notify, "error");

    const deps = makeDeps(baseScope(), [], {
      listGrantableSupportGroups: listGrantable,
      grantUserOpsScope: grantMock,
    });

    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        fullName="Nguyễn Minh Khoa"
        username="khoa.nm"
        effectivePermissionCodes={["SUPPORT.VIEW", "SUPPORT.MODIFY"]}
        deps={deps}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Thêm nhóm" }));
    await user.click(await screen.findByRole("option", { name: /Hỗ trợ thanh toán/ }));

    const dialog = await screen.findByRole("dialog");
    await user.type(within(dialog).getByLabelText(/Lý do/), "Phân ca mới");
    await user.click(within(dialog).getByRole("button", { name: "Thêm vào nhóm" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      "Nhóm này vừa bị tạm ngưng nên không thêm được. Danh sách nhóm đã được cập nhật.",
    );
    expect(toastError).not.toHaveBeenCalled();
    await waitFor(() => expect(listGrantable).toHaveBeenCalledTimes(2));

    await user.click(within(dialog).getByRole("button", { name: "Hủy" }));
    await user.click(screen.getByRole("button", { name: "Thêm nhóm" }));
    expect(await screen.findByText("Không còn nhóm nào để thêm")).toBeInTheDocument();
  });

  it("renders read-only view for USER.VIEW-only viewer without action buttons or switches (AC-3)", async () => {
    const readOnlyScope = baseScope({
      supportGroups: [
        {
          id: INTAKE_ID,
          nameVi: "Tiếp nhận chung",
          nameEn: "General intake",
          active: true,
          intake: true,
          canRevoke: false,
        },
        {
          id: SUSPENDED_ID,
          nameVi: "Chăm sóc khách hàng doanh nghiệp",
          nameEn: "Business customer care",
          active: false,
          intake: false,
          canRevoke: false,
        },
      ],
      metricGroups: ["AI", "SUPPORT"],
      manageableMetricGroups: [],
      canGrantSupportGroup: false,
      canRevokeSupportGroup: false,
      canGrantMetricGroup: false,
      canRevokeMetricGroup: false,
    });
    const deps = makeDeps(readOnlyScope);

    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        effectivePermissionCodes={["SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW"]}
        deps={deps}
      />,
    );

    expect(await screen.findByText("Tiếp nhận chung")).toBeInTheDocument();
    expect(screen.getByText("Chăm sóc khách hàng doanh nghiệp")).toBeInTheDocument();
    expect(screen.getByText("Tạm ngưng")).toBeInTheDocument();
    expect(screen.getByText(/Bạn đang ở chế độ chỉ xem/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Thêm nhóm" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Gỡ khỏi nhóm/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("switch")).not.toBeInTheDocument();
    expect(deps.listGrantableSupportGroups).not.toHaveBeenCalled();
    expect(document.body.textContent).not.toContain(INTAKE_ID);
    expect(document.body.textContent).not.toContain(SUSPENDED_ID);
  });

  it("renders inactive account with revoke-only controls and disables adding new scope (AC-3)", async () => {
    const inactiveScope = baseScope({
      targetActive: false,
      targetDeleted: false,
      metricGroups: ["SUPPORT"],
      canGrantSupportGroup: false,
      canRevokeSupportGroup: true,
      canGrantMetricGroup: false,
      canRevokeMetricGroup: true,
    });
    const deps = makeDeps(inactiveScope);

    renderWithProviders(
      <OpsScopeSection userId={USER_ID} fullName="Lê Thị Hoa" username="hoa.lt" deps={deps} />,
    );

    expect(await screen.findByText(/Tài khoản này đang ngừng hoạt động/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thêm nhóm" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Gỡ khỏi nhóm Tiếp nhận chung" })).toBeEnabled();
    expect(
      screen.getByRole("switch", { name: "Bật nhóm báo cáo Giao dịch và cấp lượt" }),
    ).toBeDisabled();
    expect(screen.getByRole("switch", { name: "Tắt nhóm báo cáo Hỗ trợ" })).toBeEnabled();
  });

  it("shows accurate R-7 effect notes across all four permission combinations (AC-3)", async () => {
    // 1. Missing SUPPORT.VIEW + missing REPORT.VIEW
    const scope = baseScope({ metricGroups: ["SUPPORT"] });
    const { unmount: u1 } = renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        effectivePermissionCodes={[]}
        deps={makeDeps(scope)}
      />,
    );
    expect(
      await screen.findByText(
        "Cần thêm quyền Xem phiếu hỗ trợ thì mới xem được phiếu của các nhóm này.",
      ),
    ).toBeInTheDocument();
    expect(
      screen.getByText("Cần thêm quyền Xem báo cáo thì mới xem được các nhóm này."),
    ).toBeInTheDocument();
    u1();

    // 2. Has SUPPORT.VIEW but missing SUPPORT.MODIFY + missing REPORT.VIEW
    const { unmount: u2 } = renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        effectivePermissionCodes={["SUPPORT.VIEW"]}
        deps={makeDeps(scope)}
      />,
    );
    expect(
      await screen.findByText("Hiện chỉ xem được phiếu. Cần thêm quyền Xử lý phiếu hỗ trợ để xử lý."),
    ).toBeInTheDocument();
    expect(
      screen.getByText("Cần thêm quyền Xem báo cáo thì mới xem được các nhóm này."),
    ).toBeInTheDocument();
    u2();

    // 3. Has SUPPORT.VIEW + SUPPORT.MODIFY + REPORT.VIEW + SUPPORT metric group
    const { unmount: u3 } = renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        effectivePermissionCodes={["SUPPORT.VIEW", "SUPPORT.MODIFY", "REPORT.VIEW"]}
        deps={makeDeps(scope)}
      />,
    );
    expect(
      await screen.findByText(
        "Vì có nhóm báo cáo Hỗ trợ, trang Báo cáo sẽ hiện số liệu tổng của các nhóm hỗ trợ này.",
      ),
    ).toBeInTheDocument();
    expect(screen.queryByText(/Cần thêm quyền/)).not.toBeInTheDocument();
    u3();

    // 4. Missing SUPPORT.VIEW, HAS REPORT.VIEW + SUPPORT metric group (report totals still apply)
    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        effectivePermissionCodes={["REPORT.VIEW"]}
        deps={makeDeps(scope)}
      />,
      { locale: "en", messages: enMessages },
    );
    expect(
      await screen.findByText(
        "Add the View support tickets permission so this user can view tickets in these teams.",
      ),
    ).toBeInTheDocument();
    expect(
      screen.getByText(
        "With the Support report group enabled, Reports will include support totals for these teams.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByText("General intake")).toBeInTheDocument();
  });

  it("follows server flags for SUPPORT.MANAGE/REPORT.MANAGE manager without own groups and avoids stale read-only copy (X9 / SPEC-O 0.7)", async () => {
    const managerScope = baseScope({
      supportGroups: [
        {
          id: PAY_ID,
          nameVi: "Hỗ trợ thanh toán",
          nameEn: "Payment support",
          active: true,
          intake: false,
          canRevoke: true,
        },
      ],
      metricGroups: ["COMMERCE"],
      manageableMetricGroups: ["COMMERCE", "EXAM_LEARNING", "AI", "SUPPORT"],
      canGrantSupportGroup: true,
      canRevokeSupportGroup: true,
      canGrantMetricGroup: true,
      canRevokeMetricGroup: true,
    });
    const deps = makeDeps(managerScope, [
      { id: INTAKE_ID, nameVi: "Tiếp nhận chung", nameEn: "General intake", intake: true },
    ]);

    const { unmount } = renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        fullName="Nguyễn Minh Khoa"
        username="khoa.nm"
        effectivePermissionCodes={["SUPPORT.VIEW", "REPORT.VIEW"]}
        deps={deps}
      />,
    );

    expect(await screen.findByRole("button", { name: "Thêm nhóm" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Gỡ khỏi nhóm Hỗ trợ thanh toán" })).toBeEnabled();
    expect(screen.getAllByRole("switch")).toHaveLength(4);
    expect(screen.queryByText(/chế độ chỉ xem/i)).not.toBeInTheDocument();
    unmount();

    const readOnlyScope = baseScope({
      supportGroups: [],
      metricGroups: [],
      manageableMetricGroups: [],
      canGrantSupportGroup: false,
      canRevokeSupportGroup: false,
      canGrantMetricGroup: false,
      canRevokeMetricGroup: false,
    });
    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        effectivePermissionCodes={["SUPPORT.VIEW"]}
        deps={makeDeps(readOnlyScope, [])}
      />,
    );

    const banner = await screen.findByRole("status");
    expect(banner).toHaveTextContent(/quyền quản lý hoặc phạm vi nhóm tương ứng/);
    expect(banner).not.toHaveTextContent(/phải thuộc phạm vi của bạn/);
  });
});
