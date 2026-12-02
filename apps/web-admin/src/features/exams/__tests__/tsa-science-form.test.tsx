import { screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { TopicMatrixRow } from "../types";
import { findSectionWire, openRowEditor, openScience, type ScienceSubjectCode, tsaScienceReference } from "./tsa-science-harness";
import { tsaTemplateWire, type TsaTemplateCode } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => tsaScienceReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));
beforeEach(() => routerMock.push.mockReset());

interface ExpectedScience {
  subjectCode: ScienceSubjectCode;
  subjectName: string;
  total: number;
  grades: { G10: string; G11: string; G12: string };
  difficulties: { NB: string; TH: string; VD: string };
  topicCount: number;
}

const EXPECTED_SCIENCE: readonly ExpectedScience[] = [
  {
    subjectCode: "LY",
    subjectName: "Vật lí",
    total: 14,
    grades: { G10: "5", G11: "5", G12: "4" },
    difficulties: { NB: "3", TH: "5", VD: "6" },
    topicCount: 11,
  },
  {
    subjectCode: "HOA",
    subjectName: "Hóa học",
    total: 13,
    grades: { G10: "3", G11: "5", G12: "5" },
    difficulties: { NB: "3", TH: "6", VD: "4" },
    topicCount: 13,
  },
  {
    subjectCode: "SINH",
    subjectName: "Sinh học",
    total: 13,
    grades: { G10: "3", G11: "3", G12: "7" },
    difficulties: { NB: "3", TH: "6", VD: "4" },
    topicCount: 11,
  },
];

const GRADE_LABEL: Readonly<Record<string, string>> = { G10: "Lớp 10", G11: "Lớp 11", G12: "Lớp 12" };
const DIFFICULTY_LEVELS = [
  { code: "NB", label: "Nhận biết" },
  { code: "TH", label: "Thông hiểu" },
  { code: "VD", label: "Vận dụng" },
  { code: "VDC", label: "Vận dụng cao" },
] as const;

async function verifySubject(
  user: Awaited<ReturnType<typeof openScience>>["user"],
  templateCode: TsaTemplateCode,
  spec: ExpectedScience,
) {
  const nav = screen.getByRole("navigation", { name: "Cấu trúc" });
  await user.click(within(nav).getByRole("button", { name: new RegExp(`^${spec.subjectName}(?:\\d|$)`) }));

  expect(screen.getByTestId("subject-target-locked")).toHaveTextContent(String(spec.total));

  const refBlock = document.querySelector<HTMLDetailsElement>("[data-reference-block]")!;
  expect(refBlock).not.toBeNull();
  if (!refBlock.open) {
    await user.click(refBlock.querySelector("summary")!);
  }
  const gradeSection = within(refBlock.querySelector<HTMLElement>('[data-reference-dimension="GRADE"]')!);
  expect(gradeSection.getByText("Bắt buộc")).toBeInTheDocument();
  expect(gradeSection.getByRole("textbox", { name: "Khối lớp: Lớp 10, số câu" })).toHaveValue(spec.grades.G10);
  expect(gradeSection.getByRole("textbox", { name: "Khối lớp: Lớp 11, số câu" })).toHaveValue(spec.grades.G11);
  expect(gradeSection.getByRole("textbox", { name: "Khối lớp: Lớp 12, số câu" })).toHaveValue(spec.grades.G12);

  const diffSection = within(refBlock.querySelector<HTMLElement>('[data-reference-dimension="DIFFICULTY"]')!);
  expect(diffSection.getByText("Bắt buộc")).toBeInTheDocument();
  expect(diffSection.getByRole("textbox", { name: "Độ khó: Nhận biết, số câu" })).toHaveValue(spec.difficulties.NB);
  expect(diffSection.getByRole("textbox", { name: "Độ khó: Thông hiểu, số câu" })).toHaveValue(spec.difficulties.TH);
  expect(diffSection.getByRole("textbox", { name: "Độ khó: Vận dụng, số câu" })).toHaveValue(spec.difficulties.VD);

  const formRows = [...document.querySelectorAll<HTMLElement>("[data-form-row]")];
  expect(formRows).toHaveLength(1);
  const setRow = formRows[0]!;
  expect(setRow).toHaveTextContent("Câu chùm");
  expect(setRow).not.toHaveTextContent("Câu đơn");
  expect(setRow).toHaveTextContent(`3–3 chùm × 4–5 (${spec.total} câu)`);
  expect(screen.getByTestId("science-set-span")).toHaveTextContent("Các dòng chùm hiện cho 3 chùm.");

  const blockId = setRow.dataset.formRow!;
  const { editor } = await openRowEditor(user, blockId);
  expect(editor.getByRole("radio", { name: "Chùm trong khoảng" })).toBeChecked();
  expect(editor.getByRole("textbox", { name: "Số chùm tối thiểu" })).toHaveValue("3");
  expect(editor.getByRole("textbox", { name: "Số chùm tối đa" })).toHaveValue("3");
  expect(editor.getByRole("textbox", { name: "Cỡ chùm tối thiểu" })).toHaveValue("4");
  expect(editor.getByRole("textbox", { name: "Cỡ chùm tối đa" })).toHaveValue("5");
  expect(editor.getByRole("textbox", { name: "Tổng số câu con" })).toHaveValue(String(spec.total));

  const quotaSection = within(document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!);
  expect(quotaSection.getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Số câu");
  const quotaItems = [...document.querySelectorAll<HTMLElement>("[data-answer-quota-item]")];
  expect(quotaItems).toHaveLength(1);
  const firstQuota = within(quotaItems[0]!);
  expect(quotaItems[0]!.querySelector("[data-answer-quota-numeric]")).toHaveTextContent("Điền định lượng");
  expect(firstQuota.getByRole("combobox", { name: "Dạng trả lời của mục 1" })).toHaveTextContent("Trả lời ngắn");
  expect(firstQuota.getByRole("combobox", { name: "Toán tử của mục 1" })).toHaveTextContent("Ít nhất");
  expect(firstQuota.getByRole("textbox", { name: "Số câu của mục 1" })).toHaveValue("1");

  const formatGroup = within(firstQuota.getByRole("group", { name: "Định dạng đáp án của mục 1" }));
  for (const label of ["Số nguyên", "Số thập phân", "Phân số"]) {
    expect(formatGroup.getByRole("checkbox", { name: label })).toBeChecked();
  }
  for (const label of ["Văn bản", "Công thức hóa học", "Phương trình hóa học"]) {
    expect(formatGroup.getByRole("checkbox", { name: label })).not.toBeChecked();
  }

  const topicRoot = document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!;
  expect(within(topicRoot).getByText(`${spec.topicCount}/20 dòng`)).toBeInTheDocument();
  const topicRows = [...topicRoot.querySelectorAll<HTMLElement>("tbody tr[data-topic-row]")];
  expect(topicRows).toHaveLength(spec.topicCount);
  for (const [index, tr] of topicRows.entries()) {
    const rowView = within(tr);
    const nameInput = rowView.getByRole("textbox", { name: `Tên chuyên đề ở dòng ${index + 1}` }) as HTMLInputElement;
    expect(rowView.getByRole("combobox", { name: `Mức của ${nameInput.value}` })).toHaveTextContent("Bắt buộc");
  }

  const fixtureSection = findSectionWire(tsaTemplateWire(templateCode).structure.parts as unknown as Array<Record<string, unknown>>, spec.subjectCode);
  const fixtureRows = fixtureSection.topicMatrix as unknown as TopicMatrixRow[];
  expect(fixtureRows).toHaveLength(spec.topicCount);

  for (const sampleIndex of [0, 3]) {
    const expectedRow = fixtureRows[sampleIndex]!;
    const domRow = within(topicRows[sampleIndex]!);
    expect(domRow.getByRole("textbox", { name: `Tên chuyên đề ở dòng ${sampleIndex + 1}` })).toHaveValue(expectedRow.name);
    if (expectedRow.gradeCode) {
      expect(domRow.getByRole("combobox", { name: `Khối lớp của ${expectedRow.name}` })).toHaveTextContent(GRADE_LABEL[expectedRow.gradeCode] ?? expectedRow.gradeCode);
    }
    for (const { code, label } of DIFFICULTY_LEVELS) {
      const count = expectedRow.cells.find((cell) => cell.difficultyCode === code)?.count ?? 0;
      expect(domRow.getByRole("textbox", { name: `${label} của ${expectedRow.name}` })).toHaveValue(count > 0 ? String(count) : "");
    }
  }
}

describe("AC-1 (TSA AC 21): form Khoa học TSA mở từ mẫu", () => {
  it("TSA_PART_SCIENCE: cây trái có Khoa học với Vật lí, Hóa học, Sinh học và đủ chỉ tiêu, dòng chùm, Điền định lượng, bảng chuyên đề", async () => {
    const { user } = await openScience({ templateCode: "TSA_PART_SCIENCE" });
    const nav = within(screen.getByRole("navigation", { name: "Cấu trúc" }));
    const scienceItem = nav.getByRole("button", { name: /Tư duy Khoa học/ }).closest("li")!;
    const scienceTree = within(scienceItem);
    expect(scienceTree.getByRole("button", { name: /^Vật lí(?:\d|$)/ })).toBeInTheDocument();
    expect(scienceTree.getByRole("button", { name: /^Hóa học(?:\d|$)/ })).toBeInTheDocument();
    expect(scienceTree.getByRole("button", { name: /^Sinh học(?:\d|$)/ })).toBeInTheDocument();

    for (const spec of EXPECTED_SCIENCE) {
      await verifySubject(user, "TSA_PART_SCIENCE", spec);
    }
  });

  it("TSA_FULL: cây trái có Khoa học với ba môn và mỗi môn khớp chỉ tiêu, dòng chùm, Điền định lượng, bảng chuyên đề", async () => {
    const { user } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const nav = within(screen.getByRole("navigation", { name: "Cấu trúc" }));
    expect(nav.getByRole("button", { name: /Tư duy Toán học/ })).toBeInTheDocument();
    expect(nav.getByRole("button", { name: /Tư duy Đọc hiểu/ })).toBeInTheDocument();
    const scienceItem = nav.getByRole("button", { name: /Tư duy Khoa học/ }).closest("li")!;
    const scienceTree = within(scienceItem);
    expect(scienceTree.getByRole("button", { name: /^Vật lí(?:\d|$)/ })).toBeInTheDocument();
    expect(scienceTree.getByRole("button", { name: /^Hóa học(?:\d|$)/ })).toBeInTheDocument();
    expect(scienceTree.getByRole("button", { name: /^Sinh học(?:\d|$)/ })).toBeInTheDocument();

    for (const spec of EXPECTED_SCIENCE) {
      await verifySubject(user, "TSA_FULL", spec);
    }
  });
});
