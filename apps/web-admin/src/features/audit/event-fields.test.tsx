import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { act, render, screen, waitFor } from "@testing-library/react";
import { AuditHttpError } from "@thi360/api-client";
import { expect, it, vi } from "vitest";
import { GatedStoreProvider } from "@/lib/api/gated-query";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { EventFields } from "./event-fields";
const list = vi.hoisted(() => vi.fn());
vi.mock("next-intl", async (importActual) => {
  const actual = await importActual<typeof import("next-intl")>();
  const messages: import("next-intl").AbstractIntlMessages = (await import("@/messages/en.json")).default;
  return { ...actual, useLocale: () => "en",
    useTranslations: (namespace: string) => actual.createTranslator({ locale: "en", messages, namespace }) };
});
vi.mock("@thi360/api-client", async (actual) => ({
  ...(await actual<typeof import("@thi360/api-client")>()),
  listAuditEvents: list,
}));
it("uses the two captured content revisions at the selected receipt even when version numbers do not change", async () => {
  const before = "00000000-0000-4000-8000-000000000001",
    after = "00000000-0000-4000-8000-000000000002";
  list.mockResolvedValue({
    items: [
      { id: "later", before: { versionId: "other" } },
      {
        id: "receipt",
        before: { workingVersionNo: 1, versionId: before },
        after: {
          workingVersionNo: 1,
          versionId: after,
          contact: "never-render-this",
        },
      },
    ],
  });
  render(
    <QueryClientProvider client={new QueryClient()}>
      <GatedStoreProvider>
        <EventFields
          scope="viewer"
          row={{
            id: "receipt",
            occurredAt: "2026-01-01T00:00:00Z",
            targetType: "QUESTION",
            targetId: "q",
          }}
        />
      </GatedStoreProvider>
    </QueryClientProvider>,
  );
  expect(await screen.findByText(before)).toBeVisible();
  expect(screen.getByText(after)).toBeVisible();
  expect(document.body.textContent).not.toContain("never-render-this");
  expect(document.body.textContent).not.toContain("other");
});

it("finds the selected receipt on a later page of events sharing its target, action and timestamp", async () => {
  list.mockReset()
    .mockResolvedValueOnce({page:0, totalPages:2, items:Array.from({length:100},(_,i)=>({id:"adjacent-"+i,reason:"different receipt"}))})
    .mockResolvedValueOnce({page:1, totalPages:2, items:[{id:"selected",reason:"Selected receipt reason"}]});
  render(<QueryClientProvider client={new QueryClient()}><GatedStoreProvider><EventFields scope="viewer" row={{
    id:"selected",targetType:"QUESTION",targetId:"q",action:"QUESTION.UPDATE",occurredAt:"2026-01-01T00:00:00Z",
  }} /></GatedStoreProvider></QueryClientProvider>);
  expect(await screen.findByText("Selected receipt reason")).toBeVisible();
  expect(screen.queryByText("different receipt")).toBeNull();
  expect(list.mock.calls.map(([,q])=>q.page)).toEqual([0,1]);
});

it("AC-1: EventFields nghe audit.feed (60s healthy + signal refetch, 15s unhealthy)", async () => {
  const hub = createControllableRealtimeHub("healthy");
  list
    .mockReset()
    .mockResolvedValueOnce({
      page: 0,
      totalPages: 1,
      items: [{ id: "ev-rt", reason: "Reason before SSE" }],
    })
    .mockResolvedValue({
      page: 0,
      totalPages: 1,
      items: [{ id: "ev-rt", reason: "Reason after SSE" }],
    });

  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <RealtimeProvider hub={hub}>
      <QueryClientProvider client={client}>
        <GatedStoreProvider>
          <EventFields
            scope="viewer"
            row={{
              id: "ev-rt",
              targetType: "QUESTION",
              targetId: "q",
              action: "QUESTION.UPDATE",
              occurredAt: "2026-01-01T00:00:00Z",
            }}
          />
        </GatedStoreProvider>
      </QueryClientProvider>
    </RealtimeProvider>,
  );

  expect(await screen.findByText("Reason before SSE")).toBeVisible();
  expect(hub.listenerCount("audit.feed")).toBe(1);

  const query = client
    .getQueryCache()
    .findAll({ queryKey: ["journal", "viewer", "published-fields"] })
    .find((q) => q.observers.length > 0);
  expect(query?.observers[0]?.options.refetchInterval).toBe(60_000);

  act(() => {
    hub.emit("audit.feed");
  });
  expect(await screen.findByText("Reason after SSE")).toBeVisible();

  act(() => {
    hub.setHealth("unhealthy");
  });
  await waitFor(() => {
    expect(query?.observers[0]?.options.refetchInterval).toBe(15_000);
  });

  // R1-4: 403 ẩn chi tiết trường sự kiện, 503 vẫn giữ ẩn cho tới 200 mới.
  list.mockRejectedValueOnce(new AuditHttpError(403, undefined));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "viewer", "published-fields"] });
  });
  await waitFor(() => expect(screen.queryByText("Reason after SSE")).toBeNull());

  list.mockRejectedValueOnce(new AuditHttpError(503, undefined));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "viewer", "published-fields"] });
  });
  expect(screen.queryByText("Reason after SSE")).toBeNull();

  list.mockResolvedValue({
    page: 0,
    totalPages: 1,
    items: [{ id: "ev-rt", reason: "Reason recovered" }],
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["journal", "viewer", "published-fields"] });
  });
  expect(await screen.findByText("Reason recovered")).toBeVisible();
});
