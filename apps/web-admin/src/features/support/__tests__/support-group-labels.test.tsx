import { afterEach, describe, expect, it, vi } from "vitest";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import * as api from "@thi360/api-client";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { Detail } from "../detail";
import { Incidents } from "../incidents";
import { Queue } from "../queue";

const nav = vi.hoisted(() => ({ search: "", replace: vi.fn() }));
const sessionState = vi.hoisted(() => ({
  status: "ready" as const,
  session: {
    realm: "APP" as "APP" | "MASTER",
    id: "staff-1",
    username: "ops.staff",
    homeUrl: "/",
    permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY"],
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

const TICKET_ID = "05d69396-9182-43ce-bb90-815947b80101";
const INTAKE_ID = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
const PAY_ID = "e25691d1-54c0-42b9-a3e8-dc44167a0d96";
const TECH_ID = "f35691d1-54c0-42b9-a3e8-dc44167a0d97";

afterEach(() => {
  vi.restoreAllMocks();
  nav.search = "";
  nav.replace.mockClear();
  history.replaceState(null, "", "/");
});

describe("Support group labels & searchable destination pickers (AC-4)", () => {
  it.each([360, 1280])(
    "shows localized support team names in queue list without NH- or UUID at width %i",
    async (width) => {
      vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
        new DOMRect(0, 0, width, 400),
      );
      vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
        total: 2,
        stateCounts: { all: 2, newTickets: 1, inProgress: 1, resolved: 0 },
        items: [
          {
            ticketId: TICKET_ID,
            code: "HT261215PAY01",
            ownerName: "Nguyễn Văn An",
            state: "NEW",
            category: "ORDER",
            summary: "Chưa nhận được lượt thi sau chuyển khoản",
            queueId: INTAKE_ID,
            queueNameVi: "Tiếp nhận chung",
            queueNameEn: "General intake",
            receivedAt: "2026-12-15T01:00:00Z",
          },
          {
            ticketId: "05d69396-9182-43ce-bb90-815947b80102",
            code: "HT261215PAY02",
            ownerName: "Trần Thị Bình",
            state: "IN_PROGRESS",
            category: "ORDER",
            summary: "Yêu cầu kiểm tra hoàn tiền",
            queueId: PAY_ID,
            queueNameVi: "Hỗ trợ thanh toán",
            queueNameEn: "Payment support",
            receivedAt: "2026-12-15T02:00:00Z",
          },
        ],
      });

      const { unmount } = renderWithProviders(<Queue />);
      expect(await screen.findByText("Tiếp nhận chung")).toBeVisible();
      expect(screen.getByText("Hỗ trợ thanh toán")).toBeVisible();
      expect(document.body.textContent).not.toMatch(/NH-[0-9A-F]{6}/i);
      expect(document.body.textContent).not.toContain(INTAKE_ID);
      expect(document.body.textContent).not.toContain(PAY_ID);
      unmount();

      renderWithProviders(<Queue />, { locale: "en", messages: enMessages });
      expect(await screen.findByText("General intake")).toBeVisible();
      expect(screen.getByText("Payment support")).toBeVisible();
      expect(document.body.textContent).not.toMatch(/NH-[0-9A-F]{6}/i);
      expect(document.body.textContent).not.toContain(INTAKE_ID);
      expect(document.body.textContent).not.toContain(PAY_ID);
    },
  );

  it("filters transfer destination by typing 'thanh' and shows Payment support after transfer in vi/en", async () => {
    const user = userEvent.setup();
    let currentQueue = {
      queueId: INTAKE_ID,
      queueNameVi: "Tiếp nhận chung",
      queueNameEn: "General intake",
    };

    vi.spyOn(api, "getSupportDeskTicket").mockImplementation(async () => ({
      version: 2,
      ...currentQueue,
      ownerId: "owner-1",
      ownerName: "Nguyễn Văn An",
      summary: "Phiếu cần chuyển nhóm thanh toán",
      ticket: {
        ticketId: TICKET_ID,
        code: "HT261215TRF01",
        category: "ORDER",
        state: "IN_PROGRESS",
        receivedAt: "2026-12-15T01:00:00Z",
      },
    }));
    vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
      publicMessages: [],
      internalNotes: [],
      nextCursor: undefined,
    });
    vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });
    vi.spyOn(api, "listSupportTicketAssignees").mockResolvedValue([]);
    vi.spyOn(api, "listSupportIncidents").mockResolvedValue({ items: [], total: 0 });
    vi.spyOn(api, "listSupportTransferQueues").mockResolvedValue([
      {
        queueId: PAY_ID,
        defaultIntake: false,
        nameVi: "Hỗ trợ thanh toán",
        nameEn: "Payment support",
      },
      {
        queueId: TECH_ID,
        defaultIntake: false,
        nameVi: "Hỗ trợ kỹ thuật",
        nameEn: "Technical support",
      },
    ]);
    const transferSpy = vi.spyOn(api, "transferSupportTicket").mockImplementation(async () => {
      currentQueue = {
        queueId: PAY_ID,
        queueNameVi: "Hỗ trợ thanh toán",
        queueNameEn: "Payment support",
      };
      return {
        transitionId: "tr-1",
        version: 3,
      };
    });

    const { unmount } = renderWithProviders(<Detail id={TICKET_ID} />);
    expect(await screen.findByText("Tiếp nhận chung")).toBeVisible();

    await user.click(screen.getByRole("button", { name: "Thêm" }));
    await user.click(await screen.findByRole("menuitem", { name: "Chuyển nhóm" }));

    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("combobox", { name: "Chọn nhóm tiếp nhận" }));
    const searchInput = await screen.findByRole("combobox", { name: "Lọc danh sách" });
    await user.type(searchInput, "thanh");

    const options = screen.getAllByRole("option");
    expect(options).toHaveLength(1);
    expect(options[0]).toHaveTextContent("Hỗ trợ thanh toán");
    expect(screen.queryByRole("option", { name: "Hỗ trợ kỹ thuật" })).toBeNull();

    await user.click(options[0]!);
    await user.type(within(dialog).getByLabelText("Lý do"), "Chuyển sang đội thanh toán");
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận" }));

    await waitFor(() =>
      expect(transferSpy).toHaveBeenCalledWith(expect.anything(), TICKET_ID, {
        expectedVersion: 2,
        destinationQueueId: PAY_ID,
        reason: "Chuyển sang đội thanh toán",
      }),
    );

    expect(await screen.findByText("Hỗ trợ thanh toán")).toBeVisible();
    expect(document.body.textContent).not.toMatch(/NH-[0-9A-F]{6}/i);
    expect(document.body.textContent).not.toContain(PAY_ID);
    unmount();

    renderWithProviders(<Detail id={TICKET_ID} />, { locale: "en", messages: enMessages });
    expect(await screen.findByText("Payment support")).toBeVisible();
    expect(document.body.textContent).not.toMatch(/NH-[0-9A-F]{6}/i);
    expect(document.body.textContent).not.toContain(PAY_ID);
  });

  it("shows team names on incidents and keeps create-incident team selector searchable even with two teams", async () => {
    const user = userEvent.setup();
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
      new DOMRect(0, 0, 1280, 400),
    );
    vi.spyOn(api, "listSupportIncidents").mockResolvedValue({
      total: 1,
      items: [
        {
          incidentId: "01a25ed2-0030-7000-8000-000000000051",
          code: "SC261215PAY01",
          title: "Gián đoạn cổng thanh toán",
          status: "OPEN",
          createdAt: "2026-12-15T01:00:00Z",
          queueNameVi: "Hỗ trợ thanh toán",
          queueNameEn: "Payment support",
          linkedTicketCount: 2,
        },
      ],
    });
    vi.spyOn(api, "listSupportIncidentQueues").mockResolvedValue([
      {
        queueId: INTAKE_ID,
        defaultIntake: true,
        nameVi: "Tiếp nhận chung",
        nameEn: "General intake",
      },
      {
        queueId: PAY_ID,
        defaultIntake: false,
        nameVi: "Hỗ trợ thanh toán",
        nameEn: "Payment support",
      },
    ]);

    renderWithProviders(<Incidents />);
    expect(await screen.findByText("Hỗ trợ thanh toán")).toBeVisible();
    expect(document.body.textContent).not.toMatch(/NH-[0-9A-F]{6}/i);

    await user.click(screen.getByRole("button", { name: "Tạo sự cố" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("combobox", { name: /Nhóm hỗ trợ/ }));

    const searchInput = await screen.findByRole("combobox", { name: "Lọc danh sách" });
    await user.type(searchInput, "thanh");

    const options = screen.getAllByRole("option");
    expect(options).toHaveLength(1);
    expect(options[0]).toHaveTextContent("Hỗ trợ thanh toán");
    expect(document.body.textContent).not.toMatch(/NH-[0-9A-F]{6}/i);
    expect(document.body.textContent).not.toContain(PAY_ID);
  });
});
