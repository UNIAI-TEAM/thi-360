import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { assert, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ShiftJournal } from "./shift-journal";

const { get } = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("@/lib/api/client", () => ({ createBrowserApiClient: () => ({ GET: get }) }));

const appearance = {
  id: "1", occurredAt: "2026-12-02T03:49:00Z", actorUsername: "platform", actorType: "PLATFORM",
  module: "shared", action: "APPEARANCE_UPDATED", targetType: "SYSTEM_SETTING",
  targetId: "appearance", targetLabel: "appearance", outcome: "SUCCESS",
};
const login = {
  ...appearance, id: "2", actorType: "USER", actorUsername: "sys.admin", action: "LOGIN",
  targetType: "USER", targetLabel: "sys.admin", targetId: "user-42",
};
function respond(items: object[], totalPages = 1) {
  get.mockResolvedValue({ data: { items, totalPages } });
}
it("explains the screenshot events and retains account links without printing duplicate names", async () => {
  respond([{ ...appearance, after: { palette: { presetId: "navy-tonal" }, mode: "dark" } }, login,
    { ...login, id: "3", actorType: "SYSTEM", actorUsername: null, action: "LOGOUT", targetLabel: "student04" }]);
  renderWithProviders(<ShiftJournal today="2026-12-02" permissions={new Set(["USER.VIEW"])} />);
  const [update, signIn, signOut] = await screen.findAllByRole("listitem");
  assert(update && signIn && signOut);
  expect(update).toHaveTextContent("Cập nhật giao diện hệ thống");
  expect(update).toHaveTextContent("platform");
  expect(update).toHaveTextContent("Bộ phối màu: Hải quân trầm · Đồng tông");
  expect(update).toHaveTextContent("Chế độ mặc định: Tối");
  expect(update).not.toHaveTextContent(/APPEARANCE_UPDATED|appearance|SYSTEM_SETTING/);
  expect(within(signIn).getByRole("link", { name: "sys.admin" })).toHaveAttribute("href", "/users/user-42");
  expect(signIn.textContent?.match(/sys\.admin/g)).toHaveLength(1);
  expect(signOut).toHaveTextContent("Hệ thống");
  expect(within(signOut).getByRole("link", { name: "student04" })).toBeVisible();
});
it("uses English labels across modules and a readable fallback for a future event", async () => {
  const opaqueId = "abfd9811-d597-401b-8c87-276bd338923e";
  respond([appearance, { ...login, id: "4", action: "EXAM.CREATE", targetType: "EXAM", targetLabel: "HSA-01" },
    { ...login, id: "5", action: "NEW_EVENT", targetLabel: null, targetId: opaqueId, module: "internal-module" }]);
  renderWithProviders(<ShiftJournal today="2026-12-02" permissions={new Set()} />, { locale: "en", messages: en });
  const [update, exam, future] = await screen.findAllByRole("listitem");
  assert(update && exam && future);
  expect(update).toHaveTextContent("Update system appearance");
  expect(exam).toHaveTextContent("Create exam");
  expect(exam).toHaveTextContent("HSA-01");
  expect(future).toHaveTextContent("Other activity");
  expect(future.textContent).not.toMatch(/NEW_EVENT|internal-module/);
  expect(future).not.toHaveTextContent(opaqueId);
  expect(screen.queryByRole("link")).not.toBeInTheDocument();
});
it("translates the exam structure action and keeps the exam code shown in the journal", async () => {
  respond([{ ...appearance, module: "EXAM", action: "EXAM.STRUCTURE_UPDATE", targetType: "EXAM", targetLabel: "T2915-VAN-1201" }]);
  renderWithProviders(<ShiftJournal today="2026-12-02" permissions={new Set()} />);
  const row = await screen.findByRole("listitem");
  expect(row).toHaveTextContent("Cập nhật cấu trúc bài thi");
  expect(row).toHaveTextContent("Bài thi: T2915-VAN-1201");
  expect(row).not.toHaveTextContent("EXAM.STRUCTURE_UPDATE");
});
it("lets an operator find an action by name, apply its API code from page one, and clear it", async () => {
  const user = userEvent.setup();
  respond([appearance], 3);
  renderWithProviders(<ShiftJournal today="2026-12-02" permissions={new Set()} />);
  await user.click(await screen.findByRole("button", { name: /Sau/ }));
  const choose = async (label: string, search: string) => {
    await user.click(screen.getByRole("combobox", { name: "Hoạt động" }));
    await user.type(screen.getByRole("combobox", { expanded: true, name: /Lọc/ }), search);
    await user.click(await screen.findByRole("option", { name: label }));
    await vi.waitFor(() => expect(get.mock.lastCall?.[1].params.query.page).toBe(0));
  };
  await choose("Cập nhật giao diện hệ thống", "giao dien");
  expect(get.mock.lastCall?.[1].params.query).toMatchObject({ action: "APPEARANCE_UPDATED", page: 0 });
  await choose("Tất cả hoạt động", "tat ca");
  expect(screen.getByRole("combobox", { name: "Hoạt động" })).toHaveTextContent("Tất cả hoạt động");
  expect(get.mock.lastCall?.[1].params.query).not.toHaveProperty("action");
});
it.each(["GRADING.MODIFY", "GRADING.MANAGE"])(
  "phiên chỉ có %s vẫn thấy liên kết nhật ký tới chi tiết câu chấm tự luận",
  async (permission) => {
    respond([
      {
        ...appearance,
        id: "6",
        module: "ATTEMPT",
        action: "ESSAY_GRADED",
        targetType: "ATTEMPT_ITEM",
        targetId: "item-99",
        targetLabel: "#ABC123 · Câu 1",
      },
    ]);
    renderWithProviders(<ShiftJournal today="2026-12-02" permissions={new Set([permission])} />);
    const row = await screen.findByRole("listitem");
    expect(within(row).getByRole("link", { name: "#ABC123 · Câu 1" })).toHaveAttribute(
      "href",
      "/grading/item-99",
    );
  },
);
