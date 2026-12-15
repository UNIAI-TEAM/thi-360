import { act, screen } from "@testing-library/react";
import * as api from "@thi360/api-client";
import { afterEach, expect, it, vi } from "vitest";
import { BreadcrumbLeafProvider, useBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { renderWithProviders } from "@/test/render";
import { Detail } from "./detail";

function BreadcrumbProbe() {
  const leaf = useBreadcrumbLeaf();
  return <span data-testid="breadcrumb-leaf">{leaf ?? ""}</span>;
}

const user = {
  id: "staff-1",
  realm: "APP",
  username: "desk.staff",
  homeUrl: "/",
  permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY", "AUDIT.VIEW"],
};

vi.mock("@/features/session/session-provider", () => ({
  useSession: () => ({ status: "ready", session: user }),
}));
vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(),
}));

const TICKET_ID = "8e012faf-b142-4eeb-bc41-d3a440da894d";

afterEach(() => {
  vi.restoreAllMocks();
  sessionStorage.clear();
});

it("messages 404 then ticket 503 keeps ticket hidden", async () => {
  const ticketRow = {
    version: 4,
    queueId: "team-1",
    ownerId: "student-1",
    ownerName: "Minh An",
    ticket: {
      ticketId: TICKET_ID,
      code: "HT261214RED01",
      state: "IN_PROGRESS" as const,
      category: "OTHER" as const,
      receivedAt: "2026-12-14T02:00:00Z",
    },
  };

  const getTicket = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue(ticketRow);
  const getMessages = vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [
      { kind: "INITIAL", messageId: "m-1", text: "Secret learner message" },
    ],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });

  const { client } = renderWithProviders(
    <BreadcrumbLeafProvider>
      <BreadcrumbProbe />
      <Detail id={TICKET_ID} />
    </BreadcrumbLeafProvider>,
  );
  expect(await screen.findByRole("heading", { name: /HT261214RED01/ })).toBeVisible();
  expect(screen.getByText("Secret learner message")).toBeVisible();
  expect(screen.getByTestId("breadcrumb-leaf")).toHaveTextContent("HT261214RED01");

  // Turn 1: ticket 200, then /messages 404 denies the shared ticket-view gate.
  getTicket.mockResolvedValueOnce(ticketRow);
  getMessages.mockRejectedValueOnce(new api.DeskHttpError(404));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
  });
  expect(await screen.findByRole("heading", { name: "Không tìm thấy trang" })).toBeVisible();

  // Turn 2: ticket 503 must keep ticket code, body, and breadcrumb hidden.
  getTicket.mockRejectedValueOnce(new api.DeskHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-ticket"] });
    await new Promise((resolve) => setTimeout(resolve, 0));
  });

  expect(getTicket).toHaveBeenCalledTimes(3);
  expect(screen.queryByRole("heading", { name: /HT261214RED01/ })).toBeNull();
  expect(screen.queryByText("Secret learner message")).toBeNull();
  expect(screen.getByTestId("breadcrumb-leaf")).toBeEmptyDOMElement();
});
