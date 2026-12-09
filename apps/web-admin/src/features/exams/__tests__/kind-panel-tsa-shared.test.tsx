import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { getContentReferenceFixture } from "@/test/fixtures/content-reference";
import { renderWithProviders } from "@/test/render";
import type { ContentReference } from "@/features/content/types";
import { mapParts } from "../api-mapping";
import type { SectionContext } from "../components/exam-structure-draft";
import { KIND_PANELS } from "../subject-forms/kind-panels";
import { MatrixForm } from "../subject-forms/matrix-form";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { selectAllSubjectForms } from "../subject-forms/selection";
import type { ExamSection } from "../types";
import { standardExam } from "./subject-form-builders";
import { tsaTemplateWire } from "./tsa-payload-harness";

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

/** UNI-1764 (08/12): cả 5 môn TSA dùng ma trận như Toán HSA, không có điểm cắm riêng của kỳ. */
describe("KIND_PANELS & MatrixForm của TSA (UNI-1764)", () => {
  it.each(["TOAN", "VAN", "LY", "HOA", "SINH"])("TSA:%s không có điểm cắm riêng", (subject) => {
    expect(KIND_PANELS.TSA?.[subject]).toBeUndefined();
  });

  it("cả 5 môn của mẫu TSA_FULL mở MatrixForm, mặc định Không giới hạn MAPID, không khóa công tắc Bắt buộc ↔ Chỉ đối chiếu, VAN ẩn Khối lớp và hiện 2 × 10", async () => {
    const parts = mapParts(tsaTemplateWire("TSA_FULL").structure.parts);
    const selected = selectAllSubjectForms(standardExam("TSA"), parts);
    const reference: ContentReference = await getContentReferenceFixture();
    const axes = {
      grades: reference.grades.map((grade) => grade.code),
      difficulties: reference.difficulties.map((difficulty) => difficulty.code),
    };

    const subjects: string[] = [];
    for (const part of parts) {
      for (const section of part.sections) {
        subjects.push(section.subjectCode);
        expect(selected[section.id], `select ${section.subjectCode}`).toEqual({ form: "MATRIX", notice: false });

        const context: SectionContext = {
          part,
          option: null,
          section,
          location: { partId: part.id, optionId: null, sectionId: section.id },
        };
        const view = renderWithProviders(
          <MatrixForm
            context={context}
            subjectName={section.subjectCode}
            axes={axes}
            labels={{ grade: (value) => value, difficulty: (value) => value }}
            reference={reference}
            onChange={() => undefined}
            examId="exam-tsa"
            examKind="TSA"
            rawInputs={createRawInputStore()}
          />,
        );

        // Không gắn MAPID mặc định: chế độ "Không giới hạn MAPID" được chọn.
        expect(screen.getByTestId("mapid-mode-all")).toBeChecked();
        expect(screen.queryByRole("radio", { name: /Theo vị trí của mẫu/i })).toBeNull();
        expect(screen.queryByRole("radio", { name: /Theo phân bổ tùy chỉnh/i })).toBeNull();

        // Không khóa theo mẫu (UNI-1769): công tắc "Áp dụng khi sinh đề" bật sẵn theo mẫu (Bắt buộc) nhưng người soạn tự tắt được.
        const applySwitches = screen.getAllByRole("switch", { name: /Áp dụng khi sinh đề/i });
        expect(applySwitches.length).toBe(section.subjectCode === "VAN" ? 1 : 2);
        for (const sw of applySwitches) {
          expect(sw).toBeEnabled();
          expect(sw).toHaveAttribute("aria-checked", "true");
        }

        if (section.subjectCode === "VAN") {
          expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).toBeNull();
          expect(screen.getByRole("heading", { level: 3, name: "Độ khó" })).toBeInTheDocument();
          expect(screen.queryByRole("heading", { level: 4, name: "Độ khó" })).toBeNull();
          expect(screen.getByDisplayValue("Bài đọc")).toBeInTheDocument();
          expect(screen.getByRole("textbox", { name: "Số chùm của Bài đọc" })).toHaveValue("2");
          expect(screen.getByRole("textbox", { name: "Số câu mỗi chùm của Bài đọc" })).toHaveValue("10");
        } else {
          expect(screen.getByRole("heading", { level: 4, name: "Khối lớp" })).toBeInTheDocument();
          expect(screen.getByRole("heading", { level: 4, name: "Độ khó" })).toBeInTheDocument();
        }

        view.unmount();
      }
    }
    expect(subjects).toEqual(["TOAN", "VAN", "LY", "HOA", "SINH"]);
  });

  it("TSA Đọc hiểu: tắt được công tắc Bắt buộc → Chỉ đối chiếu, sửa 2 × 10 → 3 × 8 và thêm dòng Câu chùm mới không gắn MAPID lẫn childAnswerType", async () => {
    const user = userEvent.setup();
    const parts = mapParts(tsaTemplateWire("TSA_PART_READING").structure.parts);
    const part = parts[0]!;
    const initial = part.sections[0]!;
    const reference: ContentReference = await getContentReferenceFixture();
    const axes = {
      grades: reference.grades.map((grade) => grade.code),
      difficulties: reference.difficulties.map((difficulty) => difficulty.code),
    };
    const rawInputs = createRawInputStore();
    let latest: ExamSection = initial;

    function Harness() {
      const [section, setSection] = useState(initial);
      latest = section;
      return (
        <MatrixForm
          context={{ part, option: null, section, location: { partId: part.id, optionId: null, sectionId: section.id } }}
          subjectName="Ngữ văn"
          axes={axes}
          labels={{ grade: (value) => value, difficulty: (value) => value }}
          reference={reference}
          onChange={(update) => setSection(update)}
          examId="exam-tsa"
          examKind="TSA"
          rawInputs={rawInputs}
        />
      );
    }

    renderWithProviders(<Harness />);

    const applySwitch = screen.getByRole("switch", { name: /Áp dụng khi sinh đề/i });
    await user.click(applySwitch);
    expect(latest.matrix?.difficultyEnforcement).toBe("REFERENCE");

    const setsInput = screen.getByRole("textbox", { name: "Số chùm của Bài đọc" });
    await user.clear(setsInput);
    await user.type(setsInput, "3");
    const sizeInput = screen.getByRole("textbox", { name: "Số câu mỗi chùm của Bài đọc" });
    await user.clear(sizeInput);
    await user.type(sizeInput, "8");
    expect(latest.blocks[0]).toMatchObject({ setCount: 3, setSize: 8, questionCount: 24 });

    await user.click(screen.getByRole("button", { name: /Thêm dòng loại câu/i }));
    await user.click(await screen.findByRole("menuitem", { name: /Bộ câu hỏi|Câu chùm/i }));
    expect(latest.blocks).toHaveLength(2);
    expect(latest.blocks[1]).toMatchObject({
      questionType: "QUESTION_SET",
      childAnswerType: null,
      knowledgeScope: null,
    });
    expect(latest.mapidRules).toBeUndefined();
  });
});
