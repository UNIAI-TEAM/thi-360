import { normalizeFilterText } from "@thi360/ui";
import type { MyExamCardData } from "./api";

export const MY_EXAMS_PATH = "/home";
export const shelfStates = ["ALL", "IN_PROGRESS", "CAN_START", "EXHAUSTED"] as const;
export type ShelfState = (typeof shelfStates)[number];

export interface ShelfFilterState {
  state: ShelfState;
  q: string;
}

export function isShelfState(value: string | null | undefined): value is ShelfState {
  return (shelfStates as readonly string[]).includes(value ?? "");
}

export function parseShelfSearchParams(params: Pick<URLSearchParams, "get">): ShelfFilterState {
  const rawState = params.get("state")?.trim() ?? "";
  const state: ShelfState = isShelfState(rawState) ? rawState : "ALL";
  const q = params.get("q")?.trim() ?? "";
  return { state, q };
}

export function toShelfSearchString(filter: ShelfFilterState): string {
  const params = new URLSearchParams();
  if (filter.state !== "ALL") params.set("state", filter.state);
  const q = filter.q.trim();
  if (q) params.set("q", q);
  return params.toString();
}

export function buildMyExamsHref(filter: ShelfFilterState): string {
  const qs = toShelfSearchString(filter);
  return qs ? `${MY_EXAMS_PATH}?${qs}` : MY_EXAMS_PATH;
}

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
