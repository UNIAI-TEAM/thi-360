import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";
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
      <EventFields
        scope="viewer"
        row={{
          id: "receipt",
          occurredAt: "2026-01-01T00:00:00Z",
          targetType: "QUESTION",
          targetId: "q",
        }}
      />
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
  render(<QueryClientProvider client={new QueryClient()}><EventFields scope="viewer" row={{
    id:"selected",targetType:"QUESTION",targetId:"q",action:"QUESTION.UPDATE",occurredAt:"2026-01-01T00:00:00Z",
  }} /></QueryClientProvider>);
  expect(await screen.findByText("Selected receipt reason")).toBeVisible();
  expect(screen.queryByText("different receipt")).toBeNull();
  expect(list.mock.calls.map(([,q])=>q.page)).toEqual([0,1]);
});
