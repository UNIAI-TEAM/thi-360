import { normalizeFilterText } from "@thi360/ui";
import type { MyExamCardData } from "./api";

export const shelfStates = ["ALL", "IN_PROGRESS", "CAN_START", "EXHAUSTED"] as const;
export type ShelfState = (typeof shelfStates)[number];

export function selectShelf(cards: MyExamCardData[], state: ShelfState, term: string) {
  const needle = normalizeFilterText(term);
  return cards.filter(
    (c) =>
      (state === "ALL" || c.state === state) &&
      (!needle ||
        normalizeFilterText(
          [
            c.name,
            c.code,
            c.examKind.code,
            c.examKind.nameVi,
            c.examKind.nameEn,
            c.className,
            ...(c.classes ?? []).map((cls) => cls.className),
            ...(c.bundles ?? []).map((b) => b.name),
          ].join(" "),
        ).includes(needle)),
  );
}
