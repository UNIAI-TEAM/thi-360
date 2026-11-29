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

/**
 * `att-0` opens ABORTED/GENERATION_BUSY without a chain (the user arrives on a failed attempt). Every
 * other attempt's first load returns `initial[id]` (default STARTING) and every later poll returns
 * ABORTED/GENERATION_BUSY. Start call n returns `att-n`, unless `failures[n]` makes it throw.
 */
function makeHarness({
  initial = {},
  failures = {},
  refreshSessionFn = vi.fn(async () => undefined),
  hasStartContext = () => true,
}: {
  initial?: Record<string, "STARTING" | "ABORTED">;
  failures?: Record<number, Error>;
  refreshSessionFn?: AttemptPlayerDeps["refreshSessionFn"];
  hasStartContext?: () => boolean;
} = {}) {
  const loads = new Map<string, number>();
  const loadAttemptStateFn = vi.fn(async (attemptId: string) => {
    const seen = loads.get(attemptId) ?? 0;
    loads.set(attemptId, seen + 1);
    const first = attemptId === "att-0" ? "ABORTED" : (initial[attemptId] ?? "STARTING");
    return attemptState(attemptId, seen === 0 ? first : "ABORTED");
  });
  const startKeys: string[] = [];
  const startAttemptFn = vi.fn<StartFn>(async (_body, idempotencyKey) => {
    startKeys.push(idempotencyKey);
    const failure = failures[startKeys.length];
    if (failure) throw failure;
    return { attemptId: `att-${startKeys.length}`, state: "STARTING", resumed: false, retryable: false };
  });
  const navigateFn = vi.fn();
  const deps: AttemptPlayerDeps = {
    loadAttemptStateFn,
    loadDraftsFn: vi.fn(async () => []),
    loadAttemptMetaFn: vi.fn(async () => null),
    saveAttemptMetaFn: vi.fn(async () => undefined),
    loadAttemptStartContextFn: vi.fn(async () => (hasStartContext() ? { entitlementId: "ent-1" } : null)),
    saveAttemptStartContextFn: vi.fn(async () => undefined),
    startAttemptFn,
    refreshSessionFn,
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

/** The chain starts with the user's click on "Thử lại" (start call 1 -> att-1). */
async function clickRetryOnFailedAttempt(deps: AttemptPlayerDeps) {
  const view = await mountAttempt("att-0", deps);
  expect(heading()).toBe(FAILED_HEADING);
  fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
  await advance(0);
  view.unmount();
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

    await clickRetryOnFailedAttempt(deps);
    expect(startAttemptFn).toHaveBeenCalledTimes(1);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-1");

    let view = await mountAttempt("att-1", deps);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1000 + 1999);
    expect(startAttemptFn).toHaveBeenCalledTimes(1);
    await advance(1);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-2");
    view.unmount();

    // att-2 opens already ABORTED/BUSY: the carried chain keeps the waiting screen and waits 4s.
    view = await mountAttempt("att-2", deps);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(3999);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
    await advance(1);
    expect(startAttemptFn).toHaveBeenCalledTimes(3);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-3");
    view.unmount();

    view = await mountAttempt("att-3", deps);
    await advance(1000 + 7999);
    expect(startAttemptFn).toHaveBeenCalledTimes(3);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1);
    expect(startAttemptFn).toHaveBeenCalledTimes(4);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-4");
    view.unmount();

    await mountAttempt("att-4", deps);
    await advance(1000);
    expect(heading()).toBe(FAILED_HEADING);
    expect(screen.getByText(viMessages.attempt.abortReasons.GENERATION_BUSY)).toBeInTheDocument();
    await advance(60_000);
    expect(startAttemptFn).toHaveBeenCalledTimes(4);
    expect(new Set(startKeys).size).toBe(4);
  });

  it("hết 3 lần, bấm Thử lại mở chuỗi mới: lượt mới tự thử lại từ mức 2 giây (AC-15)", async () => {
    const { deps, startAttemptFn, navigateFn } = makeHarness({ initial: { "att-5": "ABORTED" } });

    await clickRetryOnFailedAttempt(deps);
    for (const [attemptId, waitMs] of [
      ["att-1", 1000 + 2000],
      ["att-2", 1000 + 4000],
      ["att-3", 1000 + 8000],
    ] as const) {
      const view = await mountAttempt(attemptId, deps);
      await advance(waitMs);
      view.unmount();
    }
    expect(startAttemptFn).toHaveBeenCalledTimes(4);

    const exhausted = await mountAttempt("att-4", deps);
    await advance(1000);
    expect(heading()).toBe(FAILED_HEADING);

    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    await advance(0);
    expect(startAttemptFn).toHaveBeenCalledTimes(5);
    expect(navigateFn).toHaveBeenLastCalledWith("/attempts/att-5");
    exhausted.unmount();

    // att-5 opens ABORTED/BUSY on a fresh chain: first restart again after 2s.
    await mountAttempt("att-5", deps);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1999);
    expect(startAttemptFn).toHaveBeenCalledTimes(5);
    await advance(1);
    expect(startAttemptFn).toHaveBeenCalledTimes(6);
  });

  it.each([
    ["ABORTED/GENERATION_BUSY", "att-0"],
    ["STARTING rồi bị hủy vì bận", "att-7"],
  ])("mở một lượt %s mà không đi từ lần bấm trong tab này thì không tự thử lại", async (_label, attemptId) => {
    const { deps, startAttemptFn } = makeHarness();

    await mountAttempt(attemptId, deps);
    await advance(1000);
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
    const { deps, startAttemptFn, navigateFn } = makeHarness({ failures: { 2: error } });

    await clickRetryOnFailedAttempt(deps);
    navigateFn.mockClear();
    await mountAttempt("att-1", deps);
    await advance(1000 + 2000);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
    expect(heading()).toBe(FAILED_HEADING);
    expect(screen.getByText(message)).toBeInTheDocument();
    expect(navigateFn).not.toHaveBeenCalled();

    await advance(60_000);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
  });

  it("lời gọi bắt đầu trong chuỗi bị 401, làm mới phiên được: dừng chuỗi, hiện màn lỗi với nút Thử lại (AC-17)", async () => {
    const refreshSessionFn = vi.fn(async () => undefined);
    const { deps, startAttemptFn, navigateFn } = makeHarness({
      initial: { "att-1": "ABORTED" },
      failures: { 2: new ApiStatusError(401) },
      refreshSessionFn,
    });

    await clickRetryOnFailedAttempt(deps);
    navigateFn.mockClear();
    await mountAttempt("att-1", deps);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(2000);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
    expect(refreshSessionFn).toHaveBeenCalledTimes(1);
    expect(heading()).toBe(FAILED_HEADING);
    expect(screen.getByRole("button", { name: "Thử lại" })).toBeInTheDocument();

    await advance(60_000);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
    expect(navigateFn).not.toHaveBeenCalled();
  });

  it("lời gọi bắt đầu trong chuỗi bị 401, làm mới phiên hỏng: chuyển tới trang đăng nhập (AC-17)", async () => {
    const { deps, startAttemptFn, navigateFn } = makeHarness({
      initial: { "att-1": "ABORTED" },
      failures: { 2: new ApiStatusError(401) },
      refreshSessionFn: vi.fn(async () => {
        throw new ApiStatusError(401);
      }),
    });

    await clickRetryOnFailedAttempt(deps);
    navigateFn.mockClear();
    await mountAttempt("att-1", deps);
    await advance(2000);
    expect(startAttemptFn).toHaveBeenCalledTimes(2);
    expect(navigateFn).toHaveBeenCalledTimes(1);
    expect(navigateFn.mock.calls[0]?.[0]).toContain("/login?callbackUrl=");
  });

  it("thiếu ngữ cảnh bắt đầu khi tự thử lại thì hiện màn lỗi, không tự chuyển trang", async () => {
    let contextAvailable = true;
    const { deps, startAttemptFn, navigateFn } = makeHarness({
      initial: { "att-1": "ABORTED" },
      hasStartContext: () => contextAvailable,
    });

    await clickRetryOnFailedAttempt(deps);
    navigateFn.mockClear();
    contextAvailable = false;
    await mountAttempt("att-1", deps);
    await advance(2000);
    expect(startAttemptFn).toHaveBeenCalledTimes(1);
    expect(heading()).toBe(FAILED_HEADING);
    expect(navigateFn).not.toHaveBeenCalled();
  });

  it("rời màn làm bài giữa lúc chờ thì không còn lời gọi bắt đầu nào (AC-18)", async () => {
    const { deps, startAttemptFn, navigateFn } = makeHarness();

    await clickRetryOnFailedAttempt(deps);
    navigateFn.mockClear();
    const view = await mountAttempt("att-1", deps);
    await advance(1000 + 1000);
    view.unmount();

    await advance(60_000);
    expect(startAttemptFn).toHaveBeenCalledTimes(1);
    expect(navigateFn).not.toHaveBeenCalled();
  });
});
