import { expect, it, vi } from "vitest";
import Link from "next/link";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { SupportHttpError } from "@thi360/api-client";
import * as sourceReads from "./entry-source";
import userEvent from "@testing-library/user-event";
import { renderWithProviders } from "@/test/render";
import { openJournal, supportApi } from "./submission";
import { SupportForm } from "./support-form";

const router = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router, usePathname: () => "/account/support/new" }));

/** Hộp xác nhận bỏ nội dung của app (thay window.confirm). */
async function answerLeave(choice: "Bỏ nội dung" | "Tiếp tục soạn") {
  const dialog = await screen.findByRole("dialog");
  fireEvent.click(within(dialog).getByRole("button", { name: choice }));
  await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
}

async function mount(ticketId?: string, context: Pick<Parameters<typeof SupportForm>[0], "from" | "initialKind" | "initialSource"> = {}) {
  sessionStorage.clear();
  document.cookie = "thi360_xsrf=form-session; path=/";
  const journal = await openJournal("owner", "form-session", ticketId ?? "new");
  const api = supportApi("form-session");
  const lookup = vi.spyOn(api,"listMySupportSources").mockResolvedValue([]);
  const authorize = vi.fn(async () => {});
  const sent = vi.fn();
  const view = renderWithProviders(<><a href="#student-work">Skip</a><Link href="/account/support">Leave</Link>
    <SupportForm {...context} owner="owner" api={api} journal={journal} authorize={authorize} denied={() => {}} cancel={() => {}} onSent={sent} ticketId={ticketId}/></>);
  const submit = await screen.findByRole("button", { name: ticketId ? "Gửi bổ sung" : "Gửi yêu cầu" });
  await waitFor(() => expect(submit).toBeEnabled());
  return { journal, api, authorize, sent, submit, lookup, view };
}
it("focuses the missing field and preserves the description without dispatching", async () => {
  const { authorize, submit } = await mount();
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("Mô tả", { exact: false }), "Mất kết nối");
  await user.click(submit);
  const category = screen.getByLabelText("Loại vấn đề", { exact: false });
  expect(category).toHaveFocus();
  expect(category).toHaveAccessibleDescription(screen.getByRole("alert").textContent!);
  expect(category).toHaveAttribute("aria-invalid","true");
  expect(screen.getByRole("textbox")).toHaveValue("Mất kết nối");
  await user.selectOptions(category,"OTHER");
  await waitFor(()=>expect(category).toHaveAttribute("aria-invalid","false"));
  expect(category).not.toHaveAttribute("aria-describedby");
  expect(authorize).not.toHaveBeenCalled();
  expect(screen.queryByRole("option", { name: "Nội dung AI" })).not.toBeInTheDocument();
});
it("does not dispatch after a preflight failure", async () => {
  const { authorize, api, journal, submit } = await mount("e18a59a6-ec34-4c72-b69e-bae3c06f1609");
  const post = vi.spyOn(api,"addMySupportMessage");
  authorize.mockRejectedValueOnce(new TypeError("offline"));
  await userEvent.type(screen.getByRole("textbox"), "nội dung gốc");
  await userEvent.click(submit);
  expect(await screen.findByRole("alert")).toBeVisible();
  expect(await journal.read()).toBeNull(); expect(post).not.toHaveBeenCalled();
});
it("locks a dispatched body across duplicate clicks and resumes only that intent after transport loss", async () => {
  const { api, journal, submit, sent } = await mount("e18a59a6-ec34-4c72-b69e-bae3c06f1609");
  const post = vi.spyOn(api,"addMySupportMessage").mockRejectedValue(new TypeError("lost response"));
  await userEvent.type(screen.getByRole("textbox"), "nội dung gốc");
  await userEvent.dblClick(submit);
  const check = await screen.findByRole("button",{ name: "Kiểm tra lần gửi" });
  expect(post).toHaveBeenCalledTimes(1);
  expect(screen.queryByRole("textbox")).not.toBeInTheDocument();
  await userEvent.click(check);
  expect(post).toHaveBeenCalledTimes(2);
  expect(post.mock.calls[1]).toEqual([...post.mock.calls[0]!.slice(0,2), "resume"]);
  expect((await journal.read())?.kind).toBe("message");
  expect(sent).not.toHaveBeenCalled();
});

it("unlocks a rejected replay only after the owner's receipt confirms it was not recorded", async () => {
  const ticket = crypto.randomUUID();
  const { api, journal, submit } = await mount(ticket);
  const post = vi.spyOn(api, "addMySupportMessage").mockRejectedValueOnce(new TypeError("offline"))
    .mockRejectedValueOnce(new SupportHttpError(404, undefined)).mockRejectedValueOnce(new SupportHttpError(400, undefined))
    .mockRejectedValueOnce(new TypeError("offline"));
  const lookup = vi.spyOn(api, "getMySupportMessageReceipt").mockRejectedValueOnce(new TypeError("offline"));
  await userEvent.type(screen.getByRole("textbox"), "original"); await userEvent.click(submit);
  await userEvent.click(await screen.findByRole("button", { name: "Kiểm tra lần gửi" }));
  expect(screen.queryByRole("textbox")).toBeNull();
  const key = post.mock.calls[0]![1].messageKey;
  lookup.mockResolvedValueOnce({ result: "NOT_RECORDED", messageKey: key, ticketId: ticket, messageId: null, receivedAt: null, fileIds: [] });
  await userEvent.click(screen.getByRole("button", { name: "Kiểm tra lần gửi" }));
  expect(await screen.findByRole("textbox")).toHaveValue("original");
  expect(await journal.read()).toBeNull();
  await userEvent.type(screen.getByRole("textbox"), " corrected");
  await userEvent.click(screen.getByRole("button", { name: "Gửi bổ sung" }));
  await waitFor(() => expect(post.mock.lastCall?.[1].text).toBe("original corrected"));
});

it("keeps the saved draft on skip, modified, and cancelled navigation", async () => {
  const { journal } = await mount();
  await userEvent.type(screen.getByRole("textbox"), "unsent");
  await waitFor(async () => expect((await journal.draft.read())?.text).toBe("unsent"));
  const clear = vi.spyOn(journal.draft, "clear");
  router.push.mockClear();
  const leave = screen.getByText("Leave");
  function cancelBrowser(event: Event) { event.preventDefault(); }
  document.addEventListener("click", cancelBrowser);
  try {
    fireEvent.click(screen.getByText("Skip")); fireEvent.click(leave, { ctrlKey: true }); fireEvent.click(leave, { metaKey: true });
    leave.setAttribute("target", "_blank"); fireEvent.click(leave); leave.removeAttribute("target");
    expect(screen.queryByRole("dialog")).toBeNull();
    fireEvent.click(leave); await answerLeave("Tiếp tục soạn");
    expect(clear).not.toHaveBeenCalled(); expect(router.push).not.toHaveBeenCalled();
    fireEvent.click(leave); await answerLeave("Bỏ nội dung");
    expect(router.push).toHaveBeenCalledWith("/account/support"); expect(clear).not.toHaveBeenCalled();
    window.dispatchEvent(new Event("pagehide")); expect(clear).toHaveBeenCalledOnce();
  } finally { document.removeEventListener("click", cancelBrowser); }
});

it("preserves a newer edit when a confirmed link did not leave the document", async () => {
  const { journal } = await mount();
  const keepTestDocument = (event: Event) => event.preventDefault();
  document.addEventListener("click", keepTestDocument);
  try {
    const field = screen.getByRole("textbox");
    await userEvent.type(field, "draft");
    fireEvent.click(screen.getByText("Leave")); await answerLeave("Bỏ nội dung");
    await userEvent.type(field, " kept");
    await waitFor(async () => expect((await journal.draft.read())?.text).toBe("draft kept"));
    window.dispatchEvent(new Event("pagehide"));
    expect((await journal.draft.read())?.text).toBe("draft kept");
  } finally { document.removeEventListener("click", keepTestDocument); }
});

it.each(["delayed", "parent-first"] as const)("discards once after confirmed full navigation (%s)", async order => {
  let unmount = () => {};
  function hideWorkspace() { unmount(); }
  if (order === "parent-first") window.addEventListener("pagehide", hideWorkspace);
  const { journal, view } = await mount();
  unmount = view.unmount;
  const clear = vi.spyOn(journal.draft, "clear");
  router.push.mockClear();
  const keepTestDocument = (event: Event) => event.preventDefault();
  document.addEventListener("click", keepTestDocument);
  try {
    await userEvent.type(screen.getByRole("textbox"), "discard me");
    await waitFor(async () => expect((await journal.draft.read())?.text).toBe("discard me"));
    fireEvent.click(screen.getByText("Leave")); await answerLeave("Bỏ nội dung");
    expect(router.push).toHaveBeenCalledOnce();
    await new Promise(resolve => setTimeout(resolve, 0));
    expect(clear).not.toHaveBeenCalled();
    window.dispatchEvent(new Event("pagehide")); window.dispatchEvent(new Event("pagehide"));
    expect(clear).toHaveBeenCalledTimes(1);
    const reopened = await openJournal("owner", "form-session", "new");
    expect(await reopened.draft.read()).toBeNull();
  } finally {
    document.removeEventListener("click", keepTestDocument);
    window.removeEventListener("pagehide", hideWorkspace);
  }
});

it.each([true, false])("does not drop an entry missing from the suggestion page (visible: %s)", async (visible) => {
  const id = crypto.randomUUID();
  let finish!: (value: string | null) => void;
  const read = vi.spyOn(sourceReads,"readEntrySource").mockImplementation(() => new Promise(resolve => { finish = resolve; }));
  try {
    const { api, submit } = await mount(undefined, { initialKind: "ORDER", initialSource: id, from: "/account/orders/DH1" });
    const post = vi.spyOn(api, "createSupportTicket").mockRejectedValue(new TypeError("offline"));
    await userEvent.type(screen.getByRole("textbox"), "help"); await userEvent.click(submit);
    expect(post).not.toHaveBeenCalled();
    finish(visible ? "DH1" : null);
    if (visible) {
      await screen.findByRole("option", { name: "DH1" }); await userEvent.click(submit);
      await waitFor(() => expect(post.mock.calls[0]?.[0].source).toEqual({ kind: "ORDER", id }));
    } else {
      await screen.findByRole("option", { name: "Không tải được đối tượng liên quan." });
      await userEvent.click(submit); expect(post).not.toHaveBeenCalled();
      await userEvent.selectOptions(screen.getByLabelText("Thông tin liên quan"), "");
      await userEvent.click(submit);
      await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
      expect(post.mock.calls[0]![0]).not.toHaveProperty("source");
    }
  } finally { read.mockRestore(); }
});

it("asks with the app dialog before discarding a dirty draft and keeps it on Keep editing", async () => {
  const cancel = vi.fn();
  sessionStorage.clear();
  document.cookie = "thi360_xsrf=form-session; path=/";
  const journal = await openJournal("owner", "form-session", "new");
  const api = supportApi("form-session");
  vi.spyOn(api, "listMySupportSources").mockResolvedValue([]);
  const confirm = vi.spyOn(window, "confirm");
  renderWithProviders(<SupportForm owner="owner" api={api} journal={journal} authorize={async () => {}} denied={() => {}} cancel={cancel} onSent={() => {}}/>);
  await waitFor(() => expect(screen.getByRole("button", { name: "Gửi yêu cầu" })).toBeEnabled());
  await userEvent.type(screen.getByRole("textbox"), "nháp");
  fireEvent.click(screen.getByRole("button", { name: "Bỏ nháp" }));
  await answerLeave("Tiếp tục soạn");
  expect(cancel).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole("button", { name: "Bỏ nháp" }));
  await answerLeave("Bỏ nội dung");
  expect(cancel).toHaveBeenCalledOnce();
  expect(confirm).not.toHaveBeenCalled();
  confirm.mockRestore();
});

it("renders human-readable source labels or localized kind fallbacks instead of raw UUIDs (UNI-3326)", async () => {
  const orderId1 = "11111111-1111-4111-8111-111111111111";
  const orderId2 = "22222222-2222-4222-8222-222222222222";
  const { lookup } = await mount();
  lookup.mockImplementation(async (kind) =>
    kind === "ORDER"
      ? [
          { kind: "ORDER", id: orderId1, label: "DH-20261214-0001" },
          { kind: "ORDER", id: orderId2 },
        ]
      : [],
  );

  const user = userEvent.setup();
  await user.selectOptions(screen.getByLabelText("Loại vấn đề", { exact: false }), "ORDER");

  expect(await screen.findByRole("option", { name: "DH-20261214-0001" })).toBeInTheDocument();
  expect(screen.getByRole("option", { name: "Đơn hàng #2" })).toBeInTheDocument();
  expect(screen.queryByRole("option", { name: orderId1 })).not.toBeInTheDocument();
  expect(screen.queryByRole("option", { name: orderId2 })).not.toBeInTheDocument();
});

it("uses a numberless kind fallback for entry source when entry label falls back to raw UUID", async () => {
  const attemptId = "33333333-3333-4333-8333-333333333333";
  const read = vi.spyOn(sourceReads, "readEntrySource").mockResolvedValue(attemptId);
  try {
    await mount(undefined, { initialKind: "ATTEMPT", initialSource: attemptId, from: "/history" });
    const sourceSelect = screen.getByLabelText("Thông tin liên quan");
    expect(await within(sourceSelect).findByRole("option", { name: "Lượt thi" })).toBeInTheDocument();
    expect(within(sourceSelect).queryByRole("option", { name: "Lượt thi #1" })).not.toBeInTheDocument();
    expect(within(sourceSelect).queryByRole("option", { name: attemptId })).not.toBeInTheDocument();
  } finally {
    read.mockRestore();
  }
});
