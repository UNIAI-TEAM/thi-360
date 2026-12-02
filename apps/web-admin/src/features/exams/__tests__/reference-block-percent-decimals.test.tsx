import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it } from "vitest";
import type { ContentReference } from "@/features/content/types";
import { getContentReferenceFixture } from "@/test/fixtures/content-reference";
import { renderWithProviders } from "@/test/render";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { ReferenceBlock } from "../subject-forms/reference-block";
import { subjectFormFor } from "../subject-forms/registry";
import type { BlockMatrix, ExamSection } from "../types";
import { block, section as buildSection } from "./subject-form-builders";

/** D-103 (B9 W3): ô tỷ lệ của ma trận môn ở cặp TSA nhận tối đa một chữ số thập phân; 9 kỳ cũ không đổi. */

const AXES = { grades: ["G10"], difficulties: ["A", "B"] };
const LABELS = { grade: (code: string) => code, difficulty: (code: string) => code };

const percentMatrix = (a: number, b: number): BlockMatrix => ({
  mode: "SEPARATE",
  unit: "PERCENT",
  basis: "QUESTION",
  gradeEnforcement: "REQUIRED",
  difficultyEnforcement: "REQUIRED",
  cells: [],
  byGrade: [],
  byDifficulty: [
    { code: "A", value: a },
    { code: "B", value: b },
  ],
});

async function harness(maxPercentDecimals: number | undefined, kindCode: string, subjectCode: string) {
  const reference = (await getContentReferenceFixture()) as unknown as ContentReference;
  const entry = subjectFormFor(kindCode, subjectCode)!;
  function Harness() {
    const [section, setSection] = useState<ExamSection>(() =>
      buildSection("sec-1", subjectCode, [block("b1", { questionCount: 40 })], { questionCount: 40, matrix: percentMatrix(42.5, 57.5) }),
    );
    return (
      <ReferenceBlock
        legacy={false}
        section={section}
        entry={entry}
        axes={AXES}
        labels={LABELS}
        subjectName="Môn"
        count={40}
        budgetCount={40}
        rawInputs={createRawInputStore()}
        reference={reference}
        examQuotas={[]}
        topicError={null}
        unitSwitch={maxPercentDecimals === undefined ? "inline" : "none"}
        maxPercentDecimals={maxPercentDecimals}
        onChange={(update) => setSection(update)}
      />
    );
  }
  return renderWithProviders(<Harness />);
}

const difficultyTable = () => screen.getAllByRole("table").find((table) => within(table).queryByRole("rowheader", { name: "A" }))!;
const cellA = () => within(difficultyTable()).getAllByRole("textbox")[0]!;

describe("ReferenceBlock maxPercentDecimals (D-103)", () => {
  it("có prop 1: 37,55 báo lỗi ngay dưới ô, 37,5 và 42,5 không báo", async () => {
    const user = userEvent.setup();
    await harness(1, "TSA", "TOAN");
    expect(cellA()).toHaveValue("42,5");
    expect(document.querySelector("[data-percent-decimals-error]")).toBeNull();

    await user.clear(cellA());
    await user.type(cellA(), "37,55");
    const error = document.querySelector("[data-percent-decimals-error]");
    expect(error).toHaveTextContent("Tỷ lệ chỉ nhận tối đa 1 chữ số thập phân.");
    expect(cellA()).toHaveAttribute("aria-invalid", "true");
    expect(cellA().getAttribute("aria-describedby")).toContain(error!.id);

    await user.clear(cellA());
    await user.type(cellA(), "37.5");
    expect(document.querySelector("[data-percent-decimals-error]")).toBeNull();
    expect(cellA()).not.toHaveAttribute("aria-invalid");
  });

  it("không truyền prop (kỳ cũ): 37,55 vẫn nhận như hôm nay, không có dòng lỗi", async () => {
    const user = userEvent.setup();
    await harness(undefined, "SP2E", "LY");
    await user.clear(cellA());
    await user.type(cellA(), "37,55");
    expect(cellA()).toHaveValue("37,55");
    expect(cellA()).not.toHaveAttribute("aria-invalid");
    expect(document.querySelector("[data-percent-decimals-error]")).toBeNull();
  });
});
