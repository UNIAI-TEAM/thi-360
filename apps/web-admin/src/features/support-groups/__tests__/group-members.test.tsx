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

  it("R1-1: đổi tên trên màn chi tiết gặp 409 VERSION_CONFLICT giữ nguyên chữ đang nhập + câu báo lỗi sau refetch và lưu lại gửi version mới", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    let current = activeGroup({ version: 2 });
    const getGroupMock = vi.fn(async () => current);
    const updateMock = vi
      .fn<SupportGroupsApiDeps["updateSupportGroup"]>()
      .mockImplementationOnce(async () => {
        current = { ...current, nameVi: "Tên server vừa cập nhật", version: 3 };
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      })
      .mockImplementationOnce(async (_id, body) => ({
        ...current,
        nameVi: body.nameVi,
        nameEn: body.nameEn,
        version: body.version + 1,
      }));

    renderDetail(makeDeps({ getSupportGroup: getGroupMock, updateSupportGroup: updateMock }));

    await user.click(await screen.findByRole("button", { name: "Sửa tên" }));
    const dialog = await screen.findByRole("dialog");
    const nameVi = within(dialog).getByRole("textbox", { name: /Tên tiếng Việt/ });
    await user.clear(nameVi);
    await user.type(nameVi, "Hỗ trợ kỹ thuật nâng cao");
    await user.click(within(dialog).getByRole("button", { name: "Lưu thay đổi" }));

    await waitFor(() => expect(getGroupMock).toHaveBeenCalledTimes(2));
    expect(within(dialog).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(nameVi).toHaveValue("Hỗ trợ kỹ thuật nâng cao");

    await user.click(within(dialog).getByRole("button", { name: "Lưu thay đổi" }));
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(2));
    expect(updateMock).toHaveBeenNthCalledWith(1, GROUP_ID, {
      nameVi: "Hỗ trợ kỹ thuật nâng cao",
      nameEn: "Technical Support",
      version: 2,
    });
    expect(updateMock).toHaveBeenNthCalledWith(2, GROUP_ID, {
      nameVi: "Hỗ trợ kỹ thuật nâng cao",
      nameEn: "Technical Support",
      version: 3,
    });
  });

  it("R1-3: rê chuột nút Gỡ khỏi nhóm chỉ hiện đúng 1 tooltip", async () => {
    const user = userEvent.setup();
    renderDetail(makeDeps());

    const table = await screen.findByRole("table", { name: "Thành viên" });
    const removeBtn = await within(table).findByRole("button", { name: "Gỡ minhanh khỏi nhóm" });

    await user.hover(removeBtn);
    await waitFor(() => {
      const tooltips = screen.getAllByRole("tooltip");
      expect(tooltips).toHaveLength(1);
      expect(tooltips[0]).toHaveTextContent("Gỡ khỏi nhóm");
    });
  });

  it("R1-4: xóa trắng ô tìm kiếm trong MemberPicker rồi gõ ký tự mới không gọi lại từ khóa cũ", async () => {
    const user = userEvent.setup();
    const searchMock = vi.fn<SupportGroupsApiDeps["searchSupportGroupMemberCandidates"]>(
      async (_id, query) => {
        if (!query) return CANDIDATES;
        return CANDIDATES.filter((c) => c.username.includes(query));
      },
    );
    renderDetail(makeDeps({ searchSupportGroupMemberCandidates: searchMock }));

    await user.click(await screen.findByRole("button", { name: "Thêm thành viên" }));
    const searchInput = await screen.findByRole("combobox", { name: "Chọn người để thêm" });

    await user.type(searchInput, "quochung");
    await waitFor(() => {
      expect(searchMock).toHaveBeenCalledWith(GROUP_ID, "quochung", expect.any(AbortSignal));
    });

    await user.clear(searchInput);
    await waitFor(() => {
      expect(searchMock.mock.calls.at(-1)?.[1]).toBe("");
    });

    const callsBeforeTypeA = searchMock.mock.calls.length;
    fireEvent.change(searchInput, { target: { value: "a" } });

    const immediateQueries = searchMock.mock.calls.slice(callsBeforeTypeA).map((call) => call[1]);
    expect(immediateQueries).not.toContain("quochung");

    await waitFor(() => {
      expect(searchMock).toHaveBeenCalledWith(GROUP_ID, "a", expect.any(AbortSignal));
    });
  });

  it("R1-6: khi tải phiên lỗi trên màn chi tiết bấm Thử lại gọi lại loadSession và tải được nhóm", async () => {
    const user = userEvent.setup();
    const loadSession = vi
      .fn<() => Promise<Session>>()
      .mockRejectedValueOnce(new Error("network down"))
      .mockResolvedValueOnce(ADMIN_SESSION);
    const deps = makeDeps();

    renderWithProviders(
      <SessionProvider loadSession={loadSession}>
        <SupportGroupDetailView groupId={GROUP_ID} deps={deps} />
      </SessionProvider>,
    );

    expect(await screen.findByText("Chưa tải được thông tin nhóm")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));

    await waitFor(() => expect(loadSession).toHaveBeenCalledTimes(2));
    expect(await screen.findByRole("heading", { name: "Hỗ trợ kỹ thuật" })).toBeInTheDocument();
  });

  it("R1-8: đóng hộp xác nhận thêm thành viên trả focus về nút Thêm thành viên và nhấn Tab đóng hộp chọn", async () => {
    const user = userEvent.setup();
    renderDetail(makeDeps());

    const addBtn = await screen.findByRole("button", { name: "Thêm thành viên" });
    await user.click(addBtn);
    const searchInput = await screen.findByRole("combobox", { name: "Chọn người để thêm" });
    expect(searchInput).toHaveFocus();

    await user.tab();
    await waitFor(() => {
      expect(screen.queryByRole("combobox", { name: "Chọn người để thêm" })).toBeNull();
    });

    await user.click(addBtn);
    await user.click(await screen.findByRole("option", { name: /Phạm Quốc Hưng/ }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Hủy" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(addBtn).toHaveFocus();
    });
  });

  it("R1-5 & R1-12: hộp chọn MemberPicker căn trái khi nút ở sát mép trái (360px) và đặt tiêu đề tab theo tên nhóm", async () => {
    const user = userEvent.setup();
    renderDetail(makeDeps());

    const addBtn = await screen.findByRole("button", { name: "Thêm thành viên" });
    await waitFor(() => {
      expect(document.title).toBe("Hỗ trợ kỹ thuật · Nhóm hỗ trợ · thi360.vn");
    });

    vi.spyOn(addBtn, "getBoundingClientRect").mockReturnValue({
      left: 32,
      right: 196,
      top: 120,
      bottom: 156,
      width: 164,
      height: 36,
      x: 32,
      y: 120,
      toJSON: () => ({}),
    } as DOMRect);

    await user.click(addBtn);
    const pickerDialog = await screen.findByRole("dialog", { name: "Chọn người để thêm" });
    expect(pickerDialog).toHaveClass("left-0");
    expect(pickerDialog).not.toHaveClass("right-0");
  });

  it("R1-10 (AC-2a): ba thao tác trạng thái trên màn chi tiết (tạm ngưng, mở lại, đặt làm tiếp nhận) xử lý lý do không bắt buộc, chặn 501 ký tự và xử lý 409", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");

    // 1. Tạm ngưng: 501 ký tự báo lỗi tại ô + focus -> khoảng trắng gửi không có khóa reason
    const suspendDeps = makeDeps();
    const first = renderDetail(suspendDeps);
    await user.click(await screen.findByRole("button", { name: "Tạm ngưng nhóm" }));
    const suspendDialog = await screen.findByRole("dialog");
    const suspendTextarea = within(suspendDialog).getByRole("textbox", {
      name: "Lý do (không bắt buộc)",
    });

    fireEvent.change(suspendTextarea, { target: { value: "y".repeat(REASON_MAX_LENGTH + 1) } });
    await user.click(within(suspendDialog).getByRole("button", { name: "Tạm ngưng nhóm" }));
    expect(suspendDeps.suspendSupportGroup).not.toHaveBeenCalled();
    expect(suspendTextarea).toHaveAttribute("aria-invalid", "true");
    expect(suspendTextarea).toHaveFocus();
    expect(within(suspendDialog).getByRole("alert")).toHaveTextContent("Lý do tối đa 500 ký tự.");

    fireEvent.change(suspendTextarea, { target: { value: "   " } });
    await user.click(within(suspendDialog).getByRole("button", { name: "Tạm ngưng nhóm" }));
    await waitFor(() => expect(suspendDeps.suspendSupportGroup).toHaveBeenCalledTimes(1));
    const suspendPayload = vi.mocked(suspendDeps.suspendSupportGroup).mock.calls[0]?.[1];
    expect(suspendPayload).toEqual({ version: 2 });
    expect("reason" in (suspendPayload ?? {})).toBe(false);
    first.unmount();

    // 2. Mở lại: nhập lý do gửi trimmed
    const reopenDeps = makeDeps({
      getSupportGroup: vi.fn(async () => activeGroup({ status: "INACTIVE", version: 5 })),
    });
    const second = renderDetail(reopenDeps);
    await user.click(await screen.findByRole("button", { name: "Mở lại nhóm" }));
    const reopenDialog = await screen.findByRole("dialog");
    await user.type(
      within(reopenDialog).getByRole("textbox", { name: "Lý do (không bắt buộc)" }),
      "  Mở lại phục vụ kỳ thi mới  ",
    );
    await user.click(within(reopenDialog).getByRole("button", { name: "Mở lại nhóm" }));
    await waitFor(() => {
      expect(reopenDeps.reopenSupportGroup).toHaveBeenCalledWith(GROUP_ID, {
        version: 5,
        reason: "Mở lại phục vụ kỳ thi mới",
      });
    });
    second.unmount();

    // 3. Đặt làm tiếp nhận: gửi lý do trimmed và kiểm tra 409 VERSION_CONFLICT + SUPPORT_GROUP_INTAKE_CONFLICT
    let current = activeGroup({ version: 2 });
    const getGroupMock = vi.fn(async () => current);
    const makeIntakeMock = vi
      .fn<SupportGroupsApiDeps["makeIntakeSupportGroup"]>()
      .mockImplementationOnce(async () => {
        current = { ...current, version: 3 };
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      })
      .mockImplementationOnce(async () => {
        throw new SupportGroupsApiError(409, "intake changed", "SUPPORT_GROUP_INTAKE_CONFLICT");
      })
      .mockImplementationOnce(async (_id, input) => ({
        ...current,
        intake: true,
        version: input.version + 1,
      }));

    renderDetail(makeDeps({ getSupportGroup: getGroupMock, makeIntakeSupportGroup: makeIntakeMock }));
    await user.click(await screen.findByRole("button", { name: "Đặt làm nhóm tiếp nhận" }));
    const intakeDialog = await screen.findByRole("dialog");
    await user.type(
      within(intakeDialog).getByRole("textbox", { name: "Lý do (không bắt buộc)" }),
      "  Chuyển tiếp nhận ca sáng  ",
    );

    const confirmIntakeBtn = within(intakeDialog).getByRole("button", {
      name: "Đổi nhóm tiếp nhận",
    });
    await user.click(confirmIntakeBtn);
    expect(await within(intakeDialog).findByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    await waitFor(() => expect(getGroupMock).toHaveBeenCalledTimes(2));

    await user.click(confirmIntakeBtn);
    expect(await within(intakeDialog).findByRole("alert")).toHaveTextContent(
      "Không thể thực hiện vì trạng thái nhóm tiếp nhận vừa thay đổi. Dữ liệu đã được tải lại.",
    );
    await waitFor(() => expect(getGroupMock).toHaveBeenCalledTimes(3));

    await user.click(confirmIntakeBtn);
    await waitFor(() => expect(makeIntakeMock).toHaveBeenCalledTimes(3));
    expect(makeIntakeMock).toHaveBeenNthCalledWith(1, GROUP_ID, {
      version: 2,
      reason: "Chuyển tiếp nhận ca sáng",
    });
    expect(makeIntakeMock).toHaveBeenNthCalledWith(3, GROUP_ID, {
      version: 3,
      reason: "Chuyển tiếp nhận ca sáng",
    });
  });

  it("R2-2: bấm nút Thử lại hoặc vùng danh sách/đệm bên trong MemberPicker không đóng hộp; Escape đóng và trả focus, Tab và bấm ra ngoài vẫn đóng", async () => {
    const user = userEvent.setup();
    const searchMock = vi
      .fn<SupportGroupsApiDeps["searchSupportGroupMemberCandidates"]>()
      .mockRejectedValueOnce(new SupportGroupsApiError(500, "boom"))
      .mockResolvedValue(CANDIDATES);

    renderDetail(makeDeps({ searchSupportGroupMemberCandidates: searchMock }));

    const addBtn = await screen.findByRole("button", { name: "Thêm thành viên" });
    await user.click(addBtn);

    const retryBtn = await screen.findByRole("button", { name: "Thử lại" });
    await user.click(retryBtn);
    await waitFor(() => expect(searchMock).toHaveBeenCalledTimes(2));
    expect(screen.getByRole("dialog", { name: "Chọn người để thêm" })).toBeInTheDocument();
    expect(await screen.findByRole("option", { name: /Phạm Quốc Hưng/ })).toBeInTheDocument();

    const searchInput = screen.getByRole("combobox", { name: "Chọn người để thêm" });
    await user.type(searchInput, "quoc");
    const listbox = screen.getByRole("listbox", { name: "Chọn người để thêm" });
    await user.click(listbox);

    expect(screen.getByRole("dialog", { name: "Chọn người để thêm" })).toBeInTheDocument();
    expect(searchInput).toHaveValue("quoc");

    await user.keyboard("{Escape}");
    await waitFor(() => {
      expect(screen.queryByRole("dialog", { name: "Chọn người để thêm" })).toBeNull();
      expect(addBtn).toHaveFocus();
    });

    await user.click(addBtn);
    expect(await screen.findByRole("dialog", { name: "Chọn người để thêm" })).toBeInTheDocument();
    await user.tab();
    await waitFor(() => {
      expect(screen.queryByRole("dialog", { name: "Chọn người để thêm" })).toBeNull();
    });

    await user.click(addBtn);
    expect(await screen.findByRole("dialog", { name: "Chọn người để thêm" })).toBeInTheDocument();
    await user.click(screen.getByRole("heading", { name: "Hỗ trợ kỹ thuật" }));
    await waitFor(() => {
      expect(screen.queryByRole("dialog", { name: "Chọn người để thêm" })).toBeNull();
    });
  });

  it("R2-3: trên màn chi tiết nút xác nhận thao tác trạng thái giữ đang chạy tới khi refetch 409 xong; refetch lỗi không che câu báo xung đột", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    let current = activeGroup({ version: 2 });
    let resolveRefetch: ((group: SupportGroup) => void) | null = null;
    const getGroupMock = vi
      .fn<() => Promise<SupportGroup>>()
      .mockResolvedValueOnce(current)
      .mockImplementationOnce(
        () =>
          new Promise<SupportGroup>((resolve) => {
            resolveRefetch = resolve;
          }),
      )
      .mockRejectedValueOnce(new SupportGroupsApiError(500, "refetch failed"))
      .mockImplementation(async () => current);

    const suspendMock = vi
      .fn<SupportGroupsApiDeps["suspendSupportGroup"]>()
      .mockImplementationOnce(async () => {
        current = { ...current, version: 3 };
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      })
      .mockImplementationOnce(async () => {
        throw new SupportGroupsApiError(409, "stale again", "VERSION_CONFLICT");
      })
      .mockImplementationOnce(async (_id, input) => ({
        ...current,
        status: "INACTIVE",
        version: input.version + 1,
      }));

    renderDetail(makeDeps({ getSupportGroup: getGroupMock, suspendSupportGroup: suspendMock }));

    await user.click(await screen.findByRole("button", { name: "Tạm ngưng nhóm" }));
    const dialog = await screen.findByRole("dialog");
    const confirmBtn = within(dialog).getByRole("button", { name: "Tạm ngưng nhóm" });

    await user.click(confirmBtn);
    await waitFor(() => expect(getGroupMock).toHaveBeenCalledTimes(2));
    expect(within(dialog).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(confirmBtn).toHaveAttribute("aria-busy", "true");
    expect(confirmBtn).toHaveAttribute("aria-disabled", "true");

    resolveRefetch!(current);
    await waitFor(() => expect(confirmBtn).not.toHaveAttribute("aria-busy"));
    expect(confirmBtn).not.toHaveAttribute("aria-disabled");

    // Lần 2: 409 và refetch lỗi 500 -> vẫn giữ câu báo xung đột và không khóa nút mãi
    await user.click(confirmBtn);
    await waitFor(() => expect(getGroupMock).toHaveBeenCalledTimes(3));
    await waitFor(() => expect(confirmBtn).not.toHaveAttribute("aria-busy"));
    expect(confirmBtn).not.toHaveAttribute("aria-disabled");
    expect(within(dialog).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );

    // Lần 3: gửi thành công với version 3 đã nạp từ lần refetch 1
    await user.click(confirmBtn);
    await waitFor(() => expect(suspendMock).toHaveBeenCalledTimes(3));
    expect(suspendMock).toHaveBeenNthCalledWith(3, GROUP_ID, { version: 3 });
  });

  it("R2-4: MemberPicker đo lại căn lề khi orientationchange hoặc phần tử cha đổi kích thước (ResizeObserver)", async () => {
    const user = userEvent.setup();
    const callbacks: Array<() => void> = [];
    const disconnect = vi.fn();
    const OriginalResizeObserver = globalThis.ResizeObserver;

    class MockResizeObserver {
      constructor(cb: ResizeObserverCallback) {
        callbacks.push(() => cb([], this as unknown as ResizeObserver));
      }
      observe() {}
      unobserve() {}
      disconnect = disconnect;
    }

    globalThis.ResizeObserver = MockResizeObserver as unknown as typeof ResizeObserver;
    try {
      renderDetail(makeDeps());
      const addBtn = await screen.findByRole("button", { name: "Thêm thành viên" });
      let currentRight = 344;
      vi.spyOn(addBtn, "getBoundingClientRect").mockImplementation(
        () =>
          ({
            left: currentRight - 164,
            right: currentRight,
            top: 120,
            bottom: 156,
            width: 164,
            height: 36,
            x: currentRight - 164,
            y: 120,
            toJSON: () => ({}),
          }) as DOMRect,
      );

      await user.click(addBtn);
      const pickerDialog = await screen.findByRole("dialog", { name: "Chọn người để thêm" });
      expect(pickerDialog).toHaveClass("right-0");
      expect(pickerDialog).not.toHaveClass("left-0");

      currentRight = 196;
      for (const cb of callbacks) cb();
      await waitFor(() => {
        expect(pickerDialog).toHaveClass("left-0");
        expect(pickerDialog).not.toHaveClass("right-0");
      });

      currentRight = 344;
      fireEvent(window, new Event("orientationchange"));
      await waitFor(() => {
        expect(pickerDialog).toHaveClass("right-0");
        expect(pickerDialog).not.toHaveClass("left-0");
      });
    } finally {
      globalThis.ResizeObserver = OriginalResizeObserver;
    }
  });

  it("R3-1: trên màn chi tiết listSupportGroupMembers treo mãi không khóa đổi tên nhóm hay tạm ngưng nhóm sau 409", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    let current = activeGroup({ version: 2 });
    const getGroupMock = vi.fn(async () => current);
    const listMembersMock = vi
      .fn<() => Promise<SupportGroupMember[]>>()
      .mockResolvedValueOnce(MEMBERS)
      .mockImplementation(() => new Promise<SupportGroupMember[]>(() => {}));

    const updateMock = vi
      .fn<SupportGroupsApiDeps["updateSupportGroup"]>()
      .mockImplementationOnce(async () => {
        current = { ...current, version: 3 };
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      })
      .mockImplementationOnce(async (_id, body) => ({
        ...current,
        nameVi: body.nameVi,
        nameEn: body.nameEn,
        version: body.version + 1,
      }));

    const suspendMock = vi
      .fn<SupportGroupsApiDeps["suspendSupportGroup"]>()
      .mockImplementationOnce(async () => {
        current = { ...current, version: 4 };
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      })
      .mockImplementationOnce(async (_id, input) => ({
        ...current,
        status: "INACTIVE",
        version: input.version + 1,
      }));

    renderDetail(
      makeDeps({
        getSupportGroup: getGroupMock,
        listSupportGroupMembers: listMembersMock,
        updateSupportGroup: updateMock,
        suspendSupportGroup: suspendMock,
      }),
    );

    // 1. Đổi tên: members treo mãi nhưng getSupportGroup trả v3 -> nút Lưu mở khóa và gửi v3 thành công
    await user.click(await screen.findByRole("button", { name: "Sửa tên" }));
    const renameDialog = await screen.findByRole("dialog");
    const saveBtn = within(renameDialog).getByRole("button", { name: "Lưu thay đổi" });
    await user.click(saveBtn);

    await waitFor(() => expect(getGroupMock).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(saveBtn).not.toHaveAttribute("aria-busy"));
    expect(within(renameDialog).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );

    await user.click(saveBtn);
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(2));
    expect(updateMock).toHaveBeenNthCalledWith(2, GROUP_ID, {
      nameVi: "Hỗ trợ kỹ thuật",
      nameEn: "Technical Support",
      version: 3,
    });
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    // 2. Tạm ngưng: members vẫn đang treo nhưng getSupportGroup trả v4 -> nút Xác nhận mở khóa và gửi v4
    await user.click(screen.getByRole("button", { name: "Tạm ngưng nhóm" }));
    const suspendDialog = await screen.findByRole("dialog");
    const confirmBtn = within(suspendDialog).getByRole("button", { name: "Tạm ngưng nhóm" });
    await user.click(confirmBtn);

    await waitFor(() => expect(confirmBtn).not.toHaveAttribute("aria-busy"));
    expect(within(suspendDialog).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );

    await user.click(confirmBtn);
    await waitFor(() => expect(suspendMock).toHaveBeenCalledTimes(2));
    expect(suspendMock).toHaveBeenNthCalledWith(2, GROUP_ID, { version: 4 });
  });

  it("R3-1: hộp lý do thao tác trạng thái trên màn chi tiết khóa đóng lúc đang ghi; nạp lại detail treo mãi vẫn đóng bằng Hủy/Escape, trả focus và mở lại gửi được", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    let current = activeGroup({ version: 2 });
    let resolveHangingDetail: ((g: SupportGroup) => void) | null = null;
    const getGroupMock = vi
      .fn<() => Promise<SupportGroup>>()
      .mockResolvedValueOnce(current)
      .mockImplementationOnce(
        () =>
          new Promise<SupportGroup>((resolve) => {
            resolveHangingDetail = resolve;
          }),
      )
      .mockImplementation(() => new Promise<SupportGroup>(() => {}));

    let rejectSuspend1: ((err: Error) => void) | null = null;
    const suspendMock = vi
      .fn<SupportGroupsApiDeps["suspendSupportGroup"]>()
      .mockImplementationOnce(
        () =>
          new Promise<SupportGroup>((_resolve, reject) => {
            rejectSuspend1 = reject;
          }),
      )
      .mockRejectedValueOnce(new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT"))
      .mockImplementationOnce(async (_id, input) => ({
        ...current,
        status: "INACTIVE",
        version: input.version + 1,
      }));

    renderDetail(makeDeps({ getSupportGroup: getGroupMock, suspendSupportGroup: suspendMock }));

    const suspendTrigger = await screen.findByRole("button", { name: "Tạm ngưng nhóm" });
    await user.click(suspendTrigger);
    const dialog1 = await screen.findByRole("dialog");
    const confirm1 = within(dialog1).getByRole("button", { name: "Tạm ngưng nhóm" });
    const cancel1 = within(dialog1).getByRole("button", { name: "Hủy" });
    const textarea1 = within(dialog1).getByRole("textbox", { name: "Lý do (không bắt buộc)" });

    // Đang ghi: khóa đóng
    await user.click(confirm1);
    await waitFor(() => expect(suspendMock).toHaveBeenCalledTimes(1));
    expect(textarea1).toBeDisabled();
    expect(cancel1).toBeDisabled();
    await user.keyboard("{Escape}");
    await user.click(within(dialog1).getByRole("button", { name: "Đóng" }));
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    // 409 + getSupportGroup treo mãi -> đóng bằng Hủy + trả focus
    rejectSuspend1!(new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT"));
    await waitFor(() => expect(getGroupMock).toHaveBeenCalledTimes(2));
    expect(within(dialog1).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(confirm1).toHaveAttribute("aria-busy", "true");
    expect(textarea1).toBeEnabled();
    expect(cancel1).toBeEnabled();

    await user.click(cancel1);
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(suspendTrigger).toHaveFocus();
    });

    // Mở lại lúc detail cũ vẫn treo -> đóng bằng Escape -> mở lại gửi thành công (kể cả khi detail cũ về muộn)
    await user.click(suspendTrigger);
    const dialog2 = await screen.findByRole("dialog");
    const confirm2 = within(dialog2).getByRole("button", { name: "Tạm ngưng nhóm" });
    expect(within(dialog2).queryByRole("alert")).toBeNull();
    expect(confirm2).not.toHaveAttribute("aria-busy");

    current = { ...current, version: 3 };
    resolveHangingDetail!(current);
    await user.click(confirm2);
    await waitFor(() => expect(suspendMock).toHaveBeenCalledTimes(2));
    expect(confirm2).toHaveAttribute("aria-busy", "true");

    await user.keyboard("{Escape}");
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(suspendTrigger).toHaveFocus();
    });

    await user.click(suspendTrigger);
    const dialog3 = await screen.findByRole("dialog");
    const confirm3 = within(dialog3).getByRole("button", { name: "Tạm ngưng nhóm" });
    expect(confirm3).not.toHaveAttribute("aria-busy");
    await user.click(confirm3);
    await waitFor(() => expect(suspendMock).toHaveBeenCalledTimes(3));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });

  it("R3-1: thêm/gỡ thành viên khóa đóng khi đang ghi; nạp lại 409 treo mãi vẫn đóng bằng Hủy/Escape rồi mở lại gửi được; OPS_SCOPE_TARGET_INACTIVE không bị detail/members treo khóa", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");

    let resolveHangingDetail: ((g: SupportGroup) => void) | null = null;
    const getGroupMock = vi
      .fn<() => Promise<SupportGroup>>()
      .mockResolvedValueOnce(activeGroup())
      .mockImplementationOnce(
        () =>
          new Promise<SupportGroup>((resolve) => {
            resolveHangingDetail = resolve;
          }),
      )
      .mockImplementation(() => new Promise<SupportGroup>(() => {}));

    const listMembersMock = vi
      .fn<() => Promise<SupportGroupMember[]>>()
      .mockResolvedValueOnce(MEMBERS)
      .mockImplementation(() => new Promise<SupportGroupMember[]>(() => {}));

    let rejectAdd1: ((err: Error) => void) | null = null;
    const addMemberMock = vi
      .fn<SupportGroupsApiDeps["addSupportGroupMember"]>()
      .mockImplementationOnce(
        () =>
          new Promise<{ changed: boolean }>((_resolve, reject) => {
            rejectAdd1 = reject;
          }),
      )
      .mockRejectedValueOnce(new SupportGroupsApiError(409, "inactive", "SUPPORT_GROUP_INACTIVE"))
      .mockRejectedValueOnce(
        new SupportGroupsApiError(409, "target inactive", "OPS_SCOPE_TARGET_INACTIVE"),
      );

    const removeMemberMock = vi.fn<SupportGroupsApiDeps["removeSupportGroupMember"]>(async () => ({
      changed: true,
    }));

    renderDetail(
      makeDeps({
        getSupportGroup: getGroupMock,
        listSupportGroupMembers: listMembersMock,
        addSupportGroupMember: addMemberMock,
        removeSupportGroupMember: removeMemberMock,
      }),
    );

    const addBtn = await screen.findByRole("button", { name: "Thêm thành viên" });
    await user.click(addBtn);
    await user.click(await screen.findByRole("option", { name: /Phạm Quốc Hưng/ }));
    const dialog1 = await screen.findByRole("dialog");
    const textarea1 = within(dialog1).getByRole("textbox", { name: /Lý do/ });
    const confirm1 = within(dialog1).getByRole("button", { name: "Thêm vào nhóm" });
    const cancel1 = within(dialog1).getByRole("button", { name: "Hủy" });

    // Đang ghi: khóa đóng
    await user.type(textarea1, "Bổ sung ca");
    await user.click(confirm1);
    await waitFor(() => expect(addMemberMock).toHaveBeenCalledTimes(1));
    expect(textarea1).toBeDisabled();
    expect(cancel1).toBeDisabled();
    await user.keyboard("{Escape}");
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    // 409 SUPPORT_GROUP_INACTIVE + detail treo mãi -> đóng bằng Hủy + trả focus về Thêm thành viên
    rejectAdd1!(new SupportGroupsApiError(409, "inactive", "SUPPORT_GROUP_INACTIVE"));
    await waitFor(() => expect(getGroupMock).toHaveBeenCalledTimes(2));
    expect(within(dialog1).getByRole("alert")).toHaveTextContent(
      "Nhóm này vừa bị tạm ngưng nên không thêm được thành viên. Danh sách đã được cập nhật.",
    );
    expect(confirm1).toHaveAttribute("aria-busy", "true");
    expect(textarea1).toBeEnabled();
    expect(cancel1).toBeEnabled();

    await user.click(cancel1);
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(addBtn).toHaveFocus();
    });

    // Mở lại sau khi đóng lúc refetch treo -> đóng bằng Escape khi refetch treo lần 2 -> trả focus
    await user.click(addBtn);
    await user.click(await screen.findByRole("option", { name: /Lê Thu Hà/ }));
    const dialog2 = await screen.findByRole("dialog");
    const confirm2 = within(dialog2).getByRole("button", { name: "Thêm vào nhóm" });
    expect(within(dialog2).queryByRole("alert")).toBeNull();
    expect(confirm2).not.toHaveAttribute("aria-busy");

    resolveHangingDetail!(activeGroup());
    await user.type(within(dialog2).getByRole("textbox", { name: /Lý do/ }), "Bổ sung ca tối");
    await user.click(confirm2);
    await waitFor(() => expect(addMemberMock).toHaveBeenCalledTimes(2));
    expect(confirm2).toHaveAttribute("aria-busy", "true");

    await user.keyboard("{Escape}");
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(addBtn).toHaveFocus();
    });

    // OPS_SCOPE_TARGET_INACTIVE khi cả detail lẫn members đang treo -> không bị khóa nút xác nhận
    await user.click(addBtn);
    await user.click(await screen.findByRole("option", { name: /Lê Thu Hà/ }));
    const dialog3 = await screen.findByRole("dialog");
    const confirm3 = within(dialog3).getByRole("button", { name: "Thêm vào nhóm" });
    await user.type(within(dialog3).getByRole("textbox", { name: /Lý do/ }), "Thử thêm lần 3");
    await user.click(confirm3);
    await waitFor(() => expect(addMemberMock).toHaveBeenCalledTimes(3));
    expect(within(dialog3).getByRole("alert")).toHaveTextContent(
      "Tài khoản này vừa ngừng hoạt động nên không thể thêm vào nhóm. Danh sách lựa chọn đã được cập nhật.",
    );
    await waitFor(() => expect(confirm3).not.toHaveAttribute("aria-busy"));
    await user.click(within(dialog3).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    // Mở hộp gỡ thành viên -> sạch, nút không bận, gửi thành công
    const table = screen.getByRole("table", { name: "Thành viên" });
    await user.click(within(table).getByRole("button", { name: "Gỡ minhanh khỏi nhóm" }));
    const removeDialog = await screen.findByRole("dialog");
    const removeConfirm = within(removeDialog).getByRole("button", { name: "Gỡ khỏi nhóm" });
    expect(within(removeDialog).queryByRole("alert")).toBeNull();
    expect(removeConfirm).not.toHaveAttribute("aria-busy");
    await user.type(within(removeDialog).getByRole("textbox", { name: /Lý do/ }), "Điều chuyển ca");
    await user.click(removeConfirm);
    await waitFor(() => expect(removeMemberMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });
});
