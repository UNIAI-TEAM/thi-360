import { render as renderDOM, screen } from "@testing-library/react";
import { NextIntlClientProvider } from "next-intl";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import type { ReactElement } from "react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, it, expect, vi } from "vitest";
import { Search } from "./search";
import { clearReturnSource, rememberReturnSource, useReturnPath } from "./return-link";
import { Back, clearAuditNavigationHistory, recordAuditNavigation } from "./shared";
import { SESSION_QUERY_KEY } from "@/features/session/api";
import { act, fireEvent } from "@testing-library/react";

const mocks = vi.hoisted(() => ({
  list: vi.fn(),
  session: vi.fn(),
  push: vi.fn(),
  replace: vi.fn(),
  back: vi.fn(),
}));
vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: mocks.push, replace: mocks.replace, back: mocks.back }),
}));
vi.mock("@thi360/api-client", async (importActual) => ({
  ...(await importActual<typeof import("@thi360/api-client")>()),
  listAuditEvents: mocks.list,
}));
vi.mock("@/features/session/api", () => ({
  SESSION_QUERY_KEY: ["session", "me"],
  loadSession: mocks.session,
}));

afterEach(() => {
  mocks.push.mockReset();
  mocks.replace.mockReset();
  mocks.back.mockReset();
  clearAuditNavigationHistory();
  clearReturnSource();
  history.replaceState(null, "", "/");
  sessionStorage.clear();
});

function render(view: ReactElement, locale: "en" | "vi" = "en") {
  return renderDOM(view, {
    wrapper: ({ children }) => (
      <NextIntlClientProvider
        locale={locale}
        messages={locale === "vi" ? viMessages : enMessages}
        timeZone="Asia/Ho_Chi_Minh"
      >
        {children}
      </NextIntlClientProvider>
    ),
  });
}

it("keeps a rejected account filter editable", async () => {
  mocks.session.mockResolvedValue({
    id: "viewer",
    permissions: ["AUDIT.VIEW"],
  });
  mocks.list.mockRejectedValue({ status: 400 });
  render(
    <QueryClientProvider client={new QueryClient()}>
      <Search search="actorId=typo" />
    </QueryClientProvider>,
  );
  await screen.findByRole("alert");
  const field = screen.getByLabelText("Actor ID");
  expect(field).toHaveValue("typo");
  fireEvent.change(field, { target: { value: "corrected" } });
  expect(field).toHaveValue("corrected");
  expect(screen.getByRole("button", { name: "Search" })).toBeEnabled();
});

it("carries a verified source through pagination and GET form submission", async () => {
  const source = "/questions/q1/versions",
    search = new URLSearchParams({
      targetType: "QUESTION",
      targetId: "q1",
      returnTo: source,
    });
  const ref = vi
    .spyOn(document, "referrer", "get")
    .mockReturnValue(location.origin + source);
  mocks.session.mockResolvedValue({
    id: "viewer",
    permissions: ["AUDIT.VIEW"],
  });
  mocks.list.mockResolvedValue({
    items: [],
    totalItems: 45,
    size: 20,
    page: 0,
  });
  const draw = (s: string) =>
    render(
      <QueryClientProvider client={new QueryClient()}>
        <Search search={s} />
      </QueryClientProvider>,
    );
  const first = draw(search.toString());
  const next = new URL(
    (await screen.findByRole("link", { name: "Next page" })).getAttribute("href")!,
    location.origin,
  );
  expect(next.searchParams.get("returnTo")).toBe(source);
  first.unmount();
  history.replaceState(null, "", next.pathname + next.search);
  ref.mockReturnValue(location.origin + "/audit?" + search);
  const second = draw(next.searchParams.toString());
  expect(await screen.findByRole("link", { name: "Back" })).toHaveAttribute("href", source);
  expect(new FormData(second.container.querySelector("form")!).get("returnTo")).toBe(source);
  // Find navigates on the client (no full page load) and drops empty fields from the URL.
  mocks.push.mockClear();
  fireEvent.submit(second.container.querySelector("form")!);
  expect(mocks.push).toHaveBeenCalledTimes(1);
  const pushed = new URL(mocks.push.mock.calls[0]![0] as string, location.origin);
  expect(pushed.pathname).toBe("/audit");
  expect(pushed.searchParams.get("returnTo")).toBe(source);
  expect([...pushed.searchParams.values()].every((value) => value !== "")).toBe(true);
  ref.mockRestore();
});

it("opens exact DESK filters and discards visible rows and total on live permission loss", async () => {
  const client = new QueryClient(),
    user = { id: "viewer", permissions: ["AUDIT.VIEW"] };
  mocks.session.mockResolvedValue(user);
  mocks.list.mockResolvedValue({
    items: [
      {
        id: "permitted",
        action: "REQUEST_SENT",
        actorType: "SYSTEM",
        outcome: "SUCCESS",
      },
    ],
    page: 0,
    size: 20,
    totalItems: 1,
  });
  render(
    <QueryClientProvider client={client}>
      <Search search="targetType=ATTEMPT&targetId=attempt" />
    </QueryClientProvider>,
  );
  const link = await screen.findByRole("link", { name: "Request sent" });
  expect(link.getAttribute("href")).toContain("targetId=attempt");
  expect(mocks.list.mock.calls[0]?.[1]).toMatchObject({
    targetType: "ATTEMPT",
    targetId: "attempt",
  });
  act(() => {
    client.setQueryData(SESSION_QUERY_KEY, { ...user, permissions: [] });
  });
  await screen.findByText("Unavailable with current access");
  expect(document.body.innerHTML).not.toContain("permitted");
  expect(screen.queryByText(/Direct events:/)).toBeNull();
});

it("keeps verified return source in history.state only for the same viewer", () => {
  const path = "/orders/QA01";
  const list = new URL("/audit?orderCode=QA01&page=2&returnTo=%2Forders%2FQA01", location.origin);
  const ref = vi.spyOn(document, "referrer", "get");
  function Return({ viewer }: { viewer: string }) {
    const href = useReturnPath(path, viewer);
    return href && <a href={href}>Return to source</a>;
  }
  try {
    history.replaceState(null, "", list.href);
    ref.mockReturnValue(location.origin + path);
    const initial = renderDOM(<Return viewer="A" />);
    expect(screen.getByRole("link")).toHaveAttribute("href", path);
    initial.unmount();

    // Returning via client router preserves history.state.journalSource for viewer A only.
    ref.mockReturnValue("");
    const restored = renderDOM(<Return viewer="B" />);
    expect(screen.queryByRole("link")).toBeNull();
    restored.rerender(<Return viewer="A" />);
    expect(screen.getByRole("link")).toHaveAttribute("href", path);
    restored.unmount();
  } finally {
    ref.mockRestore();
  }
});

it("uses router.back and router.replace instead of window.location when navigating back", () => {
  // SPA navigation from /audit -> /audit/events/e1 returns via router.back().
  history.replaceState(null, "", "/audit?action=LOGIN");
  recordAuditNavigation("/audit/events/e1?action=LOGIN");
  history.replaceState(null, "", "/audit/events/e1?action=LOGIN");
  const view = render(<Back href="/audit?action=LOGIN#event-e1" />);
  fireEvent.click(screen.getByRole("link", { name: "Back" }));
  expect(mocks.back).toHaveBeenCalledTimes(1);
  expect(mocks.replace).not.toHaveBeenCalled();

  // Direct open without SPA origin or matching referrer falls back to router.replace().
  mocks.back.mockReset();
  view.rerender(<Back href="/audit?action=LOGIN#event-e1" />);
  fireEvent.click(screen.getByRole("link", { name: "Back" }));
  expect(mocks.replace).toHaveBeenCalledWith("/audit?action=LOGIN#event-e1");
  expect(mocks.back).not.toHaveBeenCalled();
});

it("leaves Escape to an open menu, dialog or form field instead of navigating back", () => {
  const ref = vi
    .spyOn(document, "referrer", "get")
    .mockReturnValue(location.origin + "/audit/trace?eventId=e1");
  const handled = (e: KeyboardEvent) => e.preventDefault();
  try {
    render(
      <>
        <Back href="/audit/events/e1" />
        <div role="menu">
          <button type="button">Menu item</button>
        </div>
        <input aria-label="Filter" />
      </>,
    );
    fireEvent.keyDown(screen.getByRole("button", { name: "Menu item" }), { key: "Escape" });
    fireEvent.keyDown(screen.getByRole("textbox", { name: "Filter" }), { key: "Escape" });
    document.addEventListener("keydown", handled, { capture: true });
    fireEvent.keyDown(document.body, { key: "Escape" });
    document.removeEventListener("keydown", handled, { capture: true });
    expect(mocks.back).not.toHaveBeenCalled();

    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(mocks.back).toHaveBeenCalledTimes(1);
  } finally {
    ref.mockRestore();
  }
});

it.each([
  ["vi", "Quay lại", "Trang tiếp"],
  ["en", "Back", "Next page"],
] as const)(
  "shows %s return link after client-side Link navigation without document.referrer and keeps it across client pagination",
  async (locale, backLabel, nextLabel) => {
    const ticketId = "a2345678-1234-4567-8901-112233445566";
    const source = `/support/${ticketId}?code=${ticketId}`;
    const search = new URLSearchParams({
      targetType: "TICKET",
      targetId: ticketId,
      returnTo: source,
    });
    const ref = vi.spyOn(document, "referrer", "get").mockReturnValue("");
    mocks.session.mockResolvedValue({
      id: "viewer-a",
      permissions: ["AUDIT.VIEW"],
    });
    mocks.list.mockResolvedValue({
      items: [],
      totalItems: 45,
      size: 20,
      page: 0,
    });
    try {
      // Direct open without a recorded client navigation or referrer must not show the Back link.
      const direct = render(
        <QueryClientProvider client={new QueryClient()}>
          <Search search={search.toString()} />
        </QueryClientProvider>,
        locale,
      );
      await screen.findByRole("link", { name: nextLabel });
      expect(screen.queryByRole("link", { name: backLabel })).toBeNull();
      direct.unmount();

      // Client-side navigation via Next <Link> records the return source before navigating.
      rememberReturnSource(source);
      history.replaceState(null, "", `/audit?${search}`);
      const first = render(
        <QueryClientProvider client={new QueryClient()}>
          <Search search={search.toString()} />
        </QueryClientProvider>,
        locale,
      );
      expect(await screen.findByRole("link", { name: backLabel })).toHaveAttribute("href", source);

      // Clicking Next page via <Link> preserves the verified source even with a fresh history.state and empty referrer.
      const nextLink = await screen.findByRole("link", { name: nextLabel });
      const nextUrl = new URL(nextLink.getAttribute("href")!, location.origin);
      expect(nextUrl.searchParams.get("returnTo")).toBe(source);
      fireEvent.click(nextLink);
      first.unmount();

      history.replaceState(null, "", nextUrl.pathname + nextUrl.search);
      const second = render(
        <QueryClientProvider client={new QueryClient()}>
          <Search search={nextUrl.searchParams.toString()} />
        </QueryClientProvider>,
        locale,
      );
      expect(await screen.findByRole("link", { name: backLabel })).toHaveAttribute("href", source);

      // Submitting the search form via client router.push also preserves the return link without referrer.
      mocks.push.mockClear();
      fireEvent.submit(second.container.querySelector("form")!);
      expect(mocks.push).toHaveBeenCalledTimes(1);
      const pushed = new URL(mocks.push.mock.calls[0]![0] as string, location.origin);
      expect(pushed.searchParams.get("returnTo")).toBe(source);
      second.unmount();

      history.replaceState(null, "", pushed.pathname + pushed.search);
      const third = render(
        <QueryClientProvider client={new QueryClient()}>
          <Search search={pushed.searchParams.toString()} />
        </QueryClientProvider>,
        locale,
      );
      expect(await screen.findByRole("link", { name: backLabel })).toHaveAttribute("href", source);
      third.unmount();

      // A different viewer on the same history entry must not inherit the Back link.
      mocks.session.mockResolvedValue({
        id: "viewer-b",
        permissions: ["AUDIT.VIEW"],
      });
      const otherViewer = render(
        <QueryClientProvider client={new QueryClient()}>
          <Search search={pushed.searchParams.toString()} />
        </QueryClientProvider>,
        locale,
      );
      await screen.findByRole("link", { name: nextLabel });
      expect(screen.queryByRole("link", { name: backLabel })).toBeNull();
      otherViewer.unmount();
    } finally {
      ref.mockRestore();
    }
  },
);

it("preserves filtered order and attempt return sources across Link clicks, intermediate re-renders, and pagination without referrer", async () => {
  const ticketId = "a2345678-1234-4567-8901-112233445566";
  const context = new URLSearchParams({ supportTicket: ticketId, queue: `code=${ticketId}` });
  const ref = vi.spyOn(document, "referrer", "get").mockReturnValue("");
  mocks.session.mockResolvedValue({
    id: "viewer-a",
    permissions: ["AUDIT.VIEW"],
  });
  mocks.list.mockResolvedValue({
    items: [],
    totalItems: 45,
    size: 20,
    page: 0,
  });
  try {
    for (const { source, query } of [
      {
        source: `/orders/DH-42?${context}`,
        query: new URLSearchParams({ orderCode: "DH-42", returnTo: `/orders/DH-42?${context}` }),
      },
      {
        source: `/attempts/attempt-71?${context}`,
        query: new URLSearchParams({
          targetType: "ATTEMPT",
          targetId: "attempt-71",
          returnTo: `/attempts/attempt-71?${context}`,
        }),
      },
    ]) {
      clearReturnSource();
      history.replaceState(null, "", `/audit?${query}`);
      sessionStorage.clear();
      rememberReturnSource(source);

      const client = new QueryClient();
      const first = render(
        <QueryClientProvider client={client}>
          <Search search={query.toString()} />
        </QueryClientProvider>,
        "vi",
      );
      expect(await screen.findByRole("link", { name: "Quay lại" })).toHaveAttribute("href", source);

      // Arm pendingSource via Next page click, then trigger a re-render before the new history entry commits.
      const nextLink = await screen.findByRole("link", { name: "Trang tiếp" });
      const nextUrl = new URL(nextLink.getAttribute("href")!, location.origin);
      expect(nextUrl.searchParams.get("returnTo")).toBe(source);
      fireEvent.click(nextLink);
      fireEvent.click(screen.getByRole("button", { name: "Bộ lọc khác" }));
      first.unmount();

      // New history entry after client-side navigation must still show the exact filtered return link.
      history.replaceState(null, "", nextUrl.pathname + nextUrl.search);
      const second = render(
        <QueryClientProvider client={new QueryClient()}>
          <Search search={nextUrl.searchParams.toString()} />
        </QueryClientProvider>,
        "vi",
      );
      expect(await screen.findByRole("link", { name: "Quay lại" })).toHaveAttribute("href", source);
      second.unmount();
    }
  } finally {
    ref.mockRestore();
  }
});
