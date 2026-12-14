import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createDeadlineDebt } from "./deadline-debt";

type Status = "GRADING" | "SCORED";

describe("createDeadlineDebt", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(0);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("stretched screen reads once from deadline", async () => {
    const applied: Status[] = [];
    const onTimeout = vi.fn();
    const fetchStarts: number[] = [];

    const debt = createDeadlineDebt<Status>({
      deadlineAt: 120_000,
      fetchLatest: async () => {
        fetchStarts.push(Date.now());
        return "SCORED";
      },
      isTerminal: (s) => s === "SCORED",
      onResult: (s) => applied.push(s),
      onTimeout,
    });

    debt.markStretched();

    vi.setSystemTime(121_000);
    await debt.onDeadlineReached();

    expect(fetchStarts).toEqual([121_000]);
    expect(applied).toEqual(["SCORED"]);
    expect(onTimeout).not.toHaveBeenCalled();

    await debt.onDeadlineReached();
    expect(fetchStarts).toEqual([121_000]);
  });

  it("GET started before deadline (119s) resolving after deadline (121s) does not replace catch-up GET", async () => {
    const applied: Status[] = [];
    const onTimeout = vi.fn();
    let fetchCount = 0;

    const debt = createDeadlineDebt<Status>({
      deadlineAt: 120_000,
      fetchLatest: async () => {
        fetchCount += 1;
        return "SCORED";
      },
      isTerminal: (s) => s === "SCORED",
      onResult: (s) => applied.push(s),
      onTimeout,
    });

    debt.markStretched();

    const startedAt = 119_000;
    vi.setSystemTime(121_000);
    debt.recordFetch(startedAt, "GRADING");

    await debt.onDeadlineReached();

    expect(fetchCount).toBe(1);
    expect(applied).toEqual(["SCORED"]);
    expect(onTimeout).not.toHaveBeenCalled();
  });

  it("applies non-terminal catch-up result before reporting timeout", async () => {
    const order: string[] = [];

    const debt = createDeadlineDebt<Status>({
      deadlineAt: 120_000,
      fetchLatest: async () => "GRADING",
      isTerminal: (s) => s === "SCORED",
      onResult: (s) => order.push(`result:${s}`),
      onTimeout: () => order.push("timeout"),
    });

    debt.markStretched();
    vi.setSystemTime(120_000);
    await debt.onDeadlineReached();

    expect(order).toEqual(["result:GRADING", "timeout"]);
    expect(debt.isSettled()).toBe(true);
  });

  it("reports timeout with error if catch-up GET fails", async () => {
    const onTimeout = vi.fn();
    const err = new Error("503");

    const debt = createDeadlineDebt<Status>({
      deadlineAt: 120_000,
      fetchLatest: async () => {
        throw err;
      },
      isTerminal: (s) => s === "SCORED",
      onTimeout,
    });

    debt.markStretched();
    vi.setSystemTime(120_000);
    await debt.onDeadlineReached();

    expect(onTimeout).toHaveBeenCalledWith(err);
  });

  it("does not add a catch-up GET for screens that were never stretched or are already terminal", async () => {
    const fetchUnstretched = vi.fn(async () => "SCORED" as Status);
    const onTimeoutUnstretched = vi.fn();
    const unstretched = createDeadlineDebt<Status>({
      deadlineAt: 120_000,
      fetchLatest: fetchUnstretched,
      isTerminal: (s) => s === "SCORED",
      onTimeout: onTimeoutUnstretched,
    });

    vi.setSystemTime(120_000);
    await unstretched.onDeadlineReached();
    expect(fetchUnstretched).not.toHaveBeenCalled();
    expect(onTimeoutUnstretched).toHaveBeenCalledTimes(1);

    const fetchTerminal = vi.fn(async () => "SCORED" as Status);
    const onTimeoutTerminal = vi.fn();
    const terminal = createDeadlineDebt<Status>({
      deadlineAt: 120_000,
      fetchLatest: fetchTerminal,
      isTerminal: (s) => s === "SCORED",
      onTimeout: onTimeoutTerminal,
    });
    terminal.markStretched();
    terminal.recordFetch(110_000, "SCORED");

    await terminal.onDeadlineReached();
    expect(fetchTerminal).not.toHaveBeenCalled();
    expect(onTimeoutTerminal).not.toHaveBeenCalled();
  });

  it("does not duplicate GET if a fetch started at or after deadline already completed", async () => {
    const fetchLatest = vi.fn(async () => "GRADING" as Status);
    const onTimeout = vi.fn();
    const debt = createDeadlineDebt<Status>({
      deadlineAt: 120_000,
      fetchLatest,
      isTerminal: (s) => s === "SCORED",
      onTimeout,
    });

    debt.markStretched();
    vi.setSystemTime(120_500);
    debt.recordFetch(120_000, "GRADING");

    await debt.onDeadlineReached();
    expect(fetchLatest).not.toHaveBeenCalled();
    expect(onTimeout).toHaveBeenCalledTimes(1);
  });
});
