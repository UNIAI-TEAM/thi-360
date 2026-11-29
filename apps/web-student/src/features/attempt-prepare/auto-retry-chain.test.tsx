import { act, fireEvent, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiStatusError } from "@/lib/api/client";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { AttemptPrepareResponse, AttemptStateResponse, StartAttemptResponse } from "./api";
import { PrepareView } from "./prepare-view";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/prepare/ent-busy",
}));

const PREPARE: AttemptPrepareResponse = {
  entitlementId: "ent-busy",
  examId: "exam-1",
  examCode: "HSA-PART-01",
  examName: "Đề luyện tập HSA số 01",
  examKind: { id: "k1", code: "HSA", nameVi: "HSA", nameEn: "HSA" },
  scope: "PART",
  buildMode: "STANDARD",
  timing: "PER_PART",
  durationMinutes: 15,
  navigationMode: "SEQUENTIAL",
  attemptsLeft: 2,
  servingStatus: "PUBLISHED",
  omittedGroups: [],
  parts: [
    {
      partCode: "P1",
      ord: 0,
      name: "Phần 1",
      required: true,
      choiceTiming: "NONE",
      durationMinutes: 15,
      questionCount: 40,
      maxPoints: 40,
    },
  ],
  afterStartChoices: [],
  answerFormats: ["SINGLE_CHOICE"],
};

const WAITING_HEADING = "Đang chuẩn bị đề";
const FAILED_HEADING = "Chưa chuẩn bị được đề";

type StartReply = Pick<StartAttemptResponse, "state" | "abortReason"> | Error;

function busyState(attemptId: string): AttemptStateResponse {
  return {
    attemptId,
    state: "ABORTED",
    abortReason: "GENERATION_BUSY",
    retryable: true,
    serverNow: "2026-11-29T10:00:00Z",
  };
}

function setup({
  startReplies,
  stateFor = busyState,
}: {
  startReplies: StartReply[];
  stateFor?: (attemptId: string) => AttemptStateResponse;
}) {
  const startKeys: string[] = [];
  const onStartAttempt = vi.fn(async (_body: unknown, idempotencyKey: string): Promise<StartAttemptResponse> => {
    startKeys.push(idempotencyKey);
    const reply = startReplies[startKeys.length - 1] ?? { state: "STARTING" };
    if (reply instanceof Error) throw reply;
    return { attemptId: `att-${startKeys.length}`, resumed: false, retryable: false, ...reply };
  });
  const pollAttemptState = vi.fn(async (attemptId: string) => stateFor(attemptId));
  const navigate = vi.fn();
  const view = renderWithProviders(
    <PrepareView
      entitlementId="ent-busy"
      loadCurrentSession={async () => STUDENT_SESSION}
      loadPrepare={async () => PREPARE}
      onStartAttempt={onStartAttempt}
      pollAttemptState={pollAttemptState}
      navigate={navigate}
    />,
  );
  return { view, onStartAttempt, pollAttemptState, navigate, startKeys };
}

async function advance(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

async function clickStart() {
  const startButton = await screen.findByRole("button", { name: "Bắt đầu bài thi" });
  vi.useFakeTimers();
  fireEvent.click(startButton);
  await advance(0);
}

function heading(): string | null {
  return screen.queryByRole("heading", { level: 1 })?.textContent ?? null;
}

describe("PrepareView: tự thử lại khi sinh đề bận (R-3)", () => {
  beforeEach(() => {
    vi.spyOn(Math, "random").mockReturnValue(0.5);
    window.sessionStorage.clear();
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("GENERATION_BUSY thì tự bắt đầu lại sau 2, 4, 8 giây, màn chờ giữ nguyên, mỗi lần một Idempotency-Key mới (AC-13, AC-20)", async () => {
    const { onStartAttempt, navigate, startKeys } = setup({
      startReplies: [
        { state: "STARTING" },
        { state: "ABORTED", abortReason: "GENERATION_BUSY" },
        { state: "STARTING" },
        { state: "STARTING" },
      ],
      stateFor: (attemptId) =>
        attemptId === "att-4"
          ? { attemptId, state: "IN_PROGRESS", serverNow: "2026-11-29T10:00:20Z" }
          : busyState(attemptId),
    });

    await clickStart();
    expect(onStartAttempt).toHaveBeenCalledTimes(1);
    expect(heading()).toBe(WAITING_HEADING);

    // att-1 polled at +1s -> BUSY; first auto restart 2s later.
    await advance(1000 + 1999);
    expect(onStartAttempt).toHaveBeenCalledTimes(1);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1);
    expect(onStartAttempt).toHaveBeenCalledTimes(2);

    // att-2 comes back ABORTED/BUSY straight from start; second restart 4s later.
    expect(heading()).toBe(WAITING_HEADING);
    await advance(3999);
    expect(onStartAttempt).toHaveBeenCalledTimes(2);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1);
    expect(onStartAttempt).toHaveBeenCalledTimes(3);

    // att-3 polled at +1s -> BUSY; third restart 8s later.
    await advance(1000 + 7999);
    expect(onStartAttempt).toHaveBeenCalledTimes(3);
    expect(heading()).toBe(WAITING_HEADING);
    await advance(1);
    expect(onStartAttempt).toHaveBeenCalledTimes(4);

    await advance(1000);
    expect(navigate).toHaveBeenCalledWith("/attempts/att-4");
    expect(screen.queryByRole("heading", { name: FAILED_HEADING })).not.toBeInTheDocument();
    expect(new Set(startKeys).size).toBe(4);
  });

  it("chuỗi đi qua ba mã lượt mới vẫn dừng ở lần tự thử lại thứ 3 (AC-14)", async () => {
    const { onStartAttempt, pollAttemptState } = setup({ startReplies: [] });

    await clickStart();
    await advance(1000 + 2000);
    await advance(1000 + 4000);
    await advance(1000 + 8000);
    expect(onStartAttempt).toHaveBeenCalledTimes(4);
    expect(pollAttemptState.mock.calls.map(([id]) => id)).toEqual(["att-1", "att-2", "att-3"]);

    await advance(1000);
    expect(pollAttemptState).toHaveBeenLastCalledWith("att-4");
    expect(screen.getByRole("heading", { level: 1, name: FAILED_HEADING })).toBeInTheDocument();
    expect(screen.getByText(viMessages.attempt.abortReasons.GENERATION_BUSY)).toBeInTheDocument();

    await advance(60_000);
    expect(onStartAttempt).toHaveBeenCalledTimes(4);
  });

  it("hết 3 lần thì hiện màn lỗi; bấm Thử lại mở chuỗi mới đủ 3 lần nữa, không gọi trùng (AC-15)", async () => {
    const { onStartAttempt } = setup({ startReplies: [] });

    await clickStart();
    await advance(1000 + 2000);
    await advance(1000 + 4000);
    await advance(1000 + 8000);
    await advance(1000);
    expect(onStartAttempt).toHaveBeenCalledTimes(4);
    expect(screen.getByRole("heading", { level: 1, name: FAILED_HEADING })).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    await advance(0);
    expect(onStartAttempt).toHaveBeenCalledTimes(5);
    expect(heading()).toBe(WAITING_HEADING);
    expect(screen.queryByRole("button", { name: "Thử lại" })).not.toBeInTheDocument();

    await advance(1000 + 2000);
    expect(onStartAttempt).toHaveBeenCalledTimes(6);
    await advance(1000 + 4000);
    expect(onStartAttempt).toHaveBeenCalledTimes(7);
    await advance(1000 + 8000);
    expect(onStartAttempt).toHaveBeenCalledTimes(8);
    await advance(1000);
    expect(screen.getByRole("heading", { level: 1, name: FAILED_HEADING })).toBeInTheDocument();
    await advance(60_000);
    expect(onStartAttempt).toHaveBeenCalledTimes(8);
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
    const { onStartAttempt } = setup({ startReplies: [{ state: "STARTING" }, error] });

    await clickStart();
    await advance(1000 + 2000);
    expect(onStartAttempt).toHaveBeenCalledTimes(2);
    expect(screen.getByRole("heading", { level: 1, name: FAILED_HEADING })).toBeInTheDocument();
    expect(screen.getByText(message)).toBeInTheDocument();

    await advance(60_000);
    expect(onStartAttempt).toHaveBeenCalledTimes(2);
  });

  it("rời màn chờ giữa lúc chờ thì không còn lời gọi bắt đầu nào (AC-18)", async () => {
    const { view, onStartAttempt } = setup({ startReplies: [] });

    await clickStart();
    await advance(1000 + 1000);
    view.unmount();

    await advance(60_000);
    expect(onStartAttempt).toHaveBeenCalledTimes(1);
  });

  it("rời màn khi lời gọi bắt đầu tự động đang chạy thì không điều hướng khi nó xong (AC-18)", async () => {
    const second = Promise.withResolvers<StartAttemptResponse>();
    const onStartAttempt = vi
      .fn<(body: unknown, idempotencyKey: string) => Promise<StartAttemptResponse>>()
      .mockResolvedValueOnce({ attemptId: "att-1", state: "STARTING", resumed: false, retryable: false })
      .mockReturnValueOnce(second.promise);
    const navigate = vi.fn();
    const view = renderWithProviders(
      <PrepareView
        entitlementId="ent-busy"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => PREPARE}
        onStartAttempt={onStartAttempt}
        pollAttemptState={async (attemptId) => busyState(attemptId)}
        navigate={navigate}
      />,
    );

    await clickStart();
    await advance(1000 + 2000);
    expect(onStartAttempt).toHaveBeenCalledTimes(2);
    view.unmount();

    second.resolve({ attemptId: "att-2", state: "IN_PROGRESS", resumed: false, retryable: false });
    await advance(60_000);
    expect(navigate).not.toHaveBeenCalled();
    expect(onStartAttempt).toHaveBeenCalledTimes(2);
  });
});
