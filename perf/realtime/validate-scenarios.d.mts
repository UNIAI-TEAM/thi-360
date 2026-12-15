export interface LatencyGroupSpec {
  kind: string;
  count: number;
  screen: string;
  p95LimitMs: number;
  expectedSamples: number;
  announcementAudience?: number;
  minPushDevices?: number;
  pauseWorkerUntilAllGrading?: boolean;
  pageSize?: number;
  defaultFilter?: boolean;
}

export interface LatencyOperationSpec {
  at: number;
  topic: string;
  action: string;
  markKey?: string;
  changesDisplay?: boolean;
  seq?: number;
}

export interface CoalesceBurstSpec {
  topic: string;
  tabs: number;
  writes: number;
  withinSec: number;
  maxLatencyMs: number;
  finalDiffersFromInitial: boolean;
}

export interface LoadScenarioSpec {
  name: string;
  durationMin: number;
  groups: Array<{ kind: string; count: number; screen: string }>;
  transitions: Array<{ atSec: number; group: string; count: number; from: string; to: string; backAtSec: number }>;
  writesPerMinPerGroup: number;
  distinctKeys: boolean;
  burstTicketsIn60s: number;
  burstEssaysIn60s: number;
  burstWindowSec: number;
  operations: Array<{ at: number; topic: string; action: string; markKey?: string; everySec?: number; windowSec?: number; count?: number }>;
}

export interface RealtimeScenarios {
  latency: {
    name: string;
    durationMin: number;
    groups: LatencyGroupSpec[];
    operations: LatencyOperationSpec[];
    coalesceBursts: CoalesceBurstSpec[];
  };
  load: {
    "it-doi": LoadScenarioSpec;
    "don-ghi": LoadScenarioSpec;
  };
}

export function validateScenarios(data: unknown): { ok: boolean; errors: string[] };
export function assertValidScenarios(data: unknown): void;
export function loadAndValidateScenarios(path?: string): RealtimeScenarios;
