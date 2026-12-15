import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { RolesTab } from "@/features/rbac/components/roles-tab";
import {
  KNOWN_OBJECT_CODES,
  KNOWN_PERMISSION_CODES,
  resolveObjectName,
  resolvePermissionName,
  resolvePermissionShortName,
} from "@/features/rbac/messages";
import type { PermissionResponse, RoleDetailResponse, RoleSummaryResponse } from "@/features/rbac/types";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { filterNavigation, NAVIGATION } from "@/lib/navigation";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import type { SupportGroup, SupportGroupMember, SupportGroupsApiDeps } from "../api";
import { SupportGroupDetailView } from "../group-detail";
import { SupportGroupsListView } from "../group-list";

vi.mock("next/navigation", () => ({
  usePathname: () => "/rbac/roles",
  useSearchParams: () => new URLSearchParams(),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}));

vi.mock("@/lib/api/client", () => ({
  createBrowserApiClient: () => ({
    GET: vi.fn(async () => ({
      data: { desk: true, reports: false, journal: false },
      error: undefined,
      response: new Response(null, { status: 200 }),
    })),
  }),
}));

const GROUP_UUID = "99999999-8888-4777-8666-555555555555";
const MEMBER_UUID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";

const SAMPLE_GROUPS: SupportGroup[] = [
  {
    id: GROUP_UUID,
    nameVi: "Hỗ trợ kỹ thuật",
    nameEn: "Technical Support",
    status: "ACTIVE",
    intake: false,
    activeMemberCount: 1,
    version: 1,
    canManageMembers: false,
  },
  {
    id: "12121212-3434-4565-8787-909090909090",
    nameVi: "Tuyển sinh mùa thu 2025",
    nameEn: "Fall 2025 Admissions",
    status: "INACTIVE",
    intake: false,
    activeMemberCount: 0,
    version: 2,
    canManageMembers: false,
  },
];

const SAMPLE_MEMBERS: SupportGroupMember[] = [
  {
    userId: MEMBER_UUID,
    displayName: "Nguyễn Minh Anh",
    username: "minhanh",
    emailMasked: "m***@thi360.vn",
    active: true,
  },
];

function makeDeps(overrides: Partial<SupportGroupsApiDeps> = {}): SupportGroupsApiDeps {
  return {
    listSupportGroups: vi.fn(async () => SAMPLE_GROUPS),
    getSupportGroup: vi.fn(async () => SAMPLE_GROUPS[0]!),
    createSupportGroup: vi.fn(async () => SAMPLE_GROUPS[0]!),
    updateSupportGroup: vi.fn(async () => SAMPLE_GROUPS[0]!),
    suspendSupportGroup: vi.fn(async () => SAMPLE_GROUPS[0]!),
    reopenSupportGroup: vi.fn(async () => SAMPLE_GROUPS[0]!),
    makeIntakeSupportGroup: vi.fn(async () => SAMPLE_GROUPS[0]!),
    listSupportGroupMembers: vi.fn(async () => SAMPLE_MEMBERS),
    searchSupportGroupMemberCandidates: vi.fn(async () => []),
    addSupportGroupMember: vi.fn(async () => ({ changed: true })),
    removeSupportGroupMember: vi.fn(async () => ({ changed: true })),
    ...overrides,
  };
}

function getMessagePath(root: Record<string, unknown>, path: string): string {
  let cursor: unknown = root;
  for (const part of path.split(".")) {
    if (cursor && typeof cursor === "object" && part in cursor) {
      cursor = (cursor as Record<string, unknown>)[part];
    } else {
      return path;
    }
  }
  return typeof cursor === "string" ? cursor : path;
}

describe("Phân quyền màn Nhóm hỗ trợ và nhãn RBAC (AC-3)", () => {
  it("người chỉ có SUPPORT.MANAGE thấy menu Nhóm hỗ trợ (không thấy Bàn hỗ trợ), xem được cả nhóm tạm ngưng và thành viên ở chế độ chỉ đọc, không lộ UUID hay mã NH-", async () => {
    const manageOnlySession: Session = {
      id: "user-h",
      username: "manager_h",
      fullName: "Quản lý H",
      realm: "APP",
      access: "MANAGE",
      homeUrl: "http://localhost:3001",
      permissions: ["SUPPORT.MANAGE"],
    };

    const navIds = filterNavigation(NAVIGATION, new Set(manageOnlySession.permissions)).flatMap(
      (g) => g.items.map((item) => item.id),
    );
    expect(navIds).toContain("supportGroups");
    expect(navIds).not.toContain("desk");

    const deps = makeDeps();
    const { container: listContainer } = renderWithProviders(
      <SessionProvider loadSession={async () => manageOnlySession}>
        <SupportGroupsListView deps={deps} />
      </SessionProvider>,
    );

    const listTable = await within(listContainer).findByRole("table", { name: "Nhóm hỗ trợ" });
    expect(
      await within(listTable).findByRole("link", { name: "Hỗ trợ kỹ thuật" }),
    ).toBeInTheDocument();
    expect(
      within(listTable).getByRole("link", { name: "Tuyển sinh mùa thu 2025" }),
    ).toBeInTheDocument();
    expect(listContainer.textContent).not.toContain(GROUP_UUID);
    expect(listContainer.textContent).not.toMatch(/\bNH-/);

    const { container: detailContainer } = renderWithProviders(
      <SessionProvider loadSession={async () => manageOnlySession}>
        <SupportGroupDetailView groupId={GROUP_UUID} deps={deps} />
      </SessionProvider>,
    );

    const membersTable = await within(detailContainer).findByRole("table", { name: "Thành viên" });
    expect(await within(membersTable).findByText("Nguyễn Minh Anh")).toBeInTheDocument();
    expect(within(membersTable).getByText("m***@thi360.vn")).toBeInTheDocument();
    expect(within(detailContainer).queryByRole("button", { name: "Thêm thành viên" })).toBeNull();
    expect(
      within(detailContainer).queryByRole("button", { name: /Gỡ minhanh khỏi nhóm/ }),
    ).toBeNull();
    expect(
      within(detailContainer).getByText(
        "Bạn đang ở chế độ chỉ xem. Để thêm hoặc gỡ thành viên, bạn cần quyền Gán vai trò và quyền Xem phiếu hỗ trợ.",
      ),
    ).toBeInTheDocument();
    expect(detailContainer.textContent).not.toContain(GROUP_UUID);
    expect(detailContainer.textContent).not.toContain(MEMBER_UUID);
    expect(detailContainer.textContent).not.toMatch(/\bNH-/);
  });

  it("người chỉ có quyền bàn hỗ trợ (SUPPORT.VIEW + SUPPORT.MODIFY) không thấy menu Nhóm hỗ trợ và gặp 403 trên cả danh sách lẫn chi tiết", async () => {
    const deskOnlySession: Session = {
      id: "user-desk",
      username: "agent_desk",
      fullName: "Nhân viên trực",
      realm: "APP",
      access: "MANAGE",
      homeUrl: "http://localhost:3001",
      permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY"],
    };

    const navIds = filterNavigation(
      NAVIGATION,
      new Set(deskOnlySession.permissions),
      undefined,
      new Set(["desk"]),
    ).flatMap((g) => g.items.map((item) => item.id));
    expect(navIds).toContain("desk");
    expect(navIds).not.toContain("supportGroups");

    const deps = makeDeps();
    renderWithProviders(
      <SessionProvider loadSession={async () => deskOnlySession}>
        <SupportGroupsListView deps={deps} />
      </SessionProvider>,
    );
    expect(await screen.findByText("Bạn không có quyền vào trang này")).toBeInTheDocument();
    expect(deps.listSupportGroups).not.toHaveBeenCalled();

    renderWithProviders(
      <SessionProvider loadSession={async () => deskOnlySession}>
        <SupportGroupDetailView groupId={GROUP_UUID} deps={deps} />
      </SessionProvider>,
    );
    await waitFor(() => {
      expect(screen.getAllByText("Bạn không có quyền vào trang này")).toHaveLength(2);
    });
    expect(deps.getSupportGroup).not.toHaveBeenCalled();
  });

  it("quản trị viên nền tảng thấy menu và có đủ nút thêm, gỡ thành viên", async () => {
    const platformAdmin: Session = {
      id: "admin-1",
      username: "platform_admin",
      fullName: "Quản trị nền tảng",
      realm: "MASTER",
      access: "MANAGE",
      homeUrl: "http://localhost:3001",
      permissions: ["SUPPORT.MANAGE"],
    };

    const navIds = filterNavigation(NAVIGATION, new Set(platformAdmin.permissions)).flatMap((g) =>
      g.items.map((item) => item.id),
    );
    expect(navIds).toContain("supportGroups");

    const deps = makeDeps({
      getSupportGroup: vi.fn(async () => ({ ...SAMPLE_GROUPS[0]!, canManageMembers: true })),
    });
    renderWithProviders(
      <SessionProvider loadSession={async () => platformAdmin}>
        <SupportGroupDetailView groupId={GROUP_UUID} deps={deps} />
      </SessionProvider>,
    );

    expect(await screen.findByRole("button", { name: "Thêm thành viên" })).toBeEnabled();
    const table = await screen.findByRole("table", { name: "Thành viên" });
    expect(within(table).getByRole("button", { name: "Gỡ minhanh khỏi nhóm" })).toBeEnabled();
  });

  it("màn Vai trò có nhãn tiếng Việt và tiếng Anh rõ ràng cho đủ bộ quyền SUPPORT (VIEW, MODIFY, MANAGE)", () => {
    const tVi = (key: string) => getMessagePath(viMessages.rbac as Record<string, unknown>, key);
    const tEn = (key: string) => getMessagePath(enMessages.rbac as Record<string, unknown>, key);

    expect(KNOWN_PERMISSION_CODES).toContain("SUPPORT.VIEW");
    expect(KNOWN_PERMISSION_CODES).toContain("SUPPORT.MODIFY");
    expect(KNOWN_PERMISSION_CODES).toContain("SUPPORT.MANAGE");

    expect(resolveObjectName(tVi, "SUPPORT")).toBe("Hỗ trợ");
    expect(resolveObjectName(tEn, "SUPPORT")).toBe("Support");
    expect(resolvePermissionName(tVi, "SUPPORT.VIEW")).toBe("Xem phiếu hỗ trợ");
    expect(resolvePermissionName(tEn, "SUPPORT.VIEW")).toBe("View support tickets");
    expect(resolvePermissionName(tVi, "SUPPORT.MODIFY")).toBe("Xử lý phiếu hỗ trợ");
    expect(resolvePermissionName(tEn, "SUPPORT.MODIFY")).toBe("Handle support tickets");
    expect(resolvePermissionName(tVi, "SUPPORT.MANAGE")).toBe("Quản lý nhóm hỗ trợ");
    expect(resolvePermissionName(tEn, "SUPPORT.MANAGE")).toBe("Manage support teams");
    expect(resolvePermissionShortName(tVi, "SUPPORT.MANAGE")).toBe("Quản lý nhóm hỗ trợ");
    expect(resolvePermissionShortName(tEn, "SUPPORT.MANAGE")).toBe("Manage support teams");
  });

  it("R1-2: trang Vai trò ở cả hai nguồn quyền (fallback khi không có PERMISSION.VIEW và API listPermissions) chọn được SUPPORT.MANAGE và lưu lại không mất quyền SUPPORT.*", async () => {
    const user = userEvent.setup();
    const roleSummary: RoleSummaryResponse = {
      id: "role-support-lead",
      code: "SUPPORT_LEAD",
      name: "Trưởng nhóm hỗ trợ",
      description: "Phụ trách hỗ trợ",
      access: "MANAGE",
      status: "ACTIVE",
      system: false,
      permissionCount: 3,
      userCount: 1,
      version: 1,
      createdAt: "2026-12-15T00:00:00Z",
      updatedAt: "2026-12-15T00:00:00Z",
    };
    const roleDetail: RoleDetailResponse = {
      ...roleSummary,
      permissionCodes: ["SUPPORT.VIEW", "SUPPORT.MODIFY", "SUPPORT.MANAGE"],
    };
    const apiPermissions: PermissionResponse[] = [
      {
        id: "p-audit-view",
        code: "AUDIT.VIEW",
        bitIndex: 11,
        groupCode: "AUDIT",
        groupName: "Nhật ký",
        name: "Xem nhật ký",
        scope: "MANAGE",
        roleCount: 1,
        userCount: 1,
      },
      {
        id: "p-sup-view",
        code: "SUPPORT.VIEW",
        bitIndex: 27,
        groupCode: "SUPPORT",
        groupName: "Hỗ trợ",
        name: "Xem phiếu hỗ trợ",
        scope: "MANAGE",
        roleCount: 1,
        userCount: 1,
      },
      {
        id: "p-sup-modify",
        code: "SUPPORT.MODIFY",
        bitIndex: 28,
        groupCode: "SUPPORT",
        groupName: "Hỗ trợ",
        name: "Xử lý phiếu hỗ trợ",
        scope: "MANAGE",
        roleCount: 1,
        userCount: 1,
      },
      {
        id: "p-sup-manage",
        code: "SUPPORT.MANAGE",
        bitIndex: 35,
        groupCode: "SUPPORT",
        groupName: "Hỗ trợ",
        name: "Quản lý nhóm hỗ trợ",
        scope: "MANAGE",
        roleCount: 1,
        userCount: 1,
      },
    ];

    // Nguồn 1: fallback từ KNOWN_PERMISSION_CODES (người có ROLE.VIEW + ROLE.MODIFY nhưng không có PERMISSION.VIEW)
    const fallbackSession: Session = {
      id: "role-editor",
      username: "role_editor",
      fullName: "Quản trị vai trò",
      realm: "APP",
      access: "MANAGE",
      homeUrl: "http://localhost:3001",
      permissions: ["ROLE.VIEW", "ROLE.MODIFY"],
    };
    const fallbackUpdatePerms = vi.fn(async (_id: string, payload: { permissionCodes: string[] }) => ({
      ...roleDetail,
      permissionCodes: payload.permissionCodes,
      version: roleDetail.version + 1,
    }));
    const fallbackRender = renderWithProviders(
      <SessionProvider loadSession={async () => fallbackSession}>
        <RolesTab
          listRoles={async () => ({
            items: [roleSummary],
            page: 0,
            size: 20,
            totalItems: 1,
            totalPages: 1,
          })}
          listPermissions={vi.fn(async () => [])}
          roleDialogApi={{
            getRole: async () => roleDetail,
            updateRole: async () => roleDetail,
            updateRolePermissions: fallbackUpdatePerms,
          }}
        />
      </SessionProvider>,
    );

    const editBtn1 = await screen.findByRole("button", { name: "Sửa vai trò Trưởng nhóm hỗ trợ" });
    await user.click(editBtn1);
    const dialog1 = await screen.findByRole("dialog");
    expect(within(dialog1).getByRole("checkbox", { name: "Cấp đối tượng Hỗ trợ" })).toBeChecked();
    const manageCheckbox1 = within(dialog1).getByRole("checkbox", { name: "Quản lý nhóm hỗ trợ" });
    expect(manageCheckbox1).toBeEnabled();
    expect(manageCheckbox1).toBeChecked();

    await user.click(within(dialog1).getByRole("checkbox", { name: "Cấp đối tượng Nhật ký" }));
    await user.click(within(dialog1).getByRole("button", { name: "Lưu vai trò" }));

    await waitFor(() => expect(fallbackUpdatePerms).toHaveBeenCalledTimes(1));
    expect(fallbackUpdatePerms.mock.calls[0]?.[1].permissionCodes).toEqual(
      expect.arrayContaining(["SUPPORT.VIEW", "SUPPORT.MODIFY", "SUPPORT.MANAGE", "AUDIT.VIEW"]),
    );
    fallbackRender.unmount();

    // Nguồn 2: từ API listPermissions (có PERMISSION.VIEW)
    const fullSession: Session = {
      ...fallbackSession,
      permissions: ["ROLE.VIEW", "ROLE.MODIFY", "PERMISSION.VIEW"],
    };
    const apiUpdatePerms = vi.fn(async (_id: string, payload: { permissionCodes: string[] }) => ({
      ...roleDetail,
      permissionCodes: payload.permissionCodes,
      version: roleDetail.version + 1,
    }));
    renderWithProviders(
      <SessionProvider loadSession={async () => fullSession}>
        <RolesTab
          listRoles={async () => ({
            items: [roleSummary],
            page: 0,
            size: 20,
            totalItems: 1,
            totalPages: 1,
          })}
          listPermissions={async () => apiPermissions}
          roleDialogApi={{
            getRole: async () => roleDetail,
            updateRole: async () => roleDetail,
            updateRolePermissions: apiUpdatePerms,
          }}
        />
      </SessionProvider>,
    );

    const editBtn2 = await screen.findByRole("button", { name: "Sửa vai trò Trưởng nhóm hỗ trợ" });
    await user.click(editBtn2);
    const dialog2 = await screen.findByRole("dialog");
    expect(within(dialog2).getByRole("checkbox", { name: "Cấp đối tượng Hỗ trợ" })).toBeChecked();
    expect(within(dialog2).getByRole("checkbox", { name: "Quản lý nhóm hỗ trợ" })).toBeEnabled();
    expect(within(dialog2).getByRole("checkbox", { name: "Quản lý nhóm hỗ trợ" })).toBeChecked();

    await user.click(within(dialog2).getByRole("checkbox", { name: "Cấp đối tượng Nhật ký" }));
    await user.click(within(dialog2).getByRole("button", { name: "Lưu vai trò" }));

    await waitFor(() => expect(apiUpdatePerms).toHaveBeenCalledTimes(1));
    expect(apiUpdatePerms.mock.calls[0]?.[1].permissionCodes).toEqual(
      expect.arrayContaining(["SUPPORT.VIEW", "SUPPORT.MODIFY", "SUPPORT.MANAGE", "AUDIT.VIEW"]),
    );
  });

  it("UNI-3375: nhãn/mô tả REPORT.MANAGE, SUPPORT.MANAGE và footerReadOnly khớp quy tắc quản lý mọi nhóm", async () => {
    const tVi = (key: string) => getMessagePath(viMessages.rbac as Record<string, unknown>, key);
    const tEn = (key: string) => getMessagePath(enMessages.rbac as Record<string, unknown>, key);

    expect(KNOWN_OBJECT_CODES).toContain("REPORT");
    expect(KNOWN_PERMISSION_CODES).toContain("REPORT.VIEW");
    expect(KNOWN_PERMISSION_CODES).toContain("REPORT.EXPORT");
    expect(KNOWN_PERMISSION_CODES).toContain("REPORT.MANAGE");

    expect(resolveObjectName(tVi, "REPORT")).toBe("Báo cáo");
    expect(resolveObjectName(tEn, "REPORT")).toBe("Reports");
    expect(resolvePermissionName(tVi, "REPORT.MANAGE")).toBe("Quản lý nhóm báo cáo");
    expect(resolvePermissionName(tEn, "REPORT.MANAGE")).toBe("Manage report groups");
    expect(resolvePermissionShortName(tVi, "REPORT.MANAGE")).toBe("Quản lý nhóm báo cáo");
    expect(resolvePermissionShortName(tEn, "REPORT.MANAGE")).toBe("Manage report groups");

    expect(viMessages.rbac.permissions.SUPPORT_MANAGE.description).toContain("thêm và gỡ thành viên");
    expect(enMessages.rbac.permissions.SUPPORT_MANAGE.description).toContain("add, or remove members");

    expect(viMessages.supportGroups.detail.footerReadOnly).not.toContain("được giao nhóm này");
    expect(enMessages.supportGroups.detail.footerReadOnly).not.toContain("access to this team");

    const user = userEvent.setup();
    const roleSummary: RoleSummaryResponse = {
      id: "role-report-mgr",
      code: "REPORT_MGR",
      name: "Quản lý báo cáo",
      description: "Phụ trách báo cáo",
      access: "MANAGE",
      status: "ACTIVE",
      system: false,
      permissionCount: 3,
      userCount: 1,
      version: 1,
      createdAt: "2026-12-15T00:00:00Z",
      updatedAt: "2026-12-15T00:00:00Z",
    };
    const roleDetail: RoleDetailResponse = {
      ...roleSummary,
      permissionCodes: ["REPORT.VIEW", "REPORT.EXPORT", "REPORT.MANAGE"],
    };
    const fallbackSession: Session = {
      id: "role-editor-report",
      username: "role_editor_report",
      fullName: "Quản trị vai trò",
      realm: "APP",
      access: "MANAGE",
      homeUrl: "http://localhost:3001",
      permissions: ["ROLE.VIEW", "ROLE.MODIFY"],
    };
    const fallbackUpdatePerms = vi.fn(async (_id: string, payload: { permissionCodes: string[] }) => ({
      ...roleDetail,
      permissionCodes: payload.permissionCodes,
      version: roleDetail.version + 1,
    }));

    renderWithProviders(
      <SessionProvider loadSession={async () => fallbackSession}>
        <RolesTab
          listRoles={async () => ({
            items: [roleSummary],
            page: 0,
            size: 20,
            totalItems: 1,
            totalPages: 1,
          })}
          listPermissions={vi.fn(async () => [])}
          roleDialogApi={{
            getRole: async () => roleDetail,
            updateRole: async () => roleDetail,
            updateRolePermissions: fallbackUpdatePerms,
          }}
        />
      </SessionProvider>,
    );

    await user.click(await screen.findByRole("button", { name: "Sửa vai trò Quản lý báo cáo" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByRole("checkbox", { name: "Cấp đối tượng Báo cáo" })).toBeChecked();
    const reportManageCheckbox = within(dialog).getByRole("checkbox", { name: "Quản lý nhóm báo cáo" });
    expect(reportManageCheckbox).toBeEnabled();
    expect(reportManageCheckbox).toBeChecked();

    await user.click(within(dialog).getByRole("checkbox", { name: "Cấp đối tượng Nhật ký" }));
    await user.click(within(dialog).getByRole("button", { name: "Lưu vai trò" }));

    await waitFor(() => expect(fallbackUpdatePerms).toHaveBeenCalledTimes(1));
    expect(fallbackUpdatePerms.mock.calls[0]?.[1].permissionCodes).toEqual(
      expect.arrayContaining(["REPORT.VIEW", "REPORT.EXPORT", "REPORT.MANAGE", "AUDIT.VIEW"]),
    );
  });

  it("UNI-3375: quản trị hệ thống (APP) ở nhóm mới tạo chưa có thành viên vẫn hiện nút Thêm thành viên theo cờ máy chủ", async () => {
    const sysAdminSession: Session = {
      id: "sys-admin-1",
      username: "sys_admin",
      fullName: "Quản trị hệ thống",
      realm: "APP",
      access: "MANAGE",
      homeUrl: "http://localhost:3001",
      permissions: ["USER.ASSIGN", "SUPPORT.VIEW", "SUPPORT.MANAGE", "REPORT.VIEW", "REPORT.MANAGE"],
    };
    const emptyNewGroup: SupportGroup = {
      id: GROUP_UUID,
      nameVi: "Nhóm mới tạo",
      nameEn: "Newly created team",
      status: "ACTIVE",
      intake: false,
      activeMemberCount: 0,
      version: 0,
      canManageMembers: true,
    };
    const deps = makeDeps({
      getSupportGroup: vi.fn(async () => emptyNewGroup),
      listSupportGroupMembers: vi.fn(async () => []),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => sysAdminSession}>
        <SupportGroupDetailView groupId={GROUP_UUID} deps={deps} />
      </SessionProvider>,
    );

    expect(await screen.findByRole("button", { name: "Thêm thành viên" })).toBeEnabled();
    expect(
      await screen.findByText("Bạn có thể thêm thành viên bằng nút Thêm thành viên."),
    ).toBeInTheDocument();
  });
});
