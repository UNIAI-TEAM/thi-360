import { configuredCount, resolveCounts } from "./row-counts";
import type { ExamPart, ExamSection, QuestionBlock, TypeCount } from "./types";

function addSectionBlockCounts(sections: readonly ExamSection[], counts: Map<TypeCount["questionType"], number>): void {
  for (const section of sections) {
    const resolved = resolveCounts(section);
    for (const block of section.blocks) {
      if (block.omitted) continue;
      const type = block.questionType ?? "ANY";
      const count = resolved.of(block.id) ?? 0;
      if (count > 0) counts.set(type, (counts.get(type) ?? 0) + count);
    }
  }
}

function addDirectBlockCounts(blocks: readonly QuestionBlock[], counts: Map<TypeCount["questionType"], number>): void {
  for (const block of blocks) {
    if (block.omitted) continue;
    const type = block.questionType ?? "ANY";
    const count = configuredCount(block) ?? 0;
    if (count > 0) counts.set(type, (counts.get(type) ?? 0) + count);
  }
}

export function partTypeCounts(part: ExamPart): TypeCount[] {
  const counts = new Map<TypeCount["questionType"], number>();
  const choice = part.participation?.mode === "CHOICE" || part.mode === "CHOICE" || (part.sections.length === 0 && part.options.length > 0);
  if (choice) {
    const first = part.options[0];
    if (first && first.kind !== "SUBJECT_CHOICE") {
      addSectionBlockCounts(first.sections, counts);
      addDirectBlockCounts(first.blocks ?? [], counts);
    }
  } else {
    addSectionBlockCounts(part.sections, counts);
  }
  return [...counts].map(([questionType, questionCount]) => ({ questionType, questionCount }));
}
