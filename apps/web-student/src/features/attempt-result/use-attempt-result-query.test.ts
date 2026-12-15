import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook } from "@testing-library/react";
import { createDenialStore, RealtimeProvider } from "@thi360/web-kit/realtime";
import { createElement, type ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { studentPrincipalGuard } from "@/lib/api/client";
import { DenialStoreProvider } from "@/lib/realtime/gated-query";
import { createFakeRealtimeHub, createTestRealtimeHub } from "@/lib/realtime/test-hub";
import {
  ATTEMPT_RESULT_QUERY_KEY,
  ESSAY_AI_POLL_INTERVAL_MS,
  ESSAY_AI_POLL_TIMEOUT_MS,
  GRADING_POLL_INTERVAL_MS,
  GRADING_POLL_TIMEOUT_MS,
  PENDING_REVIEW_POLL_INTERVAL_MS,
  type AttemptResultResponse,
} from "./api";
import { useAttemptResultQuery } from "./use-attempt-result-query";

function makeResult(overrides: Partial<AttemptResultResponse> = {}): AttemptResultResponse {
  return {
    attemptId: "att-debt-1",
    examId: "exam-1",
    examVersionNo: 1,
    examName: "Đề nợ bù",
    examKindCode: "SPT",
    scope: "FULL",
    attemptNo: 1,
    state: "GRADING",
    regrading: false,
    rawMaxScore: 50,
    scaleMax: 50,
    reviewAvailable: true,
    essayAiPending: false,
    ...overrides,
  };
}

function setVisibility(state: DocumentVisibilityState) {
  Object.defineProperty(document, "visibilityState", {
    configurable: true,
    value: state,
  });
  document.dispatchEvent(new Event("visibilitychange"));
}

function makeWrapper(hub: ReturnType<typeof createFakeRealtimeHub>) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
  return function Wrapper({ children }: { children: ReactNode }) {
    return createElement(
      QueryClientProvider,
      { client },
      createElement(
        DenialStoreProvider,
        { store },
        createElement(RealtimeProvider, { hub }, children),
      ),
    );
  };
}

describe("useAttemptResultQuery realtime, deadline debt & #35 (AC-1, AC-2)", () => {
  afterEach(() => {
    setVisibility("visible");
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it("AC-1 (#8): kênh khỏe giãn GRADING sang 60s và tải ngay khi có tín hiệu attempt khớp; kênh không khỏe về 3s", async () => {
    vi.useFakeTimers();
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValue(makeResult({ state: "GRADING" }));

    const { unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-rt-1",
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { wrapper: makeWrapper(hub) },
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);

    // After 10s (would have polled 3 times at 3s), healthy channel stretches to 60s -> still 1 call
    await act(async () => {
      await vi.advanceTimersByTimeAsync(10_000);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);

    // Signal for another attempt does NOT trigger reload
    await act(async () => {
      hub.emit("attempt", "other-attempt");
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);

    // Matching signal triggers immediate reload
    await act(async () => {
      hub.emit("attempt", "att-rt-1");
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(2);

    // Safety net at 60s fires
    await act(async () => {
      await vi.advanceTimersByTimeAsync(60_000);
    });
    expect(loadResult).toHaveBeenCalledTimes(3);

    // Drop to unhealthy -> immediate fallback fetch (AC-19) then 3s cadence
    await act(async () => {
      hub.setHealth({ kind: "unhealthy", reason: "eof" });
      await vi.advanceTimersByTimeAsync(20);
    });
    const callsOnFallback = loadResult.mock.calls.length;
    expect(callsOnFallback).toBeGreaterThanOrEqual(4);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(GRADING_POLL_INTERVAL_MS);
    });
    expect(loadResult.mock.calls.length).toBeGreaterThanOrEqual(callsOnFallback + 1);
    unmount();
  });

  it("AC-2 (#8 nợ bù): kênh chỉ còn ping qua 120s -> đọc một lượt sau 120s rồi mới báo hết hạn", async () => {
    vi.useFakeTimers();
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValue(makeResult({ state: "GRADING" }));

    const { result, unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-debt-timeout",
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { wrapper: makeWrapper(hub) },
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);
    expect(result.current.gradingTimedOut).toBe(false);

    // Advance to 119s: safety net ran at 60s (total 2 calls), not timed out yet
    await act(async () => {
      await vi.advanceTimersByTimeAsync(GRADING_POLL_TIMEOUT_MS - 1_000);
    });
    expect(loadResult).toHaveBeenCalledTimes(2);
    expect(result.current.gradingTimedOut).toBe(false);

    // Cross 120s: deadline debt MUST perform one catch-up GET before reporting timeout
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1_200);
    });
    expect(loadResult.mock.calls.length).toBeGreaterThanOrEqual(3);
    expect(result.current.gradingTimedOut).toBe(true);
    unmount();
  });

  it("AC-2 (#8 nợ bù ẩn/hiện): nền ở 119s, kết quả sẵn sàng ở 120s, hiện sau 120s khi ready chậm -> đọc 1 lượt và áp kết quả không báo hết hạn", async () => {
    vi.useFakeTimers();
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    let serverScored = false;
    const loadResult = vi.fn<(id: string) => Promise<AttemptResultResponse>>(async () =>
      serverScored
        ? makeResult({ state: "SCORED", displayScore: 46, rawScore: 46 })
        : makeResult({ state: "GRADING" }),
    );

    const { result, unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-debt-bg",
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { wrapper: makeWrapper(hub) },
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);

    // Advance to 119s, then hide tab (and channel goes connecting / ready slow)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(119_000);
    });
    const callsBeforeHide = loadResult.mock.calls.length;
    await act(async () => {
      setVisibility("hidden");
      hub.setHealth({ kind: "connecting" });
      await vi.advanceTimersByTimeAsync(2_000);
    });
    // Server finishes at 120s while tab is hidden (no background GETs!)
    serverScored = true;
    expect(loadResult).toHaveBeenCalledTimes(callsBeforeHide);

    // Return to visible at 125s while channel ready has NOT arrived yet
    await act(async () => {
      await vi.advanceTimersByTimeAsync(4_000);
      setVisibility("visible");
      await vi.advanceTimersByTimeAsync(50);
    });

    expect(loadResult).toHaveBeenCalledTimes(callsBeforeHide + 1);
    expect(result.current.resultQuery.data?.state).toBe("SCORED");
    expect(result.current.gradingTimedOut).toBe(false);
    unmount();
  });

  it("AC-2 (#35): nháp AI còn chờ khi kênh khỏe qua 120s không báo hết hạn GRADING, giữ 60s và rơi về dự phòng không cấp lại 120s", async () => {
    vi.useFakeTimers();
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValue(makeResult({ state: "PENDING_REVIEW", essayAiPending: true }));

    const { result, unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-ai-35",
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { wrapper: makeWrapper(hub) },
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);

    // Pass 120s while channel is healthy: GRADING timeout must remain false
    await act(async () => {
      await vi.advanceTimersByTimeAsync(ESSAY_AI_POLL_TIMEOUT_MS + 1_000);
    });
    expect(result.current.gradingTimedOut).toBe(false);

    // Drop to unhealthy after 120s: must NOT re-grant 5s fast polling; stays on 60s slow cadence
    await act(async () => {
      hub.setHealth({ kind: "unhealthy", reason: "eof" });
      await vi.advanceTimersByTimeAsync(20);
    });
    const callsAfterFallback = loadResult.mock.calls.length;

    await act(async () => {
      await vi.advanceTimersByTimeAsync(ESSAY_AI_POLL_INTERVAL_MS * 3);
    });
    expect(loadResult).toHaveBeenCalledTimes(callsAfterFallback);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(PENDING_REVIEW_POLL_INTERVAL_MS);
    });
    expect(loadResult.mock.calls.length).toBeGreaterThan(callsAfterFallback);
    unmount();
  });

  it("AC-2: màn chỉ theo GRADING (watchEssayAiPending: false) không áp nhánh #35", async () => {
    vi.useFakeTimers();
    const hub = createFakeRealtimeHub({ kind: "unhealthy", reason: "closed" });
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValue(makeResult({ state: "PENDING_REVIEW", essayAiPending: true }));

    const { unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-grading-only",
          userId: "u-1",
          enabled: true,
          loadResult,
          watchEssayAiPending: false,
        }),
      { wrapper: makeWrapper(hub) },
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(PENDING_REVIEW_POLL_INTERVAL_MS * 2);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);
    unmount();
  });

  it("R1-1 (#8): kênh đảo connecting <-> unhealthy mỗi 30s vẫn báo hết hạn đúng 120s", async () => {
    vi.useFakeTimers();
    const hub = createFakeRealtimeHub({ kind: "connecting" });
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValue(makeResult({ attemptId: "att-r1-1", state: "GRADING" }));

    const { result, unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-r1-1",
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { wrapper: makeWrapper(hub) },
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(result.current.gradingTimedOut).toBe(false);

    for (let step = 0; step < 4; step += 1) {
      await act(async () => {
        await vi.advanceTimersByTimeAsync(30_000);
        hub.setHealth(step % 2 === 0 ? { kind: "unhealthy", reason: "error" } : { kind: "connecting" });
        await vi.advanceTimersByTimeAsync(20);
      });
    }

    expect(result.current.gradingTimedOut).toBe(true);
    unmount();
  });

  it("R1-8 (#8): chuyển tab hidden -> visible dưới createRealtimeHub thật chỉ bắn đúng 1 GET", async () => {
    const hub = createTestRealtimeHub({
      principal: () => "principal-r1-8",
    });
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValue(makeResult({ attemptId: "att-r1-8", state: "GRADING" }));

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
    const Wrapper = ({ children }: { children: ReactNode }) =>
      createElement(
        QueryClientProvider,
        { client },
        createElement(
          DenialStoreProvider,
          { store },
          createElement(RealtimeProvider, { hub }, children),
        ),
      );

    const { result, unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-r1-8",
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { wrapper: Wrapper },
    );

    await vi.waitFor(() => expect(result.current.resultQuery.data?.state).toBe("GRADING"));

    await act(async () => {
      setVisibility("hidden");
      await Promise.resolve();
    });
    const beforeVisible = loadResult.mock.calls.length;

    await act(async () => {
      setVisibility("visible");
      await new Promise((resolve) => setTimeout(resolve, 30));
    });

    expect(loadResult.mock.calls.length - beforeVisible).toBe(1);
    unmount();
    hub.dispose();
  });

  it("R1-10 (#8): đăng ký nghe attempt trước khi GET đầu trả về và attachToHealthy đọc bù khi cache có sẵn dữ liệu GRADING", async () => {
    // 1. Subscribed BEFORE initial GET resolves
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    let resolveFirst!: (val: AttemptResultResponse) => void;
    const loadResult = vi.fn<(id: string) => Promise<AttemptResultResponse>>(
      () => new Promise((resolve) => { resolveFirst = resolve; }),
    );
    const { unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-r1-10-pre",
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { wrapper: makeWrapper(hub) },
    );

    expect(hub.subscriberCount("attempt")).toBe(1);
    await act(async () => {
      resolveFirst(makeResult({ attemptId: "att-r1-10-pre", state: "SCORED", displayScore: 45, rawScore: 45 }));
      await Promise.resolve();
    });
    // Terminal state unsubscribes cleanly
    await vi.waitFor(() => expect(hub.subscriberCount("attempt")).toBe(0));
    unmount();

    // 2. Cached GRADING data on mount onto already-healthy hub triggers attachToHealthy catch-up
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false, staleTime: 60_000 } },
    });
    const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
    client.setQueryData(
      ATTEMPT_RESULT_QUERY_KEY("att-r1-10-cache", "u-1"),
      makeResult({ attemptId: "att-r1-10-cache", state: "GRADING" }),
    );
    const loadCached = vi.fn(async () =>
      makeResult({ attemptId: "att-r1-10-cache", state: "SCORED", displayScore: 48, rawScore: 48 }),
    );
    const CachedWrapper = ({ children }: { children: ReactNode }) =>
      createElement(
        QueryClientProvider,
        { client },
        createElement(
          DenialStoreProvider,
          { store },
          createElement(RealtimeProvider, { hub }, children),
        ),
      );

    const cachedHook = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-r1-10-cache",
          userId: "u-1",
          enabled: true,
          loadResult: loadCached,
        }),
      { wrapper: CachedWrapper },
    );

    expect(cachedHook.result.current.resultQuery.data?.state).toBe("GRADING");
    await vi.waitFor(() => expect(loadCached).toHaveBeenCalledTimes(1));
    await vi.waitFor(() => expect(cachedHook.result.current.resultQuery.data?.state).toBe("SCORED"));
    cachedHook.unmount();
  });

  it("R2-4 (#8): unhealthy -> hidden -> visible (gia hạn 180s) -> healthy -> poll 125s -> qua hạn mới 180s vẫn đọc 1 GET nợ bù và áp SCORED", async () => {
    vi.useFakeTimers();
    setVisibility("visible");
    const hub = createFakeRealtimeHub({ kind: "unhealthy", reason: "error" });
    let scored = false;
    const loadResult = vi.fn(async () =>
      scored
        ? makeResult({ attemptId: "att-r2-4", state: "SCORED", displayScore: 49, rawScore: 49 })
        : makeResult({ attemptId: "att-r2-4", state: "GRADING" }),
    );

    const { result, unmount } = renderHook(
      () =>
        useAttemptResultQuery({
          attemptId: "att-r2-4",
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { wrapper: makeWrapper(hub) },
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });
    expect(result.current.resultQuery.data?.state).toBe("GRADING");

    // t = 30s: hide tab while unhealthy (!wasStretched)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30_000);
      setVisibility("hidden");
    });

    // t = 60s: return visible -> deadline resets to 60s + 120s = 180s
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30_000);
      setVisibility("visible");
      await vi.advanceTimersByTimeAsync(100);
    });

    // t = 70s: hub becomes healthy -> markStretched()
    await act(async () => {
      await vi.advanceTimersByTimeAsync(10_000);
      hub.setHealth({ kind: "healthy", lastFrameAt: Date.now() });
      await vi.advanceTimersByTimeAsync(100);
    });

    // t = 125s: a poll happens past old 120s deadline while still GRADING
    await act(async () => {
      await vi.advanceTimersByTimeAsync(55_000);
    });
    expect(result.current.gradingTimedOut).toBe(false);

    // t = 179s: server becomes SCORED before the new 180s deadline
    await act(async () => {
      await vi.advanceTimersByTimeAsync(53_800);
    });
    scored = true;
    const callsBeforeNewDeadline = loadResult.mock.calls.length;

    // t = 181s: cross new 180s deadline -> must run 1 debt catch-up GET and apply SCORED
    await act(async () => {
      await vi.advanceTimersByTimeAsync(2_500);
    });

    expect(loadResult.mock.calls.length).toBeGreaterThan(callsBeforeNewDeadline);
    expect(result.current.resultQuery.data?.state).toBe("SCORED");
    expect(result.current.gradingTimedOut).toBe(false);
    unmount();
  });

  it("R2-5 (#8): đổi attemptId tại chỗ khi hub giữ healthy vẫn gọi attachToHealthy(true) cho cache sẵn của attempt mới", async () => {
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false, staleTime: 60_000 } },
    });
    const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
    client.setQueryData(
      ATTEMPT_RESULT_QUERY_KEY("att-r25-1", "u-1"),
      makeResult({ attemptId: "att-r25-1", state: "GRADING" }),
    );
    client.setQueryData(
      ATTEMPT_RESULT_QUERY_KEY("att-r25-2", "u-1"),
      makeResult({ attemptId: "att-r25-2", state: "GRADING" }),
    );
    const loadResult = vi.fn(async (id: string) =>
      makeResult({ attemptId: id, state: "GRADING" }),
    );
    const Wrapper = ({ children }: { children: ReactNode }) =>
      createElement(
        QueryClientProvider,
        { client },
        createElement(
          DenialStoreProvider,
          { store },
          createElement(RealtimeProvider, { hub }, children),
        ),
      );

    const { rerender, unmount } = renderHook(
      ({ attemptId }: { attemptId: string }) =>
        useAttemptResultQuery({
          attemptId,
          userId: "u-1",
          enabled: true,
          loadResult,
        }),
      { initialProps: { attemptId: "att-r25-1" }, wrapper: Wrapper },
    );

    await vi.waitFor(() => expect(loadResult).toHaveBeenCalledWith("att-r25-1"));

    rerender({ attemptId: "att-r25-2" });
    await act(async () => {
      await new Promise((r) => setTimeout(r, 50));
    });

    expect(loadResult).toHaveBeenCalledWith("att-r25-2");
    unmount();
  });
});
