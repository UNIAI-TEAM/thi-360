import { fireEvent, render, screen, within } from "@testing-library/react";
import { beforeEach, expect, it, vi } from "vitest";
import { Branch } from "./trace";

vi.mock("next-intl", async (importActual) => {
  const actual = await importActual<typeof import("next-intl")>();
  const messages: import("next-intl").AbstractIntlMessages = (await import("@/messages/en.json")).default;
  return {
    ...actual,
    useLocale: () => "en",
    useTranslations: (namespace?: string) =>
      actual.createTranslator({ locale: "en", messages, namespace }),
  };
});

const allowed = vi.hoisted(() => vi.fn(() => true));
beforeEach(() => {
  allowed.mockReturnValue(true);
});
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
  expect(time).toHaveTextContent("03:15:00 02/12/2026");
  expect(time?.textContent).not.toContain("GMT+07:00");
  expect(structural!.querySelector("time")).toBeNull();
  view.rerender(<Branch query={{}} step={vi.fn()} node={{ state: "RESTRICTED" }} />);
  expect(view.container.querySelector("time")).toBeNull();
  expect(view.container.innerHTML).not.toContain(at);
});
