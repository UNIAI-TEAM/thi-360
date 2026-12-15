import { notify } from "@thi360/ui";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { renderWithProviders } from "@/test/render";
import {
  SupportGroupsApiError,
  type SupportGroup,
  type SupportGroupMember,
  type SupportGroupMemberCandidate,
  type SupportGroupsApiDeps,
} from "../api";
import { SupportGroupDetailView } from "../group-detail";
import { REASON_MAX_LENGTH } from "../reason-dialog";

const ADMIN_SESSION: Session = {
  id: "admin-1",
  username: "admin",
  fullName: "Quản trị nền tảng",
  realm: "MASTER",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: ["SUPPORT.MANAGE"],
};

const READONLY_MANAGER_SESSION: Session = {
  id: "user-h",
  username: "manager_h",
  fullName: "Quản lý H",
  realm: "APP",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: ["SUPPORT.MANAGE"],
};

const GROUP_ID = "grp-tech-1";

function activeGroup(overrides: Partial<SupportGroup> = {}): SupportGroup {
  return {
    id: GROUP_ID,
    nameVi: "Hỗ trợ kỹ thuật",
    nameEn: "Technical Support",
    status: "ACTIVE",
    intake: false,
    activeMemberCount: 2,
    version: 2,
    canManageMembers: true,
    ...overrides,
  };
}

const MEMBERS: SupportGroupMember[] = [
  {
    userId: "user-1",
    displayName: "Nguyễn Minh Anh",
    username: "minhanh",
    emailMasked: "m***@thi360.vn",
    active: true,
  },
  {
    userId: "user-2",
    displayName: "Trần Gia Bảo",
    username: "giabao",
    emailMasked: "g***@thi360.vn",
    active: false,
  },
];

const CANDIDATES: SupportGroupMemberCandidate[] = [
  {
    userId: "cand-1",
    displayName: "Phạm Quốc Hưng",
    username: "quochung",
    emailMasked: "q***@thi360.vn",
  },
  {
    userId: "cand-2",
    displayName: "Lê Thu Hà",
    username: "thuha",
    emailMasked: "t***@thi360.vn",
  },
];

function makeDeps(overrides: Partial<SupportGroupsApiDeps> = {}): SupportGroupsApiDeps {
  return {
    listSupportGroups: vi.fn(async () => [activeGroup()]),
    getSupportGroup: vi.fn(async () => activeGroup()),
    createSupportGroup: vi.fn(async () => activeGroup()),
    updateSupportGroup: vi.fn(async () => activeGroup()),
    suspendSupportGroup: vi.fn(async () => activeGroup({ status: "INACTIVE" })),
    reopenSupportGroup: vi.fn(async () => activeGroup({ status: "ACTIVE" })),
    makeIntakeSupportGroup: vi.fn(async () => activeGroup({ intake: true })),
    listSupportGroupMembers: vi.fn(async () => MEMBERS),
    searchSupportGroupMemberCandidates: vi.fn(async (_id, query) => {
      if (!query) return CANDIDATES;
      return CANDIDATES.filter(
        (c) =>
          c.displayName.toLowerCase().includes(query.toLowerCase()) ||
          c.username.toLowerCase().includes(query.toLowerCase()),
      );
    }),
    addSupportGroupMember: vi.fn(async () => ({ changed: true })),
    removeSupportGroupMember: vi.fn(async () => ({ changed: true })),
    ...overrides,
  };
}

function renderDetail(deps: SupportGroupsApiDeps, session: Session = ADMIN_SESSION) {
  return renderWithProviders(
    <SessionProvider loadSession={async () => session}>
      <SupportGroupDetailView groupId={GROUP_ID} deps={deps} />
    </SessionProvider>,
  );
}

describe("SupportGroupDetailView — Quản lý thành viên nhóm (AC-4)", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("tìm ứng viên trên máy chủ, chọn ứng viên, bắt buộc nhập lý do (chặn trống và 501 ký tự), rồi thêm thành viên thành công", async () => {
    const user = userEvent.setup();
    const successSpy = vi.spyOn(notify, "success").mockImplementation(() => "");
    const deps = makeDeps();
    renderDetail(deps);

    await user.click(await screen.findByRole("button", { name: "Thêm thành viên" }));
    const searchInput = await screen.findByRole("combobox", { name: "Chọn người để thêm" });

    await waitFor(() => {
      expect(deps.searchSupportGroupMemberCandidates).toHaveBeenCalledWith(
        GROUP_ID,
        "",
        expect.any(AbortSignal),
      );
    });

    await user.type(searchInput, "quochung");
    await waitFor(() => {
      expect(deps.searchSupportGroupMemberCandidates).toHaveBeenCalledWith(
        GROUP_ID,
        "quochung",
        expect.any(AbortSignal),
      );
    });

    const option = await screen.findByRole("option", { name: /Phạm Quốc Hưng/ });
    expect(option).toHaveTextContent("quochung · q***@thi360.vn");
    expect(option.textContent).not.toContain("cand-1");
    await user.click(option);

    // Mở ReasonDialog bắt buộc lý do
    const dialog = await screen.findByRole("dialog");
    const textarea = within(dialog).getByRole("textbox", { name: /Lý do/ });
    const confirmBtn = within(dialog).getByRole("button", { name: "Thêm vào nhóm" });

    // Trống -> báo lỗi tại ô, không gửi request
    await user.click(confirmBtn);
    expect(deps.addSupportGroupMember).not.toHaveBeenCalled();
    expect(textarea).toHaveAttribute("aria-invalid", "true");
    expect(textarea).toHaveFocus();
    expect(within(dialog).getByRole("alert")).toHaveTextContent("Vui lòng nhập lý do.");

    // 501 ký tự -> báo lỗi tại ô, không gửi request
    fireEvent.change(textarea, { target: { value: "r".repeat(REASON_MAX_LENGTH + 1) } });
    await user.click(confirmBtn);
    expect(deps.addSupportGroupMember).not.toHaveBeenCalled();
    expect(within(dialog).getByRole("alert")).toHaveTextContent("Lý do tối đa 500 ký tự.");

    // Lý do hợp lệ -> gọi API thêm và tải lại danh sách thành viên
    fireEvent.change(textarea, { target: { value: "  Phân công trực ca chiều  " } });
    await user.click(confirmBtn);

    await waitFor(() => {
      expect(deps.addSupportGroupMember).toHaveBeenCalledWith(
        GROUP_ID,
        "cand-1",
        "Phân công trực ca chiều",
      );
    });
    expect(successSpy).toHaveBeenCalledWith(
      "Đã thêm Phạm Quốc Hưng (quochung) vào nhóm “Hỗ trợ kỹ thuật”.",
    );
    await waitFor(() => expect(deps.listSupportGroupMembers).toHaveBeenCalledTimes(2));
  });

  it("gỡ thành viên có lý do hợp lệ; khi changed=false báo đúng trạng thái hiện tại (info, không báo thành công)", async () => {
    const user = userEvent.setup();
    const successSpy = vi.spyOn(notify, "success").mockImplementation(() => "");
    const infoSpy = vi.spyOn(notify, "info").mockImplementation(() => "");
    const deps = makeDeps({
      addSupportGroupMember: vi.fn(async () => ({ changed: false })),
      removeSupportGroupMember: vi.fn(async () => ({ changed: true })),
    });
    renderDetail(deps);

    // 1. Thêm người đã là thành viên (changed: false) -> notify.info
    await user.click(await screen.findByRole("button", { name: "Thêm thành viên" }));
    await user.click(await screen.findByRole("option", { name: /Phạm Quốc Hưng/ }));
    const addDialog = await screen.findByRole("dialog");
    await user.type(within(addDialog).getByRole("textbox", { name: /Lý do/ }), "Bổ sung ca");
    await user.click(within(addDialog).getByRole("button", { name: "Thêm vào nhóm" }));

    await waitFor(() => {
      expect(infoSpy).toHaveBeenCalledWith(
        "Phạm Quốc Hưng (quochung) đã là thành viên của nhóm này.",
      );
    });
    expect(successSpy).not.toHaveBeenCalled();

    // 2. Gỡ thành viên hiện tại -> gọi API gỡ với lý do
    const table = await screen.findByRole("table", { name: "Thành viên" });
    await user.click(within(table).getByRole("button", { name: "Gỡ minhanh khỏi nhóm" }));
    const removeDialog = await screen.findByRole("dialog");
    await user.type(
      within(removeDialog).getByRole("textbox", { name: /Lý do/ }),
      "Chuyển sang nhóm khác",
    );
    await user.click(within(removeDialog).getByRole("button", { name: "Gỡ khỏi nhóm" }));

    await waitFor(() => {
      expect(deps.removeSupportGroupMember).toHaveBeenCalledWith(
        GROUP_ID,
        "user-1",
        "Chuyển sang nhóm khác",
      );
    });
    expect(successSpy).toHaveBeenCalledWith(
      "Đã gỡ Nguyễn Minh Anh (minhanh) khỏi nhóm “Hỗ trợ kỹ thuật”.",
    );
  });

  it("nhóm đã tạm ngưng khóa nút Thêm thành viên, hiện thông báo tạm ngưng và vẫn cho phép gỡ thành viên", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    const deps = makeDeps({
      getSupportGroup: vi.fn(async () => activeGroup({ status: "INACTIVE" })),
    });
    renderDetail(deps);

    expect(
      await screen.findByText(
        "Nhóm này đang tạm ngưng nên không nhận thêm phiếu hay thành viên mới. Bạn vẫn có thể gỡ thành viên khỏi nhóm.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thêm thành viên" })).toBeDisabled();

    const table = await screen.findByRole("table", { name: "Thành viên" });
    await user.click(within(table).getByRole("button", { name: "Gỡ giabao khỏi nhóm" }));
    const dialog = await screen.findByRole("dialog");
    await user.type(within(dialog).getByRole("textbox", { name: /Lý do/ }), "Dọn nhân sự nhóm cũ");
    await user.click(within(dialog).getByRole("button", { name: "Gỡ khỏi nhóm" }));

    await waitFor(() => {
      expect(deps.removeSupportGroupMember).toHaveBeenCalledWith(
        GROUP_ID,
        "user-2",
        "Dọn nhân sự nhóm cũ",
      );
    });
  });

  it("người chỉ có SUPPORT.MANAGE (canManageMembers=false) không thấy nút thêm hay gỡ thành viên", async () => {
    const deps = makeDeps({
      getSupportGroup: vi.fn(async () => activeGroup({ canManageMembers: false })),
    });
    renderDetail(deps, READONLY_MANAGER_SESSION);

    const table = await screen.findByRole("table", { name: "Thành viên" });
    expect(await within(table).findByText("Nguyễn Minh Anh")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Thêm thành viên" })).toBeNull();
    expect(within(table).queryByRole("button", { name: /Gỡ / })).toBeNull();
  });

  it("409 SUPPORT_GROUP_INACTIVE và OPS_SCOPE_TARGET_INACTIVE báo lỗi trong hộp thoại và tải lại dữ liệu nhóm", async () => {
    const user = userEvent.setup();

    // 1. SUPPORT_GROUP_INACTIVE
    const depsGroupInactive = makeDeps({
      addSupportGroupMember: vi.fn(async () => {
        throw new SupportGroupsApiError(409, "inactive", "SUPPORT_GROUP_INACTIVE");
      }),
    });
    const first = renderDetail(depsGroupInactive);
    await user.click(await within(first.container).findByRole("button", { name: "Thêm thành viên" }));
    await user.click(await screen.findByRole("option", { name: /Phạm Quốc Hưng/ }));
    const dialog1 = await screen.findByRole("dialog");
    await user.type(within(dialog1).getByRole("textbox", { name: /Lý do/ }), "Thử thêm");
    await user.click(within(dialog1).getByRole("button", { name: "Thêm vào nhóm" }));

    expect(await within(dialog1).findByRole("alert")).toHaveTextContent(
      "Nhóm này vừa bị tạm ngưng nên không thêm được thành viên. Danh sách đã được cập nhật.",
    );
    await waitFor(() => expect(depsGroupInactive.getSupportGroup).toHaveBeenCalledTimes(2));
    first.unmount();

    // 2. OPS_SCOPE_TARGET_INACTIVE
    const depsTargetInactive = makeDeps({
      addSupportGroupMember: vi.fn(async () => {
        throw new SupportGroupsApiError(409, "user inactive", "OPS_SCOPE_TARGET_INACTIVE");
      }),
    });
    const second = renderDetail(depsTargetInactive);
    await user.click(
      await within(second.container).findByRole("button", { name: "Thêm thành viên" }),
    );
    await user.click(await screen.findByRole("option", { name: /Lê Thu Hà/ }));
    const dialog2 = await screen.findByRole("dialog");
    await user.type(within(dialog2).getByRole("textbox", { name: /Lý do/ }), "Thử thêm");
    await user.click(within(dialog2).getByRole("button", { name: "Thêm vào nhóm" }));

    expect(await within(dialog2).findByRole("alert")).toHaveTextContent(
      "Tài khoản này vừa ngừng hoạt động nên không thể thêm vào nhóm. Danh sách lựa chọn đã được cập nhật.",
    );
    await waitFor(() => expect(depsTargetInactive.getSupportGroup).toHaveBeenCalledTimes(2));
  });
});
