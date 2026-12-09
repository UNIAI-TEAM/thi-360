import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { PartOptions } from "../components/part-options";
import type { ExamPart, ExamPartOption, ExamSection } from "../types";

/** UNI-3060 / 1769: số câu từng môn trong thẻ lựa chọn (nhánh / môn tự chọn) sửa được trực tiếp ở bước 2. */

const section = (id: string, subjectCode: string, questionCount: number): ExamSection =>
  ({ id, subjectCode, questionCount, blocks: [], knowledgeScope: null, answerQuotas: null, matrix: null, choiceGroup: null }) as unknown as ExamSection;

const BRANCH: ExamPartOption = {
  id: "opt-br-1",
  kind: "BRANCH",
  code: "BR-1",
  name: "Lập trình",
  chooseSubjects: null,
  countsByPick: null,
  sections: [section("s-inf", "INFORMATICS", 2)],
};

const ANH_OPTION: ExamPartOption = {
  id: "opt-anh",
  kind: "SUBJECT",
  code: "ANH",
  name: "Tiếng Anh",
  chooseSubjects: null,
  countsByPick: null,
  sections: [section("s-anh", "ANH", 50)],
};

const PART = {
  id: "part-3",
  mode: "CHOICE",
  name: "Phần 3",
  questionCount: 4,
  codeSource: null,
  sections: [section("s-common", "COMMON", 2)],
  options: [BRANCH],
} as unknown as ExamPart;

const names = { subject: (code: string) => code, combination: (code: string) => code };

function renderOptions(part: ExamPart = PART, onSectionCount = vi.fn()) {
  renderWithProviders(
    <PartOptions
      part={part}
      names={names}
      issues={[]}
      showEnglish={false}
      branchSubjects={[]}
      onToggleEnglish={vi.fn()}
      onAddBranch={vi.fn()}
      onConfirm={vi.fn()}
      onRemove={vi.fn()}
      onEditBlocks={vi.fn()}
      onSectionCount={onSectionCount}
    />,
  );
  return { onSectionCount };
}

describe("thẻ lựa chọn của phần tự chọn: số câu từng môn sửa được trực tiếp (UNI-3060 / 1769)", () => {
  it("ô số câu của môn trong nhánh sửa được và gọi onSectionCount với số mới", async () => {
    const user = userEvent.setup();
    const { onSectionCount } = renderOptions();
    const field = screen.getByRole("textbox", { name: "Lập trình · INFORMATICS · số câu" });
    expect(field).toHaveValue("2");
    expect(field).not.toHaveAttribute("readonly");
    expect(field).not.toHaveAttribute("aria-readonly");
    expect(screen.queryByRole("link", { name: "Sửa thông tin tổng quan" })).toBeNull();

    await user.clear(field);
    await user.type(field, "4");
    expect(onSectionCount).toHaveBeenLastCalledWith("s-inf", 4);
  });

  it("phương án môn đơn (ví dụ nhánh Tiếng Anh HSA) cũng sửa được số câu trực tiếp", async () => {
    const user = userEvent.setup();
    const part = { ...PART, questionCount: 50, sections: [], options: [ANH_OPTION] } as unknown as ExamPart;
    const { onSectionCount } = renderOptions(part);
    const field = screen.getByRole("textbox", { name: "Tiếng Anh · ANH · số câu" });
    expect(field).toHaveValue("50");
    await user.clear(field);
    await user.type(field, "40");
    expect(onSectionCount).toHaveBeenLastCalledWith("s-anh", 40);
  });
});
