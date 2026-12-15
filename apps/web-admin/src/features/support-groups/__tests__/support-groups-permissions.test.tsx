import { screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import {
  resolveObjectName,
  resolvePermissionName,
  resolvePermissionShortName,
} from "@/features/rbac/messages";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { filterNavigation, NAVIGATION } from "@/lib/navigation";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import type { SupportGroup, SupportGroupMember, SupportGroupsApiDeps } from "../api";
import { SupportGroupDetailView } from "../group-detail";
import { SupportGroupsListView } from "../group-list";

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
        "Bạn đang ở chế độ chỉ xem. Để thêm hoặc gỡ thành viên, bạn cần quyền Gán vai trò, quyền Xem phiếu hỗ trợ và được giao nhóm này.",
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

  it("màn Vai trò có nhãn tiếng Việt và tiếng Anh rõ ràng cho nhóm quyền SUPPORT và quyền SUPPORT.MANAGE", () => {
    const tVi = (key: string) => getMessagePath(viMessages.rbac as Record<string, unknown>, key);
    const tEn = (key: string) => getMessagePath(enMessages.rbac as Record<string, unknown>, key);

    expect(resolveObjectName(tVi, "SUPPORT")).toBe("Hỗ trợ");
    expect(resolveObjectName(tEn, "SUPPORT")).toBe("Support");
    expect(resolvePermissionName(tVi, "SUPPORT.MANAGE")).toBe("Quản lý nhóm hỗ trợ");
    expect(resolvePermissionName(tEn, "SUPPORT.MANAGE")).toBe("Manage support teams");
    expect(resolvePermissionShortName(tVi, "SUPPORT.MANAGE")).toBe("Quản lý nhóm hỗ trợ");
    expect(resolvePermissionShortName(tEn, "SUPPORT.MANAGE")).toBe("Manage support teams");
  });
});
