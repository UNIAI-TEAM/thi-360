import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { PartOptions } from "../components/part-options";
import { withSectionTarget } from "../structure-rules";
import type { ExamPart, ExamPartOption, ExamSection } from "../types";

/** UNI-3060 / 1769: số câu từng môn trong thẻ lựa chọn (nhánh BRANCH / phương án Tiếng Anh) sửa được trực tiếp ở bước 2. */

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
  questionCountOnPaper: 4,
  questionCountRequired: 4,
  codeSource: null,
  sections: [section("s-common", "COMMON", 2)],
  options: [BRANCH],
} as unknown as ExamPart;

const names = {
  subject: (code: string) => (code === "LY" ? "Vật lí" : code),
  combination: (code: string) => code,
};

function StatefulPartOptions({
  initialPart,
  showEnglish = false,
  onSectionCount,
}: {
  initialPart: ExamPart;
  showEnglish?: boolean;
  onSectionCount: (sectionId: string, count: number) => void;
}) {
  const [part, setPart] = useState(initialPart);
  return (
    <PartOptions
      part={part}
      names={names}
      issues={[]}
      showEnglish={showEnglish}
      branchSubjects={[]}
      onToggleEnglish={vi.fn()}
      onAddBranch={vi.fn()}
      onConfirm={vi.fn()}
      onRemove={vi.fn()}
      onEditBlocks={vi.fn()}
      onSectionCount={(sectionId, count) => {
        onSectionCount(sectionId, count);
        setPart((current) => withSectionTarget(current, sectionId, count));
      }}
    />
  );
}

describe("thẻ lựa chọn của phần tự chọn: số câu từng môn sửa được trực tiếp (UNI-3060 / 1769)", () => {
  it("ô số câu của môn trong nhánh sửa được và gọi onSectionCount với số mới", async () => {
    const user = userEvent.setup();
    const onSectionCount = vi.fn();
    renderWithProviders(<StatefulPartOptions initialPart={PART} onSectionCount={onSectionCount} />);
    const field = screen.getByRole("textbox", { name: "Lập trình · INFORMATICS · số câu" });
    expect(field).toHaveValue("2");
    expect(field).not.toHaveAttribute("readonly");
    expect(field).not.toHaveAttribute("aria-readonly");
    expect(screen.queryByRole("link", { name: "Sửa thông tin tổng quan" })).toBeNull();

    await user.clear(field);
    await user.type(field, "4");
    expect(onSectionCount).toHaveBeenLastCalledWith("s-inf", 4);
  });

  it("mọi phương án SUBJECT (kể cả mã khác ENGLISH/ANH) đều hiện, sửa số câu được và hộp xóa dùng tên môn", async () => {
    const user = userEvent.setup();
    const onSectionCount = vi.fn();
    const physicsOption: ExamPartOption = {
      id: "opt-ly",
      kind: "SUBJECT",
      code: "LY",
      chooseSubjects: null,
      countsByPick: null,
      sections: [section("s-ly", "LY", 50)],
    };
    const part = {
      ...PART,
      questionCount: 50,
      questionCountOnPaper: 50,
      questionCountRequired: 50,
      sections: [],
      options: [ANH_OPTION, physicsOption],
    } as unknown as ExamPart;
    renderWithProviders(<StatefulPartOptions initialPart={part} onSectionCount={onSectionCount} />);

    const anhField = screen.getByRole("textbox", { name: "Tiếng Anh · ANH · số câu" });
    expect(anhField).toHaveValue("50");
    await user.clear(anhField);
    await user.type(anhField, "40");
    expect(onSectionCount).toHaveBeenLastCalledWith("s-anh", 40);

    const lyField = screen.getByRole("textbox", { name: "Vật lí · Vật lí · số câu" });
    expect(lyField).toHaveValue("50");
    await user.clear(lyField);
    await user.type(lyField, "45");
    expect(onSectionCount).toHaveBeenLastCalledWith("s-ly", 45);

    await user.click(screen.getByRole("button", { name: "Gỡ Vật lí khỏi bài thi" }));
    expect(await screen.findByRole("heading", { name: "Gỡ Vật lí khỏi bài thi?" })).toBeInTheDocument();
  });
});
