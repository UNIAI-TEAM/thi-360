import { systemClock, type Clock } from "./types";

export interface DeadlineDebtOptions<T> {
  readonly deadlineAt: number;
  readonly clock?: Clock;
  readonly fetchLatest: () => Promise<T>;
  readonly isTerminal: (value: T) => boolean;
  readonly onResult?: (value: T) => void;
  readonly onTimeout: (error?: unknown) => void;
}

export interface DeadlineDebt<T> {
  markStretched(): void;
  markTerminal(): void;
  recordFetch(startedAt: number, value: T): void;
  onDeadlineReached(): Promise<void>;
  wasStretched(): boolean;
  isSettled(): boolean;
  dispose(): void;
}

export function createDeadlineDebt<T>(options: DeadlineDebtOptions<T>): DeadlineDebt<T> {
  const clock = options.clock ?? systemClock;
  let stretched = false;
  let terminal = false;
  let settled = false;
  let disposed = false;
  let postDeadlineFetchCompleted = false;
  let inFlightCatchUp: Promise<void> | null = null;

  function markStretched(): void {
    if (disposed || terminal) return;
    stretched = true;
  }

  function markTerminal(): void {
    terminal = true;
    settled = true;
  }

  function recordFetch(startedAt: number, value: T): void {
    if (disposed) return;
    if (options.isTerminal(value)) {
      markTerminal();
      return;
    }
    if (startedAt >= options.deadlineAt) {
      postDeadlineFetchCompleted = true;
    }
  }

  function onDeadlineReached(): Promise<void> {
    if (disposed || terminal || settled) {
      return Promise.resolve();
    }
    if (clock.now() < options.deadlineAt) {
      return Promise.resolve();
    }
    if (inFlightCatchUp) {
      return inFlightCatchUp;
    }

    if (!stretched || postDeadlineFetchCompleted) {
      settled = true;
      options.onTimeout();
      return Promise.resolve();
    }

    inFlightCatchUp = (async () => {
      try {
        const value = await options.fetchLatest();
        if (disposed || terminal) return;
        options.onResult?.(value);
        if (options.isTerminal(value)) {
          markTerminal();
          return;
        }
        settled = true;
        options.onTimeout();
      } catch (error) {
        if (disposed || terminal) return;
        settled = true;
        options.onTimeout(error);
      } finally {
        inFlightCatchUp = null;
      }
    })();

    return inFlightCatchUp;
  }

  function dispose(): void {
    disposed = true;
    settled = true;
  }

  return {
    markStretched,
    markTerminal,
    recordFetch,
    onDeadlineReached,
    wasStretched: () => stretched,
    isSettled: () => settled,
    dispose,
  };
}
