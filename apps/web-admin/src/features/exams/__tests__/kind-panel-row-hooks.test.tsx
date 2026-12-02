import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import reference from "@/test/fixtures/content-reference.json";
import { renderWithProviders } from "@/test/render";
import type { ContentReference } from "@/features/content/types";
import type { KindPanels, KindRowBadgesProps, SubjectPanels } from "../subject-forms/kind-panel-types";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { RowListForm } from "../subject-forms/row-list-form";
import type { ExamKindStructureRules } from "../types";
import { block, part as buildPart, section as buildSection } from "./subject-form-builders";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

const TSA_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
};
const EmptyPanel = () => null;

function panels(extra: Partial<SubjectPanels>): KindPanels {
  return { TSA: { VAN: { SectionHeaderPanel: EmptyPanel, RowPanel: EmptyPanel, rowRules: [], AnswerQuotas: EmptyPanel, MatrixUnit: EmptyPanel, ...extra } } };
}

function renderRows(kindPanels: KindPanels) {
  const sec = buildSection(
    "sec-van",
    "VAN",
    [
      block("row-a", { name: "Dòng A", questionType: "QUESTION_SET", setCount: 2, setSize: 10, questionCount: 20 }),
      block("row-b", { name: "Dòng B", questionType: "SINGLE_CHOICE", questionCount: 4 }),
    ],
    { questionCount: 24 },
  );
  const partData = buildPart("p1", [sec]);
  return renderWithProviders(
    <RowListForm
      context={{ part: partData, option: null, section: sec, location: { partId: "p1", optionId: null, sectionId: "sec-van" } }}
      subjectName="Đọc hiểu"
      axes={{ grades: ["G12"], difficulties: ["NB", "TH", "VD"] }}
      labels={{ grade: (code: string) => code, difficulty: (code: string) => code }}
      reference={reference as unknown as ContentReference}
      onChange={() => undefined}
      examId="exam-1"
      examKind="TSA"
      rawInputs={createRawInputStore()}
      rules={TSA_RULES}
      scope="FULL"
      kindPanels={kindPanels}
    />,
  );
}

const rowHeader = (id: string) => document.querySelector<HTMLElement>(`[data-form-row='${id}'] th[scope='row']`)!;

describe("điểm cắm RowBadges của bảng dòng", () => {
  it("không đăng ký thì ô tên dòng không có nhãn cắm", () => {
    renderRows(panels({}));
    expect(document.querySelector("[data-test-row-badge]")).toBeNull();
    expect(rowHeader("row-a")).not.toHaveTextContent("nhãn");
  });

  it("có đăng ký thì vẽ đúng nhãn cho đúng dòng, nhận cả môn và dòng", () => {
    const Badges = ({ section, block: row }: KindRowBadgesProps) => (
      <span data-test-row-badge>{`nhãn ${row.name} của ${section.id}`}</span>
    );
    renderRows(panels({ RowBadges: Badges }));
    expect(within(rowHeader("row-a")).getByText("nhãn Dòng A của sec-van")).toBeInTheDocument();
    expect(within(rowHeader("row-b")).getByText("nhãn Dòng B của sec-van")).toBeInTheDocument();
    expect(within(rowHeader("row-a")).queryByText(/Dòng B/)).toBeNull();
  });
});

describe("cờ ownsSetEditor của màn sửa dòng", () => {
  async function openSetRow(kindPanels: KindPanels) {
    const user = userEvent.setup();
    renderRows(kindPanels);
    await user.click(screen.getByRole("button", { name: /Sửa dòng Dòng A/ }));
    return { user, editor: within(document.querySelector<HTMLElement>("[data-form-row-editor='row-a']")!) };
  }

  it("cờ tắt: màn sửa dòng chùm giữ ô Số chùm, Cỡ chùm và mục Theo vị trí câu con chung", async () => {
    const { user, editor } = await openSetRow(panels({}));
    expect(editor.getByRole("textbox", { name: /Số chùm/ })).toBeInTheDocument();
    expect(editor.getByRole("textbox", { name: /Số câu con mỗi chùm/ })).toBeInTheDocument();
    await user.click(editor.getByRole("button", { name: "Thêm điều kiện" }));
    expect(await screen.findByRole("menuitem", { name: /Theo vị trí câu con/ })).toBeInTheDocument();
  });

  it("cờ bật: ẩn ô chùm và mục vị trí chung, điểm cắm RowPanel vẫn được vẽ", async () => {
    const OwnPanel = () => <p data-test-own-panel>ô chùm của điểm cắm</p>;
    const { user, editor } = await openSetRow(panels({ ownsSetEditor: true, RowPanel: OwnPanel }));
    expect(editor.queryByRole("textbox", { name: /Số chùm/ })).toBeNull();
    expect(editor.queryByRole("textbox", { name: /Số câu con mỗi chùm/ })).toBeNull();
    expect(editor.queryByRole("textbox", { name: /Tổng số câu con/ })).toBeNull();
    expect(editor.getByText("ô chùm của điểm cắm")).toBeInTheDocument();
    await user.click(editor.getByRole("button", { name: "Thêm điều kiện" }));
    expect((await screen.findAllByRole("menuitem")).length).toBeGreaterThan(0);
    expect(screen.queryByRole("menuitem", { name: /Theo vị trí câu con/ })).toBeNull();
  });
});
