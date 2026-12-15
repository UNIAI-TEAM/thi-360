import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi } from "vitest";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { ScoreCorrectionPanel } from "../components/score-correction-panel";
import { makeSession, renderGradingUi } from "./grading-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});
withRealApi();
const path = "/api/v1/admin/grading/corrections/{id}";
const entry = {
  id: "case-1", version: 1, state: "IN_REVIEW", makerId: "maker", questionId: "issued-question",
  evidenceId: "source", issuedVersion: 1, ruleVersion: 2,
  targets: [{ attemptId: "attempt-a", beforeScore: 0, previewScore: 1 }, { attemptId: "attempt-b", beforeScore: 1, previewScore: 2 }],
};

async function openAs(id: string, permissions: string[] = ["GRADING.VIEW", "GRADING.MODIFY"]) {
  renderGradingUi(<ScoreCorrectionPanel />, { locale: "en", session: makeSession({ id, permissions }) });
  await userEvent.click(await screen.findByText("Published score corrections"));
  await userEvent.type(screen.getByLabelText("Correction case ID"), entry.id);
  await userEvent.click(screen.getByRole("button", { name: "Open or reload case" }));
  return screen.findByRole("table", { name: "Affected attempts and score comparison" });
}

it("keeps an exact zero visible and gives the maker no approval command", async () => {
  fakeApi.get(path, ok(entry));
  const table = await openAs("maker");
  expect(within(table).getByRole("cell", { name: "0" })).toBeVisible();
  expect(within(table).getAllByText("Not published")).toHaveLength(2);
  expect(screen.queryByRole("button", { name: "Approve this scope" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Publish remaining results" })).toBeNull();
});

it("confirms the returned scope and requires reload after a refused decision", async () => {
  fakeApi.get(path, ok(entry));
  fakeApi.post(path + "/approval", fail(403, { code: "FORBIDDEN" }));
  await openAs("reviewer", ["GRADING.MANAGE"]);
  expect(screen.queryByText("Create correction case")).toBeNull();
  const approve = screen.getByRole("button", { name: "Approve this scope" });
  await userEvent.click(approve);
  let dialog = await screen.findByRole("dialog");
  await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
  expect(fakeApi.calls.filter(call => call.method === "POST")).toHaveLength(0);
  await userEvent.click(approve);
  dialog = await screen.findByRole("dialog");
  await userEvent.click(within(dialog).getByRole("button", { name: "Approve this scope" }));
  expect(await screen.findByRole("alert")).toHaveTextContent("Reload the case");
  expect(fakeApi.calls.filter(call => call.method === "POST").map(call => call.options?.body))
    .toEqual([{ version: 1, decision: "APPROVE", attemptIds: ["attempt-a", "attempt-b"] }]);
  expect(approve).toBeDisabled();
  expect(screen.queryByRole("button", { name: "Publish remaining results" })).toBeNull();
});

it("publishes only after confirmation and keeps a partial publication distinct from a preview", async () => {
  const approved = { ...entry, state: "APPROVED", version: 2, targets: [
    { ...entry.targets[0], publicationId: "original-publication", resultVersion: 3 }, entry.targets[1],
  ] };
  fakeApi.get(path, ok(approved));
  fakeApi.post(path + "/publication", ok({ ...approved, targets: [
    approved.targets[0], { ...entry.targets[1], publicationId: "remaining-publication", resultVersion: 4 },
  ] }));
  const table = await openAs("maker");
  expect(within(table).getByText("Published · revision 3")).toBeVisible();
  expect(within(table).getByText("Not published")).toBeVisible();
  await userEvent.click(screen.getByRole("button", { name: "Publish remaining results" }));
  const dialog = await screen.findByRole("dialog");
  expect(fakeApi.calls.filter(call => call.method === "POST")).toHaveLength(0);
  await userEvent.click(within(dialog).getByRole("button", { name: "Publish remaining results" }));
  expect(await within(table).findByText("Published · revision 4")).toBeVisible();
  expect(within(table).getByText("Published · revision 3")).toBeVisible();
  expect(fakeApi.calls.filter(call => call.method === "POST").map(call => call.options?.body)).toEqual([{ version: 2 }]);
  expect(screen.queryByRole("button", { name: "Publish remaining results" })).toBeNull();
});

it("hides approval buttons for GRADING.MODIFY-only reviewer and hides publish for GRADING.MANAGE-only user", async () => {
  fakeApi.get(path, ok(entry));
  await openAs("other-modifier", ["GRADING.VIEW", "GRADING.MODIFY"]);
  expect(screen.queryByRole("button", { name: "Approve this scope" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Reject this scope" })).toBeNull();

  const approved = { ...entry, state: "APPROVED", version: 2 };
  fakeApi.get(path, ok(approved));
  renderGradingUi(<ScoreCorrectionPanel />, { locale: "en", session: makeSession({ id: "manager-only", permissions: ["GRADING.MANAGE"] }) });
  const toggles = await screen.findAllByText("Published score corrections");
  await userEvent.click(toggles[toggles.length - 1]!);
  const inputs = screen.getAllByLabelText("Correction case ID");
  await userEvent.type(inputs[inputs.length - 1]!, entry.id);
  const buttons = screen.getAllByRole("button", { name: "Open or reload case" });
  await userEvent.click(buttons[buttons.length - 1]!);
  await screen.findByText("Approved");
  expect(screen.queryByRole("button", { name: "Publish remaining results" })).toBeNull();
});
