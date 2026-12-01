import { PRESET_PALETTES, resolveThemeTokens, safeContrastRatio, TEXT_CONTRAST_RATIO, type ThemeMode } from "@thi360/ui";
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { ExamStructureList } from "../components/exam-structure-list";
import type { ExamPart, ExamSection } from "../types";

const section = (id: string, subjectCode: string): ExamSection => ({
  id,
  subjectCode,
  questionCount: 10,
  knowledgeScope: null,
  answerQuotas: null,
  matrix: null,
  choiceGroup: null,
  blocks: [],
});

const parts: ExamPart[] = [
  {
    id: "p1",
    order: 1,
    name: "P1",
    durationMinutes: 60,
    questionCount: 20,
    questionCountOnPaper: 20,
    questionCountRequired: 20,
    participation: { mode: "ALL", choose: null },
    mode: "FIXED",
    sections: [section("s1", "AA"), section("s2", "BB")],
    options: [],
  },
];

function metaClasses(current: boolean): string[] {
  return screen
    .getAllByRole("button")
    .filter((item) => item.hasAttribute("data-list-item") && item.hasAttribute("aria-current") === current)
    .flatMap((item) => Array.from(item.children, (child) => child.className))
    .filter((name) => name.split(" ").includes("shrink-0") && name.split(" ").includes("text-caption"));
}

describe("D-90", () => {
  it.each(["section", "part"] as const)("%s: meta đang chọn text-text, còn lại text-text-muted", (kind) => {
    renderWithProviders(
      <ExamStructureList
        parts={parts}
        combinations={[]}
        sectionStates={null}
        selection={kind === "section" ? { kind, sectionId: "s1" } : { kind, partId: "p1" }}
        issues={[]}
        names={{ subject: (code) => code, combination: (code) => code }}
        onSelect={vi.fn()}
      />,
    );
    const selected = metaClasses(true);
    expect(selected.length).toBe(1);
    for (const name of selected) expect(name.split(" ")).toEqual(["shrink-0", "text-caption", "text-text"]);
    const others = metaClasses(false);
    expect(others.length).toBeGreaterThanOrEqual(1);
    for (const name of others) expect(name.split(" ")).toEqual(["shrink-0", "text-caption", "text-text-muted"]);
  });

  it.each([
    ["o1", "text-text"],
    ["o2", "text-text-muted"],
  ])("option: %s %s", (id, color) => {
    const option = (optionId: string, name: string) => ({
      id: optionId,
      kind: "SUBJECT_CHOICE" as const,
      code: name,
      name,
      sections: [section(`${optionId}-s`, "AA")],
      chooseSubjects: 2,
      countsByPick: null,
    });
    renderWithProviders(
      <ExamStructureList
        parts={[{ ...parts[0]!, mode: "CHOICE", sections: [], options: [option("o1", "OPT1"), option("o2", "OPT2")] }]}
        combinations={[]}
        sectionStates={null}
        selection={{ kind: "option", partId: "p1", optionId: "o1" }}
        issues={[]}
        names={{ subject: (code) => code, combination: (code) => code }}
        onSelect={vi.fn()}
      />,
    );
    const button = screen.getByRole("button", { name: new RegExp(id === "o1" ? "OPT1" : "OPT2") });
    expect(button.hasAttribute("aria-current")).toBe(id === "o1");
    const notes = button.querySelectorAll("span.text-caption.font-normal");
    expect(notes).toHaveLength(1);
    expect(notes[0]!.className.split(" ")).toEqual(["text-caption", "font-normal", color]);
  });

  const cells = PRESET_PALETTES.flatMap((preset) =>
    (["light", "dark"] as ThemeMode[]).map((mode) => [preset.id, mode] as const),
  );

  it("18 x 2", () => expect(cells).toHaveLength(36));

  it.each(cells)("%s %s: text / primary-100 >= 4.5", (id, mode) => {
    const tokens = resolveThemeTokens({ presetId: id }, mode);
    const ratio = safeContrastRatio(tokens.text, tokens.primary100);
    expect(tokens.vars["--color-primary-100"]).toBe(tokens.primary100);
    expect(ratio).toBeGreaterThanOrEqual(TEXT_CONTRAST_RATIO);
  });
});
