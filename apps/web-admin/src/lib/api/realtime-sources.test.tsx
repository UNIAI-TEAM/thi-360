import { act, screen, waitFor } from "@testing-library/react";
import { DeskHttpError } from "@thi360/api-client";
import { describe, expect, it } from "vitest";
import { renderWithProviders } from "@/test/render";
import { gatedSourceFetch, useGatedQuery } from "./gated-query";
import { REALTIME_SOURCES } from "./realtime-sources";

describe("REALTIME_SOURCES gating", () => {
  it("late 2xx started before denial stays hidden", async () => {
    const resourceId = "ticket-late-2xx";
    const ticketSource = REALTIME_SOURCES.deskTicket.source(resourceId);
    const messagesSource = REALTIME_SOURCES.deskTicketMessages.source(resourceId);
    const lateTicket = Promise.withResolvers<{ code: string }>();

    function Probe() {
      const query = useGatedQuery({
        source: ticketSource,
        spec: REALTIME_SOURCES.deskTicket,
        queryKey: ["probe-late-2xx", resourceId],
        queryFn: () => lateTicket.promise,
        retry: false,
      });
      return (
        <div data-testid="probe" data-status={query.status}>
          {query.data?.code ?? "HIDDEN"}
        </div>
      );
    }

    const { client } = renderWithProviders(<Probe />);

    await expect(
      gatedSourceFetch(client, messagesSource, async () => {
        throw new DeskHttpError(404);
      }),
    ).rejects.toBeInstanceOf(DeskHttpError);

    await act(async () => {
      lateTicket.resolve({ code: "HT-STALE-LATE-2XX" });
    });
    await waitFor(() =>
      expect(screen.getByTestId("probe")).toHaveAttribute("data-status", "success"),
    );

    expect(screen.getByTestId("probe")).toHaveTextContent("HIDDEN");
    expect(screen.queryByText("HT-STALE-LATE-2XX")).toBeNull();
  });
});
