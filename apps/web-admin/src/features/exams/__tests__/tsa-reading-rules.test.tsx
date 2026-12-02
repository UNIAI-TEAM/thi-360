import { screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import cases from "../../../../../../contracts/exam-structure/cases/save-rules.json";
import { mapParts } from "../api-mapping";
import { notCoveredOnce, readingIssues } from "../subject-forms/tsa/reading/model";
import { TSA_STRUCTURE_RULES } from "./fake-exams-server";
import type { Wire } from "./subject-form-harness";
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

interface RuleCase {
  name: string;
  kind: string;
  sent: { parts: Wire[] };
  result: "accept" | { code: string; target: { sectionId?: string; blockId?: string; position?: number; field?: string } };
}

const sectionsOfCase = (rule: RuleCase) => mapParts(rule.sent.parts as never).flatMap((part) => part.sections);
const readingSectionIds = (rule: RuleCase) => sectionsOfCase(rule).filter((section) => section.subjectCode === "VAN").map((section) => section.id);

/** Ca Đọc hiểu của bộ ca chung: mọi ca TSA có môn VAN (gồm cả cấu trúc FULL). */
const READING_CASES = (cases as { cases: RuleCase[] }).cases.filter(
  (rule) => rule.kind === "TSA" && readingSectionIds(rule).length > 0,
);

describe("AC-2: ca Đọc hiểu của save-rules.json, web cùng kết luận với máy chủ", () => {
  it("bộ ca có ca Đọc hiểu nhận, từ chối và cấu trúc FULL có môn VAN", () => {
    expect(READING_CASES.length).toBeGreaterThanOrEqual(20);
    expect(READING_CASES.some((rule) => rule.result === "accept")).toBe(true);
    expect(READING_CASES.some((rule) => rule.result !== "accept")).toBe(true);
    expect(READING_CASES.some((rule) => sectionsOfCase(rule).length > 1)).toBe(true);
  });

  it.each(READING_CASES.map((rule) => [rule.name, rule] as const))("%s", (_name, rule) => {
    const issues = sectionsOfCase(rule)
      .filter((section) => section.subjectCode === "VAN")
      .flatMap((section) => readingIssues(section, TSA_STRUCTURE_RULES));
    if (rule.result === "accept" || !readingSectionIds(rule).includes(rule.result.target.sectionId ?? "")) {
      expect(issues).toEqual([]);
      return;
    }
    const first = issues[0];
    expect(first).toBeDefined();
    const { target } = rule.result;
    expect({ code: first!.code, sectionId: first!.sectionId, blockId: first!.blockId, field: first!.field, position: first!.position }).toEqual({
      code: rule.result.code,
      sectionId: target.sectionId,
      blockId: target.blockId,
      field: target.field,
      position: target.position,
    });
  });
});

const sizeInput = () => screen.getByRole("textbox", { name: /Số câu con mỗi bài/ });
const blocksOf = (section: Wire) => section.blocks as Array<Wire & { childConditions?: Wire[] }>;
const mapidOnlyAt2 = (block: Wire) => {
  block.childConditions = [{ from: 2, to: 2, nodeIds: ["kn-MATH"] }];
};

async function setSize(user: Awaited<ReturnType<typeof openReadingRow>>["user"], value: string) {
  await user.clear(sizeInput());
  await user.type(sizeInput(), value);
}

describe("AC-2 (TSA AC 81): đổi cỡ và cách khai chùm ở web", () => {
  it("rút cỡ 10 → 7: lỗi tại ô cỡ, không gửi PUT, 10 điều kiện còn nguyên; xóa 8–10 thì lưu được 7 điều kiện", async () => {
    const { user, server, sectionId, blockId } = await openReadingRow();
    await setSize(user, "7");
    expect(sizeInput()).toHaveAccessibleDescription("Điều kiện ở vị trí 8–10 không còn tồn tại với cỡ 7");
    expect(sizeInput()).toHaveAttribute("aria-invalid", "true");
    expect(positionRows(blockId)).toHaveLength(10);
    expect(within(positionRows(blockId)[9]!).getByRole("textbox", { name: "Kỹ năng ở vị trí 10" })).toHaveValue("Hoàn thành đoạn tóm tắt");
    await pressSave(server, user, sectionId, false);

    for (const position of [10, 9, 8]) {
      await user.click(screen.getByRole("button", { name: `Xóa điều kiện ở vị trí ${position}` }));
    }
    expect(positionRows(blockId)).toHaveLength(7);
    const section = await pressSave(server, user, sectionId, true);
    const block = blocksOf(section!)[0]!;
    expect(block).toMatchObject({ setCount: 2, setSize: 7, questionCount: 14 });
    expect(block.childConditions!.map((condition) => condition.from)).toEqual([1, 2, 3, 4, 5, 6, 7]);
  });

  it("đổi sang chùm trong khoảng: lỗi cần cỡ cố định, không tự xóa; Hủy giữ nguyên, Đồng ý bỏ hết thì lưu được", async () => {
    const { user, server, sectionId, blockId, editor } = await openReadingRow();
    await user.click(editor.getByRole("radio", { name: "Chùm trong khoảng" }));
    expect(editor.getByText("Điều kiện vị trí cần cỡ chùm cố định")).toBeInTheDocument();
    expect(positionRows(blockId)).toHaveLength(10);
    await pressSave(server, user, sectionId, false);

    await user.click(editor.getByRole("button", { name: "Bỏ mọi điều kiện vị trí" }));
    const dialog = await screen.findByRole("dialog", { name: "Bỏ mọi điều kiện vị trí?" });
    await user.click(within(dialog).getByRole("button", { name: /Hủy/ }));
    expect(positionRows(blockId)).toHaveLength(10);

    await user.click(editor.getByRole("button", { name: "Bỏ mọi điều kiện vị trí" }));
    await user.click(within(await screen.findByRole("dialog", { name: "Bỏ mọi điều kiện vị trí?" })).getByRole("button", { name: "Bỏ điều kiện" }));
    expect(editor.queryByText("Điều kiện vị trí cần cỡ chùm cố định")).toBeNull();
    const section = await pressSave(server, user, sectionId, true);
    const block = blocksOf(section!)[0]!;
    expect(block.childConditions ?? []).toEqual([]);
    expect(block).toMatchObject({ setCountRange: { min: 2, max: 2 }, setSizeRange: { min: 10, max: 10 }, questionCount: 20 });
    expect(block.setCount ?? null).toBeNull();
  });
});

describe("AC-2 (TSA AC 104, 109): loại điều kiện vị trí ở web", () => {
  it("AC 104: chỉ một điều kiện MAPID ở vị trí 2 lưu được", async () => {
    const { user, server, sectionId } = await openReadingRow(readingParts(mapidOnlyAt2));
    await touchRowName(user);
    const section = await pressSave(server, user, sectionId, true);
    expect(blocksOf(section!)[0]!.childConditions).toEqual([{ from: 2, to: 2, nodeIds: ["kn-MATH"] }]);
  });

  it("AC 104: chỉ một điều kiện độ khó ở vị trí 2: lỗi chưa phủ vị trí 1, 3–10, chặn lưu", async () => {
    const { user, server, sectionId, editor } = await openReadingRow(
      readingParts((block) => {
        block.childConditions = [{ from: 2, to: 2, nodeIds: [], difficultyCode: "NB" }];
      }),
    );
    expect(editor.getByText("Độ khó chưa phủ vị trí 1, 3–10")).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Độ khó ở vị trí 1" })).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("combobox", { name: "Độ khó ở vị trí 1" })).toHaveAccessibleDescription("Độ khó chưa phủ vị trí 1, 3–10");
    expect(screen.getByRole("combobox", { name: "Độ khó ở vị trí 2" })).not.toHaveAttribute("aria-invalid");
    await touchRowName(user);
    await pressSave(server, user, sectionId, false);
  });

  it("AC 109 (1): chỉ điều kiện MAPID ở vị trí 2, tăng cỡ lên 12: lưu được, không lỗi phủ", async () => {
    const { user, server, sectionId, editor } = await openReadingRow(readingParts(mapidOnlyAt2));
    await setSize(user, "12");
    expect(editor.queryByText(/chưa phủ/)).toBeNull();
    const section = await pressSave(server, user, sectionId, true);
    expect(blocksOf(section!)[0]).toMatchObject({ setSize: 12, questionCount: 24 });
  });

  it("AC 109 (2): mười điều kiện có dạng và độ khó, tăng cỡ lên 12: cả hai lỗi nêu vị trí 11–12, chặn lưu", async () => {
    const { user, server, sectionId, editor, blockId } = await openReadingRow();
    await setSize(user, "12");
    expect(editor.getByText("Dạng trả lời chưa phủ vị trí 11–12")).toBeInTheDocument();
    expect(editor.getByText("Độ khó chưa phủ vị trí 11–12")).toBeInTheDocument();
    expect(positionRows(blockId)).toHaveLength(12);
    for (const position of [11, 12]) {
      expect(screen.getByRole("combobox", { name: `Dạng trả lời ở vị trí ${position}` })).toHaveAttribute("aria-invalid", "true");
      expect(screen.getByRole("combobox", { name: `Dạng trả lời ở vị trí ${position}` })).toHaveAccessibleDescription("Dạng trả lời chưa phủ vị trí 11–12");
      expect(screen.getByRole("combobox", { name: `Độ khó ở vị trí ${position}` })).toHaveAttribute("aria-invalid", "true");
      expect(screen.getByRole("combobox", { name: `Độ khó ở vị trí ${position}` })).toHaveAccessibleDescription("Độ khó chưa phủ vị trí 11–12");
    }
    await pressSave(server, user, sectionId, false);
  });

  it("AC 109 (3): đủ 10 điều kiện dạng và một điều kiện độ khó ở vị trí 2: lỗi độ khó, độ phủ của dạng không bù", async () => {
    const { user, server, sectionId, editor } = await openReadingRow(
      readingParts((block) => {
        const typed = (block.childConditions as Wire[]).map((condition) =>
          Object.fromEntries(Object.entries(condition).filter(([key]) => key !== "difficultyCode" && key !== "label")),
        );
        typed[1] = { ...typed[1], difficultyCode: "NB" };
        block.childConditions = typed;
      }),
    );
    expect(editor.getByText("Độ khó chưa phủ vị trí 1, 3–10")).toBeInTheDocument();
    expect(editor.queryByText(/Dạng trả lời chưa phủ/)).toBeNull();
    await touchRowName(user);
    await pressSave(server, user, sectionId, false);
  });

  it("T1-5: đổi sang 'Chỉ nhập tổng câu con' khi còn điều kiện → lỗi cần cỡ cố định, không PUT", async () => {
    const { user, server, sectionId, blockId, editor } = await openReadingRow();
    await user.click(editor.getByRole("radio", { name: "Chỉ nhập tổng câu con" }));
    expect(editor.getByText("Điều kiện vị trí cần cỡ chùm cố định")).toBeInTheDocument();
    const removeAll = editor.getByRole("button", { name: "Bỏ mọi điều kiện vị trí" });
    expect(removeAll).toHaveAttribute("data-form-field", "childConditions");
    expect(removeAll).toHaveAccessibleDescription("Điều kiện vị trí cần cỡ chùm cố định");
    expect(positionRows(blockId)).toHaveLength(10);
    await pressSave(server, user, sectionId, false);
  });

  it("T1-5: xóa điều kiện vị trí 5 trên mẫu 2 × 10 → lỗi phủ dạng và độ khó ở vị trí 5, không PUT", async () => {
    const { user, server, sectionId, editor } = await openReadingRow();
    await user.click(editor.getByRole("button", { name: "Xóa điều kiện ở vị trí 5" }));
    expect(editor.getByText("Dạng trả lời chưa phủ vị trí 5")).toBeInTheDocument();
    expect(editor.getByText("Độ khó chưa phủ vị trí 5")).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Dạng trả lời ở vị trí 5" })).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("combobox", { name: "Dạng trả lời ở vị trí 5" })).toHaveAccessibleDescription("Dạng trả lời chưa phủ vị trí 5");
    expect(screen.getByRole("combobox", { name: "Độ khó ở vị trí 5" })).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("combobox", { name: "Độ khó ở vị trí 5" })).toHaveAccessibleDescription("Độ khó chưa phủ vị trí 5");
    expect(screen.getByRole("combobox", { name: "Dạng trả lời ở vị trí 4" })).not.toHaveAttribute("aria-invalid");
    expect(screen.getByRole("combobox", { name: "Độ khó ở vị trí 4" })).not.toHaveAttribute("aria-invalid");
    await pressSave(server, user, sectionId, false);
  });
});

describe("R1-6: notCoveredOnce duyệt theo đầu mút dải", () => {
  it("size = 1_000_000 với một điều kiện 1–10 trả ['11–1000000'] dưới 50 ms", () => {
    const start = performance.now();
    const gaps = notCoveredOnce([{ from: 1, to: 10, nodeIds: [], answerType: "SINGLE_CHOICE" }], 1_000_000);
    const elapsed = performance.now() - start;
    expect(gaps).toEqual(["11–1000000"]);
    expect(elapsed).toBeLessThan(50);
  });
});
