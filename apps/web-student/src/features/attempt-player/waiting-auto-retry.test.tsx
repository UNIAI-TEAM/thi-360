import { act, fireEvent, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiStatusError } from "@/lib/api/client";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { AttemptPlayer, type AttemptPlayerDeps } from "./attempt-player";
import type { AttemptStateResponse } from "./mappers";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/attempts/att-1",
}));

const WAITING_HEADING = "Đang chuẩn bị đề";
const FAILED_HEADING = "Chưa chuẩn bị được đề";

type StartFn = NonNullable<AttemptPlayerDeps["startAttemptFn"]>;

function attemptState(
  attemptId: string,
  state: "STARTING" | "ABORTED" = "STARTING",
): AttemptStateResponse {
  return {
    attemptId,
    state,
    ...(state === "ABORTED" ? { abortReason: "GENERATION_BUSY" as const } : {}),
    examName: "Đề luyện tập",
    serverNow: "2026-11-29T10:00:00Z",
    parts: [],
  };
}

/** First load of each attempt returns `initial`, every later poll returns ABORTED/GENERATION_BUSY. */
function makeHarness({
  initial = {},
  startImpl,
}: {
  initial?: Record<string, "STARTING" | "ABORTED">;
  startImpl?: StartFn;
} = {}) {
  const loads = new Map<string, number>();
  const loadAttemptStateFn = vi.fn(async (attemptId: string) => {
    const seen = loads.get(attemptId) ?? 0;
    loads.set(attemptId, seen + 1);
    return attemptState(attemptId, seen === 0 ? (initial[attemptId] ?? "STARTING") : "ABORTED");
  });
  let started = 1;
  const startKeys: string[] = [];
  const startAttemptFn = vi.fn<StartFn>(
    startImpl ??
      (async (_body, idempotencyKey) => {
        startKeys.push(idempotencyKey);
        started += 1;
        return { attemptId: `att-${started}`, state: "STARTING", resumed: false, retryable: false };
      }),
  );
  const navigateFn = vi.fn();
  const deps: AttemptPlayerDeps = {
    loadAttemptStateFn,
    loadDraftsFn: vi.fn(async () => []),
    loadAttemptMetaFn: vi.fn(async () => null),
    saveAttemptMetaFn: vi.fn(async () => undefined),
    loadAttemptStartContextFn: vi.fn(async () => ({ entitlementId: "ent-1" })),
    saveAttemptStartContextFn: vi.fn(async () => undefined),
    startAttemptFn,
    navigateFn,
    createTabLockChannelFn: () => null,
  };
  return { deps, startAttemptFn, navigateFn, startKeys };
}

async function advance(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

async function mountAttempt(attemptId: string, deps: AttemptPlayerDeps) {
  const view = renderWithProviders(<AttemptPlayer attemptId={attemptId} userId="user-1" deps={deps} />);
  for (let i = 0; i < 10 && !screen.queryByRole("heading", { level: 1 }); i += 1) {
    await advance(0);
  }
  return view;
}

function heading(): string | null {
  return screen.queryByRole("heading", { level: 1 })?.textContent ?? null;
}

describe("AttemptPlayer: màn chờ tự thử lại khi sinh đề bận (R-3)", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.spyOn(Math, "random").mockReturnValue(0.5);
    window.sessionStorage.clear();
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("chuỗi qua ba mã lượt, mỗi lượt một lần dựng lại màn hình, vẫn dừng ở lần thứ 3 (AC-13, AC-14)", async () => {
    const { deps, startAttemptFn, navigateFn, startKeys } = makeHarness({ initial: { "att-2": "ABORTED" } });

    let view = await mountAttempt("att-1", deps);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1000 + 1999);
    expect(startAttemptFn).not.toHaveBeenCalled();
    await advance(1);
    expect(startAttemptFn).toHaveBeenCalledTimes(1);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-2");
    view.unmount();

    // att-2 opens already ABORTED/BUSY: the carried chain keeps the waiting screen and waits 4s.
    view = await mountAttempt("att-2", deps);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(3999);
    expect(startAttemptFn).toHaveBeenCalledTimes(1);
    await advance(1);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-3");
    view.unmount();

    view = await mountAttempt("att-3", deps);
    await advance(1000 + 7999);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1);
    expect(startAttemptFn).toHaveBeenCalledTimes(3);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-4");
    view.unmount();

    await mountAttempt("att-4", deps);
    await advance(1000);
    expect(heading()).toBe(FAILED_HEADING);
    expect(screen.getByText(viMessages.attempt.abortReasons.GENERATION_BUSY)).toBeInTheDocument();
    await advance(60_000);
    expect(startAttemptFn).toHaveBeenCalledTimes(3);
    expect(new Set(startKeys).size).toBe(3);
  });

  it("hết 3 lần, bấm Thử lại mở chuỗi mới: lượt mới tự thử lại từ mức 2 giây (AC-15)", async () => {
    const { deps, startAttemptFn, navigateFn } = makeHarness({ initial: { "att-5": "ABORTED" } });

    for (const [attemptId, waitMs] of [
      ["att-1", 1000 + 2000],
      ["att-2", 1000 + 4000],
      ["att-3", 1000 + 8000],
    ] as const) {
      const view = await mountAttempt(attemptId, deps);
      await advance(waitMs);
      view.unmount();
    }
    expect(startAttemptFn).toHaveBeenCalledTimes(3);

    const exhausted = await mountAttempt("att-4", deps);
    await advance(1000);
    expect(heading()).toBe(FAILED_HEADING);

    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    await advance(0);
    expect(startAttemptFn).toHaveBeenCalledTimes(4);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-5");
    exhausted.unmount();

    // att-5 opens ABORTED/BUSY on a fresh chain: first restart again after 2s.
    await mountAttempt("att-5", deps);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1999);
    expect(startAttemptFn).toHaveBeenCalledTimes(4);
    await advance(1);
    expect(startAttemptFn).toHaveBeenCalledTimes(5);
  });

  it("mở lại một lượt ABORTED/GENERATION_BUSY mà không có chuỗi thì chỉ hiện màn lỗi", async () => {
    const { deps, startAttemptFn } = makeHarness({ initial: { "att-1": "ABORTED" } });

    await mountAttempt("att-1", deps);
    expect(heading()).toBe(FAILED_HEADING);
    await advance(60_000);
    expect(startAttemptFn).not.toHaveBeenCalled();
  });

  it.each([
    ["mạng", new TypeError("Failed to fetch"), viMessages.prepare.startErrors.generic],
    [
      "409",
      new ApiStatusError(409, "", { code: "NO_ATTEMPTS_LEFT" }),
      viMessages.prepare.startErrors.NO_ATTEMPTS_LEFT,
    ],
    ["500", new ApiStatusError(500), viMessages.prepare.startErrors.generic],
  ])("lời gọi bắt đầu trong chuỗi lỗi %s thì dừng và hiện lỗi bắt đầu (AC-17)", async (_label, error, message) => {
    const { deps, startAttemptFn, navigateFn } = makeHarness({
      startImpl: async () => {
        throw error;
      },
    });

    await mountAttempt("att-1", deps);
    await advance(1000 + 2000);
    expect(startAttemptFn).toHaveBeenCalledTimes(1);
    expect(heading()).toBe(FAILED_HEADING);
    expect(screen.getByText(message)).toBeInTheDocument();
    expect(navigateFn).not.toHaveBeenCalled();

    await advance(60_000);
    expect(startAttemptFn).toHaveBeenCalledTimes(1);
  });

  it("rời màn làm bài giữa lúc chờ thì không còn lời gọi bắt đầu nào (AC-18)", async () => {
    const { deps, startAttemptFn, navigateFn } = makeHarness();

    const view = await mountAttempt("att-1", deps);
    await advance(1000 + 1000);
    view.unmount();

    await advance(60_000);
    expect(startAttemptFn).not.toHaveBeenCalled();
    expect(navigateFn).not.toHaveBeenCalled();
  });
});
