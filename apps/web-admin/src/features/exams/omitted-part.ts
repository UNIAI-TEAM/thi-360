export function isAllOmittedPart(sections: ReadonlyArray<{ blockCount: number; omittedCount: number }>): boolean {
  return sections.length > 0 && sections.every((section) => section.omittedCount > 0 && section.omittedCount === section.blockCount);
}
