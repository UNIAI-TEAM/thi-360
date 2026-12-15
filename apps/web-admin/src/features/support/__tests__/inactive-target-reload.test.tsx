import { afterEach, describe, expect, it, vi } from "vitest";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import * as api from "@thi360/api-client";
import { UsersApiError } from "@/features/users/api";
import {
  OpsScopeSection,
  type OpsScopeApiDeps,
  type OpsScopeView,
} from "@/features/users/components/ops-scope-section";
import { renderWithProviders } from "@/test/render";
import { Detail } from "../detail";
import { Incidents } from "../incidents";

const nav = vi.hoisted(() => ({ search: "", replace: vi.fn() }));
const sessionState = vi.hoisted(() => ({
  status: "ready" as const,
  session: {
    realm: "MASTER" as "APP" | "MASTER",
    id: "platform-admin",
    username: "platform",
    homeUrl: "/",
    permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY", "USER.VIEW", "USER.ASSIGN"],
  },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/support",
  useSearchParams: () => new URLSearchParams(nav.search),
  useRouter: () => ({ replace: nav.replace }),
}));

vi.mock("@/features/session/session-provider", () => ({
  useSession: () => sessionState,
}));

const TICKET_ID = "05d69396-9182-43ce-bb90-815947b80901";
const USER_ID = "00000000-0000-4000-8000-000000000901";
const INTAKE_ID = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
const PAY_ID = "e25691d1-54c0-42b9-a3e8-dc44167a0d96";
const TECH_ID = "f35691d1-54c0-42b9-a3e8-dc44167a0d97";

afterEach(() => {
  vi.restoreAllMocks();
  nav.search = "";
  nav.replace.mockClear();
  history.replaceState(null, "", "/");
});

describe("409 SUPPORT_GROUP_INACTIVE handling across all three destination pickers (AC-8)", () => {
  it("transfer ticket picker shows friendly error and reloads active targets without suspended team", async () => {
    const user = userEvent.setup();
    vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
      version: 2,
      queueId: INTAKE_ID,
      queueNameVi: "Tiếp nhận chung",
      queueNameEn: "General intake",
      ownerId: "owner-1",
      ownerName: "Nguyễn Văn An",
      summary: "Phiếu chuyển sang nhóm vừa tạm ngưng",
      ticket: {
        ticketId: TICKET_ID,
        code: "HT261215INACT",
        category: "ORDER",
        state: "IN_PROGRESS",
        receivedAt: "2026-12-15T01:00:00Z",
      },
    });
    vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
      publicMessages: [],
      internalNotes: [],
      nextCursor: undefined,
    });
    vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });
    vi.spyOn(api, "listSupportTicketAssignees").mockResolvedValue([]);
    vi.spyOn(api, "listSupportIncidents").mockResolvedValue({ items: [], total: 0 });
    const listTransferQueues = vi
      .spyOn(api, "listSupportTransferQueues")
      .mockResolvedValueOnce([
        { queueId: PAY_ID, defaultIntake: false, nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support" },
        { queueId: TECH_ID, defaultIntake: false, nameVi: "Hỗ trợ kỹ thuật", nameEn: "Technical support" },
      ])
      .mockResolvedValue([
        { queueId: TECH_ID, defaultIntake: false, nameVi: "Hỗ trợ kỹ thuật", nameEn: "Technical support" },
      ]);
    vi.spyOn(api, "transferSupportTicket").mockRejectedValueOnce(
      new api.DeskHttpError(409, "SUPPORT_GROUP_INACTIVE"),
    );

    renderWithProviders(<Detail id={TICKET_ID} />);
    expect(await screen.findByText("Tiếp nhận chung")).toBeVisible();

    await user.click(screen.getByRole("button", { name: "Thêm" }));
    await user.click(await screen.findByRole("menuitem", { name: "Chuyển nhóm" }));

    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("combobox", { name: "Chọn nhóm tiếp nhận" }));
    await user.click(await screen.findByRole("option", { name: "Hỗ trợ thanh toán" }));
    await user.type(within(dialog).getByLabelText("Lý do"), "Chuyển đội thanh toán");
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      "Nhóm này vừa bị tạm ngưng nên không thể chuyển phiếu tới. Danh sách nhóm đã được cập nhật.",
    );
    await waitFor(() => expect(listTransferQueues).toHaveBeenCalledTimes(2));

    await user.click(within(dialog).getByRole("combobox", { name: "Chọn nhóm tiếp nhận" }));
    expect(screen.queryByRole("option", { name: "Hỗ trợ thanh toán" })).toBeNull();
    expect(screen.getByRole("option", { name: "Hỗ trợ kỹ thuật" })).toBeVisible();
  });

  it("create incident picker shows friendly error and reloads active teams without suspended team", async () => {
    const user = userEvent.setup();
    vi.spyOn(api, "listSupportIncidents").mockResolvedValue({ total: 0, items: [] });
    const listIncidentQueues = vi
      .spyOn(api, "listSupportIncidentQueues")
      .mockResolvedValueOnce([
        { queueId: INTAKE_ID, defaultIntake: true, nameVi: "Tiếp nhận chung", nameEn: "General intake" },
        { queueId: PAY_ID, defaultIntake: false, nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support" },
      ])
      .mockResolvedValue([
        { queueId: INTAKE_ID, defaultIntake: true, nameVi: "Tiếp nhận chung", nameEn: "General intake" },
      ]);
    vi.spyOn(api, "createSupportIncident").mockRejectedValueOnce(
      new api.DeskHttpError(409, "SUPPORT_GROUP_INACTIVE"),
    );

    renderWithProviders(<Incidents />);
    await user.click(await screen.findByRole("button", { name: "Tạo sự cố" }));

    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("combobox", { name: /Nhóm hỗ trợ/ }));
    await user.click(await screen.findByRole("option", { name: "Hỗ trợ thanh toán" }));
    await user.type(within(dialog).getByLabelText(/Tiêu đề sự cố/), "Gián đoạn thanh toán");
    await user.click(within(dialog).getByRole("button", { name: "Tạo sự cố" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(
      "Nhóm này vừa bị tạm ngưng nên không thể tạo sự cố mới. Danh sách nhóm đã được cập nhật.",
    );
    await waitFor(() => expect(listIncidentQueues).toHaveBeenCalledTimes(2));

    await user.click(within(dialog).getByRole("combobox", { name: /Nhóm hỗ trợ/ }));
    expect(screen.queryByRole("option", { name: "Hỗ trợ thanh toán" })).toBeNull();
    expect(screen.getByRole("option", { name: "Tiếp nhận chung" })).toBeVisible();
  });

  it("user ops-scope picker shows friendly error and reloads grantable teams without suspended team", async () => {
    const user = userEvent.setup();
    const scope: OpsScopeView = {
      userId: USER_ID,
      targetActive: true,
      targetDeleted: false,
      supportGroups: [],
      metricGroups: [],
      manageableMetricGroups: ["SUPPORT"],
      canGrantSupportGroup: true,
      canRevokeSupportGroup: true,
      canGrantMetricGroup: true,
      canRevokeMetricGroup: true,
    };
    const listGrantable = vi
      .fn<OpsScopeApiDeps["listGrantableSupportGroups"]>()
      .mockResolvedValueOnce([
        { id: PAY_ID, nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support", intake: false },
        { id: INTAKE_ID, nameVi: "Tiếp nhận chung", nameEn: "General intake", intake: true },
      ])
      .mockResolvedValue([
        { id: INTAKE_ID, nameVi: "Tiếp nhận chung", nameEn: "General intake", intake: true },
      ]);
    const grantMock = vi
      .fn<OpsScopeApiDeps["grantUserOpsScope"]>()
      .mockRejectedValueOnce(new UsersApiError(409, "Group inactive", "SUPPORT_GROUP_INACTIVE"));

    renderWithProviders(
      <OpsScopeSection
        userId={USER_ID}
        fullName="Nguyễn Minh Khoa"
        username="khoa.nm"
        effectivePermissionCodes={["SUPPORT.VIEW", "SUPPORT.MODIFY"]}
        deps={{
          getUserOpsScope: vi.fn(async () => scope),
          listGrantableSupportGroups: listGrantable,
          grantUserOpsScope: grantMock,
          revokeUserOpsScope: vi.fn(),
        }}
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
    await waitFor(() => expect(listGrantable).toHaveBeenCalledTimes(2));

    await user.click(within(dialog).getByRole("button", { name: "Hủy" }));
    await user.click(screen.getByRole("button", { name: "Thêm nhóm" }));
    expect(screen.queryByRole("option", { name: /Hỗ trợ thanh toán/ })).toBeNull();
    expect(screen.getByRole("option", { name: /Tiếp nhận chung/ })).toBeVisible();
  });
});
