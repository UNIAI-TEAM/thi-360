import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import reference from "@/test/fixtures/content-reference.json";
import { renderWithProviders } from "@/test/render";
import type { ContentReference } from "@/features/content/types";
import { resolveCounts, rowMatrixBlock } from "../row-counts";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { RowListForm } from "../subject-forms/row-list-form";
import type { BlockMatrix, ExamKindStructureRules, ExamSection } from "../types";
import { block, part as buildPart, section as buildSection } from "./subject-form-builders";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

const AXES = { grades: ["G10", "G11"], difficulties: ["NB", "TH", "VD"] };
const LABELS = { grade: (c: string) => c, difficulty: (c: string) => c };
const TSA_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
};

function makePercentSection(percentA: number, percentB: number): ExamSection {
  const diffMatrix: BlockMatrix = {
    mode: "SEPARATE",
    unit: "PERCENT",
    cells: [],
    byGrade: [],
    byDifficulty: [
      { code: "NB", value: 60 },
      { code: "TH", value: 40 },
      { code: "VD", value: 0 },
    ],
  };
  return buildSection(
    "sec-toan",
    "TOAN",
    [
      block("row-a", { name: "Dòng A", questionCount: null, questionPercent: percentA, matrix: diffMatrix }),
      block("row-b", { name: "Dòng B", questionCount: null, questionPercent: percentB, matrix: diffMatrix }),
    ],
    { questionCount: 9 },
  );
}

function Harness({ initial }: { initial: ExamSection }) {
  const [section, setSection] = useState(initial);
  const [rawInputs] = useState(createRawInputStore);
  const partData = buildPart("p1", [section]);
  return (
    <RowListForm
      context={{ part: partData, option: null, section, location: { partId: "p1", optionId: null, sectionId: section.id } }}
      subjectName="Toán học"
      axes={AXES}
      labels={LABELS}
      reference={reference as unknown as ContentReference}
      onChange={(update) => setSection(update)}
      examId="exam-1"
      examKind="TSA"
      rawInputs={rawInputs}
      rules={TSA_RULES}
      scope="FULL"
    />
  );
}

describe("AC-11 (luồng DS): số câu từ questionPercent ở bảng dòng và RowEditor", () => {
  it("50% / 50% mục tiêu 9: bảng dòng hiện 5 và 4; RowEditor hiện số quy đổi chỉ đọc và mẫu số ma trận 5 và 4", async () => {
    const user = userEvent.setup();
    renderWithProviders(<Harness initial={makePercentSection(50, 50)} />);

    const rowA = document.querySelector<HTMLElement>('[data-form-row="row-a"]')!;
    const rowB = document.querySelector<HTMLElement>('[data-form-row="row-b"]')!;
    expect(rowA).toHaveTextContent("5 câu");
    expect(rowB).toHaveTextContent("4 câu");

    // Mở sửa dòng A -> số quy đổi chỉ đọc 5 câu, không ô nhập số câu hay CountPercentInput, mẫu số ma trận 5.
    await user.click(within(rowA).getByRole("button", { name: /Sửa dòng Dòng A/ }));
    const editorA = document.querySelector<HTMLElement>('[data-form-row-editor="row-a"]')!;
    expect(within(editorA).getByTestId("row-resolved-count")).toHaveTextContent("5 câu");
    expect(within(editorA).queryByRole("textbox", { name: /Số câu/ })).toBeNull();
    expect(within(editorA).queryByRole("group", { name: /Nhập theo/ })).toBeNull();
    // D-111: ô tỷ lệ của dòng (RowPanel Toán, T13) là ô nhập duy nhất, giữ 50 %; ngoài ô này không có ô "Tỷ lệ" nào khác.
    expect(within(editorA).getByRole("textbox", { name: "Tỷ lệ % của mục tiêu môn" })).toHaveValue("50");
    expect(within(editorA).getAllByRole("textbox", { name: /Tỷ lệ/ })).toHaveLength(1);
    const diffA = within(editorA.querySelector<HTMLElement>('[data-condition="difficulty"]')!);
    expect(diffA.getByText(/Đã phân bổ 5 \/ 5 câu/)).toBeInTheDocument();

    // Mở sửa dòng B -> số quy đổi chỉ đọc 4 câu, mẫu số ma trận 4.
    await user.click(within(rowB).getByRole("button", { name: /Sửa dòng Dòng B/ }));
    const editorB = document.querySelector<HTMLElement>('[data-form-row-editor="row-b"]')!;
    expect(within(editorB).getByTestId("row-resolved-count")).toHaveTextContent("4 câu");
    const diffB = within(editorB.querySelector<HTMLElement>('[data-condition="difficulty"]')!);
    expect(diffB.getByText(/Đã phân bổ 4 \/ 4 câu/)).toBeInTheDocument();
  });

  it.each([
    [50, 40, "90%"],
    [60, 50, "110%"],
  ])("tổng tỷ lệ %s (%i/%i): cột số câu hiện '—', đầu môn hiện '—', rowMatrixBlock truyền null, giữ ô nhập 60/40/0", async (a, b) => {
    const user = userEvent.setup();
    const sec = makePercentSection(a, b);
    const counts = resolveCounts(sec, 9);
    expect(rowMatrixBlock(sec.blocks[0]!, sec.blocks[0]!.matrix!, counts).questionCount).toBeNull();

    renderWithProviders(<Harness initial={sec} />);
    expect(document.querySelector('[data-form-row="row-a"]')).toHaveTextContent("—");
    expect(document.querySelector('[data-form-row="row-b"]')).toHaveTextContent("—");
    expect(screen.getByTestId("subject-allocated-value")).toHaveTextContent("— / 9 câu");

    await user.click(screen.getByRole("button", { name: /Sửa dòng Dòng A/ }));
    const editorA = document.querySelector<HTMLElement>('[data-form-row-editor="row-a"]')!;
    expect(within(editorA).getByTestId("row-resolved-count")).toHaveTextContent("—");

    // Ô nhập giữ đúng 60, 40, và ô 0 nhập rõ vẫn giữ 0.
    const diff = within(editorA.querySelector<HTMLElement>('[data-condition="difficulty"]')!);
    expect(diff.getByRole("textbox", { name: /NB/ })).toHaveValue("60");
    expect(diff.getByRole("textbox", { name: /TH/ })).toHaveValue("40");
    expect(diff.getByRole("textbox", { name: /VD/ })).toHaveValue("0");
    expect(diff.getByText("100%")).toBeInTheDocument();
  });

  it("sửa tổng tỷ lệ từ 90% về 100% hiện lại 5 và 4, giữ nguyên ô ma trận", () => {
    const sec90 = makePercentSection(50, 40);
    const first = renderWithProviders(<Harness initial={sec90} />);
    expect(document.querySelector('[data-form-row="row-a"]')).toHaveTextContent("—");
    first.unmount();

    const sec100 = makePercentSection(50, 50);
    renderWithProviders(<Harness initial={sec100} />);
    expect(document.querySelector('[data-form-row="row-a"]')).toHaveTextContent("5 câu");
    expect(document.querySelector('[data-form-row="row-b"]')).toHaveTextContent("4 câu");
    expect(sec100.blocks[0]!.matrix!.byDifficulty).toEqual(sec90.blocks[0]!.matrix!.byDifficulty);
  });

  // Ca phụ thuộc Worker B xử lý `questionCount: null` → "—" trong `block-matrix-editor.tsx`: chạy sau khi ghép Worker B.
  it("ma trận dòng trong BlockMatrixEditor khi tổng tỷ lệ khác 100% hiện '—' ở mẫu số và số quy đổi, không chia cho 0", async () => {
    const user = userEvent.setup();
    renderWithProviders(<Harness initial={makePercentSection(50, 40)} />);
    await user.click(screen.getByRole("button", { name: /Sửa dòng Dòng A/ }));
    const diff = within(document.querySelector<HTMLElement>('[data-condition="difficulty"]')!);
    expect(diff.getByText(/Đã phân bổ.*—/)).toBeInTheDocument();
    expect(diff.queryByText(/NaN|Infinity/)).toBeNull();
  });
});
