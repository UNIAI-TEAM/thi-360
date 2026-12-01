import type { MyExamCardData } from "./api";

export const shelfStates = ["ALL", "IN_PROGRESS", "CAN_START", "EXHAUSTED"] as const;
export type ShelfState = (typeof shelfStates)[number];

function searchKey(value: string) {
  return value.normalize("NFD").replace(/\p{M}/gu, "").replace(/đ/gi, "d").toLowerCase().trim();
}

export function selectShelf(cards: MyExamCardData[], state: ShelfState, term: string) {
  const needle = searchKey(term);
  return cards.filter(
    (c) =>
      (state === "ALL" || c.state === state) &&
      (!needle ||
        searchKey(
          [
            c.name,
            c.code,
            c.examKind.code,
            c.examKind.nameVi,
            c.examKind.nameEn,
            c.className,
            ...(c.bundles ?? []).map((b) => b.name),
          ].join(" "),
        ).includes(needle)),
  );
}
