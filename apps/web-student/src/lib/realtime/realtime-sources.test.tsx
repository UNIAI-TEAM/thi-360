import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, renderHook, screen, waitFor } from "@testing-library/react";
import { createDenialStore, RealtimeProvider, type DenialStore } from "@thi360/web-kit/realtime";
import { createElement, type ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AttemptPlayer, type AttemptPlayerDeps } from "@/features/attempt-player/attempt-player";
import { PreparingScreen } from "@/features/attempt-prepare/preparing-screen";
import type { AttemptStateResponse } from "@/features/attempt-prepare/api";
import type { AttemptResultResponse } from "@/features/attempt-result/api";
import { useAttemptResultQuery } from "@/features/attempt-result/use-attempt-result-query";
import {
  useExplanations,
  type AttemptExplanationsResponse,
} from "@/features/attempt-review/explanations";
import { CheckoutResultView } from "@/features/checkout/checkout-result-view";
import {
  NOTIFICATIONS_LIST_QUERY_KEY,
  type PageResponseStudentNotificationView,
  type UnreadNotificationCountResponse,
} from "@/features/notifications/api";
import { NotificationBell } from "@/features/notifications/notification-bell";
import { MY_ORDER_DETAIL_QUERY_KEY, type OrderDetail } from "@/features/orders/api";
import type { CommentaryResponse } from "@/features/practice-analysis/api";
import { useCommentary } from "@/features/practice-analysis/use-commentary";
import type { SupportApi } from "@/features/support/submission";
import { SupportThread } from "@/features/support/thread";
import { ApiStatusError, studentPrincipalGuard } from "@/lib/api/client";
import { DenialStoreProvider, useGatedQuery } from "@/lib/realtime/gated-query";
import {
  attemptResultSource,
  REALTIME_SOURCES,
  supportMessagesSource,
  supportTicketSource,
  type StudentRealtimeSourceSpec,
} from "@/lib/realtime/sources";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";

const navMocks = vi.hoisted(() => ({
  search: "order=DHQC2REAL&state=checking",
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/realtime-sources-test",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(navMocks.search),
}));

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function makeOrder(code: string, productName: string): OrderDetail {
  return {
    id: `ord-${code}`,
    code,
    userId: STUDENT_SESSION.id,
    buyerUsername: STUDENT_SESSION.username,
    buyerFullName: STUDENT_SESSION.fullName,
    productType: "EXAM",
    examId: "exam-qc2",
    examVersionNo: 1,
    optionCodes: [],
    productCode: "HSA-QC2",
    productName,
    listPriceVnd: 100000,
    promotionDiscountVnd: 0,
    voucherDiscountVnd: 0,
    discountApplied: "NONE",
    amountDueVnd: 100000,
    attemptsGranted: 1,
    benefits: {},
    paymentMethod: "VNPAY",
    state: "PENDING_PAYMENT",
    createdAt: "2026-12-15T01:00:00Z",
    updatedAt: "2026-12-15T01:00:00Z",
    items: [],
    payments: [],
    history: [],
  };
}

function makePlayerState(attemptId: string, stem: string): AttemptStateResponse {
  return {
    attemptId,
    state: "IN_PROGRESS",
    navigationMode: "FREE",
    timing: "SHARED",
    deadlineAt: "2026-12-15T12:00:00Z",
    examName: "Đề QC-2 thật",
    serverNow: "2026-12-15T10:00:00Z",
    parts: [
      {
        ord: 1,
        partId: "p1",
        state: "OPEN",
        items: [
          {
            itemId: "item-1",
            displayNo: 1,
            unitCount: 1,
            content: stem,
            questionType: "SINGLE_CHOICE" as const,
            answerSeq: 0,
            flagged: false,
            questionBody: {
              type: "SINGLE_CHOICE" as const,
              options: [
                { id: "o1", content: "Đáp án A" },
                { id: "o2", content: "Đáp án B" },
              ],
            },
          },
        ],
      },
      {
        ord: 2,
        partId: "p2",
        state: "GENERATING",
        items: [],
      },
    ],
  };
}

function makeResult(attemptId: string, examName: string): AttemptResultResponse {
  return {
    attemptId,
    examId: "exam-1",
    examVersionNo: 1,
    examName,
    examKindCode: "HSA",
    scope: "FULL",
    attemptNo: 1,
    state: "GRADING",
    regrading: false,
    rawMaxScore: 50,
    scaleMax: 50,
    reviewAvailable: false,
    essayAiPending: false,
  };
}

function makeHookWrapper(
  hub: ReturnType<typeof createFakeRealtimeHub>,
  store: DenialStore,
  client: QueryClient,
) {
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

interface RealSourceSuite {
  runSequence: () => Promise<void>;
  runControl503: () => Promise<void>;
}

const REAL_SOURCE_SUITES: Record<string, RealSourceSuite> = {
  "#1-preparing": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const onReady = vi.fn();
      const staleDef = deferred<AttemptStateResponse>();
      const err403Def = deferred<AttemptStateResponse>();
      let call = 0;
      const pollState = vi.fn((attemptId: string) => {
        call += 1;
        if (call === 1) {
          return Promise.resolve<AttemptStateResponse>({
            attemptId,
            state: "STARTING",
            serverNow: "2026-12-15T10:00:00Z",
          });
        }
        if (call === 2) return staleDef.promise;
        if (call === 3) return err403Def.promise;
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve<AttemptStateResponse>({
          attemptId,
          state: "IN_PROGRESS",
          serverNow: "2026-12-15T10:00:05Z",
        });
      });

      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <PreparingScreen
            attemptId="att-src-1"
            examName="Đề #1 thật"
            pollState={pollState}
            onReady={onReady}
          />
        </RealtimeProvider>,
        { denialStore: store },
      );

      // 1. Initial 200 STARTING via signal
      act(() => hub.emit("attempt", "att-src-1"));
      await waitFor(() => expect(pollState).toHaveBeenCalledTimes(1));
      expect(screen.getByText("Đề #1 thật")).toBeVisible();

      // 2. Start stale in-flight GET #2, then record newer 403 via real poll #3 (using overlapping store generation)
      act(() => hub.emit("attempt", "att-src-1"));
      await waitFor(() => expect(pollState).toHaveBeenCalledTimes(2));

      // Real overlapping 403 while #2 is in flight
      const src = REALTIME_SOURCES.find((s) => s.id === "#1-preparing")!.buildSource("att-src-1");
      const gen403 = store.begin(src);
      act(() => {
        store.recordError(src, gen403, new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));
      });
      await waitFor(() => expect(screen.queryByText("Đề #1 thật")).toBeNull());

      // 3. Stale GET #2 resolves 200 IN_PROGRESS -> MUST NOT call onReady or reveal content
      await act(async () => {
        staleDef.resolve({ attemptId: "att-src-1", state: "IN_PROGRESS", serverNow: "2026-12-15T10:00:01Z" });
        await Promise.resolve();
      });
      expect(onReady).not.toHaveBeenCalled();
      expect(screen.queryByText("Đề #1 thật")).toBeNull();

      // 4. Subsequent 403 + 503 keep hidden
      act(() => hub.emit("attempt", "att-src-1"));
      await waitFor(() => expect(pollState).toHaveBeenCalledTimes(3));
      await act(async () => {
        err403Def.reject(new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));
        await Promise.resolve();
      });
      act(() => hub.emit("attempt", "att-src-1"));
      await waitFor(() => expect(pollState).toHaveBeenCalledTimes(4));
      expect(screen.queryByText("Đề #1 thật")).toBeNull();

      // 5. Fresh 200 after denial restores and calls onReady
      act(() => hub.emit("attempt", "att-src-1"));
      await waitFor(() => expect(onReady).toHaveBeenCalledWith("att-src-1"));
      view.unmount();
    },
    async runControl503() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const pollState = vi
        .fn<(id: string) => Promise<AttemptStateResponse>>()
        .mockResolvedValueOnce({ attemptId: "att-src-1c", state: "STARTING", serverNow: "2026-12-15T10:00:00Z" })
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <PreparingScreen attemptId="att-src-1c" examName="Đề #1 giữ 503" pollState={pollState} onReady={vi.fn()} />
        </RealtimeProvider>,
      );
      act(() => hub.emit("attempt", "att-src-1c"));
      await waitFor(() => expect(pollState).toHaveBeenCalledTimes(1));
      act(() => hub.emit("attempt", "att-src-1c"));
      await waitFor(() => expect(pollState).toHaveBeenCalledTimes(2));
      expect(screen.getByText("Đề #1 giữ 503")).toBeVisible();
      view.unmount();
    },
  },

  "#4/#5-attempt-player": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const staleDef = deferred<AttemptStateResponse>();
      let call = 0;
      const loadAttemptStateFn = vi.fn(() => {
        call += 1;
        if (call === 1) return Promise.resolve(makePlayerState("att-src-4", "Câu ban đầu #4/#5"));
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve(makePlayerState("att-src-4", "Câu mới #4/#5 sau 200"));
      });
      const deps: AttemptPlayerDeps = {
        loadAttemptStateFn,
        claimEditSessionFn: vi.fn(async () => ({ sessionId: "s-1", state: "ACTIVE", leaseExpiresAt: "2026-12-15T12:00:00Z" }) as never),
        saveAnswersFn: vi.fn(async () => ({ saved: 0 }) as never),
        finishPartFn: vi.fn(async () => ({}) as never),
        submitAttemptFn: vi.fn(async () => ({}) as never),
        refreshSessionFn: vi.fn(async () => {}),
        navigateFn: vi.fn(),
      };

      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <AttemptPlayer attemptId="att-src-4" userId={STUDENT_SESSION.id} deps={deps} />
        </RealtimeProvider>,
      );

      expect(await screen.findByText("Câu ban đầu #4/#5")).toBeVisible();

      // Trigger overlapping stale GET #2 while a newer GET #3 returns 403
      act(() => hub.emit("attempt", "att-src-4"));
      await waitFor(() => expect(loadAttemptStateFn).toHaveBeenCalledTimes(2));

      act(() => hub.emit("attempt", "att-src-4"));
      await waitFor(() => expect(screen.queryByText("Câu ban đầu #4/#5")).toBeNull());

      // 503 stays hidden
      act(() => hub.emit("attempt", "att-src-4"));
      await waitFor(() => expect(loadAttemptStateFn).toHaveBeenCalledTimes(4));
      expect(screen.queryByText("Câu ban đầu #4/#5")).toBeNull();

      // Resolve stale GET #2 -> MUST NOT reveal stale question
      await act(async () => {
        staleDef.resolve(makePlayerState("att-src-4", "Câu cũ bị bỏ #4/#5"));
        await Promise.resolve();
      });
      expect(screen.queryByText("Câu cũ bị bỏ #4/#5")).toBeNull();
      expect(screen.queryByText("Câu ban đầu #4/#5")).toBeNull();

      // Fresh 200 restores UI
      act(() => hub.emit("attempt", "att-src-4"));
      expect(await screen.findByText("Câu mới #4/#5 sau 200")).toBeVisible();
      view.unmount();
    },
    async runControl503() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const loadAttemptStateFn = vi
        .fn<() => Promise<AttemptStateResponse>>()
        .mockResolvedValueOnce(makePlayerState("att-src-4c", "Câu giữ khi 503 #4"))
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const deps: AttemptPlayerDeps = {
        loadAttemptStateFn,
        claimEditSessionFn: vi.fn(async () => ({ sessionId: "s-1", state: "ACTIVE", leaseExpiresAt: "2026-12-15T12:00:00Z" }) as never),
        saveAnswersFn: vi.fn(async () => ({ saved: 0 }) as never),
        finishPartFn: vi.fn(async () => ({}) as never),
        submitAttemptFn: vi.fn(async () => ({}) as never),
        refreshSessionFn: vi.fn(async () => {}),
        navigateFn: vi.fn(),
      };
      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <AttemptPlayer attemptId="att-src-4c" userId={STUDENT_SESSION.id} deps={deps} />
        </RealtimeProvider>,
      );
      expect(await screen.findByText("Câu giữ khi 503 #4")).toBeVisible();
      act(() => hub.emit("attempt", "att-src-4c"));
      await waitFor(() => expect(loadAttemptStateFn).toHaveBeenCalledTimes(2));
      expect(screen.getByText("Câu giữ khi 503 #4")).toBeVisible();
      view.unmount();
    },
  },

  "#8-attempt-result": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      const staleDef = deferred<AttemptResultResponse>();
      let call = 0;
      const loadResult = vi.fn((attemptId: string) => {
        call += 1;
        if (call === 1) return Promise.resolve(makeResult(attemptId, "Kết quả ban đầu #8"));
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "ATTEMPT_FORBIDDEN" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve(makeResult(attemptId, "Kết quả mới #8"));
      });

      const { result, unmount } = renderHook(
        () =>
          useAttemptResultQuery({
            attemptId: "att-src-8",
            userId: STUDENT_SESSION.id,
            enabled: true,
            loadResult,
          }),
        { wrapper: makeHookWrapper(hub, store, client) },
      );

      await waitFor(() => expect(result.current.resultQuery.data?.examName).toBe("Kết quả ban đầu #8"));

      // Start overlapping GET #2, then cancel/refetch with #3 -> 403
      void result.current.resultQuery.refetch();
      await waitFor(() => expect(loadResult).toHaveBeenCalledTimes(2));
      await act(async () => {
        await result.current.resultQuery.refetch();
      });
      expect(result.current.resultQuery.isDenied).toBe(true);
      expect(result.current.resultQuery.data).toBeUndefined();

      // 503 keeps denied
      await act(async () => {
        await result.current.resultQuery.refetch();
      });
      expect(result.current.resultQuery.isDenied).toBe(true);
      expect(result.current.resultQuery.data).toBeUndefined();

      // Stale GET #2 resolves -> still denied
      await act(async () => {
        staleDef.resolve(makeResult("att-src-8", "Kết quả cũ #8"));
        await Promise.resolve();
      });
      expect(result.current.resultQuery.isDenied).toBe(true);
      expect(result.current.resultQuery.data).toBeUndefined();

      // Fresh 200 restores
      await act(async () => {
        await result.current.resultQuery.refetch();
      });
      await waitFor(() => {
        expect(result.current.resultQuery.isDenied).toBe(false);
        expect(result.current.resultQuery.data?.examName).toBe("Kết quả mới #8");
      });
      unmount();
    },
    async runControl503() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      const loadResult = vi
        .fn<(id: string) => Promise<AttemptResultResponse>>()
        .mockResolvedValueOnce(makeResult("att-src-8c", "Kết quả giữ #8"))
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const { result, unmount } = renderHook(
        () =>
          useAttemptResultQuery({
            attemptId: "att-src-8c",
            userId: STUDENT_SESSION.id,
            enabled: true,
            loadResult,
          }),
        { wrapper: makeHookWrapper(hub, store, client) },
      );
      await waitFor(() => expect(result.current.resultQuery.data?.examName).toBe("Kết quả giữ #8"));
      await act(async () => {
        await result.current.resultQuery.refetch();
      });
      expect(result.current.resultQuery.isDenied).toBe(false);
      expect(result.current.resultQuery.data?.examName).toBe("Kết quả giữ #8");
      unmount();
    },
  },

  "#11-ai-explanations": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      const staleDef = deferred<AttemptExplanationsResponse>();
      const makeExp = (text: string): AttemptExplanationsResponse => ({
        attemptId: "att-src-11",
        locale: "vi",
        items: [
          {
            itemId: "q-1",
            state: {
              kind: "Generating",
              previous: { outputId: "out-1", text, model: "m", createdAt: "2026-12-15T01:00:00Z" },
            } as never,
          },
        ],
      });
      let call = 0;
      const loadExplanations = vi.fn(() => {
        call += 1;
        if (call === 1) return Promise.resolve(makeExp("Lời giải cũ đang Generating #11"));
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "ATTEMPT_FORBIDDEN" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve(makeExp("Lời giải mới #11"));
      });

      const { result, unmount } = renderHook(
        () =>
          useExplanations("att-src-11", {
            userId: STUDENT_SESSION.id,
            enabled: true,
            loadExplanations,
          }),
        { wrapper: makeHookWrapper(hub, store, client) },
      );

      await waitFor(() => expect(result.current.getState("q-1")?.kind).toBe("Generating"));

      void client.refetchQueries();
      await waitFor(() => expect(loadExplanations).toHaveBeenCalledTimes(2));

      await act(async () => {
        await client.refetchQueries();
      });
      expect(result.current.getState("q-1")).toBeUndefined();

      await act(async () => {
        await client.refetchQueries();
      });
      expect(result.current.getState("q-1")).toBeUndefined();

      await act(async () => {
        staleDef.resolve(makeExp("Lời giải cũ bị bỏ #11"));
        await Promise.resolve();
      });
      expect(result.current.getState("q-1")).toBeUndefined();

      await act(async () => {
        await client.refetchQueries();
      });
      await waitFor(() => expect(result.current.getState("q-1")?.kind).toBe("Generating"));
      unmount();
    },
    async runControl503() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      const payload: AttemptExplanationsResponse = {
        attemptId: "att-src-11c",
        locale: "vi",
        items: [
          {
            itemId: "q-1",
            state: { kind: "Generating" } as never,
          },
        ],
      };
      const loadExplanations = vi
        .fn<() => Promise<AttemptExplanationsResponse>>()
        .mockResolvedValueOnce(payload)
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const { result, unmount } = renderHook(
        () =>
          useExplanations("att-src-11c", {
            userId: STUDENT_SESSION.id,
            enabled: true,
            loadExplanations,
          }),
        { wrapper: makeHookWrapper(hub, store, client) },
      );
      await waitFor(() => expect(result.current.getState("q-1")?.kind).toBe("Generating"));
      await act(async () => {
        await client.refetchQueries();
      });
      expect(result.current.getState("q-1")?.kind).toBe("Generating");
      unmount();
    },
  },

  "#14-practice-commentary": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      const staleDef = deferred<CommentaryResponse>();
      const makeCom = (summary: string): CommentaryResponse => ({
        fingerprint: "fp-1",
        locale: "vi",
        state: {
          kind: "Ready",
          output: {
            id: "c-1",
            createdAt: "2026-12-15T01:00:00Z",
            content: {
              schemaVersion: 1,
              summary,
              strengths: [],
              priorities: [],
              nextSteps: [],
            },
          },
        } as never,
      });
      let call = 0;
      const loadCommentary = vi.fn(() => {
        call += 1;
        if (call === 1) return Promise.resolve(makeCom("Nhận xét ban đầu #14"));
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "NO_BENEFIT" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve(makeCom("Nhận xét mới #14"));
      });
      const scope = { kind: "HSA", range: "D30" as const };
      const { result, unmount } = renderHook(
        () =>
          useCommentary(scope, {
            userId: STUDENT_SESSION.id,
            enabled: true,
            loadCommentary,
          }),
        { wrapper: makeHookWrapper(hub, store, client) },
      );

      await waitFor(() => expect(result.current.state.kind).toBe("Ready"));

      void client.refetchQueries();
      await waitFor(() => expect(loadCommentary).toHaveBeenCalledTimes(2));
      await act(async () => {
        await client.refetchQueries();
      });
      expect(result.current.state.kind).toBe("NoBenefit");

      await act(async () => {
        await client.refetchQueries();
      });
      expect(result.current.state.kind).toBe("NoBenefit");

      await act(async () => {
        staleDef.resolve(makeCom("Nhận xét cũ bị bỏ #14"));
        await Promise.resolve();
      });
      expect(result.current.state.kind).toBe("NoBenefit");

      await act(async () => {
        await client.refetchQueries();
      });
      await waitFor(() => expect(result.current.state.kind).toBe("Ready"));
      unmount();
    },
    async runControl503() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
      const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
      const loadCommentary = vi
        .fn<() => Promise<CommentaryResponse>>()
        .mockResolvedValueOnce({
          fingerprint: "fp-1",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "c-2",
              createdAt: "2026-12-15T01:00:00Z",
              content: {
                schemaVersion: 1,
                summary: "Nhận xét giữ #14",
                strengths: [],
                priorities: [],
                nextSteps: [],
              },
            },
          } as never,
        })
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const scope = { kind: "HSA", range: "D30" as const };
      const { result, unmount } = renderHook(
        () =>
          useCommentary(scope, {
            userId: STUDENT_SESSION.id,
            enabled: true,
            loadCommentary,
          }),
        { wrapper: makeHookWrapper(hub, store, client) },
      );
      await waitFor(() => expect(result.current.state.kind).toBe("Ready"));
      await act(async () => {
        await client.refetchQueries();
      });
      expect(result.current.state.kind).toBe("Ready");
      unmount();
    },
  },

  "#17-notifications-unread": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const staleDef = deferred<UnreadNotificationCountResponse>();
      let call = 0;
      const loadUnreadCount = vi.fn(() => {
        call += 1;
        if (call === 1) return Promise.resolve({ count: 3 });
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve({ count: 5 });
      });

      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <NotificationBell
            userId="u-src-17u"
            loadUnreadCount={loadUnreadCount}
            loadNotifications={async () => ({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 })}
          />
        </RealtimeProvider>,
      );

      expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");

      // Start overlapping GET #2, then refetch #3 -> 403 hides badge
      void view.client.refetchQueries();
      await waitFor(() => expect(loadUnreadCount).toHaveBeenCalledTimes(2));
      await act(async () => {
        await view.client.refetchQueries();
      });
      expect(screen.queryByTestId("notification-unread-badge")).toBeNull();

      // 503 keeps hidden
      await act(async () => {
        await view.client.refetchQueries();
      });
      expect(screen.queryByTestId("notification-unread-badge")).toBeNull();

      // Stale GET #2 resolves -> badge stays hidden
      await act(async () => {
        staleDef.resolve({ count: 9 });
        await Promise.resolve();
      });
      expect(screen.queryByTestId("notification-unread-badge")).toBeNull();

      // Fresh 200 restores badge
      await act(async () => {
        await view.client.refetchQueries();
      });
      expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("5");
      view.unmount();
    },
    async runControl503() {
      const loadUnreadCount = vi
        .fn<() => Promise<UnreadNotificationCountResponse>>()
        .mockResolvedValueOnce({ count: 4 })
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const view = renderWithProviders(
        <NotificationBell
          userId="u-src-17uc"
          loadUnreadCount={loadUnreadCount}
          loadNotifications={async () => ({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 })}
        />,
      );
      expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("4");
      await act(async () => {
        await view.client.refetchQueries();
      });
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("4");
      view.unmount();
    },
  },

  "#17-notifications-list": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const staleDef = deferred<PageResponseStudentNotificationView>();
      const makeList = (title: string): PageResponseStudentNotificationView => ({
        items: [
          {
            id: `n-${title}`,
            kind: "ANNOUNCEMENT",
            title,
            body: "Nội dung.",
            link: null,
            createdAt: "2026-12-15T01:00:00Z",
            readAt: null,
          },
        ],
        page: 0,
        size: 20,
        totalItems: 1,
        totalPages: 1,
      });
      let call = 0;
      const loadNotifications = vi.fn(() => {
        call += 1;
        if (call === 1) return Promise.resolve(makeList("Tin ban đầu #17"));
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve(makeList("Tin mới #17"));
      });

      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <NotificationBell
            userId="u-src-17l"
            loadUnreadCount={async () => ({ count: 1 })}
            loadNotifications={loadNotifications}
          />
        </RealtimeProvider>,
      );

      expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("1");
      fireEvent.pointerDown(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }), {
        button: 0,
        ctrlKey: false,
      });
      expect(await screen.findByRole("menuitem", { name: /Tin ban đầu #17/ })).toBeVisible();

      void view.client.refetchQueries({ queryKey: NOTIFICATIONS_LIST_QUERY_KEY("u-src-17l") });
      await waitFor(() => expect(loadNotifications).toHaveBeenCalledTimes(2));
      await act(async () => {
        await view.client.refetchQueries({ queryKey: NOTIFICATIONS_LIST_QUERY_KEY("u-src-17l") });
      });
      expect(screen.queryByRole("menuitem", { name: /Tin ban đầu #17/ })).toBeNull();

      await act(async () => {
        await view.client.refetchQueries({ queryKey: NOTIFICATIONS_LIST_QUERY_KEY("u-src-17l") });
      });
      expect(screen.queryByRole("menuitem", { name: /Tin ban đầu #17/ })).toBeNull();

      await act(async () => {
        staleDef.resolve(makeList("Tin cũ bị bỏ #17"));
        await Promise.resolve();
      });
      expect(screen.queryByRole("menuitem", { name: /Tin cũ bị bỏ #17/ })).toBeNull();

      await act(async () => {
        await view.client.refetchQueries({ queryKey: NOTIFICATIONS_LIST_QUERY_KEY("u-src-17l") });
      });
      expect(await screen.findByRole("menuitem", { name: /Tin mới #17/ })).toBeVisible();
      view.unmount();
    },
    async runControl503() {
      const loadNotifications = vi
        .fn<() => Promise<PageResponseStudentNotificationView>>()
        .mockResolvedValueOnce({
          items: [
            {
              id: "n-keep",
              kind: "ANNOUNCEMENT",
              title: "Tin giữ khi 503 #17",
              body: "Nội dung.",
              link: null,
              createdAt: "2026-12-15T01:00:00Z",
              readAt: null,
            },
          ],
          page: 0,
          size: 20,
          totalItems: 1,
          totalPages: 1,
        })
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));

      const view = renderWithProviders(
        <NotificationBell
          userId="u-src-17lc"
          loadUnreadCount={async () => ({ count: 1 })}
          loadNotifications={loadNotifications}
        />,
      );
      expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("1");
      fireEvent.pointerDown(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }), {
        button: 0,
        ctrlKey: false,
      });
      expect(await screen.findByRole("menuitem", { name: /Tin giữ khi 503 #17/ })).toBeVisible();
      await act(async () => {
        await view.client.refetchQueries({ queryKey: NOTIFICATIONS_LIST_QUERY_KEY("u-src-17lc") });
      });
      expect(screen.getByRole("menuitem", { name: /Tin giữ khi 503 #17/ })).toBeVisible();
      view.unmount();
    },
  },

  "#20-support-ticket": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const id = "t-src-20t";
      const staleDef = deferred<Awaited<ReturnType<SupportApi["getMySupportTicket"]>>>();
      let call = 0;
      const getMySupportTicket = vi.fn(() => {
        call += 1;
        if (call === 1) {
          return Promise.resolve({
            ticketId: id,
            code: "HT-20T-1",
            shortTitle: "Phiếu ban đầu #20",
            category: "OTHER" as const,
            state: "IN_PROGRESS" as const,
            source: null,
            relatedTicketId: null,
            receivedAt: "2026-12-15T01:00:00Z",
          });
        }
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "TICKET_FORBIDDEN" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve({
          ticketId: id,
          code: "HT-20T-2",
          shortTitle: "Phiếu mới #20",
          category: "OTHER" as const,
          state: "IN_PROGRESS" as const,
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-15T01:00:00Z",
        });
      });
      const api = {
        getMySupportTicket,
        listMySupportMessages: vi.fn(async () => ({ items: [], nextCursor: null })),
      } as unknown as SupportApi;

      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <SupportThread owner={STUDENT_SESSION.id} api={api} id={id} from="/account/support" verify={async () => {}} supplement={() => null} />
        </RealtimeProvider>,
      );

      expect(await screen.findByText("Phiếu ban đầu #20")).toBeVisible();
      void view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "ticket", id] });
      await waitFor(() => expect(getMySupportTicket).toHaveBeenCalledTimes(2));

      await act(async () => {
        await view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "ticket", id] });
      });
      expect(screen.queryByText("Phiếu ban đầu #20")).toBeNull();
      expect(screen.queryByText("HT-20T-1")).toBeNull();

      await act(async () => {
        await view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "ticket", id] });
      });
      expect(screen.queryByText("Phiếu ban đầu #20")).toBeNull();

      await act(async () => {
        staleDef.resolve({
          ticketId: id,
          code: "HT-STALE",
          shortTitle: "Phiếu cũ bị bỏ #20",
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-15T01:00:00Z",
        });
        await Promise.resolve();
      });
      expect(screen.queryByText("Phiếu cũ bị bỏ #20")).toBeNull();

      await act(async () => {
        await view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "ticket", id] });
      });
      expect(await screen.findByText("Phiếu mới #20")).toBeVisible();
      view.unmount();
    },
    async runControl503() {
      const id = "t-src-20tc";
      const getMySupportTicket = vi
        .fn()
        .mockResolvedValueOnce({
          ticketId: id,
          code: "HT-KEEP",
          shortTitle: "Phiếu giữ 503 #20",
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-15T01:00:00Z",
        })
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const api = {
        getMySupportTicket,
        listMySupportMessages: vi.fn(async () => ({ items: [], nextCursor: null })),
      } as unknown as SupportApi;
      const view = renderWithProviders(
        <SupportThread owner={STUDENT_SESSION.id} api={api} id={id} from="/account/support" verify={async () => {}} supplement={() => null} />,
      );
      expect(await screen.findByText("Phiếu giữ 503 #20")).toBeVisible();
      await act(async () => {
        await view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "ticket", id] });
      });
      expect(screen.getByText("Phiếu giữ 503 #20")).toBeVisible();
      view.unmount();
    },
  },

  "#20-support-messages": {
    async runSequence() {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const id = "t-src-20m";
      const staleDef = deferred<Awaited<ReturnType<SupportApi["listMySupportMessages"]>>>();
      let call = 0;
      const listMySupportMessages = vi.fn(() => {
        call += 1;
        if (call === 1) {
          return Promise.resolve({
            items: [{ messageId: "m1", author: "STAFF" as const, receivedAt: "2026-12-15T01:05:00Z", text: "Tin ban đầu #20m", files: [] }],
            nextCursor: null,
          });
        }
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "TICKET_FORBIDDEN" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve({
          items: [{ messageId: "m2", author: "STAFF" as const, receivedAt: "2026-12-15T01:06:00Z", text: "Tin mới #20m", files: [] }],
          nextCursor: null,
        });
      });
      const api = {
        getMySupportTicket: vi.fn(async () => ({
          ticketId: id,
          code: "HT-20M",
          shortTitle: "Tiêu đề cùng cổng #20m",
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-15T01:00:00Z",
        })),
        listMySupportMessages,
      } as unknown as SupportApi;

      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <SupportThread owner={STUDENT_SESSION.id} api={api} id={id} from="/account/support" verify={async () => {}} supplement={() => null} />
        </RealtimeProvider>,
      );

      expect(await screen.findByText("Tin ban đầu #20m")).toBeVisible();
      void view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "messages", id] });
      await waitFor(() => expect(listMySupportMessages).toHaveBeenCalledTimes(2));

      await act(async () => {
        await view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "messages", id] });
      });
      // Gate denial hides BOTH messages AND ticket header
      expect(screen.queryByText("Tin ban đầu #20m")).toBeNull();
      expect(screen.queryByText("Tiêu đề cùng cổng #20m")).toBeNull();

      await act(async () => {
        staleDef.resolve({
          items: [{ messageId: "m-stale", author: "STAFF", receivedAt: "2026-12-15T01:05:30Z", text: "Tin cũ bị bỏ #20m", files: [] }],
          nextCursor: null,
        });
        await Promise.resolve();
      });
      expect(screen.queryByText("Tin cũ bị bỏ #20m")).toBeNull();

      // New ticket 200 opens header and re-enables messages; messages gets 503 (call 4) and MUST stay hidden
      await act(async () => {
        await view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "ticket", id] });
      });
      await waitFor(() => expect(listMySupportMessages).toHaveBeenCalledTimes(4));
      expect(screen.queryByText("Tin ban đầu #20m")).toBeNull();
      expect(screen.queryByText("Tin cũ bị bỏ #20m")).toBeNull();

      // Fresh messages 200 (call 5) reopens conversation
      await act(async () => {
        await view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "messages", id], type: "all" });
      });
      expect(await screen.findByText("Tin mới #20m")).toBeVisible();
      view.unmount();
    },
    async runControl503() {
      const id = "t-src-20mc";
      const listMySupportMessages = vi
        .fn()
        .mockResolvedValueOnce({
          items: [{ messageId: "m-keep", author: "STAFF", receivedAt: "2026-12-15T01:05:00Z", text: "Tin giữ 503 #20m", files: [] }],
          nextCursor: null,
        })
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const api = {
        getMySupportTicket: vi.fn(async () => ({
          ticketId: id,
          code: "HT-20MC",
          shortTitle: "Phiếu giữ 503 #20m",
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-15T01:00:00Z",
        })),
        listMySupportMessages,
      } as unknown as SupportApi;
      const view = renderWithProviders(
        <SupportThread owner={STUDENT_SESSION.id} api={api} id={id} from="/account/support" verify={async () => {}} supplement={() => null} />,
      );
      expect(await screen.findByText("Tin giữ 503 #20m")).toBeVisible();
      await act(async () => {
        await view.client.refetchQueries({ queryKey: ["support", STUDENT_SESSION.id, "messages", id] });
      });
      expect(screen.getByText("Tin giữ 503 #20m")).toBeVisible();
      view.unmount();
    },
  },

  "#21-checkout-order": {
    async runSequence() {
      navMocks.search = "order=DHQC2REAL&state=checking";
      const staleDef = deferred<OrderDetail>();
      let call = 0;
      const loadOrderDetail = vi.fn(() => {
        call += 1;
        if (call === 1) return Promise.resolve(makeOrder("DHQC2REAL", "Đề ban đầu #21"));
        if (call === 2) return staleDef.promise;
        if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "ORDER_FORBIDDEN" }));
        if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
        return Promise.resolve(makeOrder("DHQC2REAL", "Đề mới #21"));
      });

      const view = renderWithProviders(
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          loadOrderDetail={loadOrderDetail}
        />,
      );

      expect(await screen.findByText("Đề ban đầu #21")).toBeVisible();
      const orderKey = MY_ORDER_DETAIL_QUERY_KEY("DHQC2REAL", STUDENT_SESSION.id);
      void view.client.refetchQueries({ queryKey: orderKey });
      await waitFor(() => expect(loadOrderDetail).toHaveBeenCalledTimes(2));

      await act(async () => {
        await view.client.refetchQueries({ queryKey: orderKey });
      });
      expect(screen.queryByText("Đề ban đầu #21")).toBeNull();
      expect(screen.getByRole("heading", { level: 1, name: "Bạn không có quyền xem đơn hàng này" })).toBeVisible();

      await act(async () => {
        await view.client.refetchQueries({ queryKey: orderKey });
      });
      expect(screen.queryByText("Đề ban đầu #21")).toBeNull();

      await act(async () => {
        staleDef.resolve(makeOrder("DHQC2REAL", "Đề cũ bị bỏ #21"));
        await Promise.resolve();
      });
      expect(screen.queryByText("Đề cũ bị bỏ #21")).toBeNull();

      await act(async () => {
        await view.client.refetchQueries({ queryKey: orderKey });
      });
      expect(await screen.findByText("Đề mới #21")).toBeVisible();
      view.unmount();
    },
    async runControl503() {
      navMocks.search = "order=DHQC2CTRL&state=checking";
      const loadOrderDetail = vi
        .fn<() => Promise<OrderDetail>>()
        .mockResolvedValueOnce(makeOrder("DHQC2CTRL", "Đề giữ 503 #21"))
        .mockRejectedValueOnce(new ApiStatusError(503, "Unavailable"));
      const view = renderWithProviders(
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          loadOrderDetail={loadOrderDetail}
        />,
      );
      expect(await screen.findByText("Đề giữ 503 #21")).toBeVisible();
      const ctrlKey = MY_ORDER_DETAIL_QUERY_KEY("DHQC2CTRL", STUDENT_SESSION.id);
      await act(async () => {
        await view.client.refetchQueries({ queryKey: ctrlKey });
      });
      expect(screen.getByText("Đề giữ 503 #21")).toBeVisible();
      view.unmount();
    },
  },
};

describe("REALTIME_SOURCES (AC-8, QC-2 — qua component và hook thật của từng màn)", () => {
  afterEach(() => {
    studentPrincipalGuard.reset();
    vi.restoreAllMocks();
  });

  it("sổ nguồn khớp 1-1 với bộ kiểm chứng thật cho đủ 10 GET (#1, #4/#5, #8, #11, #14, #17, #20, #21)", () => {
    const ids = REALTIME_SOURCES.map((entry) => entry.id);
    expect(ids).toEqual([
      "#1-preparing",
      "#4/#5-attempt-player",
      "#8-attempt-result",
      "#11-ai-explanations",
      "#14-practice-commentary",
      "#17-notifications-unread",
      "#17-notifications-list",
      "#20-support-ticket",
      "#20-support-messages",
      "#21-checkout-order",
    ]);
    expect(Object.keys(REAL_SOURCE_SUITES).sort()).toEqual([...ids].sort());
  });

  it.each(REALTIME_SOURCES)(
    "$id ($endpoint): màn/hook thật chạy 200 -> 403 -> 503 -> 200 muộn đang bay -> 200 mới",
    async (spec: StudentRealtimeSourceSpec) => {
      await REAL_SOURCE_SUITES[spec.id]!.runSequence();
    },
  );

  it.each(REALTIME_SOURCES)(
    "$id ($endpoint): đối chứng màn/hook thật 200 -> 503 giữ nguyên dữ liệu",
    async (spec: StudentRealtimeSourceSpec) => {
      await REAL_SOURCE_SUITES[spec.id]!.runControl503();
    },
  );

  it("DenialStore tự đặt lại khi đổi phiên (epoch tăng)", () => {
    const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
    const source = REALTIME_SOURCES[0]!.buildSource("att-epoch");
    const g = store.begin(source);
    store.recordError(source, g, new ApiStatusError(403));
    expect(store.isDenied(source)).toBe(true);

    studentPrincipalGuard.bind("principal-B");
    expect(store.isDenied(source)).toBe(false);
  });

  it("S9 R2-1: useGatedQuery từ chối phản hồi bắt đầu lúc chưa gắn chủ sau khi bind(A) đẩy epoch (không nhận nhầm dữ liệu B vào UI hay QueryCache)", async () => {
    studentPrincipalGuard.reset();
    const hub = createFakeRealtimeHub();
    const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const queryKey = ["s9-r2-1-unbound-leak"] as const;
    const preBindResponse = deferred<{ owner: string }>();

    const { result, unmount } = renderHook(
      () =>
        useGatedQuery(attemptResultSource("att-s9-r2-1"), {
          queryKey,
          queryFn: () => preBindResponse.promise,
          retry: false,
        }),
      { wrapper: makeHookWrapper(hub, store, client) },
    );

    // Epoch advances via bind(A) while pre-bind response (of user B / missing header) is about to resolve
    act(() => {
      studentPrincipalGuard.bind("principal-A");
    });

    await act(async () => {
      preBindResponse.resolve({ owner: "USER-B-SECRET" });
      await new Promise((r) => setTimeout(r, 20));
    });

    expect(result.current.data).toBeUndefined();
    expect(client.getQueryData(queryKey)).toBeUndefined();
    unmount();
  });

  it("S9 R2-3: 403 xóa sạch QueryCache của nguồn và anh em cùng cổng; 200 muộn (cả khi denial còn mở lẫn khi đã được lượt mới gỡ) không ghi bẩn QueryCache", async () => {
    studentPrincipalGuard.bind("principal-cache-A");
    const hub = createFakeRealtimeHub();
    const store = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const queryKey = ["s9-r2-3-cache"] as const;
    const staleBefore403 = deferred<{ label: string }>();
    let call = 0;

    const { result, unmount } = renderHook(
      () =>
        useGatedQuery(attemptResultSource("att-s9-r2-3"), {
          queryKey,
          queryFn: () => {
            call += 1;
            if (call === 1) return Promise.resolve({ label: "INITIAL-200" });
            if (call === 2) return staleBefore403.promise;
            if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden"));
            return Promise.resolve({ label: "FRESH-200" });
          },
          retry: false,
        }),
      { wrapper: makeHookWrapper(hub, store, client) },
    );

    await waitFor(() => expect(result.current.data?.label).toBe("INITIAL-200"));
    expect(client.getQueryData(queryKey)).toEqual({ label: "INITIAL-200" });

    // Start overlapping GET #2 (stays in flight), then GET #3 returns 403
    void result.current.refetch();
    await waitFor(() => expect(call).toBe(2));
    await act(async () => {
      await result.current.refetch();
    });

    expect(result.current.isDenied).toBe(true);
    expect(client.getQueryData(queryKey)).toBeUndefined();

    // Fresh GET #4 succeeds and clears denial
    await act(async () => {
      await result.current.refetch();
    });
    await waitFor(() => {
      expect(result.current.isDenied).toBe(false);
      expect(result.current.data).toEqual({ label: "FRESH-200" });
    });
    expect(client.getQueryData(queryKey)).toEqual({ label: "FRESH-200" });

    // Late GET #2 (started before 403) now resolves while activeDenial === null -> MUST NOT overwrite QueryCache!
    await act(async () => {
      staleBefore403.resolve({ label: "LATE-PRE-403-200" });
      await new Promise((r) => setTimeout(r, 20));
    });
    expect(client.getQueryData(queryKey)).toEqual({ label: "FRESH-200" });
    expect(result.current.data).toEqual({ label: "FRESH-200" });
    unmount();

    // Sibling gate (#20): ticket 200 -> /messages 404 MUST clear ticket's QueryCache entry too
    const siblingClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const siblingStore = createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
    const ticketKey = ["s9-r2-3-ticket", "t-sib"] as const;
    const messagesKey = ["s9-r2-3-messages", "t-sib"] as const;
    let denyMessages = false;
    const siblingHook = renderHook(
      () => {
        const ticket = useGatedQuery(supportTicketSource("t-sib"), {
          queryKey: ticketKey,
          queryFn: async () => ({ code: "HT-SIB" }),
          retry: false,
        });
        const messages = useGatedQuery(supportMessagesSource("t-sib"), {
          queryKey: messagesKey,
          queryFn: async () => {
            if (denyMessages) throw new ApiStatusError(404, "Not Found");
            return { items: ["m1"] };
          },
          retry: false,
        });
        return { ticket, messages };
      },
      { wrapper: makeHookWrapper(hub, siblingStore, siblingClient) },
    );

    await waitFor(() => expect(siblingHook.result.current.ticket.data?.code).toBe("HT-SIB"));
    await waitFor(() => expect(siblingHook.result.current.messages.data?.items).toEqual(["m1"]));
    expect(siblingClient.getQueryData(ticketKey)).toEqual({ code: "HT-SIB" });

    denyMessages = true;
    await act(async () => {
      await siblingHook.result.current.messages.refetch();
    });
    expect(siblingHook.result.current.ticket.isDenied).toBe(true);
    expect(siblingClient.getQueryData(ticketKey)).toBeUndefined();
    expect(siblingClient.getQueryData(messagesKey)).toBeUndefined();
    siblingHook.unmount();
  });
});
