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
