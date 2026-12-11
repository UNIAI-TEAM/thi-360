import { afterEach, describe, expect, it, vi } from "vitest";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import * as api from "@thi360/api-client";
import { toast } from "@thi360/ui";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { Detail } from "./detail";

const sessionState = vi.hoisted(() => ({
  status: "ready" as const,
  session: {
    realm: "APP" as "APP" | "MASTER",
    id: "staff-1",
    username: "desk-staff",
    permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY"],
    homeUrl: "/",
  },
}));

vi.mock("@/features/session/session-provider", () => ({
  useSession: () => sessionState,
}));
vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(),
}));

const ticketId = "10000000-0000-4000-8000-000000000501";
const incidentId = "20000000-0000-4000-8000-000000000502";
const grantSuggestedId = "30000000-0000-4000-8000-000000000503";
const grantOtherId = "30000000-0000-4000-8000-000000000504";

const linkedIncident = {
  incidentId,
  code: "SC261210OUT01",
  title: "Gián đoạn dịch vụ thi trực tuyến",
};

type TicketRecord = Awaited<ReturnType<typeof api.getSupportDeskTicket>>;
type GrantsResponse = Awaited<ReturnType<typeof api.listTicketOutageGrants>>;

function makeTicket(overrides: Partial<TicketRecord> = {}): TicketRecord {
  return {
    version: 3,
    queueId: "queue-1",
    ownerId: "student-1",
    ownerName: "Nguyễn Minh Anh",
    incident: linkedIncident,
    ticket: {
      ticketId,
      code: "HT261210OUT01",
      state: "IN_PROGRESS",
      category: "ATTEMPT",
      receivedAt: "2026-12-10T02:00:00Z",
    },
    ...overrides,
  };
}

function makeGrantsResponse(overrides: Partial<GrantsResponse> = {}): GrantsResponse {
  return {
    incidentId,
    incidentCode: linkedIncident.code,
    incidentTitle: linkedIncident.title,
    incidentStatus: "OPEN",
    incidentCreatedAt: "2026-12-10T01:00:00Z",
    incidentLostAt: "2026-12-08T01:00:00Z",
    incidentRestoredAt: "2026-12-10T03:00:00Z",
    incidentPlatformFaultConfirmed: true,
    incidentPlatformFaultConfirmedAt: "2026-12-10T04:00:00Z",
    incidentScopeCount: 1,
    grants: [
      {
        grantId: grantSuggestedId,
        examCode: "HSA-2026-01",
        examName: "Đề đánh giá năng lực HSA số 01",
        sourceKind: "CLASS",
        deadlineKind: "LIMITED",
        currentDeadline: "2026-12-12T10:00:00Z",
        attemptsTotal: 2,
        attemptsRemaining: 1,
        revoked: false,
        suggested: true,
        alreadyApplied: false,
        grantedAt: "2026-12-01T00:00:00Z",
      },
      {
        grantId: grantOtherId,
        examCode: "TSA-2026-02",
        examName: "Đề đánh giá tư duy TSA số 02",
        sourceKind: "PURCHASE",
        orderCode: "DH261201001",
        deadlineKind: "UNBOUNDED",
        attemptsTotal: 3,
        attemptsRemaining: 3,
        revoked: false,
        suggested: false,
        alreadyApplied: false,
        grantedAt: "2026-12-02T00:00:00Z",
      },
    ],
    ...overrides,
  };
}

function mockBaseApis(
  record: TicketRecord,
  options?: {
    historyError?: unknown;
    historyItems?: NonNullable<Awaited<ReturnType<typeof api.getSupportTicketHistory>>["items"]>;
    grants?: GrantsResponse;
  },
) {
  const getTicket = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue(record);
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [],
    internalNotes: [],
    nextCursor: undefined,
  });
  const getHistory = options?.historyError
    ? vi.spyOn(api, "getSupportTicketHistory").mockRejectedValue(options.historyError)
    : vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({
        items: options?.historyItems ?? [],
      });
  vi.spyOn(api, "listSupportTicketAssignees").mockResolvedValue([]);
  vi.spyOn(api, "listSupportTransferQueues").mockResolvedValue([]);
  vi.spyOn(api, "listSupportIncidents").mockResolvedValue({ items: [] });
  const listGrants = vi
    .spyOn(api, "listTicketOutageGrants")
    .mockResolvedValue(options?.grants ?? makeGrantsResponse());
  return { getTicket, getHistory, listGrants };
}

afterEach(() => {
  vi.restoreAllMocks();
  sessionState.session.realm = "APP";
  sessionState.session.permissions = ["SUPPORT.VIEW", "SUPPORT.MODIFY"];
});

describe("Outage extension assessment in support ticket detail", () => {
  it("enables the menu action when linked, unresolved, and editable (including MASTER super admin)", async () => {
    sessionState.session.realm = "MASTER";
    sessionState.session.permissions = ["SUPPORT.VIEW"];
    mockBaseApis(makeTicket());

    const user = userEvent.setup();
    renderWithProviders(<Detail id={ticketId} />);

    await user.click(await screen.findByRole("button", { name: "Thêm" }));
    const item = await screen.findByRole("menuitem", { name: "Xét gia hạn do sự cố" });
    expect(item).not.toHaveAttribute("aria-disabled", "true");
    expect(item).not.toHaveAttribute("data-disabled");
  });

  it.each([
    {
      name: "not linked to incident",
      record: makeTicket({ incident: undefined }),
      reason: "Cần liên kết phiếu với sự cố trước khi xét gia hạn.",
    },
    {
      name: "internal ticket without student owner",
      record: makeTicket({ ownerId: undefined }),
      reason: "Phiếu nội bộ không gắn với học viên nên không thể xét gia hạn quyền thi.",
    },
  ])(
    "disables the menu action with tooltip reason when $name",
    async ({ record, reason }) => {
      mockBaseApis(record);

      const user = userEvent.setup();
      renderWithProviders(<Detail id={ticketId} />);

      await user.click(await screen.findByRole("button", { name: "Thêm" }));
      const item = await screen.findByRole("menuitem", { name: "Xét gia hạn do sự cố" });
      expect(item).toHaveAttribute("aria-disabled", "true");
      expect(item.parentElement).toHaveAttribute("title", reason);
    },
  );

  it.each([
    {
      name: "already resolved",
      record: makeTicket({
        ticket: {
          ticketId,
          code: "HT261210OUT01",
          state: "RESOLVED",
          category: "ATTEMPT",
          receivedAt: "2026-12-10T02:00:00Z",
        },
      }),
      historyError: undefined,
    },
    {
      name: "lacks queue modify permission",
      record: makeTicket(),
      historyError: new api.DeskHttpError(403),
    },
  ])(
    "hides write actions including the More menu when $name",
    async ({ record, historyError }) => {
      mockBaseApis(record, { historyError });
      renderWithProviders(<Detail id={ticketId} />);
      expect(await screen.findByRole("heading", { name: "Lượt thi · HT261210OUT01" })).toBeVisible();
      expect(screen.queryByRole("button", { name: "Thêm" })).toBeNull();
    },
  );

  it("shows incident info, suggests source grant without UUIDs, submits APPLIED and updates history", async () => {
    const initial = makeTicket({ version: 3 });
    const updated = makeTicket({ version: 4 });
    const { getTicket, getHistory } = mockBaseApis(initial);
    const toastSuccess = vi.spyOn(toast, "success");
    const assess = vi.spyOn(api, "assessTicketOutageEntitlement").mockImplementation(async () => {
      getTicket.mockResolvedValue(updated);
      getHistory.mockResolvedValue({
        items: [
          {
            transitionId: "tr-1",
            action: "INVESTIGATE",
            reason: "PLATFORM_OUTAGE",
            occurredAt: "2026-12-10T04:00:00Z",
            incidentId,
            incidentCode: linkedIncident.code,
            incidentTitle: linkedIncident.title,
          },
        ],
      });
      return {
        transitionId: "tr-1",
        ticketVersion: 4,
        decision: {
          status: "APPLIED",
          reason: "PLATFORM_OUTAGE",
          previousDeadline: "2026-12-12T10:00:00Z",
          effectiveDeadline: "2026-12-14T12:00:00Z",
          lostAt: "2026-12-08T01:00:00Z",
          restoredAt: "2026-12-10T03:00:00Z",
        },
      };
    });

    const user = userEvent.setup();
    renderWithProviders(<Detail id={ticketId} />);

    await user.click(await screen.findByRole("button", { name: "Thêm" }));
    await user.click(await screen.findByRole("menuitem", { name: "Xét gia hạn do sự cố" }));

    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("SC261210OUT01");
    expect(dialog).toHaveTextContent("Gián đoạn dịch vụ thi trực tuyến");
    expect(await within(dialog).findByText(/Thời gian gián đoạn:/)).toBeVisible();
    // Suggested grant is pre-selected and displayed without raw UUIDs.
    expect(dialog).toHaveTextContent("Đề đánh giá năng lực HSA số 01");
    expect(dialog).toHaveTextContent("HSA-2026-01");
    expect(dialog).toHaveTextContent("Gợi ý theo phiếu");
    expect(dialog).not.toHaveTextContent(grantSuggestedId);
    expect(dialog).not.toHaveTextContent(incidentId);

    await user.click(within(dialog).getByRole("button", { name: "Xét gia hạn" }));

    await waitFor(() =>
      expect(assess).toHaveBeenCalledWith(
        expect.anything(),
        ticketId,
        incidentId,
        grantSuggestedId,
        3,
      ),
    );
    const statusBox = await within(dialog).findByRole("status");
    expect(statusBox).toHaveTextContent(/Đã gia hạn từ .*12\/12\/2026.* đến .*14\/12\/2026/);
    expect(statusBox).toHaveTextContent("Gián đoạn hệ thống đã được xác minh");
    expect(toastSuccess).toHaveBeenCalledTimes(1);

    await user.click(within(dialog).getAllByRole("button", { name: "Đóng" })[0]!);
    expect(await screen.findByText(/Gián đoạn hệ thống đã được xác minh/)).toBeVisible();
    expect(document.body).not.toHaveTextContent("PLATFORM_OUTAGE");
  });

  it("displays ALREADY_APPLIED and UNCHANGED outcomes with translated reasons when switching grants", async () => {
    const { getTicket } = mockBaseApis(makeTicket({ version: 5 }));
    const toastInfo = vi.spyOn(toast, "info");
    const assess = vi
      .spyOn(api, "assessTicketOutageEntitlement")
      .mockImplementationOnce(async () => {
        getTicket.mockResolvedValue(makeTicket({ version: 6 }));
        return {
          transitionId: "tr-2",
          ticketVersion: 6,
          decision: {
            status: "ALREADY_APPLIED",
            reason: "PLATFORM_OUTAGE",
            previousDeadline: "2026-12-12T10:00:00Z",
            effectiveDeadline: "2026-12-14T12:00:00Z",
          },
        };
      })
      .mockImplementationOnce(async () => {
        getTicket.mockResolvedValue(makeTicket({ version: 7 }));
        return {
          transitionId: "tr-3",
          ticketVersion: 7,
          decision: {
            status: "UNCHANGED",
            reason: "UNBOUNDED",
          },
        };
      });

    const user = userEvent.setup();
    renderWithProviders(<Detail id={ticketId} />);

    await user.click(await screen.findByRole("button", { name: "Thêm" }));
    await user.click(await screen.findByRole("menuitem", { name: "Xét gia hạn do sự cố" }));
    const dialog = await screen.findByRole("dialog");

    await waitFor(() =>
      expect(within(dialog).getByRole("button", { name: "Xét gia hạn" })).toBeEnabled(),
    );
    await user.click(within(dialog).getByRole("button", { name: "Xét gia hạn" }));

    const alreadyBox = await within(dialog).findByRole("status");
    expect(alreadyBox).toHaveTextContent(/Đã gia hạn trước đó/);
    expect(toastInfo).toHaveBeenCalledTimes(1);

    // Switch to the second grant (PURCHASE / UNBOUNDED) in searchable dropdown.
    await user.click(within(dialog).getByRole("combobox", { name: "Quyền thi của học viên" }));
    await user.click(await screen.findByRole("option", { name: /TSA-2026-02/ }));

    await user.click(within(dialog).getByRole("button", { name: "Xét gia hạn" }));
    await waitFor(() =>
      expect(assess).toHaveBeenLastCalledWith(
        expect.anything(),
        ticketId,
        incidentId,
        grantOtherId,
        6,
      ),
    );
    const unchangedBox = await within(dialog).findByRole("status");
    expect(unchangedBox).toHaveTextContent(
      "Không cần gia hạn: Quyền thi không giới hạn thời hạn bắt đầu nên không cần gia hạn",
    );
    expect(unchangedBox).not.toHaveTextContent("UNBOUNDED");
  });

  it("handles 409 version conflict with a friendly alert and reloads the ticket", async () => {
    const initial = makeTicket({ version: 2 });
    const reloaded = makeTicket({ version: 3 });
    const { getTicket } = mockBaseApis(initial);
    const assess = vi
      .spyOn(api, "assessTicketOutageEntitlement")
      .mockImplementationOnce(async () => {
        getTicket.mockResolvedValue(reloaded);
        throw new api.DeskHttpError(409, "SUPPORT_VERSION_CONFLICT");
      })
      .mockResolvedValueOnce({
        transitionId: "tr-retry",
        ticketVersion: 4,
        decision: {
          status: "UNCHANGED",
          reason: "BELOW_THRESHOLD",
        },
      });

    const user = userEvent.setup();
    renderWithProviders(<Detail id={ticketId} />);

    await user.click(await screen.findByRole("button", { name: "Thêm" }));
    await user.click(await screen.findByRole("menuitem", { name: "Xét gia hạn do sự cố" }));
    const dialog = await screen.findByRole("dialog");

    await waitFor(() =>
      expect(within(dialog).getByRole("button", { name: "Xét gia hạn" })).toBeEnabled(),
    );
    await user.click(within(dialog).getByRole("button", { name: "Xét gia hạn" }));

    const alert = await within(dialog).findByRole("alert");
    expect(alert).toHaveTextContent(
      "Phiếu vừa thay đổi từ thao tác khác. Hệ thống đã tải lại phiên bản mới nhất, vui lòng kiểm tra lại trước khi xét gia hạn.",
    );
    await waitFor(() => expect(getTicket.mock.calls.length).toBeGreaterThanOrEqual(2));

    // Retrying submits with the reloaded ticket version (3).
    await user.click(within(dialog).getByRole("button", { name: "Xét gia hạn" }));
    await waitFor(() =>
      expect(assess).toHaveBeenLastCalledWith(
        expect.anything(),
        ticketId,
        incidentId,
        grantSuggestedId,
        3,
      ),
    );
    expect(await within(dialog).findByRole("status")).toHaveTextContent(
      "Không cần gia hạn: Thời gian gián đoạn dưới ngưỡng tối thiểu 48 giờ",
    );
  });

  it("renders the entire outage assessment flow in English without Vietnamese strings", async () => {
    mockBaseApis(
      makeTicket({
        ownerName: "Alex Nguyen",
        incident: {
          incidentId,
          code: "SC261210OUT99",
          title: "Platform exam service outage",
        },
      }),
      {
        grants: makeGrantsResponse({
          incidentCode: "SC261210OUT99",
          incidentTitle: "Platform exam service outage",
          grants: [
            {
              grantId: grantSuggestedId,
              examCode: "HSA-2026-01",
              examName: "HSA Practice Exam 01",
              sourceKind: "CLASS",
              deadlineKind: "LIMITED",
              currentDeadline: "2026-12-12T10:00:00Z",
              attemptsTotal: 2,
              attemptsRemaining: 1,
              revoked: false,
              suggested: true,
              alreadyApplied: false,
              grantedAt: "2026-12-01T00:00:00Z",
            },
          ],
        }),
      },
    );
    vi.spyOn(api, "assessTicketOutageEntitlement").mockResolvedValue({
      transitionId: "tr-en",
      ticketVersion: 4,
      decision: {
        status: "UNCHANGED",
        reason: "NO_UNUSED_ATTEMPTS",
      },
    });

    const user = userEvent.setup();
    renderWithProviders(<Detail id={ticketId} />, { locale: "en", messages: en });

    await user.click(await screen.findByRole("button", { name: "More" }));
    await user.click(await screen.findByRole("menuitem", { name: "Assess outage extension" }));
    const dialog = await screen.findByRole("dialog");

    expect(dialog).toHaveTextContent("Linked incident");
    expect(dialog).toHaveTextContent("Platform exam service outage");
    await waitFor(() =>
      expect(within(dialog).getByRole("button", { name: "Assess extension" })).toBeEnabled(),
    );
    await user.click(within(dialog).getByRole("button", { name: "Assess extension" }));

    const statusBox = await within(dialog).findByRole("status");
    expect(statusBox).toHaveTextContent(
      "No extension needed: This grant has no unused attempts remaining",
    );
    expect(dialog.textContent).not.toMatch(
      /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]/i,
    );
  });

  it("shows unconfirmed incident warning with missing details and link to incident page", async () => {
    mockBaseApis(makeTicket(), {
      grants: makeGrantsResponse({
        incidentLostAt: undefined,
        incidentRestoredAt: undefined,
        incidentPlatformFaultConfirmed: false,
        incidentPlatformFaultConfirmedAt: undefined,
        incidentScopeCount: 0,
      }),
    });

    const user = userEvent.setup();
    renderWithProviders(<Detail id={ticketId} />);

    await user.click(await screen.findByRole("button", { name: "Thêm" }));
    await user.click(await screen.findByRole("menuitem", { name: "Xét gia hạn do sự cố" }));

    const dialog = await screen.findByRole("dialog");
    expect(await within(dialog).findByText("Chưa xác nhận lỗi nền tảng")).toBeVisible();
    expect(
      within(dialog).getByText(
        "Sự cố chưa được xác nhận lỗi nền tảng nên hệ thống sẽ chưa thể gia hạn quyền thi.",
      ),
    ).toBeVisible();
    expect(
      within(dialog).getByText("Cần bổ sung: khung thời gian gián đoạn, phạm vi lớp bị ảnh hưởng."),
    ).toBeVisible();
    expect(
      within(dialog).getByRole("link", { name: "Mở trang sự cố để cập nhật và xác nhận" }),
    ).toHaveAttribute("href", `/support/incidents/${incidentId}`);
  });
});
