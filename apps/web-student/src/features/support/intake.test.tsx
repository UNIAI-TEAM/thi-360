import { fireEvent, screen, waitFor } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import * as session from "@/features/session/api";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import { renderWithProviders } from "@/test/render";
import en from "@/messages/en.json";
import { SupportWorkspace } from "./workspace";
import { openJournal } from "./submission";

vi.mock("next/navigation", () => ({ usePathname: () => "/account/support", useRouter: () => ({}), useSearchParams: () => new URLSearchParams() }));

function fixture(initial: number | boolean, deadline: string | null = null) {
  const marker = crypto.randomUUID();
  document.cookie = "thi360_xsrf=" + marker + "; path=/";
  vi.spyOn(session, "loadOptionalSession").mockResolvedValue(STUDENT_SESSION);
  vi.spyOn(session, "loadSession").mockResolvedValue(STUDENT_SESSION);
  const ticket = { ticketId: crypto.randomUUID(), code: "HT260101TST001", category: "OTHER", state: "NEW", receivedAt: "2026-01-01T00:00:00Z",
    latestVisibleAt: "2026-01-02T01:00:00Z", publicDeadlineAt: deadline, relatedTicketId: null, source: null,
    internalDeadlineAt: "2026-01-06T00:00:00Z" };
  const state = { decision: initial, writes: 0, reads: 0 };
  vi.spyOn(globalThis, "fetch").mockImplementation(async input => {
    const request = input as Request;
    const path = new URL(request.url).pathname;
    if (request.method !== "GET") { state.writes++; return Response.json({}, {status: 500}); }
    if (path.endsWith("/intake-state")) {
      state.reads++;
      expect(request.cache).toBe("no-store");
      return typeof state.decision === "boolean" ? Response.json({ intakeAllowed: state.decision }) :
        Response.json({}, { status: state.decision });
    }
    if (path.endsWith("/tickets")) return Response.json({items:[ticket], nextCursor:null});
    if (path.endsWith("/" + ticket.ticketId)) return Response.json(ticket);
    if (path.endsWith("/messages")) return Response.json({items:[], nextCursor:null});
    if (path.endsWith("/sources")) return Response.json([]);
    if (path.endsWith("/exams")) return Response.json({items:[]});
    throw new Error(path);
  });
  return { state, ticket, marker };
}
const options = { locale: "en", messages: en };

it.each([false, true])("renders only public ticket times on list and detail (deadline present: %s)", async hasDeadline => {
  const {ticket} = fixture(false, hasDeadline ? "2026-01-04T00:00:00Z" : null);
  for (const view of ["list", "detail"] as const) {
    const page = renderWithProviders(<SupportWorkspace screen={view === "detail" ? {view, id:ticket.ticketId} : {view}}/>, options);
    expect(await screen.findAllByText(ticket.code, { exact: false })).not.toHaveLength(0);
    expect(screen.queryByText(ticket.ticketId)).toBeNull();
    await screen.findByText(en.supportFlow.closed);
    expect(page.container.querySelectorAll("time")).toHaveLength(hasDeadline ? 3 : 2);
    expect(page.container.querySelector('time[datetime="' + ticket.latestVisibleAt + '"]')).toBeVisible();
    expect(page.container.querySelector('time[datetime="' + ticket.internalDeadlineAt + '"]')).toBeNull();
    if (hasDeadline) expect(page.container.querySelector('time[datetime="' + ticket.publicDeadlineAt + '"]')).toBeVisible();
    else if (view === "detail") expect(screen.getByText(en.supportFlow.deadlineUnavailable)).toBeVisible();
    else expect(screen.queryByText(en.supportFlow.deadlineUnavailable)).toBeNull();
    expect(screen.queryByRole("textbox")).toBeNull();
    expect(screen.queryByRole("link",{name:en.supportFlow.submit})).toBeNull();
    page.unmount();
  }
});
it("removes the account and every write control when the intake read returns 401", async () => {
  fixture(401);
  renderWithProviders(<SupportWorkspace screen={{ view:"new" }}/>, options);
  await screen.findByText(en.supportFlow.expired, {exact:false});
  expect(screen.queryByText(STUDENT_SESSION.username)).toBeNull();
  expect(screen.queryByRole("textbox")).toBeNull();
});
it("offers retry when admission is unavailable and opens only after a fresh allowed response", async () => {
  const {state} = fixture(503);
  renderWithProviders(<SupportWorkspace screen={{view:"new"}}/>, options);
  const retry = await screen.findByRole("button",{name:en.supportFlow.retry});
  expect(screen.queryByRole("textbox")).toBeNull();
  state.decision = true;
  fireEvent.click(retry);
  await waitFor(() => expect(screen.getByRole("textbox")).toBeEnabled());
  expect(state.reads).toBe(2);
});
it.each([false, 503, 401])("rechecks stale permission at POST and keeps the original draft (%s)", async decision => {
  const {state, marker} = fixture(true);
  renderWithProviders(<SupportWorkspace screen={{view:"new"}}/>, options);
  await waitFor(() => expect(screen.getByRole("textbox")).toBeEnabled());
  fireEvent.change(screen.getByRole("combobox"), {target:{value:"OTHER"}});
  fireEvent.change(screen.getByRole("textbox"), {target:{value:"private draft"}});
  state.decision = decision;
  fireEvent.click(screen.getByRole("button",{name:en.supportFlow.submit}));
  const expected = decision === false ? en.supportFlow.closed : decision === 401 ? en.supportFlow.expired : en.supportFlow.failed;
  await screen.findByText(expected, {exact:false});
  expect(screen.queryByRole("textbox")).toBeNull();
  expect(state.writes).toBe(0);
  expect(state.reads).toBe(2);
  const journal = await openJournal(STUDENT_SESSION.id, marker, "new:");
  expect((await journal.draft.read())?.text).toBe("private draft");
});
it("blocks a selected file at the transport when intake closes after the form opens", async () => {
  const {state} = fixture(true);
  renderWithProviders(<SupportWorkspace screen={{view:"new"}}/>, options);
  await waitFor(() => expect(screen.getByRole("textbox")).toBeEnabled());
  state.decision = false;
  fireEvent.change(screen.getByLabelText(en.supportFlow.files), {target:{files:[new File(["a"], "proof.pdf", {type:"application/pdf"})]}});
  await screen.findByText(en.supportFlow.closed);
  expect(state.writes).toBe(0);
  expect(screen.queryByLabelText(en.supportFlow.files)).toBeNull();
});
it("allows an authenticated write only after a second no-store intake decision", async () => {
  const {state} = fixture(true);
  renderWithProviders(<SupportWorkspace screen={{view:"new"}}/>, options);
  await waitFor(() => expect(screen.getByRole("textbox")).toBeEnabled());
  fireEvent.change(screen.getByRole("combobox"), {target:{value:"OTHER"}});
  fireEvent.change(screen.getByRole("textbox"), {target:{value:"authorized command"}});
  fireEvent.click(screen.getByRole("button",{name:en.supportFlow.submit}));
  await waitFor(() => expect(state.writes).toBe(1));
  expect(state.reads).toBe(2);
});
