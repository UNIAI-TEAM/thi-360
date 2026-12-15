export interface PerfMark {
  topic: string;
  matchKey: string;
  commitAt: number;
}

export interface OperationRecord {
  id: string;
  topic: string;
  action: string;
  matchKey?: string | null;
  startedAt: number;
  completedAt: number;
}

export interface UiObservation {
  operationId: string;
  tab: string;
  matchKey?: string | null;
  uiAt: number | null;
  reachedFinalValue?: boolean;
}

export interface Sample {
  operation: string;
  topic: string;
  tab: string;
  startedAt: number;
  endedAt: number;
  commitAt: number;
  uiAt: number;
  latencyMs: number;
}

export interface MatchFailure {
  reason: string;
  operationId?: string;
  tab?: string;
  topic?: string;
  matchKey?: string;
  expectedCount?: number;
  matchedCount?: number;
  latencyMs?: number;
  maxLatencyMs?: number;
  expectedTabs?: number;
  actualTabs?: number;
  commitAt?: number;
  uiAt?: number;
}

export function parsePerfMarks(rawLines: string[]): PerfMark[];
export function percentile(values: number[], p: number): number | null;
export function matchSamples(input: {
  operations: OperationRecord[];
  marks: PerfMark[];
  observations: UiObservation[];
}): { samples: Sample[]; failures: MatchFailure[] };

export function evaluateLatencyGroup(input: {
  group: string;
  operations: OperationRecord[];
  marks: PerfMark[];
  observations: UiObservation[];
  expectedCount: number;
  p95LimitMs: number;
}): {
  ok: boolean;
  group: string;
  expectedCount: number;
  matchedCount: number;
  p50: number | null;
  p95: number | null;
  p99: number | null;
  max: number | null;
  p95LimitMs: number;
  failures: MatchFailure[];
  samples: Sample[];
};

export function evaluateCoalesceBurst(input: {
  burstOp: OperationRecord;
  marks: PerfMark[];
  observations: UiObservation[];
  expectedTabs: number;
  maxLatencyMs: number;
}): {
  ok: boolean;
  topic: string;
  commitAt: number | null;
  expectedTabs: number;
  passedTabs: number;
  maxObservedMs: number | null;
  maxLatencyMs: number;
  failures: MatchFailure[];
};
