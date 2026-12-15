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
  type SupportGroupsApiDeps,
} from "../api";
import { SupportGroupsListView } from "../group-list";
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

function sampleGroups(): SupportGroup[] {
  return [
    {
      id: "11111111-1111-4111-8111-111111111111",
      nameVi: "Tiếp nhận chung",
      nameEn: "General Intake",
      status: "ACTIVE",
      intake: true,
      activeMemberCount: 4,
      version: 3,
      canManageMembers: true,
    },
    {
      id: "22222222-2222-4222-8222-222222222222",
      nameVi: "Hỗ trợ kỹ thuật",
      nameEn: "Technical Support",
      status: "ACTIVE",
      intake: false,
      activeMemberCount: 5,
      version: 2,
      canManageMembers: true,
    },
    {
      id: "33333333-3333-4333-8333-333333333333",
      nameVi: "Tuyển sinh mùa thu 2025",
      nameEn: "Fall 2025 Admissions",
      status: "INACTIVE",
      intake: false,
      activeMemberCount: 0,
      version: 5,
      canManageMembers: true,
    },
  ];
}

function makeDeps(overrides: Partial<SupportGroupsApiDeps> = {}): SupportGroupsApiDeps {
  const initial = sampleGroups();
  return {
    listSupportGroups: vi.fn(async () => initial),
    getSupportGroup: vi.fn(async (id) => initial.find((g) => g.id === id) ?? initial[0]!),
    createSupportGroup: vi.fn<SupportGroupsApiDeps["createSupportGroup"]>(async (body) => ({
      id: "44444444-4444-4444-8444-444444444444",
      nameVi: body.nameVi,
      nameEn: body.nameEn,
      status: "ACTIVE",
      intake: false,
      activeMemberCount: 0,
      version: 1,
      canManageMembers: true,
    })),
    updateSupportGroup: vi.fn<SupportGroupsApiDeps["updateSupportGroup"]>(async (id, body) => ({
      ...(initial.find((g) => g.id === id) ?? initial[0]!),
      nameVi: body.nameVi,
      nameEn: body.nameEn,
      version: body.version + 1,
    })),
    suspendSupportGroup: vi.fn<SupportGroupsApiDeps["suspendSupportGroup"]>(async (id, input) => ({
      ...(initial.find((g) => g.id === id) ?? initial[1]!),
      status: "INACTIVE",
      version: input.version + 1,
    })),
    reopenSupportGroup: vi.fn<SupportGroupsApiDeps["reopenSupportGroup"]>(async (id, input) => ({
      ...(initial.find((g) => g.id === id) ?? initial[2]!),
      status: "ACTIVE",
      version: input.version + 1,
    })),
    makeIntakeSupportGroup: vi.fn<SupportGroupsApiDeps["makeIntakeSupportGroup"]>(
      async (id, input) => ({
        ...(initial.find((g) => g.id === id) ?? initial[1]!),
        intake: true,
        version: input.version + 1,
      }),
    ),
    listSupportGroupMembers: vi.fn(async () => []),
    searchSupportGroupMemberCandidates: vi.fn(async () => []),
    addSupportGroupMember: vi.fn(async () => ({ changed: true })),
    removeSupportGroupMember: vi.fn(async () => ({ changed: true })),
    ...overrides,
  };
}

function renderList(deps: SupportGroupsApiDeps) {
  return renderWithProviders(
    <SessionProvider loadSession={async () => ADMIN_SESSION}>
      <SupportGroupsListView deps={deps} />
    </SessionProvider>,
  );
}

async function openRowMenu(user: ReturnType<typeof userEvent.setup>, groupName: string) {
  const table = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
  const trigger = await within(table).findByRole("button", {
    name: `Thao tác khác với nhóm ${groupName}`,
  });
  await user.click(trigger);
}

describe("SupportGroupsListView (AC-2 & AC-2a)", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("hiện đủ 4 trạng thái: đang tải (ẩn số đếm lọc), lỗi + thử lại, lọc rỗng + xóa bộ lọc, và dữ liệu", async () => {
    const user = userEvent.setup();
    let resolveFirst: ((groups: SupportGroup[]) => void) | null = null;
    const listMock = vi.fn<() => Promise<SupportGroup[]>>().mockImplementationOnce(
      () =>
        new Promise<SupportGroup[]>((resolve) => {
          resolveFirst = resolve;
        }),
    );

    const first = renderList(makeDeps({ listSupportGroups: listMock }));

    // Đang tải: tab lọc không hiện số đếm "0" giả
    await waitFor(() => expect(listMock).toHaveBeenCalledTimes(1));
    const filterGroup = screen.getByRole("group", { name: "Trạng thái nhóm" });
    expect(filterGroup).toHaveTextContent("Tất cả");
    expect(filterGroup).not.toHaveTextContent("0");

    // Giải phóng lượt đầu -> dữ liệu
    resolveFirst!(sampleGroups());
    const table = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
    expect(await within(table).findByRole("link", { name: "Tiếp nhận chung" })).toBeInTheDocument();
    expect(within(table).getAllByText("Nhóm tiếp nhận")).toHaveLength(1);
    expect(within(table).getByText("Chưa có ai đang hoạt động")).toBeInTheDocument();
    expect(filterGroup).toHaveTextContent("3");

    // Tìm theo tên tiếng Anh và thử lọc rỗng -> Xóa bộ lọc
    const search = screen.getByRole("searchbox", { name: "Tìm kiếm" });
    await user.type(search, "Technical");
    expect(within(table).getByRole("link", { name: "Hỗ trợ kỹ thuật" })).toBeInTheDocument();
    expect(within(table).queryByRole("link", { name: "Tiếp nhận chung" })).toBeNull();

    await user.clear(search);
    await user.type(search, "khong-ton-tai");
    expect(await within(table).findByText("Không tìm thấy nhóm nào")).toBeInTheDocument();
    await user.click(within(table).getByRole("button", { name: "Xóa bộ lọc" }));
    expect(within(table).getByRole("link", { name: "Tiếp nhận chung" })).toBeInTheDocument();
    first.unmount();

    // Trạng thái lỗi + Thử lại
    const failingList = vi
      .fn<() => Promise<SupportGroup[]>>()
      .mockRejectedValueOnce(new SupportGroupsApiError(500, "boom"))
      .mockResolvedValueOnce(sampleGroups());
    renderList(makeDeps({ listSupportGroups: failingList }));
    const errTable = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
    expect(await within(errTable).findByText("Chưa tải được danh sách nhóm")).toBeInTheDocument();
    await user.click(within(errTable).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(failingList).toHaveBeenCalledTimes(2));
  });

  it("không mời tạm ngưng ở nhóm tiếp nhận và không mời đặt làm tiếp nhận ở nhóm đã tạm ngưng", async () => {
    const user = userEvent.setup();
    renderList(makeDeps());

    // Nhóm tiếp nhận: cả hai mục trong menu đều bị vô hiệu hóa và hiện câu giải thích rõ ràng (không dựa vào title)
    await openRowMenu(user, "Tiếp nhận chung");
    const makeIntakeItem = await screen.findByRole("menuitem", { name: "Đặt làm nhóm tiếp nhận" });
    const suspendItem = screen.getByRole("menuitem", { name: "Tạm ngưng nhóm" });
    expect(makeIntakeItem).toHaveAttribute("aria-disabled", "true");
    expect(suspendItem).toHaveAttribute("aria-disabled", "true");
    expect(suspendItem).not.toHaveAttribute("title");
    expect(
      screen.getByText("Cần chọn nhóm tiếp nhận khác trước khi tạm ngưng nhóm này."),
    ).toBeInTheDocument();
    await user.keyboard("{Escape}");

    // Nhóm đã tạm ngưng: chỉ mời Mở lại, không có Đặt làm nhóm tiếp nhận
    await openRowMenu(user, "Tuyển sinh mùa thu 2025");
    expect(await screen.findByRole("menuitem", { name: "Mở lại nhóm" })).toBeEnabled();
    expect(screen.queryByRole("menuitem", { name: "Đặt làm nhóm tiếp nhận" })).toBeNull();
  });

  it("đặt làm nhóm tiếp nhận đổi nhãn chỉ còn một nhóm; gặp 409 báo lỗi trong hộp và tải lại", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    let groups = sampleGroups();
    const listMock = vi.fn(async () => groups);
    const makeIntakeMock = vi.fn(async (id: string, input: { version: number; reason?: string }) => {
      groups = groups.map((g) => ({
        ...g,
        intake: g.id === id,
        version: g.id === id ? input.version + 1 : g.version,
      }));
      return groups.find((g) => g.id === id)!;
    });

    const first = renderList(
      makeDeps({ listSupportGroups: listMock, makeIntakeSupportGroup: makeIntakeMock }),
    );

    await openRowMenu(user, "Hỗ trợ kỹ thuật");
    await user.click(await screen.findByRole("menuitem", { name: "Đặt làm nhóm tiếp nhận" }));

    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent(/Tiếp nhận chung/);
    await user.click(within(dialog).getByRole("button", { name: "Đổi nhóm tiếp nhận" }));

    await waitFor(() => {
      expect(makeIntakeMock).toHaveBeenCalledWith("22222222-2222-4222-8222-222222222222", {
        version: 2,
      });
    });

    const table = screen.getByRole("table", { name: "Nhóm hỗ trợ" });
    await waitFor(() => {
      expect(within(table).getAllByText("Nhóm tiếp nhận")).toHaveLength(1);
      const techRow = within(table).getByRole("link", { name: "Hỗ trợ kỹ thuật" }).closest("tr")!;
      expect(within(techRow).getByText("Nhóm tiếp nhận")).toBeInTheDocument();
    });
    first.unmount();

    // Trường hợp 409 khi chuyển nhóm tiếp nhận -> giữ hộp mở, báo lỗi, và tải lại danh sách
    const conflictDeps = makeDeps({
      makeIntakeSupportGroup: vi.fn(async () => {
        throw new SupportGroupsApiError(409, "conflict", "SUPPORT_GROUP_INTAKE_CONFLICT");
      }),
    });
    renderList(conflictDeps);
    await openRowMenu(user, "Hỗ trợ kỹ thuật");
    await user.click(await screen.findByRole("menuitem", { name: "Đặt làm nhóm tiếp nhận" }));
    await user.click(
      within(screen.getByRole("dialog")).getByRole("button", { name: "Đổi nhóm tiếp nhận" }),
    );

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Không thể thực hiện vì trạng thái nhóm tiếp nhận vừa thay đổi. Dữ liệu đã được tải lại.",
    );
    await waitFor(() => expect(conflictDeps.listSupportGroups).toHaveBeenCalledTimes(2));
  });

  it("AC-2a (D-41): tạm ngưng, mở lại, đặt làm tiếp nhận có ô lý do không bắt buộc — bỏ trống/khoảng trắng không gửi reason, nhập hợp lệ gửi trimmed, 501 ký tự báo lỗi tại ô", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    const deps = makeDeps();
    renderList(deps);

    // 1. Tạm ngưng: 501 ký tự báo lỗi tại ô & không gọi API -> khoảng trắng rỗng gửi không có khóa reason
    await openRowMenu(user, "Hỗ trợ kỹ thuật");
    await user.click(await screen.findByRole("menuitem", { name: "Tạm ngưng nhóm" }));
    const suspendDialog = await screen.findByRole("dialog");
    const suspendTextarea = within(suspendDialog).getByRole("textbox", {
      name: "Lý do (không bắt buộc)",
    });
    expect(suspendTextarea).not.toHaveAttribute("aria-required");

    fireEvent.change(suspendTextarea, {
      target: { value: "x".repeat(REASON_MAX_LENGTH + 1) },
    });
    await user.click(within(suspendDialog).getByRole("button", { name: "Tạm ngưng nhóm" }));
    expect(deps.suspendSupportGroup).not.toHaveBeenCalled();
    expect(suspendTextarea).toHaveAttribute("aria-invalid", "true");
    expect(suspendTextarea).toHaveFocus();
    expect(within(suspendDialog).getByRole("alert")).toHaveTextContent("Lý do tối đa 500 ký tự.");

    fireEvent.change(suspendTextarea, { target: { value: "    " } });
    await user.click(within(suspendDialog).getByRole("button", { name: "Tạm ngưng nhóm" }));

    await waitFor(() => expect(deps.suspendSupportGroup).toHaveBeenCalledTimes(1));
    const suspendPayload = vi.mocked(deps.suspendSupportGroup).mock.calls[0]?.[1];
    expect(suspendPayload).toEqual({ version: 2 });
    expect("reason" in (suspendPayload ?? {})).toBe(false);

    // 2. Mở lại: nhập lý do có khoảng trắng đầu cuối -> gửi reason đã cắt khoảng trắng
    await openRowMenu(user, "Tuyển sinh mùa thu 2025");
    await user.click(await screen.findByRole("menuitem", { name: "Mở lại nhóm" }));
    const reopenDialog = await screen.findByRole("dialog");
    const reopenTextarea = within(reopenDialog).getByRole("textbox", {
      name: "Lý do (không bắt buộc)",
    });
    await user.type(reopenTextarea, "  Chuẩn bị đợt tuyển sinh mới  ");
    await user.click(within(reopenDialog).getByRole("button", { name: "Mở lại nhóm" }));

    await waitFor(() => {
      expect(deps.reopenSupportGroup).toHaveBeenCalledWith("33333333-3333-4333-8333-333333333333", {
        version: 5,
        reason: "Chuẩn bị đợt tuyển sinh mới",
      });
    });

    // 3. Đặt làm tiếp nhận: nhập lý do hợp lệ -> gửi reason đã cắt khoảng trắng
    await openRowMenu(user, "Hỗ trợ kỹ thuật");
    await user.click(await screen.findByRole("menuitem", { name: "Đặt làm nhóm tiếp nhận" }));
    const intakeDialog = await screen.findByRole("dialog");
    const intakeTextarea = within(intakeDialog).getByRole("textbox", {
      name: "Lý do (không bắt buộc)",
    });
    await user.type(intakeTextarea, "  Chuyển trực ca tối  ");
    await user.click(within(intakeDialog).getByRole("button", { name: "Đổi nhóm tiếp nhận" }));

    await waitFor(() => {
      expect(deps.makeIntakeSupportGroup).toHaveBeenCalledWith(
        "22222222-2222-4222-8222-222222222222",
        {
          version: 2,
          reason: "Chuyển trực ca tối",
        },
      );
    });
  });

  it("R1-1: đổi tên gặp 409 VERSION_CONFLICT giữ nguyên chữ người dùng nhập cùng báo lỗi và lần lưu sau gửi version mới", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    let groups = sampleGroups();
    const listMock = vi.fn(async () => groups);
    const updateMock = vi
      .fn<SupportGroupsApiDeps["updateSupportGroup"]>()
      .mockImplementationOnce(async () => {
        groups = groups.map((g) =>
          g.id === "22222222-2222-4222-8222-222222222222"
            ? { ...g, nameVi: "Tên do người khác đổi", version: 3 }
            : g,
        );
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      })
      .mockImplementationOnce(async (id, body) => ({
        ...(groups.find((g) => g.id === id) ?? groups[1]!),
        nameVi: body.nameVi,
        nameEn: body.nameEn,
        version: body.version + 1,
      }));

    renderList(makeDeps({ listSupportGroups: listMock, updateSupportGroup: updateMock }));

    const table = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
    await user.click(
      await within(table).findByRole("button", { name: "Sửa tên nhóm Hỗ trợ kỹ thuật" }),
    );

    const dialog = await screen.findByRole("dialog");
    const nameVi = within(dialog).getByRole("textbox", { name: /Tên tiếng Việt/ });
    await user.clear(nameVi);
    await user.type(nameVi, "Hỗ trợ kỹ thuật ca đêm");
    await user.click(within(dialog).getByRole("button", { name: "Lưu thay đổi" }));

    await waitFor(() => expect(listMock).toHaveBeenCalledTimes(2));
    expect(within(dialog).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(nameVi).toHaveValue("Hỗ trợ kỹ thuật ca đêm");

    await user.click(within(dialog).getByRole("button", { name: "Lưu thay đổi" }));
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(2));
    expect(updateMock).toHaveBeenNthCalledWith(1, "22222222-2222-4222-8222-222222222222", {
      nameVi: "Hỗ trợ kỹ thuật ca đêm",
      nameEn: "Technical Support",
      version: 2,
    });
    expect(updateMock).toHaveBeenNthCalledWith(2, "22222222-2222-4222-8222-222222222222", {
      nameVi: "Hỗ trợ kỹ thuật ca đêm",
      nameEn: "Technical Support",
      version: 3,
    });
  });

  it("R1-3: rê chuột nút Sửa tên chỉ hiện đúng 1 tooltip", async () => {
    const user = userEvent.setup();
    renderList(makeDeps());

    const table = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
    const renameBtn = await within(table).findByRole("button", {
      name: "Sửa tên nhóm Tiếp nhận chung",
    });

    await user.hover(renameBtn);
    await waitFor(() => {
      const tooltips = screen.getAllByRole("tooltip");
      expect(tooltips).toHaveLength(1);
      expect(tooltips[0]).toHaveTextContent("Sửa tên");
    });
  });

  it("R1-6: khi tải phiên lỗi hiện màn lỗi kèm nút Thử lại gọi lại loadSession thay vì trạng thái rỗng", async () => {
    const user = userEvent.setup();
    const loadSession = vi
      .fn<() => Promise<Session>>()
      .mockRejectedValueOnce(new Error("network down"))
      .mockResolvedValueOnce(ADMIN_SESSION);
    const deps = makeDeps();

    renderWithProviders(
      <SessionProvider loadSession={loadSession}>
        <SupportGroupsListView deps={deps} />
      </SessionProvider>,
    );

    expect(await screen.findByText("Chưa tải được danh sách nhóm")).toBeInTheDocument();
    expect(screen.queryByText("Không tìm thấy nhóm nào")).toBeNull();
    expect(screen.queryByRole("button", { name: "Thêm nhóm" })).toBeNull();

    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(loadSession).toHaveBeenCalledTimes(2));
    const table = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
    expect(await within(table).findByRole("link", { name: "Tiếp nhận chung" })).toBeInTheDocument();
  });

  it("R2-1: nhóm biến mất sau refetch 409 vẫn giữ hộp Sửa tên nhóm cùng chữ đang gõ, báo nhóm không còn và không gọi createSupportGroup", async () => {
    const user = userEvent.setup();
    let groups = sampleGroups();
    const listMock = vi.fn(async () => groups);
    const createMock = vi.fn<SupportGroupsApiDeps["createSupportGroup"]>();
    const updateMock = vi
      .fn<SupportGroupsApiDeps["updateSupportGroup"]>()
      .mockImplementationOnce(async () => {
        groups = groups.filter((g) => g.id !== "22222222-2222-4222-8222-222222222222");
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      });

    renderList(
      makeDeps({
        listSupportGroups: listMock,
        createSupportGroup: createMock,
        updateSupportGroup: updateMock,
      }),
    );

    const table = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
    await user.click(
      await within(table).findByRole("button", { name: "Sửa tên nhóm Hỗ trợ kỹ thuật" }),
    );

    const dialog = await screen.findByRole("dialog");
    const nameVi = within(dialog).getByRole("textbox", { name: /Tên tiếng Việt/ });
    await user.clear(nameVi);
    await user.type(nameVi, "Hỗ trợ kỹ thuật bản nháp");
    await user.click(within(dialog).getByRole("button", { name: "Lưu thay đổi" }));

    await waitFor(() => expect(listMock).toHaveBeenCalledTimes(2));

    expect(within(dialog).getByRole("heading", { name: "Sửa tên nhóm" })).toBeInTheDocument();
    expect(within(dialog).queryByRole("heading", { name: "Thêm nhóm hỗ trợ" })).toBeNull();
    expect(within(dialog).getByRole("textbox", { name: /Tên tiếng Việt/ })).toHaveValue(
      "Hỗ trợ kỹ thuật bản nháp",
    );
    expect(within(dialog).getByRole("alert")).toHaveTextContent(/không còn tồn tại/i);
    expect(createMock).not.toHaveBeenCalled();
  });

  it("R2-1: hộp lý do khi nhóm biến mất không biến mất đột ngột, báo nhóm không còn và đóng sẽ xóa thao tác đang chờ", async () => {
    const user = userEvent.setup();
    const initial = sampleGroups();
    let groups = initial;
    const listMock = vi.fn(async () => groups);
    const suspendMock = vi
      .fn<SupportGroupsApiDeps["suspendSupportGroup"]>()
      .mockImplementationOnce(async () => {
        groups = initial.filter((g) => g.id !== "22222222-2222-4222-8222-222222222222");
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      });

    const { client } = renderList(
      makeDeps({
        listSupportGroups: listMock,
        suspendSupportGroup: suspendMock,
      }),
    );

    await openRowMenu(user, "Hỗ trợ kỹ thuật");
    await user.click(await screen.findByRole("menuitem", { name: "Tạm ngưng nhóm" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Tạm ngưng nhóm" }));

    await waitFor(() => expect(listMock).toHaveBeenCalledTimes(2));

    const stillOpenDialog = screen.getByRole("dialog");
    expect(within(stillOpenDialog).getByRole("heading", { name: "Tạm ngưng nhóm?" })).toBeInTheDocument();
    expect(within(stillOpenDialog).getByRole("alert")).toHaveTextContent(/không còn tồn tại/i);

    await user.click(within(stillOpenDialog).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    groups = initial;
    await client.invalidateQueries();
    await waitFor(() => expect(listMock).toHaveBeenCalledTimes(3));
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("R2-3: sau 409 VERSION_CONFLICT nút Lưu thay đổi giữ đang chạy tới khi refetch xong rồi mới gửi version mới", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    let groups = sampleGroups();
    let resolveRefetch: ((next: SupportGroup[]) => void) | null = null;
    const listMock = vi
      .fn<() => Promise<SupportGroup[]>>()
      .mockResolvedValueOnce(groups)
      .mockImplementationOnce(
        () =>
          new Promise<SupportGroup[]>((resolve) => {
            resolveRefetch = resolve;
          }),
      )
      .mockImplementation(async () => groups);

    const updateMock = vi
      .fn<SupportGroupsApiDeps["updateSupportGroup"]>()
      .mockImplementationOnce(async () => {
        groups = groups.map((g) =>
          g.id === "22222222-2222-4222-8222-222222222222" ? { ...g, version: 3 } : g,
        );
        throw new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT");
      })
      .mockImplementationOnce(async (id, body) => ({
        ...(groups.find((g) => g.id === id) ?? groups[1]!),
        nameVi: body.nameVi,
        nameEn: body.nameEn,
        version: body.version + 1,
      }));

    renderList(makeDeps({ listSupportGroups: listMock, updateSupportGroup: updateMock }));

    const table = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
    await user.click(
      await within(table).findByRole("button", { name: "Sửa tên nhóm Hỗ trợ kỹ thuật" }),
    );

    const dialog = await screen.findByRole("dialog");
    const nameVi = within(dialog).getByRole("textbox", { name: /Tên tiếng Việt/ });
    await user.clear(nameVi);
    await user.type(nameVi, "Hỗ trợ kỹ thuật mới");
    const saveBtn = within(dialog).getByRole("button", { name: "Lưu thay đổi" });
    await user.click(saveBtn);

    await waitFor(() => expect(listMock).toHaveBeenCalledTimes(2));
    expect(within(dialog).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(saveBtn).toHaveAttribute("aria-busy", "true");
    expect(saveBtn).toHaveAttribute("aria-disabled", "true");

    resolveRefetch!(groups);
    await waitFor(() => expect(saveBtn).not.toHaveAttribute("aria-busy"));
    expect(saveBtn).not.toHaveAttribute("aria-disabled");

    await user.click(saveBtn);
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(2));
    expect(updateMock).toHaveBeenNthCalledWith(2, "22222222-2222-4222-8222-222222222222", {
      nameVi: "Hỗ trợ kỹ thuật mới",
      nameEn: "Technical Support",
      version: 3,
    });
  });

  it("R3-1: hộp sửa tên và hộp lý do trên danh sách khi refetch 409 treo mãi vẫn đóng bằng Hủy/Escape, khóa đóng lúc đang ghi, trả focus và mở lại gửi được", async () => {
    const user = userEvent.setup();
    vi.spyOn(notify, "success").mockImplementation(() => "");
    const groups = sampleGroups();
    let resolveHangingList: ((next: SupportGroup[]) => void) | null = null;
    const listMock = vi
      .fn<() => Promise<SupportGroup[]>>()
      .mockResolvedValueOnce(groups)
      .mockImplementationOnce(
        () =>
          new Promise<SupportGroup[]>((resolve) => {
            resolveHangingList = resolve;
          }),
      )
      .mockImplementation(() => new Promise<SupportGroup[]>(() => {}));

    const updateMock = vi
      .fn<SupportGroupsApiDeps["updateSupportGroup"]>()
      .mockRejectedValueOnce(new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT"))
      .mockImplementationOnce(async (id, body) => ({
        ...(groups.find((g) => g.id === id) ?? groups[0]!),
        nameVi: body.nameVi,
        nameEn: body.nameEn,
        version: body.version + 1,
      }));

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
      .mockImplementationOnce(async (id, input) => ({
        ...(groups.find((g) => g.id === id) ?? groups[1]!),
        status: "INACTIVE",
        version: input.version + 1,
      }));

    const reopenMock = vi.fn<SupportGroupsApiDeps["reopenSupportGroup"]>(async (id, input) => ({
      ...(groups.find((g) => g.id === id) ?? groups[2]!),
      status: "ACTIVE",
      version: input.version + 1,
    }));

    renderList(
      makeDeps({
        listSupportGroups: listMock,
        updateSupportGroup: updateMock,
        suspendSupportGroup: suspendMock,
        reopenSupportGroup: reopenMock,
      }),
    );

    const table = await screen.findByRole("table", { name: "Nhóm hỗ trợ" });
    const renameTechBtn = await within(table).findByRole("button", {
      name: "Sửa tên nhóm Hỗ trợ kỹ thuật",
    });

    // 1. Hộp sửa tên gặp 409 + listSupportGroups treo mãi -> Escape đóng + trả focus -> mở nhóm khác gửi được
    await user.click(renameTechBtn);
    const renameDialog = await screen.findByRole("dialog");
    await user.click(within(renameDialog).getByRole("button", { name: "Lưu thay đổi" }));

    await waitFor(() => expect(listMock).toHaveBeenCalledTimes(2));
    expect(within(renameDialog).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(within(renameDialog).getByRole("button", { name: "Lưu thay đổi" })).toHaveAttribute(
      "aria-busy",
      "true",
    );
    expect(within(renameDialog).getByRole("button", { name: "Hủy" })).toBeEnabled();
    expect(within(renameDialog).getByRole("textbox", { name: /Tên tiếng Việt/ })).toBeEnabled();

    await user.keyboard("{Escape}");
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(renameTechBtn).toHaveFocus();
    });

    const renameIntakeBtn = within(table).getByRole("button", {
      name: "Sửa tên nhóm Tiếp nhận chung",
    });
    await user.click(renameIntakeBtn);
    const renameOtherDialog = await screen.findByRole("dialog");
    expect(within(renameOtherDialog).queryByRole("alert")).toBeNull();
    const saveOtherBtn = within(renameOtherDialog).getByRole("button", { name: "Lưu thay đổi" });
    expect(saveOtherBtn).not.toHaveAttribute("aria-busy");
    await user.click(saveOtherBtn);
    await waitFor(() => expect(updateMock).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    // Giải phóng lượt treo cũ trước khi thử luồng ReasonDialog
    resolveHangingList!(groups);

    // 2. Hộp lý do: đang ghi khóa đóng; 409 + refetch treo mãi vẫn đóng bằng Hủy (trả focus), mở nhóm khác gửi được
    const techMenuTrigger = within(table).getByRole("button", {
      name: "Thao tác khác với nhóm Hỗ trợ kỹ thuật",
    });
    await user.click(techMenuTrigger);
    await user.click(await screen.findByRole("menuitem", { name: "Tạm ngưng nhóm" }));
    const suspendDialog1 = await screen.findByRole("dialog");
    const suspendConfirm1 = within(suspendDialog1).getByRole("button", { name: "Tạm ngưng nhóm" });
    const suspendCancel1 = within(suspendDialog1).getByRole("button", { name: "Hủy" });
    const suspendTextarea1 = within(suspendDialog1).getByRole("textbox", {
      name: "Lý do (không bắt buộc)",
    });

    await user.click(suspendConfirm1);
    await waitFor(() => expect(suspendMock).toHaveBeenCalledTimes(1));
    expect(suspendTextarea1).toBeDisabled();
    expect(suspendCancel1).toBeDisabled();
    await user.keyboard("{Escape}");
    await user.click(within(suspendDialog1).getByRole("button", { name: "Đóng" }));
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    rejectSuspend1!(new SupportGroupsApiError(409, "stale", "VERSION_CONFLICT"));
    await waitFor(() => expect(listMock).toHaveBeenCalledTimes(3));
    expect(within(suspendDialog1).getByRole("alert")).toHaveTextContent(
      "Dữ liệu nhóm đã thay đổi ở nơi khác. Danh sách đã được tải lại, vui lòng kiểm tra trước khi thực hiện lại.",
    );
    expect(suspendConfirm1).toHaveAttribute("aria-busy", "true");
    expect(suspendTextarea1).toBeEnabled();
    expect(suspendCancel1).toBeEnabled();

    await user.click(suspendCancel1);
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(techMenuTrigger).toHaveFocus();
    });

    // Mở hộp lý do nhóm khác lúc refetch cũ vẫn đang treo -> sạch, nút không bận, gửi được
    await openRowMenu(user, "Tuyển sinh mùa thu 2025");
    await user.click(await screen.findByRole("menuitem", { name: "Mở lại nhóm" }));
    const reopenDialog = await screen.findByRole("dialog");
    const reopenConfirm = within(reopenDialog).getByRole("button", { name: "Mở lại nhóm" });
    expect(within(reopenDialog).queryByRole("alert")).toBeNull();
    expect(reopenConfirm).not.toHaveAttribute("aria-busy");
    await user.click(reopenConfirm);
    await waitFor(() => expect(reopenMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    // 3. Hộp lý do gặp 409 + refetch treo -> đóng bằng Escape -> trả focus -> mở lại cùng nhóm gửi được
    await user.click(techMenuTrigger);
    await user.click(await screen.findByRole("menuitem", { name: "Tạm ngưng nhóm" }));
    const suspendDialog2 = await screen.findByRole("dialog");
    await user.click(within(suspendDialog2).getByRole("button", { name: "Tạm ngưng nhóm" }));
    await waitFor(() => expect(suspendMock).toHaveBeenCalledTimes(2));
    expect(within(suspendDialog2).getByRole("button", { name: "Tạm ngưng nhóm" })).toHaveAttribute(
      "aria-busy",
      "true",
    );

    await user.keyboard("{Escape}");
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(techMenuTrigger).toHaveFocus();
    });

    await user.click(techMenuTrigger);
    await user.click(await screen.findByRole("menuitem", { name: "Tạm ngưng nhóm" }));
    const suspendDialog3 = await screen.findByRole("dialog");
    const suspendConfirm3 = within(suspendDialog3).getByRole("button", { name: "Tạm ngưng nhóm" });
    expect(suspendConfirm3).not.toHaveAttribute("aria-busy");
    await user.click(suspendConfirm3);
    await waitFor(() => expect(suspendMock).toHaveBeenCalledTimes(3));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });
});
