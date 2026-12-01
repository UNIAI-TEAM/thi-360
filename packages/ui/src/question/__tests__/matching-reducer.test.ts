import { readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import {
  matchingReducer,
  type Lifted,
  type MatchingDragEvent,
  type MatchingDragState,
} from "../matching-reducer";

interface WireState {
  pairs: Record<string, string | null>;
  lifted: Lifted | null;
  locked: boolean;
  reuseRight: boolean;
}

interface DragCase {
  id: string;
  spec: string;
  initial: WireState;
  events: MatchingDragEvent[];
  expected: WireState;
  changes: number;
}

const casesPath = path.resolve(import.meta.dirname, "../../../../../contracts/question/matching-drag-cases.json");
const { cases } = JSON.parse(readFileSync(casesPath, "utf8")) as { cases: DragCase[] };

function fromWire(wire: WireState): MatchingDragState {
  return { ...wire, pairs: new Map(Object.entries(wire.pairs)) };
}

function toWire(state: MatchingDragState): WireState {
  return { ...state, pairs: Object.fromEntries(state.pairs) };
}

function run(initial: MatchingDragState, events: readonly MatchingDragEvent[]) {
  let state = initial;
  let changes = 0;
  for (const event of events) {
    const result = matchingReducer(state, event);
    if (result.change !== undefined) {
      changes += 1;
      expect(result.change).toBe(result.state.pairs);
    }
    state = result.state;
  }
  return { state, changes };
}

describe("matchingReducer · contracts/question/matching-drag-cases.json", () => {
  it("bộ ca không rỗng", () => {
    expect(cases.length).toBeGreaterThan(0);
  });

  it.each(cases.map((c) => [`${c.id} (${c.spec})`, c] as const))("%s", (_name, c) => {
    const { state, changes } = run(fromWire(c.initial), c.events);
    expect(toWire(state)).toEqual(c.expected);
    expect(changes).toBe(c.changes);
  });
});

/** mulberry32: cùng hạt giống cho cùng chuỗi, để ca ngẫu nhiên lặp lại được trên mọi máy. */
function prng(seed: number) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const LEFT = ["m1", "m2", "m3", "m4"];
const OPTIONS = ["a", "b", "c", "d", "e", "f"];

function randomEvent(next: () => number): MatchingDragEvent {
  const pick = <T,>(list: readonly T[]) => list[Math.floor(next() * list.length)]!;
  const roll = next();
  if (roll < 0.25) return { type: "LIFT", source: "tray", id: pick(OPTIONS) };
  if (roll < 0.4) return { type: "LIFT", source: "slot", id: pick(LEFT) };
  if (roll < 0.7) return { type: "DROP_ON_SLOT", leftId: pick(LEFT) };
  if (roll < 0.78) return { type: "DROP_ON_TRAY" };
  if (roll < 0.86) return { type: "DROP_OUTSIDE" };
  if (roll < 0.94) return { type: "UNPAIR", leftId: pick(LEFT) };
  if (roll < 0.99) return { type: "CANCEL" };
  return { type: "LOCK" };
}

describe("matchingReducer · chuỗi ngẫu nhiên có hạt giống cố định (AC-6)", () => {
  const SEEDS = [1, 7, 42, 2943, 20261201];
  const STEPS = 2000;

  it.each(SEEDS.flatMap((seed) => [false, true].map((reuseRight) => [seed, reuseRight] as const)))(
    "hạt giống %i, reuseRight = %s",
    (seed, reuseRight) => {
      const next = prng(seed);
      let state: MatchingDragState = {
        pairs: new Map(LEFT.map((id) => [id, null])),
        lifted: null,
        locked: false,
        reuseRight,
      };
      let placed = 0;
      let locks = 0;
      for (let step = 0; step < STEPS; step += 1) {
        const event = randomEvent(next);
        const result = matchingReducer(state, event);
        const before = toWire(state).pairs;
        const after = toWire(result.state).pairs;

        expect([...result.state.pairs.keys()]).toEqual(LEFT);
        if (!reuseRight) {
          const used = [...result.state.pairs.values()].filter((v) => v != null);
          expect(new Set(used).size).toBe(used.length);
        }
        if (event.type === "DROP_OUTSIDE" || event.type === "CANCEL" || event.type === "LOCK") {
          expect(result.change).toBeUndefined();
        }
        if (result.change === undefined) {
          expect(after).toEqual(before);
        } else {
          expect(after).not.toEqual(before);
          placed += 1;
        }
        if (result.state.lifted?.source === "slot") {
          expect(result.state.pairs.get(result.state.lifted.id)).not.toBeNull();
        }
        state = result.state;
        if (state.locked) {
          expect(state.lifted).toBeNull();
          const late = matchingReducer(state, randomEvent(next));
          expect(late.change).toBeUndefined();
          expect(late.state).toBe(state);
          locks += 1;
          state = { ...state, locked: false };
        }
      }
      expect(placed).toBeGreaterThan(0);
      expect(locks).toBeGreaterThan(0);
    },
  );
});
