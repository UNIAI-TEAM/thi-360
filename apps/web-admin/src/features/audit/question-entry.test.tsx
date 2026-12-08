import { render, screen } from "@testing-library/react";
import { NextIntlClientProvider } from "next-intl";
import enMessages from "@/messages/en.json";
import { expect, it, vi } from "vitest";
import { QuestionEntry } from "./question-entry";

const mocks = vi.hoisted(() => ({ question: vi.fn() }));
vi.mock("@/features/questions/queries", () => ({ useQuestion: mocks.question }));
vi.mock("@/features/session/session-provider", () => ({
  usePermissions: () => ({ can: () => true }),
}));

function draw() {
  return render(
    <NextIntlClientProvider locale="en" messages={enMessages} timeZone="Asia/Ho_Chi_Minh">
      <QuestionEntry id="q1" />
    </NextIntlClientProvider>,
  );
}

it("keeps the audit link visible while a verified question refetches", () => {
  mocks.question.mockReturnValue({ isPending: false, isError: false, isFetching: true, data: { id: "q1" } });
  draw();
  expect(screen.getByRole("link", { name: "Audit log" }).getAttribute("href")).toContain("targetId=q1");
});

it.each([
  ["pending", { isPending: true, isError: false, data: undefined }],
  ["error", { isPending: false, isError: true, data: undefined }],
  ["another question", { isPending: false, isError: false, data: { id: "q2" } }],
])("hides the audit link when the question is %s", (_, result) => {
  mocks.question.mockReturnValue(result);
  draw();
  expect(screen.queryByRole("link")).toBeNull();
});
