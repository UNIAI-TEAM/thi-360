import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import * as api from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { beforeEach, expect, it, vi } from "vitest";
import { GatedStoreProvider } from "@/lib/api/gated-query";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { Branch, Trace } from "./trace";

vi.mock("next-intl", async (importActual) => {
  const actual = await importActual<typeof import("next-intl")>();
  const messages: import("next-intl").AbstractIntlMessages = (await import("@/messages/en.json")).default;
  return {
    ...actual,
    useLocale: () => "en",
    useFormatter: () => ({ number: (value: number) => String(value) }),
    useTranslations: (namespace?: string) =>
      actual.createTranslator({ locale: "en", messages, namespace }),
  };
});

const allowed = vi.hoisted(() => vi.fn(() => true));
beforeEach(() => {
  allowed.mockReturnValue(true);
});
vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), back: vi.fn() }),
}));
vi.mock("@/features/session/session-provider", () => ({
  usePermissions: () => ({ can: allowed }),
}));

it("opens the exact order code only while the order destination is visible", () => {
  const edge = {
    to: { kind: "ORDER" as const, id: "bound-order-id" },
    evidenceId: "payment-receipt",
    destinationOrderCode: "DH-043",
    targetLabel: "DH-043",
  };
  const branch = (e: typeof edge | Omit<typeof edge, "destinationOrderCode" | "targetLabel">) => (
    <Branch node={{ state: "PRESENT", targets: [e.to], edges: [e] }} query={{}} step={vi.fn()} />
  );
  allowed.mockReturnValue(true);
  const view = render(branch(edge));
  expect(screen.getByRole("link")).toHaveAttribute("href", "/orders/DH-043");
  view.rerender(branch({ to: edge.to, evidenceId: edge.evidenceId }));
  expect(screen.queryByRole("link")).toBeNull();
  allowed.mockReturnValue(false);
  view.rerender(branch(edge));
  expect(screen.queryByRole("link")).toBeNull();
  expect(view.container.textContent).not.toContain(edge.to.id);
  expect(screen.getByText("Restricted")).toBeVisible();
  expect(
    screen.getByText("Your current permissions do not allow viewing records in this branch."),
  ).toBeVisible();
  allowed.mockReturnValue(true);
});

it("drops all target controls when a visible branch is replaced by a terminal with explanation", () => {
  const step = vi.fn(),
    q = { direction: "REVERSE" as const, after: "anchor" };
  const view = render(
    <Branch
      step={step}
      query={q}
      node={{
        state: "PRESENT",
        targets: [{ kind: "ATTEMPT", id: "private-target" }],
        edges: [
          {
            to: { kind: "ATTEMPT", id: "private-target" },
            evidenceId: "receipt",
          },
        ],
      }}
    />,
  );
  expect(screen.getByRole("link")).toHaveAttribute("href", "/attempts/private-target");
  fireEvent.click(screen.getByRole("button", { name: "Continue trace" }));
  expect(step).toHaveBeenCalledWith({
    direction: "REVERSE",
    via: ["ATTEMPT:receipt:private-target:anchor"],
  });
  for (const state of [
    "RESTRICTED",
    "MISSING_SOURCE",
    "NOT_YET",
    "NOT_APPLICABLE",
  ] as const) {
    view.rerender(<Branch step={step} query={q} node={{ state }} />);
    expect(view.container.innerHTML).not.toContain("private-target");
    expect(screen.queryByRole("link")).toBeNull();
    expect(screen.queryByRole("button")).toBeNull();
  }
});

it("renders readable relation title, explanation, business target, version, status, actions, and collapsible technical details", () => {
  const dest = { kind: "ORDER" as const, id: "order-id", version: 0 };
  const view = render(
    <Branch
      query={{}}
      step={vi.fn()}
      node={{
        state: "PRESENT",
        targets: [dest],
        edges: [
          {
            to: dest,
            evidenceId: "receipt",
            relation: "GRANT_CREATED",
            destinationOrderCode: "DH-32",
            targetLabel: "DH-32",
          },
        ],
        unavailable: [{ state: "NOT_YET" }],
      }}
    />,
  );
  const row = within(screen.getByRole("list")).getByRole("listitem");
  expect(within(row).getByRole("heading", { name: "Entitlement granted" })).toBeVisible();
  expect(within(row).getByText("Created from purchased order")).toBeVisible();
  expect(within(row).getByText("Order")).toBeVisible();
  expect(within(row).getByText("DH-32")).toBeVisible();
  expect(within(row).getByText("Version 0")).toBeVisible();
  expect(within(row).getByText("Recorded link")).toBeVisible();
  expect(within(row).getByRole("link", { name: "Open target" })).toHaveAttribute(
    "href",
    "/orders/DH-32",
  );
  expect(within(row).getByRole("button", { name: "Continue trace" })).toBeVisible();
  // Raw code is never shown in the card.
  expect(row).not.toHaveTextContent("GRANT_CREATED");
  // Raw UUID lives inside collapsible technical details.
  const details = row.querySelector("details")!;
  expect(details).not.toHaveAttribute("open");
  expect(details).toHaveTextContent("order-id");
  expect(details).toHaveTextContent("v0");

  expect(screen.getByText("Not yet available")).toBeVisible();
  expect(screen.getByText("No downstream link has occurred yet.")).toBeVisible();

  view.rerender(<Branch query={{}} step={vi.fn()} node={{ state: "RESTRICTED" }} />);
  expect(screen.getByText("Restricted")).toBeVisible();
  expect(view.container).not.toHaveTextContent(/Entitlement granted|order-id|Recorded link/);
});

it("removes even a previously visible attempt while the chain is being revalidated", () => {
  const props = {
    query: {},
    step: vi.fn(),
    node: {
      state: "PRESENT" as const,
      targets: [],
      edges: [
        {
          evidenceId: "old-receipt",
          to: { kind: "ATTEMPT" as const, id: "revoked-id" },
        },
      ],
    },
  };
  allowed.mockReturnValue(true);
  const view = render(<Branch {...props} />);
  expect(screen.getByRole("link")).toHaveAttribute("href", "/attempts/revoked-id");
  allowed.mockReturnValue(false);
  view.rerender(<Branch {...props} />);
  expect(view.container.innerHTML).not.toContain("revoked-id");
  expect(screen.getByText("Restricted")).toBeVisible();
});

it("displays only the time supplied for the visible edge and clears it on restriction", () => {
  const at = "2026-12-01T20:15:00Z";
  const to = { kind: "ORDER" as const, id: "order-id" };
  const view = render(
    <Branch
      query={{}}
      step={vi.fn()}
      node={{
        state: "PRESENT",
        targets: [to],
        edges: [
          { to, evidenceId: "receipt", relation: "GRANT_CREATED", evidenceOccurredAt: at },
          { to, evidenceId: "order-binding", relation: "PAYMENT_ORDER" },
        ],
      }}
    />,
  );
  const [recorded, structural] = screen.getAllByRole("listitem");
  expect(recorded).toHaveTextContent("Entitlement granted");
  expect(recorded).not.toHaveTextContent("GRANT_CREATED");
  expect(structural).toHaveTextContent("Paid order");
  expect(structural).not.toHaveTextContent("PAYMENT_ORDER");
  const time = recorded!.querySelector("time");
  expect(time).toHaveAttribute("datetime", at);
  expect(time).toHaveTextContent("02/12/2026 03:15:00");
  expect(time?.textContent).not.toContain("GMT+07:00");
  expect(structural!.querySelector("time")).toBeNull();
  view.rerender(<Branch query={{}} step={vi.fn()} node={{ state: "RESTRICTED" }} />);
  expect(view.container.querySelector("time")).toBeNull();
  expect(view.container.innerHTML).not.toContain(at);
});

it("AC-1: Trace với eventId hợp lệ nghe audit.feed (60s healthy + signal refetch, 15s unhealthy); #33 Gate /me giữ 15s không subscribe hub", async () => {
  const hub = createControllableRealtimeHub("healthy");
  const eventId = "01a25523-bc09-7d67-9441-70634ae25587";
  const fetchSpy = vi.spyOn(globalThis, "fetch").mockResolvedValue(
    new Response(
      JSON.stringify({
        id: "aud-1",
        username: "auditor",
        fullName: "Kiểm soát",
        realm: "APP",
        access: "MANAGE",
        homeUrl: "/",
        permissions: ["AUDIT.VIEW"],
      }),
      { status: 200, headers: { "Content-Type": "application/json" } },
    ),
  );
  const chainSpy = vi.spyOn(api, "openAuditEventChain").mockResolvedValue({
    state: "PRESENT",
    targets: [{ kind: "ORDER", id: "ord-before" }],
    edges: [
      {
        to: { kind: "ORDER", id: "ord-before" },
        evidenceId: "ev-1",
        relation: "GRANT_CREATED",
        destinationOrderCode: "DH-BEFORE",
        targetLabel: "DH-BEFORE",
      },
    ],
  });

  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  try {
    render(
      <RealtimeProvider hub={hub}>
        <QueryClientProvider client={client}>
          <GatedStoreProvider>
            <Trace search={`eventId=${eventId}`} />
          </GatedStoreProvider>
        </QueryClientProvider>
      </RealtimeProvider>,
    );

    expect(await screen.findByText("DH-BEFORE")).toBeVisible();
    // Chỉ có 1 listener (audit.feed của Trace); Gate /me (#33) không đăng ký vào hub.
    expect(hub.listenerCount("audit.feed")).toBe(1);
    expect(hub.listenerCount()).toBe(1);

    const meQuery = client
      .getQueryCache()
      .findAll({ queryKey: ["session", "me"] })
      .find((q) => q.observers.length > 0);
    expect(meQuery?.observers[0]?.options.refetchInterval).toBe(15_000);

    const chainQuery = client
      .getQueryCache()
      .findAll({ queryKey: ["journal"] })
      .find((q) => q.queryKey[2] === "chain" && q.observers.length > 0);
    expect(chainQuery?.observers[0]?.options.refetchInterval).toBe(60_000);

    chainSpy.mockResolvedValue({
      state: "PRESENT",
      targets: [{ kind: "ORDER", id: "ord-after" }],
      edges: [
        {
          to: { kind: "ORDER", id: "ord-after" },
          evidenceId: "ev-2",
          relation: "GRANT_CREATED",
          destinationOrderCode: "DH-AFTER",
          targetLabel: "DH-AFTER",
        },
      ],
    });
    act(() => {
      hub.emit("audit.feed");
    });
    expect(await screen.findByText("DH-AFTER")).toBeVisible();

    act(() => {
      hub.setHealth("unhealthy");
    });
    await waitFor(() => {
      expect(chainQuery?.observers[0]?.options.refetchInterval).toBe(15_000);
    });

    // R1-4: 403 ẩn chuỗi sự kiện, 503 tiếp theo giữ ẩn cho đến 200 mới.
    chainSpy.mockRejectedValueOnce(new api.AuditHttpError(403, undefined));
    await act(async () => {
      await client.refetchQueries({ queryKey: ["journal"] });
    });
    await waitFor(() => expect(screen.queryByText("DH-AFTER")).toBeNull());

    chainSpy.mockRejectedValueOnce(new api.AuditHttpError(503, undefined));
    await act(async () => {
      await client.refetchQueries({ queryKey: ["journal"] });
    });
    expect(screen.queryByText("DH-AFTER")).toBeNull();

    chainSpy.mockResolvedValue({
      state: "PRESENT",
      targets: [{ kind: "ORDER", id: "ord-rec" }],
      edges: [
        {
          to: { kind: "ORDER", id: "ord-rec" },
          evidenceId: "ev-3",
          relation: "GRANT_CREATED",
          destinationOrderCode: "DH-RECOVERED",
          targetLabel: "DH-RECOVERED",
        },
      ],
    });
    await act(async () => {
      await client.refetchQueries({ queryKey: ["journal"] });
    });
    expect(await screen.findByText("DH-RECOVERED")).toBeVisible();
  } finally {
    fetchSpy.mockRestore();
    chainSpy.mockRestore();
  }
});
