/**
 * Máy trạng thái kéo thả của câu Ghép đôi (kế hoạch TSA B1, P-10). Thuần: không React, không DOM, để
 * web, Android, iOS chạy cùng bộ ca `contracts/question/matching-drag-cases.json`.
 * Kéo chuột, chạm, bấm hai lượt và bàn phím đều quy về cùng các sự kiện dưới đây.
 */

export type LeftId = string;
export type OptionId = string;

export type Lifted = { source: "tray"; id: OptionId } | { source: "slot"; id: LeftId };

export interface MatchingDragState {
  /** Mọi mục trái đều có khóa; `null` là ô chờ. */
  pairs: ReadonlyMap<LeftId, OptionId | null>;
  lifted: Lifted | null;
  locked: boolean;
  reuseRight: boolean;
}

export type MatchingDragEvent =
  | { type: "LIFT"; source: "tray"; id: OptionId }
  | { type: "LIFT"; source: "slot"; id: LeftId }
  | { type: "DROP_ON_SLOT"; leftId: LeftId }
  | { type: "DROP_ON_TRAY" }
  | { type: "DROP_OUTSIDE" }
  | { type: "UNPAIR"; leftId: LeftId }
  | { type: "CANCEL" }
  | { type: "LOCK" };

export interface MatchingDragResult {
  state: MatchingDragState;
  /** Giá trị mới khi `pairs` đổi; mỗi sự kiện tối đa một lần. */
  change?: ReadonlyMap<LeftId, OptionId | null>;
}

export function matchingReducer(state: MatchingDragState, event: MatchingDragEvent): MatchingDragResult {
  if (state.locked) return { state };
  switch (event.type) {
    case "LOCK":
      return { state: { ...state, lifted: null, locked: true } };
    case "CANCEL":
    case "DROP_OUTSIDE":
      return { state: drop(state) };
    case "LIFT":
      return { state: lift(state, event) };
    case "DROP_ON_SLOT":
      return dropOnSlot(state, event.leftId);
    case "DROP_ON_TRAY":
      if (state.lifted?.source !== "slot") return { state: drop(state) };
      return withPairs(drop(state), setPair(state.pairs, state.lifted.id, null));
    case "UNPAIR": {
      if (state.pairs.get(event.leftId) == null) return { state };
      const lifted = state.lifted?.source === "slot" && state.lifted.id === event.leftId ? null : state.lifted;
      return withPairs({ ...state, lifted }, setPair(state.pairs, event.leftId, null));
    }
  }
}

function drop(state: MatchingDragState): MatchingDragState {
  return state.lifted == null ? state : { ...state, lifted: null };
}

/** Cầm lại đúng thẻ đang cầm thì bỏ cầm (bấm hai lượt, R-14). */
function lift(state: MatchingDragState, target: Lifted): MatchingDragState {
  if (state.lifted?.source === target.source && state.lifted.id === target.id) return drop(state);
  if (target.source === "slot") {
    if (state.pairs.get(target.id) == null) return state;
  } else if (!state.reuseRight && [...state.pairs.values()].includes(target.id)) {
    return state;
  }
  return { ...state, lifted: { source: target.source, id: target.id } };
}

function dropOnSlot(state: MatchingDragState, leftId: LeftId): MatchingDragResult {
  const { lifted, pairs } = state;
  if (lifted == null || !pairs.has(leftId)) return { state: drop(state) };
  const settled = drop(state);
  if (lifted.source === "tray") {
    if (pairs.get(leftId) === lifted.id) return { state: settled };
    return withPairs(settled, setPair(pairs, leftId, lifted.id));
  }
  const from = lifted.id;
  if (from === leftId) return { state: settled };
  const moving = pairs.get(from) ?? null;
  const displaced = state.reuseRight ? null : (pairs.get(leftId) ?? null);
  const next = new Map(pairs);
  next.set(leftId, moving);
  next.set(from, displaced);
  return withPairs(settled, next);
}

function setPair(
  pairs: ReadonlyMap<LeftId, OptionId | null>,
  leftId: LeftId,
  optionId: OptionId | null,
): Map<LeftId, OptionId | null> {
  const next = new Map(pairs);
  next.set(leftId, optionId);
  return next;
}

function withPairs(state: MatchingDragState, pairs: ReadonlyMap<LeftId, OptionId | null>): MatchingDragResult {
  return { state: { ...state, pairs }, change: pairs };
}
