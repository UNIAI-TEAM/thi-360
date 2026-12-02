import { screen, within } from "@testing-library/react";
import type { UserEvent } from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { putCalls, type Wire } from "./subject-form-harness";
import { tsaTemplateWire } from "./tsa-payload-harness";
import { openReadingRow, positionRows, pressSave, readingParts, touchRowName, tsaReadingReference } from "./tsa-reading-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => tsaReadingReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));
beforeEach(() => routerMock.push.mockReset());

/** Dòng chùm Đọc hiểu tùy chỉnh (không điều kiện vị trí), khai khoảng sẵn để mở thẳng dạng "Chùm trong khoảng". */
const rangedParts = (count: [number, number], size: [number, number], total: number) =>
  readingParts((block) => {
    delete block.childConditions;
    block.setCount = null;
    block.setSize = null;
    block.setCountRange = { min: count[0], max: count[1] };
    block.setSizeRange = { min: size[0], max: size[1] };
    block.questionCount = total;
  });

const field = (name: string) => screen.getByRole("textbox", { name });

async function fill(user: UserEvent, name: string, value: string) {
  await user.clear(field(name));
  if (value !== "") await user.type(field(name), value);
}

const blockOf = (section: Wire) => (section.blocks as Wire[])[0]!;

describe("AC-3 (TSA AC 25): lỗi số học tại ô, không gửi PUT", () => {
  it("2–3 chùm × 3–5, tổng 16: lỗi tại ô tổng 'Tối đa 15 câu với 3 chùm × 5', không PUT", async () => {
    const { user, server, sectionId } = await openReadingRow(rangedParts([2, 3], [3, 5], 15));
    await fill(user, "Tổng số câu con", "16");
    expect(field("Tổng số câu con")).toHaveAccessibleDescription("Tối đa 15 câu với 3 chùm × 5");
    expect(field("Tổng số câu con")).toHaveAttribute("aria-invalid", "true");
    await pressSave(server, user, sectionId, false);
  });

  it("2–3 chùm × 4–4: tổng 9 lỗi; tổng 8 và 12 không lỗi, lưu tổng 12", async () => {
    const { user, server, sectionId, editor } = await openReadingRow(rangedParts([2, 3], [4, 4], 8));
    await fill(user, "Tổng số câu con", "9");
    expect(field("Tổng số câu con")).toHaveAccessibleDescription("Không chia được 9 câu thành 2–3 chùm cỡ 4");
    await pressSave(server, user, sectionId, false);
    await fill(user, "Tổng số câu con", "8");
    expect(field("Tổng số câu con")).not.toHaveAttribute("aria-invalid");
    await fill(user, "Tổng số câu con", "12");
    expect(field("Tổng số câu con")).not.toHaveAttribute("aria-invalid");
    expect(editor.queryByRole("alert")).toBeNull();
    const block = blockOf((await pressSave(server, user, sectionId, true))!);
    expect(block).toMatchObject({ setCountRange: { min: 2, max: 3 }, setSizeRange: { min: 4, max: 4 }, questionCount: 12 });
  });

  it.each([
    ["số chùm cận đảo 3–2", "Số chùm tối thiểu", "3", "Số chùm tối thiểu"],
    ["số chùm 0", "Số chùm tối thiểu", "0", "Số chùm tối thiểu"],
    ["cỡ 1", "Cỡ chùm tối thiểu", "1", "Cỡ chùm tối thiểu"],
    ["số chùm tối đa 21", "Số chùm tối đa", "21", "Số chùm tối đa"],
    ["cỡ tối đa 21", "Cỡ chùm tối đa", "21", "Cỡ chùm tối đa"],
  ])("%s: lỗi giới hạn tại ô, không PUT", async (_name, input, value, errorAt) => {
    const { user, server, sectionId } = await openReadingRow(rangedParts([2, 2], [3, 5], 8));
    await fill(user, input, value);
    expect(field(errorAt)).toHaveAccessibleDescription(/^Nhập số từ (1|2) đến 20, cận dưới không lớn hơn cận trên$/);
    await pressSave(server, user, sectionId, false);
  });

  it.each([
    ["số âm", "-1", "Nhập số nguyên từ 0 trở lên"],
    ["chữ", "ba", "Nhập số nguyên từ 0 trở lên"],
    ["ô trống", "", "Nhập số cho ô này"],
  ])("%s ở ô số chùm: giữ như số gõ dở, báo tại ô, không PUT", async (_name, value, message) => {
    const { user, server, sectionId } = await openReadingRow(rangedParts([2, 3], [4, 4], 12));
    await fill(user, "Số chùm tối đa", value);
    expect(field("Số chùm tối đa")).toHaveValue(value);
    expect(field("Số chùm tối đa")).toHaveAccessibleDescription(message);
    await pressSave(server, user, sectionId, false);
  });

  it("R1-2a: xóa trắng Số chùm tối đa rồi gõ lại đúng số cũ → hết lỗi, lưu đúng một PUT", async () => {
    const { user, server, sectionId, editor } = await openReadingRow(rangedParts([2, 3], [4, 4], 12));
    await fill(user, "Số chùm tối đa", "");
    expect(field("Số chùm tối đa")).toHaveAccessibleDescription("Nhập số cho ô này");
    await fill(user, "Số chùm tối đa", "3");
    await touchRowName(user);
    expect(field("Số chùm tối đa")).not.toHaveAttribute("aria-invalid");
    expect(editor.queryByRole("alert")).toBeNull();
    const block = blockOf((await pressSave(server, user, sectionId, true))!);
    expect(block).toMatchObject({ setCountRange: { min: 2, max: 3 }, setSizeRange: { min: 4, max: 4 }, questionCount: 12 });
    expect(putCalls(server)).toHaveLength(1);
  });

  it("R1-2b: xóa trắng Số chùm tối đa rồi sửa Tổng số câu con → ô trống vẫn báo lỗi, không PUT", async () => {
    const { user, server, sectionId } = await openReadingRow(rangedParts([2, 3], [4, 4], 12));
    await fill(user, "Số chùm tối đa", "");
    await fill(user, "Tổng số câu con", "8");
    expect(field("Số chùm tối đa")).toHaveValue("");
    expect(field("Số chùm tối đa")).toHaveAttribute("aria-invalid", "true");
    expect(field("Số chùm tối đa")).toHaveAccessibleDescription("Nhập số cho ô này");
    await pressSave(server, user, sectionId, false);
  });

  it("R2-1: ô trống gõ chữ sai, đóng rồi mở lại dòng, gõ số đúng → hết lỗi, lưu đúng một PUT", async () => {
    const { user, server, sectionId, blockId } = await openReadingRow(rangedParts([2, 3], [4, 4], 12));
    await fill(user, "Số chùm tối đa", "");
    await fill(user, "Số chùm tối đa", "-1");
    expect(field("Số chùm tối đa")).toHaveValue("-1");
    expect(field("Số chùm tối đa")).toHaveAccessibleDescription("Nhập số nguyên từ 0 trở lên");
    await user.click(screen.getByRole("button", { name: "Về danh sách" }));
    const row = document.querySelector<HTMLElement>(`[data-form-row='${blockId}']`)!;
    await user.click(within(row).getByRole("button", { name: /^Sửa dòng/ }));
    await fill(user, "Số chùm tối đa", "3");
    expect(field("Số chùm tối đa")).not.toHaveAttribute("aria-invalid");
    await touchRowName(user);
    const block = blockOf((await pressSave(server, user, sectionId, true))!);
    expect(block).toMatchObject({ setCountRange: { min: 2, max: 3 }, questionCount: 12 });
  });

  it("R2-1: chữ sai gõ vào ô đang có số giữ nguyên chữ đã gõ; xóa chữ thừa thì hết lỗi", async () => {
    const { user } = await openReadingRow(rangedParts([2, 3], [4, 4], 12));
    await user.type(field("Số chùm tối đa"), "a");
    expect(field("Số chùm tối đa")).toHaveValue("3a");
    expect(field("Số chùm tối đa")).toHaveAccessibleDescription("Nhập số nguyên từ 0 trở lên");
    await user.type(field("Số chùm tối đa"), "{Backspace}");
    expect(field("Số chùm tối đa")).toHaveValue("3");
    expect(field("Số chùm tối đa")).not.toHaveAttribute("aria-invalid");
  });

  it("3–3 chùm × 4–5, tổng 10: lỗi thiếu cận dưới 'Tối thiểu 12 câu với 3 chùm × 4', không PUT", async () => {
    const { user, server, sectionId } = await openReadingRow(rangedParts([3, 3], [4, 5], 12));
    await fill(user, "Tổng số câu con", "10");
    expect(field("Tổng số câu con")).toHaveAttribute("aria-invalid", "true");
    expect(field("Tổng số câu con")).toHaveAccessibleDescription("Tối thiểu 12 câu với 3 chùm × 4");
    await pressSave(server, user, sectionId, false);
  });

  it.each([
    ["Số bài đọc", "0", "Nhập số nguyên từ 1 trở lên"],
    ["Số bài đọc", "-1", "Nhập số nguyên từ 0 trở lên"],
    ["Số câu con mỗi bài", "0", "Nhập số nguyên từ 1 trở lên"],
    ["Số câu con mỗi bài", "-1", "Nhập số nguyên từ 0 trở lên"],
  ])("R1-5 FIXED %s nhập %s → báo lỗi tại ô và không PUT", async (label, value, message) => {
    const { user, server, sectionId } = await openReadingRow();
    const target = screen.getByRole("textbox", { name: new RegExp(label) });
    await user.clear(target);
    await user.type(target, value);
    expect(target).toHaveAttribute("aria-invalid", "true");
    expect(target).toHaveAccessibleDescription(message);
    await pressSave(server, user, sectionId, false);
  });

  it.each([
    ["0", "Nhập số nguyên từ 1 trở lên"],
    ["-1", "Nhập số nguyên từ 0 trở lên"],
  ])("R1-5 FLEXIBLE Tổng số câu con nhập %s → báo lỗi tại ô và không PUT", async (value, message) => {
    const flexibleParts = readingParts((block) => {
      delete block.childConditions;
      block.setCount = null;
      block.setSize = null;
      block.questionCount = 10;
    });
    const { user, server, sectionId } = await openReadingRow(flexibleParts);
    await fill(user, "Tổng số câu con", value);
    expect(field("Tổng số câu con")).toHaveAttribute("aria-invalid", "true");
    expect(field("Tổng số câu con")).toHaveAccessibleDescription(message);
    await pressSave(server, user, sectionId, false);
  });
});

describe("AC-3 (TSA AC 20): 2 bài đọc, cỡ 5–7, tổng 12, không điều kiện vị trí", () => {
  it("từ mẫu 2 × 10: bỏ điều kiện vị trí, chuyển chùm trong khoảng, nhập 2 × 5–7 tổng 12, đúng một PUT", async () => {
    const { user, server, sectionId, editor } = await openReadingRow();
    await user.click(editor.getByRole("button", { name: "Bỏ mọi điều kiện vị trí" }));
    await user.click(within(await screen.findByRole("dialog", { name: "Bỏ mọi điều kiện vị trí?" })).getByRole("button", { name: "Bỏ điều kiện" }));
    await user.click(editor.getByRole("radio", { name: "Chùm trong khoảng" }));
    await fill(user, "Cỡ chùm tối thiểu", "5");
    await fill(user, "Cỡ chùm tối đa", "7");
    await fill(user, "Tổng số câu con", "12");
    expect(field("Số chùm tối thiểu")).toHaveValue("2");
    expect(field("Số chùm tối đa")).toHaveValue("2");
    const block = blockOf((await pressSave(server, user, sectionId, true))!);
    expect(block).toMatchObject({ setCountRange: { min: 2, max: 2 }, setSizeRange: { min: 5, max: 7 }, questionCount: 12 });
    expect(block.setCount ?? null).toBeNull();
    expect(block.setSize ?? null).toBeNull();
    expect(block.childConditions ?? []).toEqual([]);
    expect(putCalls(server)).toHaveLength(1);
  });
});

describe("Rủi ro: đổi cỡ 10 → 7 → 10 không mất điều kiện chưa xóa", () => {
  it("thân PUT giữ đúng 10 điều kiện gốc của mẫu, từng trường", async () => {
    const { user, server, sectionId, blockId, editor } = await openReadingRow();
    const size = () => editor.getByRole("textbox", { name: /Số câu con mỗi bài/ });
    await user.clear(size());
    await user.type(size(), "7");
    expect(positionRows(blockId)).toHaveLength(10);
    await user.clear(size());
    await user.type(size(), "10");
    await user.type(editor.getByRole("textbox", { name: /Tên nhóm/ }), "X");
    const block = blockOf((await pressSave(server, user, sectionId, true))!);
    const template = (tsaTemplateWire("TSA_PART_READING").structure.parts as unknown as Wire[])[0]!;
    const original = ((template.sections as Wire[])[0]!.blocks as Wire[])[0]!;
    expect(block.childConditions).toEqual(original.childConditions);
    expect(block).toMatchObject({ setCount: 2, setSize: 10, questionCount: 20 });
  });
});
