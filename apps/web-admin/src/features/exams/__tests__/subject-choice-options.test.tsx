import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { SubjectChoiceOptions } from "../components/subject-choice-options";
import type { BlockMatrix, ExamPartOption, ExamSection } from "../types";

const axes = {
  grades: ["GRADE_10", "GRADE_11", "GRADE_12"],
  difficulties: ["RECOGNITION", "COMPREHENSION", "APPLICATION", "HIGH_APPLICATION"],
};
const labels = {
  grade: (code: string) => ({ GRADE_10: "10", GRADE_11: "11", GRADE_12: "12" })[code] ?? code,
  difficulty: (code: string) => ({ RECOGNITION: "NB", COMPREHENSION: "TH", APPLICATION: "VD", HIGH_APPLICATION: "VDC" })[code] ?? code,
};
const names = { subject: (code: string) => code, combination: (code: string) => code };

const matrix = (grades: number[], diffs: number[]): BlockMatrix => ({
  mode: "SEPARATE",
  unit: "COUNT",
  cells: [],
  byGrade: axes.grades.map((code, index) => ({ code, value: grades[index]! })),
  byDifficulty: axes.difficulties.map((code, index) => ({ code, value: diffs[index]! })),
});

const section = (id: string, subjectCode: string, extra: Partial<ExamSection> = {}): ExamSection => ({
  id,
  subjectCode,
  questionCount: 17,
  knowledgeScope: null,
  answerQuotas: null,
  matrix: null,
  choiceGroup: subjectCode === "HISTORY" || subjectCode === "GEOGRAPHY" ? "SOCIAL" : "NATURAL",
  blocks: [],
  ...extra,
});

const OPTION: ExamPartOption = {
  id: "opt-sci",
  kind: "SUBJECT_CHOICE",
  code: "SCIENCE",
  name: "Khoa học",
  chooseSubjects: 3,
  countsByPick: [17, 17, 16],
  sections: [
    section("s-phy", "PHYSICS", { matrix: matrix([3, 6, 8], [3, 6, 6, 2]) }),
    section("s-chem", "CHEMISTRY", { matrix: matrix([3, 7, 7], [2, 6, 6, 3]) }),
    section("s-bio", "BIOLOGY"),
    section("s-his", "HISTORY"),
    section("s-geo", "GEOGRAPHY"),
  ],
};

function StatefulSubjectChoice({
  onChooseSubjects,
  onPickCount,
}: {
  onChooseSubjects: (choose: number) => void;
  onPickCount: (pickIndex: number, count: number) => void;
}) {
  const [option, setOption] = useState(OPTION);
  return (
    <SubjectChoiceOptions
      option={option}
      names={names}
      axes={axes}
      labels={labels}
      onSelectSection={vi.fn()}
      onChooseSubjects={(choose) => {
        onChooseSubjects(choose);
        setOption((current) => ({
          ...current,
          chooseSubjects: choose,
          countsByPick: Array.from({ length: choose }, () => 25),
        }));
      }}
      onPickCount={(pickIndex, count) => {
        onPickCount(pickIndex, count);
        setOption((current) => ({
          ...current,
          countsByPick: (current.countsByPick ?? []).map((value, idx) => (idx === pickIndex ? count : value)),
        }));
      }}
    />
  );
}

describe("HSA Khoa học: bảng môn của phương án chọn môn (R1-18, UNI-3060 / 1769)", () => {
  it("mỗi môn hiện số câu 17 chỉ đọc trong bảng, ma trận lớp và độ khó quy ra số câu; môn chưa khai ma trận hiện —", () => {
    renderWithProviders(<SubjectChoiceOptions option={OPTION} names={names} axes={axes} labels={labels} onSelectSection={vi.fn()} />);

    expect(screen.getByRole("columnheader", { name: "10/11/12" })).toBeInTheDocument();
    expect(screen.getByRole("columnheader", { name: "NB/TH/VD/VDC" })).toBeInTheDocument();

    const rowOf = (subject: string) => screen.getByRole("row", { name: new RegExp(`^${subject}\\b`) });
    expect(within(rowOf("PHYSICS")).getAllByRole("cell").slice(1, 4).map((cell) => cell.textContent)).toEqual(["17", "3/6/8", "3/6/6/2"]);
    expect(within(rowOf("CHEMISTRY")).getAllByRole("cell").slice(1, 4).map((cell) => cell.textContent)).toEqual(["17", "3/7/7", "2/6/6/3"]);
    expect(within(rowOf("BIOLOGY")).getAllByRole("cell").slice(1, 4).map((cell) => cell.textContent)).toEqual(["17", "—", "—"]);
    expect(within(rowOf("PHYSICS")).queryByRole("textbox")).toBeNull();
  });

  it("ma trận theo tỷ lệ quy ra số câu bằng phần dư lớn nhất trên 17 câu", () => {
    const percent: BlockMatrix = {
      ...matrix([0, 0, 0], [0, 0, 0, 0]),
      unit: "PERCENT",
      byGrade: [{ code: "GRADE_10", value: 30 }, { code: "GRADE_11", value: 30 }, { code: "GRADE_12", value: 40 }],
      byDifficulty: [
        { code: "RECOGNITION", value: 25 },
        { code: "COMPREHENSION", value: 25 },
        { code: "APPLICATION", value: 25 },
        { code: "HIGH_APPLICATION", value: 25 },
      ],
    };
    renderWithProviders(
      <SubjectChoiceOptions option={{ ...OPTION, sections: [section("s-phy", "PHYSICS", { matrix: percent })] }} names={names} axes={axes} labels={labels} onSelectSection={vi.fn()} />,
    );
    const cells = within(screen.getByRole("row", { name: /^PHYSICS/ })).getAllByRole("cell");
    // 17 × 30% = 5,1; 5,1; 6,8 -> 5 + 5 + 7; 17 / 4 = 4,25 mỗi mức -> 5 + 4 + 4 + 4.
    expect(cells[2]!.textContent).toBe("5/5/7");
    expect(cells[3]!.textContent).toBe("5/4/4/4");
  });

  it("sửa được số môn chọn (choose k) và số câu theo lượt chọn (countsByPick)", async () => {
    const user = userEvent.setup();
    const onChooseSubjects = vi.fn();
    const onPickCount = vi.fn();
    renderWithProviders(<StatefulSubjectChoice onChooseSubjects={onChooseSubjects} onPickCount={onPickCount} />);

    const thirdPick = screen.getByRole("textbox", { name: "Số câu cho môn chọn thứ 3" });
    expect(thirdPick).toHaveValue("16");
    await user.clear(thirdPick);
    await user.type(thirdPick, "17");
    expect(onPickCount).toHaveBeenLastCalledWith(2, 17);

    const chooseInput = screen.getByRole("textbox", { name: "Số môn học viên chọn" });
    expect(chooseInput).toHaveValue("3");
    await user.clear(chooseInput);
    await user.type(chooseInput, "2");
    expect(onChooseSubjects).toHaveBeenLastCalledWith(2);
  });
});
