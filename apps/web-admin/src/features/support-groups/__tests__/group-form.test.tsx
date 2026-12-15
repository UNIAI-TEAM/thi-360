import { notify } from "@thi360/ui";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import {
  SupportGroupsApiError,
  type SupportGroup,
  type SupportGroupsApiDeps,
} from "../api";
import { GroupFormDialog } from "../group-form-dialog";
import { SupportGroupsListView } from "../group-list";

const ADMIN_SESSION: Session = {
  id: "admin-1",
  username: "admin",
  fullName: "Quản trị nền tảng",
  realm: "MASTER",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: ["SUPPORT.MANAGE"],
};

function makeGroup(overrides: Partial<SupportGroup> = {}): SupportGroup {
  return {
    id: "grp-1",
    nameVi: "Hỗ trợ kỹ thuật",
    nameEn: "Technical Support",
    status: "ACTIVE",
    intake: false,
    activeMemberCount: 3,
    version: 2,
    canManageMembers: true,
    ...overrides,
  };
}

function makeDeps(overrides: Partial<SupportGroupsApiDeps> = {}): SupportGroupsApiDeps {
  return {
    listSupportGroups: vi.fn(async () => [makeGroup()]),
    getSupportGroup: vi.fn(async () => makeGroup()),
    createSupportGroup: vi.fn(async (body) =>
      makeGroup({ id: "grp-new", nameVi: body.nameVi, nameEn: body.nameEn, version: 1 }),
    ),
    updateSupportGroup: vi.fn(async (_id, body) =>
      makeGroup({ nameVi: body.nameVi, nameEn: body.nameEn, version: body.version + 1 }),
    ),
    suspendSupportGroup: vi.fn(async () => makeGroup({ status: "INACTIVE" })),
    reopenSupportGroup: vi.fn(async () => makeGroup({ status: "ACTIVE" })),
    makeIntakeSupportGroup: vi.fn(async () => makeGroup({ intake: true })),
    listSupportGroupMembers: vi.fn(async () => []),
    searchSupportGroupMemberCandidates: vi.fn(async () => []),
    addSupportGroupMember: vi.fn(async () => ({ changed: true })),
    removeSupportGroupMember: vi.fn(async () => ({ changed: true })),
    ...overrides,
  };
}

describe("GroupFormDialog (AC-1)", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("tạo nhóm mới với đủ tên tiếng Việt và tiếng Anh, cắt khoảng trắng và báo thành công", async () => {
    const user = userEvent.setup();
    const successSpy = vi.spyOn(notify, "success").mockImplementation(() => "");
    const deps = makeDeps();
    const onSaved = vi.fn();
    const onOpenChange = vi.fn();

    renderWithProviders(
      <GroupFormDialog
        open
        onOpenChange={onOpenChange}
        editingGroup={null}
        deps={deps}
        onSaved={onSaved}
        onVersionConflict={vi.fn()}
      />,
    );

    await user.type(screen.getByRole("textbox", { name: /Tên tiếng Việt/ }), "  Hỗ trợ học phí  ");
    await user.type(screen.getByRole("textbox", { name: /Tên tiếng Anh/ }), "  Billing Support  ");
    await user.click(screen.getByRole("button", { name: "Thêm nhóm" }));

    await waitFor(() => {
      expect(deps.createSupportGroup).toHaveBeenCalledWith({
        nameVi: "Hỗ trợ học phí",
        nameEn: "Billing Support",
      });
    });
    expect(onSaved).toHaveBeenCalledTimes(1);
    expect(onOpenChange).toHaveBeenCalledWith(false);
    expect(successSpy).toHaveBeenCalledWith("Đã thêm nhóm “Hỗ trợ học phí”.");
  });

  it("chặn gửi khi bỏ trống hoặc vượt quá 80 ký tự và báo lỗi ngay tại từng ô", async () => {
    const user = userEvent.setup();
    const deps = makeDeps();

    renderWithProviders(
      <GroupFormDialog
        open
        onOpenChange={vi.fn()}
        editingGroup={null}
        deps={deps}
        onSaved={vi.fn()}
        onVersionConflict={vi.fn()}
      />,
    );

    await user.click(screen.getByRole("button", { name: "Thêm nhóm" }));
    expect(await screen.findAllByText("Vui lòng nhập tên nhóm.")).toHaveLength(2);
    expect(deps.createSupportGroup).not.toHaveBeenCalled();

    const nameVi = screen.getByRole("textbox", { name: /Tên tiếng Việt/ });
    const nameEn = screen.getByRole("textbox", { name: /Tên tiếng Anh/ });
    fireEvent.change(nameVi, { target: { value: "a".repeat(81) } });
    fireEvent.change(nameEn, { target: { value: "Valid name" } });
    await user.click(screen.getByRole("button", { name: "Thêm nhóm" }));

    expect(await screen.findByText("Tên nhóm tối đa 80 ký tự.")).toBeInTheDocument();
    expect(deps.createSupportGroup).not.toHaveBeenCalled();
  });

  it("409 SUPPORT_GROUP_NAME_TAKEN báo lỗi trùng tên ngay tại ô tương ứng", async () => {
    const user = userEvent.setup();
    const deps = makeDeps({
      createSupportGroup: vi.fn(async () => {
        throw new SupportGroupsApiError(409, "duplicate", "SUPPORT_GROUP_NAME_TAKEN", [
          { field: "nameVi", code: "DUPLICATE", message: "duplicate" },
        ]);
      }),
    });

    renderWithProviders(
      <GroupFormDialog
        open
        onOpenChange={vi.fn()}
        editingGroup={null}
        deps={deps}
        onSaved={vi.fn()}
        onVersionConflict={vi.fn()}
      />,
    );

    await user.type(screen.getByRole("textbox", { name: /Tên tiếng Việt/ }), "Tiếp nhận chung");
    await user.type(screen.getByRole("textbox", { name: /Tên tiếng Anh/ }), "General Intake");
    await user.click(screen.getByRole("button", { name: "Thêm nhóm" }));

    const nameViInput = screen.getByRole("textbox", { name: /Tên tiếng Việt/ });
    expect(
      await screen.findByText("Tên này đã được nhóm khác dùng. Vui lòng chọn tên khác."),
    ).toBeInTheDocument();
    expect(nameViInput).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("textbox", { name: /Tên tiếng Anh/ })).not.toHaveAttribute(
      "aria-invalid",
    );
  });

  it("đổi tên nhóm gặp 409 VERSION_CONFLICT báo xung đột trong hộp thoại và kích hoạt tải lại", async () => {
    const user = userEvent.setup();
    const onVersionConflict = vi.fn();
    const deps = makeDeps({
      updateSupportGroup: vi.fn(async () => {
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      }),
    });

    renderWithProviders(
      <GroupFormDialog
        open
        onOpenChange={vi.fn()}
        editingGroup={makeGroup({ id: "grp-1", version: 4 })}
        deps={deps}
        onSaved={vi.fn()}
        onVersionConflict={onVersionConflict}
      />,
    );

    const nameVi = screen.getByRole("textbox", { name: /Tên tiếng Việt/ });
    await user.clear(nameVi);
    await user.type(nameVi, "Hỗ trợ kỹ thuật mới");
    await user.click(screen.getByRole("button", { name: "Lưu thay đổi" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(onVersionConflict).toHaveBeenCalledTimes(1);
    expect(deps.updateSupportGroup).toHaveBeenCalledWith("grp-1", {
      nameVi: "Hỗ trợ kỹ thuật mới",
      nameEn: "Technical Support",
      version: 4,
    });
  });

  it("đổi ngôn ngữ sang tiếng Anh hiển thị tên tiếng Anh làm tên chính trong danh sách", async () => {
    const deps = makeDeps({
      listSupportGroups: vi.fn(async () => [
        makeGroup({
          id: "grp-1",
          nameVi: "Tiếp nhận chung",
          nameEn: "General Intake",
          intake: true,
        }),
      ]),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => ADMIN_SESSION}>
        <SupportGroupsListView deps={deps} />
      </SessionProvider>,
      { locale: "en", messages: enMessages },
    );

    const table = await screen.findByRole("table", { name: "Support teams" });
    const link = await within(table).findByRole("link", { name: "General Intake" });
    expect(link).toBeInTheDocument();
    expect(within(table).getByText("Tiếp nhận chung")).toBeInTheDocument();
    expect(within(table).getByText("Intake team")).toBeInTheDocument();
  });

  it("R1-7: rời ô trống báo lỗi ngay tại ô (onTouched) và lỗi trường từ máy chủ 409/400 đưa focus về ô đầu tiên bị lỗi", async () => {
    const user = userEvent.setup();
    const deps = makeDeps({
      createSupportGroup: vi
        .fn<SupportGroupsApiDeps["createSupportGroup"]>()
        .mockRejectedValueOnce(
          new SupportGroupsApiError(409, "duplicate", "SUPPORT_GROUP_NAME_TAKEN", [
            { field: "nameVi", code: "DUPLICATE", message: "duplicate" },
          ]),
        )
        .mockRejectedValueOnce(
          new SupportGroupsApiError(400, "invalid", "VALIDATION_FAILED", [
            { field: "nameEn", code: "SIZE", message: "too long" },
          ]),
        ),
    });

    renderWithProviders(
      <GroupFormDialog
        open
        onOpenChange={vi.fn()}
        editingGroup={null}
        deps={deps}
        onSaved={vi.fn()}
        onVersionConflict={vi.fn()}
      />,
    );

    const nameVi = screen.getByRole("textbox", { name: /Tên tiếng Việt/ });
    const nameEn = screen.getByRole("textbox", { name: /Tên tiếng Anh/ });

    await user.click(nameVi);
    await user.tab();
    expect(await screen.findByText("Vui lòng nhập tên nhóm.")).toBeInTheDocument();

    await user.type(nameVi, "Tiếp nhận chung");
    await user.type(nameEn, "General Intake");
    await user.click(screen.getByRole("button", { name: "Thêm nhóm" }));

    expect(
      await screen.findByText("Tên này đã được nhóm khác dùng. Vui lòng chọn tên khác."),
    ).toBeInTheDocument();
    await waitFor(() => expect(nameVi).toHaveFocus());

    await user.click(screen.getByRole("button", { name: "Thêm nhóm" }));
    expect(await screen.findByText("Tên nhóm tối đa 80 ký tự.")).toBeInTheDocument();
    await waitFor(() => expect(nameEn).toHaveFocus());
  });

  it("R2-3: onVersionConflict trả về promise bị reject không che câu báo xung đột và không khóa nút Lưu thay đổi mãi", async () => {
    const user = userEvent.setup();
    let rejectRefetch: ((err: Error) => void) | null = null;
    const onVersionConflict = vi.fn(
      () =>
        new Promise<void>((_resolve, reject) => {
          rejectRefetch = reject;
        }),
    );
    const deps = makeDeps({
      updateSupportGroup: vi.fn(async () => {
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      }),
    });

    renderWithProviders(
      <GroupFormDialog
        open
        onOpenChange={vi.fn()}
        editingGroup={makeGroup({ id: "grp-1", version: 4 })}
        deps={deps}
        onSaved={vi.fn()}
        onVersionConflict={onVersionConflict}
      />,
    );

    const saveBtn = screen.getByRole("button", { name: "Lưu thay đổi" });
    await user.click(saveBtn);

    await waitFor(() => expect(onVersionConflict).toHaveBeenCalledTimes(1));
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(saveBtn).toHaveAttribute("aria-busy", "true");
    expect(saveBtn).toHaveAttribute("aria-disabled", "true");

    rejectRefetch!(new Error("refetch network error"));
    await waitFor(() => expect(saveBtn).not.toHaveAttribute("aria-busy"));
    expect(saveBtn).not.toHaveAttribute("aria-disabled");
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
  });

  it("R2-5: không giữ pendingFocusRef cũ từ lỗi trường 409 khi lần gửi tiếp theo gặp lỗi chung 500 có độ trễ", async () => {
    const user = userEvent.setup();
    const createMock = vi
      .fn<SupportGroupsApiDeps["createSupportGroup"]>()
      .mockRejectedValueOnce(
        new SupportGroupsApiError(409, "duplicate", "SUPPORT_GROUP_NAME_TAKEN", [
          { field: "nameVi", code: "DUPLICATE", message: "duplicate" },
        ]),
      )
      .mockImplementationOnce(
        () =>
          new Promise((_, reject) => {
            setTimeout(() => reject(new SupportGroupsApiError(500, "boom")), 25);
          }),
      );

    renderWithProviders(
      <GroupFormDialog
        open
        onOpenChange={vi.fn()}
        editingGroup={null}
        deps={makeDeps({ createSupportGroup: createMock })}
        onSaved={vi.fn()}
        onVersionConflict={vi.fn()}
      />,
    );

    const nameVi = screen.getByRole("textbox", { name: /Tên tiếng Việt/ });
    const nameEn = screen.getByRole("textbox", { name: /Tên tiếng Anh/ });
    const submitBtn = screen.getByRole("button", { name: "Thêm nhóm" });

    await user.type(nameVi, "Trùng tên");
    await user.type(nameEn, "Duplicate");
    await user.click(submitBtn);

    expect(
      await screen.findByText("Tên này đã được nhóm khác dùng. Vui lòng chọn tên khác."),
    ).toBeInTheDocument();

    await user.clear(nameVi);
    await user.type(nameVi, "Tên hợp lệ");
    await user.click(submitBtn);

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Chưa thể hoàn tất thao tác. Vui lòng thử lại.",
    );
    expect(nameVi).not.toHaveFocus();
  });

  it("R3-1: đang ghi khóa đóng hộp; nạp lại sau 409 treo mãi vẫn mở ô nhập/Hủy/Escape/×, trả focus và mở lại gửi được", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");

    let rejectMutation1: ((err: Error) => void) | null = null;
    let resolveRefetch1: (() => void) | null = null;
    const updateMock = vi
      .fn<SupportGroupsApiDeps["updateSupportGroup"]>()
      .mockImplementationOnce(
        () =>
          new Promise<SupportGroup>((_resolve, reject) => {
            rejectMutation1 = reject;
          }),
      )
      .mockRejectedValueOnce(new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT"))
      .mockImplementationOnce(async (_id, body) =>
        makeGroup({ nameVi: body.nameVi, nameEn: body.nameEn, version: body.version + 1 }),
      );

    const onVersionConflict = vi
      .fn<() => Promise<void>>()
      .mockImplementationOnce(
        () =>
          new Promise<void>((resolve) => {
            resolveRefetch1 = resolve;
          }),
      )
      .mockImplementationOnce(() => new Promise<void>(() => {}));

    const deps = makeDeps({ updateSupportGroup: updateMock });
    const group = makeGroup({ id: "grp-1", version: 4 });

    function Harness() {
      const [open, setOpen] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setOpen(true)}>
            Mở hộp sửa
          </button>
          <GroupFormDialog
            open={open}
            onOpenChange={setOpen}
            editingGroup={group}
            deps={deps}
            onSaved={vi.fn()}
            onVersionConflict={onVersionConflict}
          />
        </>
      );
    }

    renderWithProviders(<Harness />);
    const trigger = screen.getByRole("button", { name: "Mở hộp sửa" });

    await user.click(trigger);
    const dialog1 = await screen.findByRole("dialog");
    const saveBtn1 = within(dialog1).getByRole("button", { name: "Lưu thay đổi" });
    const cancelBtn1 = within(dialog1).getByRole("button", { name: "Hủy" });
    const nameVi1 = within(dialog1).getByRole("textbox", { name: /Tên tiếng Việt/ });

    // 1. Đang ghi: khóa ô nhập, Hủy, ×, Escape
    await user.click(saveBtn1);
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(1));
    expect(saveBtn1).toHaveAttribute("aria-busy", "true");
    expect(nameVi1).toBeDisabled();
    expect(cancelBtn1).toBeDisabled();
    await user.keyboard("{Escape}");
    await user.click(within(dialog1).getByRole("button", { name: "Đóng" }));
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    // 2. 409 + refetch treo mãi: chỉ nút Lưu bận; ô nhập, Hủy mở lại và đóng bằng Hủy trả focus
    rejectMutation1!(new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT"));
    await waitFor(() => expect(onVersionConflict).toHaveBeenCalledTimes(1));
    expect(within(dialog1).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(saveBtn1).toHaveAttribute("aria-busy", "true");
    expect(saveBtn1).toHaveAttribute("aria-disabled", "true");
    expect(nameVi1).toBeEnabled();
    expect(cancelBtn1).toBeEnabled();

    await user.type(nameVi1, " bản nháp");
    expect(nameVi1).toHaveValue("Hỗ trợ kỹ thuật bản nháp");

    await user.click(cancelBtn1);
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(trigger).toHaveFocus();
    });

    // 3. Mở lại sau khi đóng lúc nạp lại treo: sạch lỗi, nút không bận; refetch cũ về muộn bị bỏ qua
    await user.click(trigger);
    const dialog2 = await screen.findByRole("dialog");
    const saveBtn2 = within(dialog2).getByRole("button", { name: "Lưu thay đổi" });
    expect(within(dialog2).queryByRole("alert")).toBeNull();
    expect(saveBtn2).not.toHaveAttribute("aria-busy");
    expect(saveBtn2).not.toHaveAttribute("aria-disabled");

    resolveRefetch1!();
    await user.click(saveBtn2);
    await waitFor(() => expect(onVersionConflict).toHaveBeenCalledTimes(2));
    expect(saveBtn2).toHaveAttribute("aria-busy", "true");

    // 4. Đóng bằng Escape khi refetch treo -> trả focus -> mở lại và lưu thành công
    await user.keyboard("{Escape}");
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(trigger).toHaveFocus();
    });

    await user.click(trigger);
    const dialog3 = await screen.findByRole("dialog");
    const saveBtn3 = within(dialog3).getByRole("button", { name: "Lưu thay đổi" });
    expect(saveBtn3).not.toHaveAttribute("aria-busy");
    await user.click(saveBtn3);
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(3));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });
});
