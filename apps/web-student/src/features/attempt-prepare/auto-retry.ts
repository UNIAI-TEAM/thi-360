import { safeStorageGet, safeStorageRemove, safeStorageSet } from "@/features/attempt-draft/session-storage";
import type { AttemptStateResponse } from "./api";

export const AUTO_RETRY_DELAYS_MS = [2000, 4000, 8000] as const;
export const AUTO_RETRY_JITTER_RATIO = 0.2;

export type AutoRetryCount = 0 | 1 | 2 | 3;

export interface AutoRetryChain {
  readonly used: AutoRetryCount;
}

export const NEW_AUTO_RETRY_CHAIN: AutoRetryChain = { used: 0 };

export type AutoRetryDecision =
  | { kind: "retry"; delayMs: number; chain: AutoRetryChain }
  | { kind: "give-up" }
  | { kind: "not-eligible" };

export type AbortReason = AttemptStateResponse["abortReason"] | null;

/** `random` returns a value in [0, 1), like `Math.random`. */
export function nextAutoRetry(
  chain: AutoRetryChain,
  abortReason: AbortReason,
  random: () => number,
): AutoRetryDecision {
  if (abortReason !== "GENERATION_BUSY") return { kind: "not-eligible" };
  if (chain.used === 3) return { kind: "give-up" };
  const baseMs = AUTO_RETRY_DELAYS_MS[chain.used];
  const jitter = (random() * 2 - 1) * AUTO_RETRY_JITTER_RATIO;
  return {
    kind: "retry",
    delayMs: Math.round(baseMs * (1 + jitter)),
    chain: { used: (chain.used + 1) as AutoRetryCount },
  };
}

/**
 * "replaced": the waiting screen is being replaced (new attempt or navigation away).
 * "failed": the start call failed and its error is shown on the waiting screen.
 */
export type AutoRestartOutcome = "replaced" | "failed";

export interface AutoRetry {
  chain: AutoRetryChain;
  restart: (chain: AutoRetryChain, signal: AbortSignal) => Promise<AutoRestartOutcome>;
}

const CARRIED_CHAIN_KEY_PREFIX = "thi360:attempt-retry-chain:";

function carriedChainKey(userId: string, attemptId: string): string {
  return `${CARRIED_CHAIN_KEY_PREFIX}${userId}:${attemptId}`;
}

function parseChain(raw: string | null): AutoRetryChain | null {
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (typeof parsed !== "object" || parsed === null) return null;
    const used = (parsed as Record<string, unknown>).used;
    return used === 0 || used === 1 || used === 2 || used === 3 ? { used } : null;
  } catch {
    return null;
  }
}

/**
 * The attempt page reloads on every switch to a new attempt id, so a chain that
 * continues on the new attempt travels through the tab's sessionStorage.
 */
export function carryAutoRetryChain(userId: string, attemptId: string, chain: AutoRetryChain): void {
  safeStorageSet("session", carriedChainKey(userId, attemptId), JSON.stringify(chain));
}

export function readCarriedAutoRetryChain(userId: string, attemptId: string): AutoRetryChain | null {
  return parseChain(safeStorageGet("session", carriedChainKey(userId, attemptId)));
}

export function clearCarriedAutoRetryChain(userId: string, attemptId: string): void {
  safeStorageRemove("session", carriedChainKey(userId, attemptId));
}
