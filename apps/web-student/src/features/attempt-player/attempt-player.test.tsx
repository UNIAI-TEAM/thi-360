import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createDenialStore, RealtimeProvider } from "@thi360/web-kit/realtime";
import { NextIntlClientProvider } from "next-intl";
import { afterEach, describe, expect, it, vi } from "vitest";
import * as attemptDraft from "@/features/attempt-draft";
import { ApiStatusError } from "@/lib/api/client";
import { DenialStoreProvider } from "@/lib/realtime/gated-query";
import { attemptStateSource } from "@/lib/realtime/sources";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
import viMessages from "@/messages/vi.json";
import { QueryProvider } from "@/providers/query-provider";
import { renderWithProviders } from "@/test/render";
import * as attemptApi from "./api";
import { AttemptPlayer, AttemptPlayerPageClient, type AttemptPlayerDeps } from "./attempt-player";
import type { TabLockChannel } from "./edit-session";
import type { AttemptStateResponse } from "./mappers";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/attempts/att-1",
}));

function makeBaseDeps(overrides: Partial<AttemptPlayerDeps> = {}): AttemptPlayerDeps {
  return {
    claimEditSessionFn: vi.fn(async () => ({
      conflict: false as const,
      sessionId: "sess-1",
      serverNow: "2026-11-21T10:00:00Z",
    })),
    sendHeartbeatFn: vi.fn(async () => ({
      serverNow: "2026-11-21T10:00:30Z",
      state: "IN_PROGRESS" as const,
    })),
    saveAnswersFn: vi.fn(async () => ({
      results: [],
      serverNow: "2026-11-21T10:00:01Z",
    })),
    finishPartFn: vi.fn(async () => ({
      attemptId: "att-1",
      attemptState: "IN_PROGRESS" as const,
      closedPart: { ord: 1, partCode: "PART_1", partId: "part-1", partName: "Phần 1", state: "CLOSED" as const },
      results: [],
      serverNow: "2026-11-21T10:05:00Z",
    })),
    submitAttemptFn: vi.fn(async () => ({
      attemptId: "att-1",
      state: "GRADING" as const,
      parts: [],
      results: [],
      serverNow: "2026-11-21T10:10:00Z",
    })),
    confirmPartChoiceFn: vi.fn(async () => ({
      attemptId: "att-1",
      attemptState: "IN_PROGRESS" as const,
      generationTries: 0,
      partCode: "PART_3",
      partId: "part-3",
      state: "GENERATING" as const,
      serverNow: "2026-11-21T10:06:00Z",
    })),
    retryPartGenerationFn: vi.fn(async () => ({
      attemptId: "att-1",
      attemptState: "IN_PROGRESS" as const,
      generationTries: 1,
      partCode: "PART_3",
      partId: "part-3",
      state: "GENERATING" as const,
      serverNow: "2026-11-21T10:07:00Z",
    })),
    loadAfterStartChoicesFn: vi.fn(async () => [
      {
        ord: 3,
        partCode: "PART_3",
        partName: "Phần 3 · Tự chọn",
        options: [{ code: "OPT_A", name: "Tổ hợp A" }],
      },
    ]),
    loadDraftsFn: vi.fn(async () => []),
    saveItemDraftFn: vi.fn(async () => undefined),
    deleteItemDraftFn: vi.fn(async () => undefined),
    saveAttemptMetaFn: vi.fn(async () => undefined),
    loadAttemptMetaFn: vi.fn(async () => null),
    clearAttemptDraftsFn: vi.fn(async () => undefined),
    loadAttemptStartContextFn: vi.fn(async () => null),
    saveAttemptStartContextFn: vi.fn(async () => undefined),
    startAttemptFn: vi.fn(async () => ({
      attemptId: "att-retried",
      state: "STARTING" as const,
      resumed: false,
      retryable: false,
    })),
    refreshSessionFn: vi.fn(async () => undefined),
    navigateFn: vi.fn(),
    createTabLockChannelFn: () => null,
    ...overrides,
  };
}

function createInMemoryTabLockBus() {
  const channels = new Map<string, Set<TabLockChannel>>();
  return (name: string): TabLockChannel => {
    if (!channels.has(name)) {
      channels.set(name, new Set());
    }
    const group = channels.get(name)!;
    const channel: TabLockChannel = {
      onmessage: null,
      postMessage(message: unknown) {
        for (const peer of group) {
          if (peer === channel || !peer.onmessage) continue;
          const handler = peer.onmessage;
          queueMicrotask(() => {
            handler({ data: message } as MessageEvent<unknown>);
          });
        }
      },
      close() {
        group.delete(channel);
      },
    };
    group.add(channel);
    return channel;
  };
}

function makeOpenMcqItem(itemId: string, displayNo: number, stem: string) {
  return {
    itemId,
    displayNo,
    unitCount: 1,
    content: stem,
    questionType: "SINGLE_CHOICE" as const,
    answerSeq: 0,
    flagged: false,
    questionBody: {
      type: "SINGLE_CHOICE" as const,
      options: [
        { id: `${itemId}-a`, content: "Lựa chọn 1" },
        { id: `${itemId}-b`, content: "Lựa chọn 2" },
        { id: `${itemId}-c`, content: "Lựa chọn 3" },
        { id: `${itemId}-d`, content: "Lựa chọn 4" },
      ],
    },
  };
}

describe("AttemptPlayer (AC-7, AC-20, AC-28, AC-29)", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  it("SEQUENTIAL flow: khóa chuyển phần trước, hoàn thành phần 1 rồi sang phần 2 với displayNo liên tục và chỉ hiện Nộp bài ở phần cuối (AC-7, FE-R1-6)", async () => {
    const user = userEvent.setup();

    const statePart1Open: AttemptStateResponse = {
      attemptId: "att-1",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề HSA thử nghiệm",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1 · Toán",
          state: "OPEN",
          deadlineAt: "2026-11-21T11:00:00Z",
          items: [makeOpenMcqItem("item-1", 1, "Câu toán số 1")],
        },
        {
          ord: 2,
          partId: "part-2",
          partName: "Phần 2 · Văn",
          state: "PENDING",
          items: [],
        },
      ],
    };

    const statePart2Open: AttemptStateResponse = {
      attemptId: "att-1",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề HSA thử nghiệm",
      serverNow: "2026-11-21T10:05:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1 · Toán",
          state: "CLOSED",
          items: [],
        },
        {
          ord: 2,
          partId: "part-2",
          partName: "Phần 2 · Văn",
          state: "OPEN",
          deadlineAt: "2026-11-21T11:00:00Z",
          items: [makeOpenMcqItem("item-2", 2, "Câu văn số 2")],
        },
      ],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(statePart1Open)
      .mockResolvedValueOnce(statePart2Open);

    const finishPartFn = vi.fn(async () => ({
      attemptId: "att-1",
      attemptState: "IN_PROGRESS" as const,
      closedPart: { ord: 1, partCode: "PART_1", partId: "part-1", partName: "Phần 1 · Toán", state: "CLOSED" as const },
      results: [],
      serverNow: "2026-11-21T10:05:00Z",
    }));

    const deps = makeBaseDeps({ loadAttemptStateFn, finishPartFn });
    renderWithProviders(<AttemptPlayer attemptId="att-1" userId="user-1" deps={deps} />);

    expect(await screen.findByText("Câu toán số 1")).toBeInTheDocument();
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Hoàn thành phần" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Nộp bài" })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Hoàn thành phần" }));
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Hoàn thành phần" }));

    await waitFor(() => {
      expect(finishPartFn).toHaveBeenCalledWith("att-1", "part-1", "sess-1", { finalAnswers: [] });
    });

    expect(await screen.findByText("Câu văn số 2")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Hoàn thành phần" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Nộp bài" })).toBeInTheDocument();
  });

  it("nộp bài gửi finalAnswers cho câu chờ lưu chưa đồng bộ và chuyển sang màn đã đóng với Link prefetch=false (AC-20)", async () => {
    const user = userEvent.setup();

    const stateOpen: AttemptStateResponse = {
      attemptId: "att-1",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề kiểm tra tổng hợp",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1",
          state: "OPEN",
          items: [
            makeOpenMcqItem("item-1", 1, "Câu hỏi nộp bài"),
            {
              itemId: "item-2",
              displayNo: 2,
              unitCount: 1,
              content: "Điền kết quả câu 2",
              questionType: "SHORT_ANSWER",
              answerSeq: 0,
              flagged: false,
              questionBody: {
                type: "SHORT_ANSWER",
              },
            },
          ],
        },
      ],
    };

    const stateGrading: AttemptStateResponse = {
      attemptId: "att-1",
      state: "GRADING",
      examName: "Đề kiểm tra tổng hợp",
      serverNow: "2026-11-21T10:02:00Z",
      parts: [],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(stateOpen)
      .mockResolvedValueOnce(stateGrading);

    // Keep saveAnswers failing/rejecting transiently so item remains dirty in queue before submit
    const saveAnswersFn = vi.fn(async () => {
      throw new Error("Network down");
    });

    const submitAttemptFn = vi.fn<NonNullable<AttemptPlayerDeps["submitAttemptFn"]>>(async () => ({
      attemptId: "att-1",
      state: "GRADING" as const,
      parts: [],
      results: [],
      serverNow: "2026-11-21T10:02:00Z",
    }));

    const clearAttemptDraftsFn = vi.fn(async () => undefined);

    const deps = makeBaseDeps({
      loadAttemptStateFn,
      saveAnswersFn,
      submitAttemptFn,
      clearAttemptDraftsFn,
    });

    renderWithProviders(<AttemptPlayer attemptId="att-1" userId="user-1" deps={deps} />);
    expect(await screen.findByText("Câu hỏi nộp bài")).toBeInTheDocument();

    // Select an option — saveAnswers throws, leaving item-1 dirty with seq=1 in saveQueue
    await user.click(screen.getByText("Lựa chọn 2"));

    // Open submit modal and confirm
    await user.click(screen.getByRole("button", { name: "Nộp bài" }));
    expect(screen.getByText("1/2 câu đã làm")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Nộp bài" }));

    await waitFor(() => {
      expect(submitAttemptFn).toHaveBeenCalledTimes(1);
    });

    const submittedBody = submitAttemptFn.mock.calls[0]?.[3];
    expect(submittedBody?.finalAnswers).toEqual([
      {
        itemId: "item-1",
        seq: 1,
        answer: { type: "SINGLE_CHOICE", optionId: "item-1-b" },
      },
    ]);

    expect(await screen.findByText("Nộp bài thành công")).toBeInTheDocument();
    expect(clearAttemptDraftsFn).toHaveBeenCalledWith("user-1", "att-1");
    expect(screen.getByRole("link", { name: "Xem kết quả" })).toHaveAttribute(
      "href",
      "/attempts/att-1/result",
    );
  });

  it.each([
    { state: "STARTING" as const, expectedHeading: "Đang chuẩn bị đề" },
    { state: "ABORTED" as const, expectedHeading: "Chưa chuẩn bị được đề" },
    { state: "GRADING" as const, expectedHeading: "Nộp bài thành công" },
    { state: "PENDING_REVIEW" as const, expectedHeading: "Nộp bài thành công" },
    { state: "SCORED" as const, expectedHeading: "Nộp bài thành công" },
    { state: "GRADING_ERROR" as const, expectedHeading: "Nộp bài thành công" },
  ])("khôi phục trạng thái LT §7.4 cho $state không bị 404 (AC-28)", async ({ state, expectedHeading }) => {
    const loadAttemptStateFn = vi.fn(async (): Promise<AttemptStateResponse> => ({
      attemptId: "att-state",
      state,
      abortReason: state === "ABORTED" ? "GENERATION_FAILED" : undefined,
      examName: "Đề khôi phục",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [],
    }));

    const deps = makeBaseDeps({ loadAttemptStateFn });
    renderWithProviders(<AttemptPlayer attemptId="att-state" userId="user-1" deps={deps} />);

    expect(await screen.findByRole("heading", { name: expectedHeading })).toBeInTheDocument();
  });

  it("phục hồi đúng phần AWAITING_CHOICE, GENERATING, GENERATION_FAILED khi F5 (AC-28)", async () => {
    const awaitingState: AttemptStateResponse = {
      attemptId: "att-c",
      state: "IN_PROGRESS",
      examName: "Đề có phần 3",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        { ord: 1, partId: "p1", state: "CLOSED", items: [] },
        { ord: 3, partId: "p3", state: "AWAITING_CHOICE", items: [] },
      ],
    };

    const view = renderWithProviders(
      <AttemptPlayer
        attemptId="att-c"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => awaitingState) })}
      />,
    );
    expect(await screen.findByText("Chọn phần thi thứ ba")).toBeInTheDocument();
    view.unmount();

    const genState: AttemptStateResponse = {
      ...awaitingState,
      parts: [{ ord: 3, partId: "p3", state: "GENERATING", items: [] }],
    };
    const genView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-g"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => genState) })}
      />,
    );
    expect(await screen.findByText("Đang chuẩn bị bộ câu hỏi cho phần thi")).toBeInTheDocument();
    genView.unmount();

    const failState: AttemptStateResponse = {
      ...awaitingState,
      parts: [{ ord: 3, partId: "p3", state: "GENERATION_FAILED", items: [] }],
    };
    renderWithProviders(
      <AttemptPlayer
        attemptId="att-f"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => failState) })}
      />,
    );
    expect(await screen.findByText("Chưa chuẩn bị được phần thi")).toBeInTheDocument();
  });

  it("phím tắt 1-4 chọn SINGLE_CHOICE, ArrowRight/n & ArrowLeft/p đổi câu, f gắn cờ và bỏ qua khi focus ở ô nhập (AC-29)", async () => {
    const user = userEvent.setup();
    const saveAnswersFn = vi.fn(async () => ({
      results: [{ itemId: "q1", seq: 1, status: "SAVED" as const }],
      serverNow: "2026-11-21T10:00:01Z",
    }));

    const stateOpen: AttemptStateResponse = {
      attemptId: "att-kbd",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      examName: "Đề phím tắt",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1",
          state: "OPEN",
          items: [
            makeOpenMcqItem("q1", 1, "Câu trắc nghiệm số 1"),
            {
              itemId: "q2",
              displayNo: 2,
              unitCount: 1,
              content: "Câu trả lời ngắn số 2",
              questionType: "SHORT_ANSWER",
              answerSeq: 0,
              flagged: false,
              questionBody: {
                type: "SHORT_ANSWER",
              },
            },
          ],
        },
      ],
    };

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-kbd"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => stateOpen),
          saveAnswersFn,
        })}
      />,
    );

    expect(await screen.findByText("Câu trắc nghiệm số 1")).toBeInTheDocument();

    // Wait for claimEditSession to finish before triggering 0ms save via shortcut
    await waitFor(() => {
      expect(
        screen.getByText("Phím tắt: 1–4 chọn phương án · ← → chuyển câu · F đánh dấu xem lại"),
      ).toBeInTheDocument();
    });

    // Press "2" to pick option 2 on SINGLE_CHOICE
    await user.keyboard("2");
    await waitFor(() => {
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-kbd",
        "sess-1",
        expect.objectContaining({
          changes: [
            { itemId: "q1", seq: 1, answer: { type: "SINGLE_CHOICE", optionId: "q1-b" } },
          ],
        }),
      );
    });

    // Press "f" to toggle flag
    await user.keyboard("f");
    expect(screen.getByRole("button", { name: /^1,/ })).toHaveAttribute("data-flagged", "true");

    // Press "n" / ArrowRight to go to Q2 (SHORT_ANSWER input)
    await user.keyboard("n");
    expect(await screen.findByText("Câu trả lời ngắn số 2")).toBeInTheDocument();

    // Focus the textbox and type "1pnf" — MUST NOT change question or toggle flag
    const textInput = screen.getByRole("textbox");
    await user.click(textInput);
    await user.keyboard("1pnf");
    expect(textInput).toHaveValue("1pnf");
    expect(screen.getByText("Câu trả lời ngắn số 2")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /^2,/ })).toHaveAttribute("data-flagged", "false");

    // Blur back to document body and press ArrowLeft -> moves back to Q1
    textInput.blur();
    await user.keyboard("{ArrowLeft}");
    expect(await screen.findByText("Câu trắc nghiệm số 1")).toBeInTheDocument();
  });

  it("render không truyền deps không gây vòng lặp bootstrap (FE-R1-1) và không lặp tiêu đề Câu N (FE-R1-16)", async () => {
    const user = userEvent.setup();
    const stateOpen: AttemptStateResponse = {
      attemptId: "att-no-deps",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề kiểm tra ổn định",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-stable", 1, "Câu hỏi no-deps")],
        },
      ],
    };

    const loadStateSpy = vi.spyOn(attemptApi, "loadAttemptState").mockResolvedValue(stateOpen);
    const claimSpy = vi.spyOn(attemptApi, "claimEditSession").mockResolvedValue({
      conflict: false,
      sessionId: "sess-stable",
      serverNow: "2026-11-21T10:00:00Z",
    });
    const saveSpy = vi.spyOn(attemptApi, "saveAnswers").mockResolvedValue({
      results: [{ itemId: "q-stable", seq: 1, status: "SAVED" }],
      serverNow: "2026-11-21T10:00:01Z",
    });
    vi.spyOn(attemptApi, "sendHeartbeat").mockResolvedValue({
      serverNow: "2026-11-21T10:00:30Z",
      state: "IN_PROGRESS",
    });
    vi.spyOn(attemptDraft, "loadAttemptDrafts").mockResolvedValue([]);
    vi.spyOn(attemptDraft, "loadAttemptMeta").mockResolvedValue(null);
    vi.spyOn(attemptDraft, "saveItemDraft").mockResolvedValue(undefined);
    vi.spyOn(attemptDraft, "deleteItemDraft").mockResolvedValue(undefined);
    vi.spyOn(attemptDraft, "saveAttemptMeta").mockResolvedValue(undefined);

    renderWithProviders(<AttemptPlayer attemptId="att-no-deps" userId="user-1" />);

    expect(await screen.findByText("Câu hỏi no-deps")).toBeInTheDocument();
    // Single Câu 1 heading from QuestionFrame (no duplicate <p>Câu 1</p>)
    expect(screen.getAllByText("Câu 1")).toHaveLength(1);

    await user.click(screen.getByText("Lựa chọn 1"));
    await waitFor(() => expect(saveSpy).toHaveBeenCalledTimes(1));
    await new Promise((r) => setTimeout(r, 180));

    expect(loadStateSpy).toHaveBeenCalledTimes(1);
    expect(claimSpy).toHaveBeenCalledTimes(1);
  });

  it("BroadcastChannel tab lock sau timeout vẫn gọi claimEditSession và gửi sessionId khi lưu (FE-R1-2)", async () => {
    const user = userEvent.setup();
    const bus = createInMemoryTabLockBus();

    const stateOpen: AttemptStateResponse = {
      attemptId: "att-bc",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      examName: "Đề BroadcastChannel",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-bc", 1, "Câu hỏi tab lock")],
        },
      ],
    };

    const claimEditSessionFn = vi.fn(async () => ({
      conflict: false as const,
      sessionId: "sess-bc-1",
      serverNow: "2026-11-21T10:00:00Z",
    }));
    const saveAnswersFn = vi.fn(async () => ({
      results: [{ itemId: "q-bc", seq: 1, status: "SAVED" as const }],
      serverNow: "2026-11-21T10:00:01Z",
    }));

    const deps = makeBaseDeps({
      loadAttemptStateFn: vi.fn(async () => stateOpen),
      claimEditSessionFn,
      saveAnswersFn,
      createTabLockChannelFn: bus,
    });

    renderWithProviders(<AttemptPlayer attemptId="att-bc" userId="user-1" deps={deps} />);
    expect(await screen.findByText("Câu hỏi tab lock")).toBeInTheDocument();

    await waitFor(() => expect(claimEditSessionFn).toHaveBeenCalledTimes(1), { timeout: 2000 });

    await user.click(screen.getByText("Lựa chọn 1"));
    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-bc",
        "sess-bc-1",
        expect.objectContaining({
          changes: [{ itemId: "q-bc", seq: 1, answer: { type: "SINGLE_CHOICE", optionId: "q-bc-a" } }],
        }),
      ),
    );
  });

  it("tự đồng bộ bản nháp IndexedDB ngay khi claim session xong (FE-R1-7)", async () => {
    const stateOpen: AttemptStateResponse = {
      attemptId: "att-hydrate",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      examName: "Đề khôi phục nháp",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-hyd", 1, "Câu nháp IndexedDB")],
        },
      ],
    };

    const saveAnswersFn = vi.fn(async () => ({
      results: [{ itemId: "q-hyd", seq: 2, status: "SAVED" as const }],
      serverNow: "2026-11-21T10:00:02Z",
    }));

    const deps = makeBaseDeps({
      loadAttemptStateFn: vi.fn(async () => stateOpen),
      saveAnswersFn,
      loadDraftsFn: vi.fn(async () => [
        {
          id: "user-1:att-hydrate:q-hyd",
          userId: "user-1",
          attemptId: "att-hydrate",
          itemId: "q-hyd",
          seq: 2,
          syncedSeq: 0,
          answer: { type: "SINGLE_CHOICE" as const, optionId: "q-hyd-c" },
          flagged: false,
          dirtyAnswer: true,
          dirtyFlag: false,
          updatedAt: Date.now(),
        },
      ]),
    });

    renderWithProviders(<AttemptPlayer attemptId="att-hydrate" userId="user-1" deps={deps} />);
    expect(await screen.findByText("Câu nháp IndexedDB")).toBeInTheDocument();

    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-hydrate",
        "sess-1",
        expect.objectContaining({
          changes: [{ itemId: "q-hyd", seq: 2, answer: { type: "SINGLE_CHOICE", optionId: "q-hyd-c" } }],
        }),
      ),
    );
    expect(await screen.findByText("Đã lưu")).toBeInTheDocument();
  });

  it("chuyển câu và đổi phần FREE gửi ngay câu đang debounce kèm vị trí mới, và dọn timer trước finish/submit (FE-R1-8)", async () => {
    const user = userEvent.setup();
    const stateFree: AttemptStateResponse = {
      attemptId: "att-nav",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề điều hướng tự do",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p-1",
          partName: "Phần 1",
          state: "OPEN",
          items: [
            {
              itemId: "sa-1",
              displayNo: 1,
              unitCount: 1,
              content: "Điền số câu 1",
              questionType: "SHORT_ANSWER",
              answerSeq: 0,
              flagged: false,
              questionBody: { type: "SHORT_ANSWER" },
            },
            {
              itemId: "sa-2",
              displayNo: 2,
              unitCount: 1,
              content: "Điền số câu 2",
              questionType: "SHORT_ANSWER",
              answerSeq: 0,
              flagged: false,
              questionBody: { type: "SHORT_ANSWER" },
            },
          ],
        },
        {
          ord: 2,
          partId: "p-2",
          partName: "Phần 2",
          state: "OPEN",
          items: [
            {
              itemId: "sa-3",
              displayNo: 3,
              unitCount: 1,
              content: "Điền số câu 3",
              questionType: "SHORT_ANSWER",
              answerSeq: 0,
              flagged: false,
              questionBody: { type: "SHORT_ANSWER" },
            },
          ],
        },
      ],
    };

    const saveAnswersFn = vi.fn(async (_a: string, _s: string, body: attemptApi.SaveAnswersRequest) => ({
      results: (body.changes ?? []).map((c) => ({
        itemId: c.itemId,
        seq: c.seq,
        status: "SAVED" as const,
      })),
      serverNow: "2026-11-21T10:00:05Z",
    }));

    const submitAttemptFn = vi.fn(async () => ({
      attemptId: "att-nav",
      state: "GRADING" as const,
      endReason: "SUBMITTED" as const,
      parts: [],
      results: [{ itemId: "sa-3", seq: 1, status: "SAVED" as const }],
      serverNow: "2026-11-21T10:01:00Z",
    }));

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(stateFree)
      .mockResolvedValue({ ...stateFree, state: "GRADING" });

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-nav"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn, saveAnswersFn, submitAttemptFn })}
      />,
    );

    expect(await screen.findByText("Điền số câu 1")).toBeInTheDocument();
    expect(screen.getByText("Điền số câu 2")).toBeInTheDocument();
    expect(screen.getByText("Điền số câu 3")).toBeInTheDocument();
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getAllByRole("textbox")[0]).toBeEnabled());

    const allInputs = screen.getAllByRole("textbox");
    expect(allInputs).toHaveLength(3);
    const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });

    // Type in SHORT_ANSWER Q1 (800ms debounce) then immediately click Q2 in QuestionNav -> flushes immediately with position!
    await user.type(allInputs[0]!, "42");
    await user.click(within(navAside).getByRole("button", { name: /^2,/ }));

    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-nav",
        "sess-1",
        expect.objectContaining({
          changes: [{ itemId: "sa-1", seq: 2, answer: { type: "SHORT_ANSWER", text: "42" } }],
          position: { partId: "p-1", itemId: "sa-2" },
        }),
      ),
    );

    // Type in Q2 then immediately click Q3 (Phần 2) in QuestionNav -> flushes Q2 AND persists Phần 2 position + scrolls to Q3!
    await user.type(allInputs[1]!, "99");
    const scrolled: string[] = [];
    const scrollSpy = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (this: Element) {
      scrolled.push(this.getAttribute("aria-labelledby") ?? this.id);
    });
    await user.click(within(navAside).getByRole("button", { name: /^3,/ }));
    await waitFor(() => expect(scrolled).toContain("sa-3-title"));
    scrollSpy.mockRestore();

    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-nav",
        "sess-1",
        expect.objectContaining({
          changes: [{ itemId: "sa-2", seq: 2, answer: { type: "SHORT_ANSWER", text: "99" } }],
          position: { partId: "p-2", itemId: "sa-3" },
        }),
      ),
    );

    // Type in Q3 and submit immediately (before 800ms debounce) -> timer cancelled, no extra PUT after submit
    const callsBeforeQ3Submit = saveAnswersFn.mock.calls.length;
    await user.type(allInputs[2]!, "7");
    await user.click(screen.getByRole("button", { name: "Nộp bài" }));
    await user.click(screen.getByRole("dialog").querySelectorAll("button")[1]!);

    await waitFor(() => expect(submitAttemptFn).toHaveBeenCalledTimes(1));
    await new Promise((r) => setTimeout(r, 900));
    expect(saveAnswersFn.mock.calls.length).toBe(callsBeforeQ3Submit);
  });

  it("các liên kết thoát trỏ về /home (FE-R1-5) và phím tắt 1-4 dùng optionOrder (FE-R1-18) và TakeoverDialog định dạng lastSeenAt (FE-R1-16)", async () => {
    const user = userEvent.setup();
    const navigateFn = vi.fn();

    // 1. Not found -> href="/home"
    const notFoundView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-404"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => {
            throw new ApiStatusError(404, "Not found", { code: "ATTEMPT_NOT_FOUND" });
          }),
        })}
      />,
    );
    expect(await screen.findByRole("link", { name: "Về Bài thi của tôi" })).toHaveAttribute("href", "/home");
    notFoundView.unmount();

    // 2. Closed -> href="/home"
    const closedView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-closed"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => ({
            attemptId: "att-closed",
            state: "SCORED" as const,
            serverNow: "2026-11-21T10:00:00Z",
            parts: [],
          })),
        })}
      />,
    );
    expect(await screen.findByRole("link", { name: "Về Bài thi của tôi" })).toHaveAttribute("href", "/home");
    closedView.unmount();

    // 3. Takeover conflict -> formatted lastSeenAt + Cancel navigates to /home
    const takeoverState: AttemptStateResponse = {
      attemptId: "att-take",
      state: "IN_PROGRESS",
      examName: "Đề tiếp quản",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [{ ord: 1, partId: "p1", state: "OPEN", items: [makeOpenMcqItem("qt", 1, "Câu tiếp quản")] }],
    };
    const takeoverView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-take"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => takeoverState),
          claimEditSessionFn: vi.fn(async () => ({
            conflict: true as const,
            code: "ATTEMPT_OPEN_ELSEWHERE",
            message: "Open elsewhere",
            lastSeenAt: "2026-11-21T09:59:00Z",
          })),
          navigateFn,
        })}
      />,
    );
    expect(await screen.findByText("Bài thi đang mở ở một phiên khác")).toBeInTheDocument();
    expect(screen.queryByText("2026-11-21T09:59:00Z")).not.toBeInTheDocument();
    const lastSeenTime = document.querySelector('time[datetime="2026-11-21T09:59:00Z"]');
    expect(lastSeenTime).toBeInTheDocument();
    expect(lastSeenTime).toHaveTextContent(/16:59.*21\/11\/2026|21\/11\/2026.*16:59/);
    await user.click(screen.getByRole("button", { name: "Hủy" }));
    expect(navigateFn).toHaveBeenCalledWith("/home");
    takeoverView.unmount();

    // 4. Keyboard 1-4 respects optionOrder (FE-R1-18)
    const reorderedState: AttemptStateResponse = {
      attemptId: "att-ord",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      examName: "Đề đảo phương án",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          state: "OPEN",
          items: [
            {
              ...makeOpenMcqItem("q-ord", 1, "Câu đảo thứ tự"),
              optionOrder: ["q-ord-d", "q-ord-c", "q-ord-b", "q-ord-a"],
            },
          ],
        },
      ],
    };
    const saveAnswersFn = vi.fn(async () => ({
      results: [{ itemId: "q-ord", seq: 1, status: "SAVED" as const }],
      serverNow: "2026-11-21T10:00:01Z",
    }));
    renderWithProviders(
      <AttemptPlayer
        attemptId="att-ord"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => reorderedState), saveAnswersFn })}
      />,
    );
    expect(await screen.findByText("Câu đảo thứ tự")).toBeInTheDocument();
    await waitFor(() =>
      expect(
        screen.getByText("Phím tắt: 1–4 chọn phương án · ← → chuyển câu · F đánh dấu xem lại"),
      ).toBeInTheDocument(),
    );
    await user.keyboard("1");
    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-ord",
        "sess-1",
        expect.objectContaining({
          changes: [{ itemId: "q-ord", seq: 1, answer: { type: "SINGLE_CHOICE", optionId: "q-ord-d" } }],
        }),
      ),
    );
  });

  it("AttemptPlayerPageClient chuyển /login?callbackUrl= khi 401 và hiện màn lỗi khi 500, mid-attempt 401 giữ nguyên nháp IndexedDB (FE-R1-9)", async () => {
    const navigateAuth = vi.fn();
    const refreshSpy = vi.fn(async () => {
      throw new ApiStatusError(401, "Expired");
    });

    // Render AttemptPlayerPageClient with QueryProvider on 500 -> shows error+retry view (no /login redirect)
    const errView = renderWithProviders(
      <AttemptPlayerPageClient
        attemptId="att-500"
        loadSessionFn={async () => {
          throw new ApiStatusError(500, "Server error");
        }}
      />,
    );
    expect(await screen.findByRole("heading", { name: "Không tải được lượt thi" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Về Bài thi của tôi" })).toHaveAttribute("href", "/home");
    errView.unmount();

    // Render AttemptPlayerPageClient with QueryProvider on 401 -> redirects to /login?callbackUrl=...
    const sessionApi = await import("@/features/session/api");
    const refreshModuleSpy = vi.spyOn(sessionApi, "refreshSession").mockImplementation(refreshSpy);
    const qView = renderWithProviders(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={navigateAuth}>
          <AttemptPlayerPageClient
            attemptId="att-401"
            loadSessionFn={async () => {
              throw new ApiStatusError(401, "Unauthorized");
            }}
          />
        </QueryProvider>
      </NextIntlClientProvider>,
    );
    await waitFor(() =>
      expect(navigateAuth).toHaveBeenCalledWith(
        `http://localhost:3000/login?callbackUrl=${encodeURIComponent(window.location.href)}`,
      ),
    );
    refreshModuleSpy.mockRestore();
    qView.unmount();

    // Mid-attempt 401 preserves IDB drafts (clearAttemptDraftsFn NOT called) and redirects with callbackUrl
    const user = userEvent.setup();
    const midState: AttemptStateResponse = {
      attemptId: "att-mid-401",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      examName: "Đề hết phiên giữa chừng",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [{ ord: 1, partId: "p1", state: "OPEN", items: [makeOpenMcqItem("qm", 1, "Câu hết phiên")] }],
    };
    const clearAttemptDraftsFn = vi.fn(async () => undefined);
    const midNavigate = vi.fn();
    renderWithProviders(
      <AttemptPlayer
        attemptId="att-mid-401"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => midState),
          saveAnswersFn: vi.fn(async () => {
            throw new ApiStatusError(401, "Expired");
          }),
          refreshSessionFn: vi.fn(async () => {
            throw new ApiStatusError(401, "Expired");
          }),
          clearAttemptDraftsFn,
          navigateFn: midNavigate,
        })}
      />,
    );
    expect(await screen.findByText("Câu hết phiên")).toBeInTheDocument();
    await user.click(screen.getByText("Lựa chọn 1"));

    await waitFor(() =>
      expect(midNavigate).toHaveBeenCalledWith(
        `http://localhost:3000/login?callbackUrl=${encodeURIComponent(window.location.href)}`,
      ),
    );
    expect(clearAttemptDraftsFn).not.toHaveBeenCalled();
  });

  it("ABORTED trên /attempts/[id] chỉ render 1 <main>, nút Thử lại khởi tạo lượt mới (FE-R1-12), và hiển thị đúng heading theo endReason / AWAITING_CHOICE hết hạn (FE-R1-11, FE-R1-13, FE-R1-14)", async () => {
    const user = userEvent.setup();
    const navigateFn = vi.fn();
    const startAttemptFn = vi.fn<NonNullable<AttemptPlayerDeps["startAttemptFn"]>>(async () => ({
      attemptId: "att-restarted",
      state: "STARTING" as const,
      resumed: false,
      retryable: false,
    }));

    const abortedView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-aborted"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => ({
            attemptId: "att-aborted",
            state: "ABORTED" as const,
            abortReason: "GENERATION_FAILED" as const,
            examName: "Đề bị hủy",
            serverNow: "2026-11-21T10:00:00Z",
            parts: [],
          })),
          loadAttemptStartContextFn: vi.fn(async () => ({
            entitlementId: "ent-aborted",
          })),
          startAttemptFn,
          navigateFn,
        })}
      />,
    );

    expect(await screen.findByRole("heading", { name: "Chưa chuẩn bị được đề" })).toBeInTheDocument();
    expect(document.querySelectorAll("main")).toHaveLength(1);
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(startAttemptFn).toHaveBeenCalledTimes(1));
    expect(startAttemptFn.mock.calls[0]?.[0]).toEqual({
      entitlementId: "ent-aborted",
    });
    expect(navigateFn).toHaveBeenCalledWith("/attempts/att-restarted");
    abortedView.unmount();

    // FE-R1-11 + FE-R1-13: CHOICE_WINDOW_CLOSED reloads state -> headingChoiceTimeout
    const choiceState: AttemptStateResponse = {
      attemptId: "att-choice-err",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề chọn phần 3",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        { ord: 1, partId: "p1", state: "CLOSED", items: [] },
        {
          ord: 3,
          partId: "p3",
          state: "AWAITING_CHOICE",
          choiceDeadlineAt: "2026-11-21T10:15:00Z",
          items: [],
        },
      ],
    };
    const closedChoiceState: AttemptStateResponse = {
      attemptId: "att-choice-err",
      state: "GRADING",
      examName: "Đề chọn phần 3",
      serverNow: "2026-11-21T10:16:00Z",
      parts: [
        { ord: 1, partId: "p1", state: "CLOSED", items: [] },
        {
          ord: 3,
          partId: "p3",
          state: "SKIPPED",
          choiceDeadlineAt: "2026-11-21T10:15:00Z",
          closedAt: "2026-11-21T10:15:00Z",
          items: [],
        },
      ],
    };
    const loadChoiceStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(choiceState)
      .mockResolvedValueOnce(closedChoiceState);
    const confirmPartChoiceFn = vi
      .fn()
      .mockRejectedValueOnce(new attemptApi.AttemptApiError(429, "Busy", { retryAfterSeconds: 7 }))
      .mockRejectedValueOnce(new ApiStatusError(409, "Closed", { code: "CHOICE_WINDOW_CLOSED" }));

    const choiceView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-choice-err"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: loadChoiceStateFn,
          confirmPartChoiceFn,
        })}
      />,
    );
    expect(await screen.findByText("Chọn phần thi thứ ba")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Xác nhận chọn phần 3" }));
    expect(await screen.findByText("Đề vẫn đang được chuẩn bị. Trang tự kiểm tra lại.")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Xác nhận chọn phần 3" }));
    expect(await screen.findByRole("heading", { name: "Đã quá thời gian chọn phần 3" })).toBeInTheDocument();
    choiceView.unmount();

    // FE-R1-13 TIME_UP heading + FE-R1-14 header pill & auto-reconcile on online
    const openOnlineState: AttemptStateResponse = {
      attemptId: "att-online",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T10:10:00Z",
      examName: "Đề online reconcile",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [{ ord: 1, partId: "p1", state: "OPEN", items: [makeOpenMcqItem("qo", 1, "Câu đối soát")] }],
    };
    const timeUpClosedState: AttemptStateResponse = {
      attemptId: "att-online",
      state: "GRADING",
      timing: "SHARED",
      deadlineAt: "2026-11-21T10:10:00Z",
      examName: "Đề online reconcile",
      serverNow: "2026-11-21T10:11:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          state: "CLOSED",
          closedAt: "2026-11-21T10:10:00Z",
          items: [],
        },
      ],
    };
    const onlineLoadFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(openOnlineState)
      .mockResolvedValueOnce(timeUpClosedState);

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-online"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: onlineLoadFn,
          submitAttemptFn: vi.fn(async () => {
            throw new Error("Network lost");
          }),
        })}
      />,
    );
    expect(await screen.findByText("Câu đối soát")).toBeInTheDocument();

    // Offline pill includes "Chưa lưu · Mất kết nối"
    act(() => {
      window.dispatchEvent(new Event("offline"));
    });
    await user.click(screen.getByText("Lựa chọn 1"));
    expect(screen.getByText("Chưa lưu · Mất kết nối")).toBeInTheDocument();

    // Unconfirmed submit -> window online auto-reconciles and transitions to Time Up closed heading
    await user.click(screen.getByRole("button", { name: "Nộp bài" }));
    await user.click(screen.getByRole("dialog").querySelectorAll("button")[1]!);
    expect(await screen.findByText("Chưa xác nhận nộp bài")).toBeInTheDocument();

    fireEvent(window, new Event("online"));
    expect(await screen.findByRole("heading", { name: "Đã hết giờ làm bài" })).toBeInTheDocument();
  });

  it("AWAITING_CHOICE khi choiceDeadlineAt về 0 tự động gọi reloadServerState (FE-R1-13)", async () => {
    vi.useFakeTimers();
    const awaitingExpiredState: AttemptStateResponse = {
      attemptId: "att-choice-exp",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề hết hạn chọn",
      serverNow: "2026-11-21T10:15:00Z",
      parts: [
        { ord: 1, partId: "p1", state: "CLOSED", items: [] },
        {
          ord: 3,
          partId: "p3",
          state: "AWAITING_CHOICE",
          choiceDeadlineAt: "2026-11-21T10:15:00Z",
          items: [],
        },
      ],
    };
    const closedAfterExpiry: AttemptStateResponse = {
      attemptId: "att-choice-exp",
      state: "GRADING",
      examName: "Đề hết hạn chọn",
      serverNow: "2026-11-21T10:15:01Z",
      parts: [
        { ord: 1, partId: "p1", state: "CLOSED", items: [] },
        {
          ord: 3,
          partId: "p3",
          state: "SKIPPED",
          choiceDeadlineAt: "2026-11-21T10:15:00Z",
          closedAt: "2026-11-21T10:15:00Z",
          items: [],
        },
      ],
    };

    const loadFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(awaitingExpiredState)
      .mockResolvedValueOnce(closedAfterExpiry);

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-choice-exp"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: loadFn,
          claimEditSessionFn: vi.fn(async () => ({
            conflict: false as const,
            sessionId: "sess-1",
            serverNow: "2026-11-21T10:15:00Z",
          })),
        })}
      />,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });
    expect(screen.getByText("Chọn phần thi thứ ba")).toBeInTheDocument();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(600);
    });

    expect(loadFn).toHaveBeenCalledTimes(2);
    expect(screen.getByRole("heading", { name: "Đã quá thời gian chọn phần 3" })).toBeInTheDocument();
  });

  it("401 trên claimEditSession và submitAttempt khi refreshSession thành công sẽ hồi phục sessionId và mở khóa hộp thoại Nộp bài (FE-R2-1)", async () => {
    const user = userEvent.setup();
    const openState: AttemptStateResponse = {
      attemptId: "att-401-recover",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề làm mới phiên ngầm",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-rec", 1, "Câu hồi phục phiên")],
        },
      ],
    };
    const closedState: AttemptStateResponse = {
      ...openState,
      state: "GRADING",
      parts: [{ ord: 1, partId: "p1", partName: "Phần 1", state: "CLOSED", items: [] }],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(openState)
      .mockResolvedValueOnce(closedState);

    const claimEditSessionFn = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(401, "Access token expired"))
      .mockResolvedValueOnce({
        conflict: false as const,
        sessionId: "sess-recovered",
        serverNow: "2026-11-21T10:00:05Z",
      });

    const submitAttemptFn = vi
      .fn<NonNullable<AttemptPlayerDeps["submitAttemptFn"]>>()
      .mockRejectedValueOnce(new ApiStatusError(401, "Access token expired"))
      .mockResolvedValueOnce({
        attemptId: "att-401-recover",
        state: "GRADING" as const,
        endReason: "SUBMITTED" as const,
        parts: [],
        results: [],
        serverNow: "2026-11-21T10:01:00Z",
      });

    const refreshSessionFn = vi.fn(async () => undefined);
    const navigateFn = vi.fn();

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-401-recover"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn,
          claimEditSessionFn,
          submitAttemptFn,
          refreshSessionFn,
          navigateFn,
        })}
      />,
    );

    expect(await screen.findByText("Câu hồi phục phiên")).toBeInTheDocument();
    await waitFor(() => expect(claimEditSessionFn).toHaveBeenCalledTimes(2));
    expect(refreshSessionFn).toHaveBeenCalledTimes(1);
    expect(navigateFn).not.toHaveBeenCalled();

    // Open Submit dialog and submit -> hits 401 -> refreshSession succeeds -> dialog unlocks (not stuck busy)
    await user.click(screen.getByRole("button", { name: "Nộp bài" }));
    const dialog = screen.getByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Nộp bài" }));

    await waitFor(() => expect(refreshSessionFn).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(within(dialog).getByRole("button", { name: "Quay lại kiểm tra" })).toBeEnabled());
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    expect(navigateFn).not.toHaveBeenCalled();

    // Click Submit again -> uses recovered sessionId "sess-recovered" and closes attempt
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Nộp bài" }));
    await waitFor(() => expect(submitAttemptFn).toHaveBeenCalledTimes(2));
    expect(submitAttemptFn.mock.calls[1]?.[1]).toBe("sess-recovered");
    expect(await screen.findByRole("heading", { name: "Nộp bài thành công" })).toBeInTheDocument();
  });

  it("inferAttemptEndReason PER_PART chỉ xét phần cuối, không gán TIME_UP khi phần trước hết giờ nhưng phần cuối nộp sớm (FE-R2-2)", async () => {
    const perPartEarlySubmitState: AttemptStateResponse = {
      attemptId: "att-per-part-early",
      state: "SCORED",
      timing: "PER_PART",
      examName: "Đề nhiều phần nộp sớm",
      serverNow: "2026-11-21T10:25:00Z",
      parts: [
        {
          ord: 2,
          partId: "p2",
          state: "CLOSED",
          deadlineAt: "2026-11-21T10:30:00Z",
          closedAt: "2026-11-21T10:20:00Z",
          items: [],
        },
        {
          ord: 1,
          partId: "p1",
          state: "CLOSED",
          deadlineAt: "2026-11-21T10:10:00Z",
          closedAt: "2026-11-21T10:10:00Z",
          items: [],
        },
      ],
    };

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-per-part-early"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => perPartEarlySubmitState) })}
      />,
    );

    expect(await screen.findByRole("heading", { name: "Nộp bài thành công" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Đã hết giờ làm bài" })).not.toBeInTheDocument();
  });

  it("409 CHOICE_LOCKED tự động gọi loadAttemptStateFn để đồng bộ trạng thái phần mới (FE-R2-3)", async () => {
    const user = userEvent.setup();
    const awaitingState: AttemptStateResponse = {
      attemptId: "att-choice-locked",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề khóa lựa chọn",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        { ord: 1, partId: "p1", state: "CLOSED", items: [] },
        {
          ord: 3,
          partId: "p3",
          state: "AWAITING_CHOICE",
          choiceDeadlineAt: "2026-11-21T10:15:00Z",
          items: [],
        },
      ],
    };
    const generatingState: AttemptStateResponse = {
      ...awaitingState,
      parts: [
        { ord: 1, partId: "p1", state: "CLOSED", items: [] },
        { ord: 3, partId: "p3", state: "GENERATING", items: [] },
      ],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(awaitingState)
      .mockResolvedValueOnce(generatingState);
    const confirmPartChoiceFn = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(409, "Choice locked", { code: "CHOICE_LOCKED" }));

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-choice-locked"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn, confirmPartChoiceFn })}
      />,
    );

    expect(await screen.findByText("Chọn phần thi thứ ba")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Xác nhận chọn phần 3" }));

    await waitFor(() => expect(loadAttemptStateFn).toHaveBeenCalledTimes(2));
    expect(await screen.findByText("Đang chuẩn bị bộ câu hỏi cho phần thi")).toBeInTheDocument();
  });

  it("đối soát trả về IN_PROGRESS lập tức xả nháp đang chờ debounce (FE-R2-4)", async () => {
    const user = userEvent.setup();
    const openState: AttemptStateResponse = {
      attemptId: "att-reconcile-flush",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề đối soát xả nháp",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          state: "OPEN",
          items: [
            {
              itemId: "sa-rec",
              displayNo: 1,
              unitCount: 1,
              content: "Câu tự điền đối soát",
              questionType: "SHORT_ANSWER",
              answerSeq: 0,
              flagged: false,
              questionBody: { type: "SHORT_ANSWER" },
            },
          ],
        },
      ],
    };

    const loadAttemptStateFn = vi.fn(async () => openState);
    const saveAnswersFn = vi.fn(async (_a: string, _s: string, body: attemptApi.SaveAnswersRequest) => ({
      results: (body.changes ?? []).map((c) => ({
        itemId: c.itemId,
        seq: c.seq,
        status: "SAVED" as const,
      })),
      serverNow: "2026-11-21T10:00:05Z",
    }));
    const submitAttemptFn = vi.fn(async () => {
      throw new Error("Transient timeout");
    });

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-reconcile-flush"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn, saveAnswersFn, submitAttemptFn })}
      />,
    );

    expect(await screen.findByText("Câu tự điền đối soát")).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole("textbox")).toBeEnabled());

    // Type within 800ms debounce, then immediately trigger Submit (cancels debounce timer) -> transient error
    await user.type(screen.getByRole("textbox"), "123");
    expect(saveAnswersFn).not.toHaveBeenCalled();

    await user.click(screen.getByRole("button", { name: "Nộp bài" }));
    await user.click(screen.getByRole("dialog").querySelectorAll("button")[1]!);
    expect(await screen.findByRole("heading", { name: "Chưa xác nhận nộp bài" })).toBeInTheDocument();
    expect(saveAnswersFn).not.toHaveBeenCalled();

    // Reconcile returns IN_PROGRESS -> flushes pending debounced answer immediately!
    await user.click(screen.getByRole("button", { name: "Kiểm tra trạng thái lượt" }));
    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-reconcile-flush",
        "sess-1",
        expect.objectContaining({
          changes: [{ itemId: "sa-rec", seq: 3, answer: { type: "SHORT_ANSWER", text: "123" } }],
        }),
      ),
    );
    expect(await screen.findByText("Đã lưu")).toBeInTheDocument();
  });

  it("401 trên finishPartFn và reconcile giữ hộp thoại mở khóa sau khi refreshSession thành công (FE-R2-1)", async () => {
    const user = userEvent.setup();
    const seqState: AttemptStateResponse = {
      attemptId: "att-401-finish",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề hoàn thành phần 401",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-f1", 1, "Câu phần 1")],
        },
        {
          ord: 2,
          partId: "p2",
          partName: "Phần 2",
          state: "PENDING",
          items: [],
        },
      ],
    };
    const part2OpenState: AttemptStateResponse = {
      ...seqState,
      parts: [
        { ord: 1, partId: "p1", partName: "Phần 1", state: "CLOSED", items: [] },
        { ord: 2, partId: "p2", partName: "Phần 2", state: "OPEN", items: [makeOpenMcqItem("q-f2", 2, "Câu phần 2")] },
      ],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(seqState)
      .mockRejectedValueOnce(new ApiStatusError(401, "Expired during reconcile"))
      .mockResolvedValueOnce(part2OpenState);
    const finishPartFn = vi
      .fn<NonNullable<AttemptPlayerDeps["finishPartFn"]>>()
      .mockRejectedValueOnce(new ApiStatusError(401, "Expired during finish"))
      .mockRejectedValueOnce(new Error("Transient network loss"))
      .mockResolvedValueOnce({
        attemptId: "att-401-finish",
        attemptState: "IN_PROGRESS",
        closedPart: { ord: 1, partCode: "P1", partId: "p1", partName: "Phần 1", state: "CLOSED" },
        results: [],
        serverNow: "2026-11-21T10:02:00Z",
      });
    const refreshSessionFn = vi.fn(async () => undefined);

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-401-finish"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn, finishPartFn, refreshSessionFn })}
      />,
    );

    expect(await screen.findByText("Câu phần 1")).toBeInTheDocument();

    // 1. 401 on finishPart -> refresh succeeds -> Finish dialog unlocks to clickable/cancelable ("idle")
    await user.click(screen.getByRole("button", { name: "Hoàn thành phần" }));
    const dialog = screen.getByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Hoàn thành phần" }));

    await waitFor(() => expect(refreshSessionFn).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(within(dialog).getByRole("button", { name: "Quay lại làm tiếp" })).toBeEnabled());
    expect(within(dialog).getByRole("button", { name: "Hoàn thành phần" })).toBeEnabled();

    // 2. Retry hits transient network error -> enters unconfirmed; reconcile hits 401 -> unlocks back to unconfirmed
    await user.click(within(dialog).getByRole("button", { name: "Hoàn thành phần" }));
    expect(await within(dialog).findByRole("button", { name: "Kiểm tra trạng thái lượt" })).toBeEnabled();

    await user.click(within(dialog).getByRole("button", { name: "Kiểm tra trạng thái lượt" }));
    await waitFor(() => expect(refreshSessionFn).toHaveBeenCalledTimes(2));
    await waitFor(() =>
      expect(within(dialog).getByRole("button", { name: "Kiểm tra trạng thái lượt" })).toBeEnabled(),
    );
    expect(within(dialog).getByRole("button", { name: "Quay lại làm tiếp" })).toBeEnabled();

    // 3. Reconcile succeeds and advances to Part 2
    await user.click(within(dialog).getByRole("button", { name: "Kiểm tra trạng thái lượt" }));
    expect(await screen.findByText("Câu phần 2")).toBeInTheDocument();
  });

  it("401 trên handleReconcileSubmit mở khóa hộp thoại Nộp bài về unconfirmed sau khi refreshSession thành công (FE-R3-2)", async () => {
    const user = userEvent.setup();
    const openState: AttemptStateResponse = {
      attemptId: "att-401-reconcile-submit",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề đối soát nộp bài 401",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-rs1", 1, "Câu đối soát nộp bài")],
        },
      ],
    };
    const closedState: AttemptStateResponse = {
      ...openState,
      state: "GRADING",
      parts: [{ ord: 1, partId: "p1", partName: "Phần 1", state: "CLOSED", items: [] }],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(openState)
      .mockRejectedValueOnce(new ApiStatusError(401, "Expired during submit reconcile"))
      .mockResolvedValueOnce(closedState);

    const submitAttemptFn = vi
      .fn<NonNullable<AttemptPlayerDeps["submitAttemptFn"]>>()
      .mockRejectedValueOnce(new Error("Transient network loss"));
    const refreshSessionFn = vi.fn(async () => undefined);
    const clearAttemptDraftsFn = vi.fn(async () => undefined);

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-401-reconcile-submit"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn,
          submitAttemptFn,
          refreshSessionFn,
          clearAttemptDraftsFn,
        })}
      />,
    );

    expect(await screen.findByText("Câu đối soát nộp bài")).toBeInTheDocument();

    // 1. Submit hits transient error -> enters unconfirmed state
    await user.click(screen.getByRole("button", { name: "Nộp bài" }));
    const dialog = screen.getByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Nộp bài" }));

    expect(await within(dialog).findByRole("heading", { name: "Chưa xác nhận nộp bài" })).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Kiểm tra trạng thái lượt" })).toBeEnabled();

    // 2. Reconcile hits 401 -> refreshSession succeeds -> dialog returns to "unconfirmed" (unlocked, NOT stuck reconciling)
    await user.click(within(dialog).getByRole("button", { name: "Kiểm tra trạng thái lượt" }));
    await waitFor(() => expect(refreshSessionFn).toHaveBeenCalledTimes(1));
    await waitFor(() =>
      expect(within(dialog).getByRole("button", { name: "Kiểm tra trạng thái lượt" })).toBeEnabled(),
    );
    expect(within(dialog).getByRole("heading", { name: "Chưa xác nhận nộp bài" })).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Quay lại kiểm tra" })).toBeEnabled();

    // 3. Reconcile retry succeeds -> transitions to closed attempt view
    await user.click(within(dialog).getByRole("button", { name: "Kiểm tra trạng thái lượt" }));
    expect(await screen.findByRole("heading", { name: "Nộp bài thành công" })).toBeInTheDocument();
    expect(clearAttemptDraftsFn).toHaveBeenCalledWith("user-1", "att-401-reconcile-submit");
  });

  it("gắn aria-disabled trên fieldset khi tab chỉ xem (VIS-R3-1) và đặt QuestionNav controls trong cột trái cùng header mobile (VIS-R3-3)", async () => {
    const bus = createInMemoryTabLockBus();
    const stateOpen: AttemptStateResponse = {
      attemptId: "att-vis-r3",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề luyện tập HSA FULL số 01",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-v1", 1, "Câu kiểm tra bố cục")],
        },
      ],
    };

    // Claim ownership on tab 1 first
    const tab1 = renderWithProviders(
      <AttemptPlayer
        attemptId="att-vis-r3"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => stateOpen),
          createTabLockChannelFn: bus,
        })}
      />,
    );
    expect(await screen.findByText("Câu kiểm tra bố cục")).toBeInTheDocument();
    await waitFor(() => {
      const fs1 = document.querySelector("fieldset[data-attempt-question-fieldset]");
      expect(fs1).not.toHaveAttribute("disabled");
      expect(fs1).not.toHaveAttribute("aria-disabled");
    });

    // Check header mobile layout classes & QuestionNav placement in tab 1
    const heading = screen.getByRole("heading", { name: "Đề luyện tập HSA FULL số 01" });
    expect(heading.parentElement).toHaveClass("w-full", "min-w-0", "sm:w-auto", "sm:flex-1");
    // UNI-2826: thanh "đã trả lời · danh sách câu" (dưới lg) nằm trong đầu trang dính, luôn thấy khi cuộn.
    const controls = screen.getByRole("region", { name: "Điều hướng câu hỏi" });
    const slot = controls.parentElement as HTMLElement;
    expect(slot).toHaveAttribute("data-attempt-question-bar-slot");
    expect(slot).toHaveClass("lg:hidden");
    expect(slot.closest("header")).not.toBeNull();
    const aside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
    const twoCol = aside.parentElement as HTMLElement;
    expect(twoCol).toHaveClass("lg:flex-row");
    expect(twoCol.children).toHaveLength(2);
    expect(twoCol.children[0]).not.toContainElement(controls);
    expect(twoCol.children[1]).toBe(aside);

    // Tab 2 starts as secondary_readonly -> fieldset has both disabled and aria-disabled="true"
    const tab2 = renderWithProviders(
      <AttemptPlayer
        attemptId="att-vis-r3"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => stateOpen),
          createTabLockChannelFn: bus,
        })}
      />,
    );
    await waitFor(() => {
      const fieldsets = document.querySelectorAll("fieldset[data-attempt-question-fieldset]");
      expect(fieldsets).toHaveLength(2);
      expect(fieldsets[1]).toBeDisabled();
      expect(fieldsets[1]).toHaveAttribute("aria-disabled", "true");
    });

    tab2.unmount();
    tab1.unmount();
  });

  it("khóa Nộp bài và Hoàn thành phần khi claimEditSession đang pending (claiming), mở khóa khi active và không chồng hộp thoại khi conflict (VIS-R4-1)", async () => {
    let resolveActiveClaim!: (value: { conflict: false; sessionId: string; serverNow: string }) => void;
    const pendingActiveClaim = new Promise<{ conflict: false; sessionId: string; serverNow: string }>(
      (resolve) => {
        resolveActiveClaim = resolve;
      },
    );

    const singlePartState: AttemptStateResponse = {
      attemptId: "att-vis-r4-active",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề kiểm tra claiming",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-r4-1", 1, "Câu chờ phiên sửa")],
        },
      ],
    };

    const activeView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-vis-r4-active"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => singlePartState),
          claimEditSessionFn: vi.fn(() => pendingActiveClaim),
        })}
      />,
    );

    expect(await screen.findByText("Câu chờ phiên sửa")).toBeInTheDocument();
    const submitBtn = screen.getByRole("button", { name: "Nộp bài" });
    expect(submitBtn).toBeDisabled();

    // Clicking disabled Submit during claiming must not open SubmitConfirmDialog
    fireEvent.click(submitBtn);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

    await act(async () => {
      resolveActiveClaim({
        conflict: false,
        sessionId: "sess-active",
        serverNow: "2026-11-21T10:00:01Z",
      });
    });

    await waitFor(() => expect(submitBtn).toBeEnabled());
    activeView.unmount();

    // Conflict flow: Finish section stays disabled during claiming, and TakeoverDialog opens alone on conflict: true
    let resolveConflictClaim!: (value: {
      conflict: true;
      code: string;
      message: string;
      lastSeenAt?: string;
    }) => void;
    const pendingConflictClaim = new Promise<{
      conflict: true;
      code: string;
      message: string;
      lastSeenAt?: string;
    }>((resolve) => {
      resolveConflictClaim = resolve;
    });

    const seqMultiPartState: AttemptStateResponse = {
      attemptId: "att-vis-r4-conflict",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề kiểm tra xung đột phiên",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-r4-2", 1, "Câu chờ kiểm tra conflict")],
        },
        {
          ord: 2,
          partId: "p2",
          partName: "Phần 2",
          state: "PENDING",
          items: [],
        },
      ],
    };

    const conflictView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-vis-r4-conflict"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => seqMultiPartState),
          claimEditSessionFn: vi.fn(() => pendingConflictClaim),
        })}
      />,
    );

    expect(await screen.findByText("Câu chờ kiểm tra conflict")).toBeInTheDocument();
    const finishBtn = screen.getByRole("button", { name: "Hoàn thành phần" });
    expect(finishBtn).toBeDisabled();

    await act(async () => {
      resolveConflictClaim({
        conflict: true,
        code: "ATTEMPT_OPEN_ELSEWHERE",
        message: "Open elsewhere",
        lastSeenAt: "2026-11-21T09:59:00Z",
      });
    });

    expect(await screen.findByRole("heading", { name: "Bài thi đang mở ở một phiên khác" })).toBeInTheDocument();
    expect(screen.getAllByRole("dialog")).toHaveLength(1);
    expect(screen.queryByRole("heading", { name: "Nộp bài?" })).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Hoàn thành phần?" })).not.toBeInTheDocument();
    expect(finishBtn).toBeDisabled();
    conflictView.unmount();

    // Error status keeps Submit clickable for offline reconciliation (AC-19)
    renderWithProviders(
      <AttemptPlayer
        attemptId="att-vis-r4-err"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => singlePartState),
          claimEditSessionFn: vi.fn(async () => {
            throw new Error("Offline during claim");
          }),
        })}
      />,
    );

    expect(await screen.findByText("Câu chờ phiên sửa")).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole("button", { name: "Nộp bài" })).toBeEnabled());
  });

  it("cuộn mượt tới đúng câu con khi bấm số câu trong câu chùm dài từ cột Danh sách câu hỏi ghim cố định (UNI-2793)", async () => {
    const user = userEvent.setup();
    const scrollSpy = vi.fn();
    const prevScrollIntoView = Element.prototype.scrollIntoView;
    Element.prototype.scrollIntoView = scrollSpy;

    try {
      const setAttemptState: AttemptStateResponse = {
        attemptId: "att-qset-scroll",
        state: "IN_PROGRESS",
        navigationMode: "FREE",
        timing: "SHARED",
        deadlineAt: "2026-11-21T11:00:00Z",
        examName: "SP2E Tiếng Anh 2026",
        serverNow: "2026-11-21T10:00:00Z",
        parts: [
          {
            ord: 1,
            partId: "part-eng",
            partName: "Phần I · Tiếng Anh",
            state: "OPEN",
            items: [
              {
                itemId: "qset-1",
                questionType: "QUESTION_SET",
                content: "Đọc đoạn văn sau và trả lời câu hỏi",
                questionBody: {
                  type: "QUESTION_SET",
                  passage: "<p>Long reading passage</p>",
                },
              },
              {
                ...makeOpenMcqItem("child-1", 1, "Câu con thứ nhất"),
                parentItemId: "qset-1",
              },
              {
                ...makeOpenMcqItem("child-2", 2, "Câu con thứ hai"),
                parentItemId: "qset-1",
              },
              makeOpenMcqItem("standalone-3", 3, "Câu độc lập thứ ba"),
            ],
          },
        ],
      };

      renderWithProviders(
        <AttemptPlayer
          attemptId="att-qset-scroll"
          userId="user-1"
          deps={makeBaseDeps({
            loadAttemptStateFn: vi.fn(async () => setAttemptState),
          })}
        />,
      );

      expect(await screen.findByText("Câu con thứ hai")).toBeInTheDocument();
      expect(screen.getByText("Câu độc lập thứ ba")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Câu trước" })).not.toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Câu sau" })).not.toBeInTheDocument();

      const aside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
      expect(aside).toHaveClass("lg:sticky", "lg:top-[var(--attempt-sticky-top,7rem)]");

      // Clicking child 2 scrolls child-2 section into view and updates aria-current="step"
      scrollSpy.mockClear();
      await user.click(within(aside).getByRole("button", { name: /^2,/ }));
      expect(within(aside).getByRole("button", { name: /^2,/ })).toHaveAttribute("aria-current", "step");
      expect(scrollSpy).toHaveBeenCalledTimes(1);
      const scrolledEl = scrollSpy.mock.instances[0] as HTMLElement;
      expect(scrolledEl.getAttribute("aria-labelledby")).toBe("child-2-title");

      // Clicking standalone question 3 scrolls standalone-3 section into view and updates aria-current="step"
      scrollSpy.mockClear();
      await user.click(within(aside).getByRole("button", { name: /^3,/ }));
      expect(within(aside).getByRole("button", { name: /^3,/ })).toHaveAttribute("aria-current", "step");
      expect(scrollSpy).toHaveBeenCalledTimes(1);
      expect((scrollSpy.mock.instances[0] as HTMLElement).getAttribute("aria-labelledby")).toBe("standalone-3-title");

      // Clicking child 2 again scrolls back to child-2 section
      scrollSpy.mockClear();
      await user.click(within(aside).getByRole("button", { name: /^2,/ }));
      await waitFor(() => expect(scrollSpy).toHaveBeenCalledTimes(1));
      expect((scrollSpy.mock.instances[0] as HTMLElement).getAttribute("aria-labelledby")).toBe("child-2-title");
    } finally {
      Element.prototype.scrollIntoView = prevScrollIntoView;
    }
  });

  it("hỗ trợ thu gọn/mở rộng thanh đầu trang, cập nhật --attempt-sticky-top và giữ đồng hồ + trạng thái lưu + nút Nộp bài (UNI-2813)", async () => {
    const user = userEvent.setup();
    const stateOpen: AttemptStateResponse = {
      attemptId: "att-collapse-hdr",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề HSA đầy đủ 2026",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1 · Tư duy định lượng",
          state: "OPEN",
          deadlineAt: "2026-11-21T11:15:00Z",
          items: [makeOpenMcqItem("q-1", 1, "Câu hỏi kiểm tra thu gọn header")],
        },
      ],
    };

    const { container } = renderWithProviders(
      <AttemptPlayer
        attemptId="att-collapse-hdr"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => stateOpen) })}
      />,
    );

    expect(await screen.findByText("Câu hỏi kiểm tra thu gọn header")).toBeInTheDocument();
    const rootWrapper = container.firstElementChild as HTMLElement;
    expect(rootWrapper.style.getPropertyValue("--attempt-sticky-top")).toBe("5.25rem");

    expect(screen.getByRole("heading", { name: "Đề HSA đầy đủ 2026" })).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "Các phần của bài thi" })).toBeInTheDocument();

    const collapseBtn = screen.getByTestId("attempt-header-collapse");
    expect(collapseBtn).toHaveAttribute("aria-expanded", "true");
    expect(collapseBtn).toHaveAttribute("aria-label", "Thu gọn thanh đầu trang");

    await user.click(collapseBtn);
    expect(collapseBtn).toHaveAttribute("aria-expanded", "false");
    expect(collapseBtn).toHaveAttribute("aria-label", "Mở rộng thanh đầu trang");
    expect(rootWrapper.style.getPropertyValue("--attempt-sticky-top")).toBe("3.75rem");

    expect(screen.queryByRole("heading", { name: "Đề HSA đầy đủ 2026" })).not.toBeInTheDocument();
    expect(screen.queryByRole("navigation", { name: "Các phần của bài thi" })).not.toBeInTheDocument();
    expect(screen.getByTestId("attempt-active-part-chip")).toHaveTextContent("Phần 1 · Tư duy định lượng");
    expect(screen.getByRole("timer")).toBeInTheDocument();
    expect(screen.getByText("Đã lưu")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Nộp bài" })).toBeInTheDocument();

    // UNI-2826: thu gọn chỉ còn một hàng. Dưới sm chip phần ẩn, trạng thái lưu chỉ còn biểu tượng; đồng hồ, nút và nút
    // thu gọn cùng một hàng không xuống dòng.
    expect(screen.getByTestId("attempt-active-part-chip").parentElement).toHaveClass("hidden", "sm:flex");
    expect(screen.getByText("Đã lưu")).toHaveClass("max-sm:sr-only");
    const controlsRow = collapseBtn.closest(".justify-between") as HTMLElement;
    expect(controlsRow).not.toHaveClass("flex-wrap");
    expect(controlsRow).toContainElement(screen.getByRole("timer"));
    expect(controlsRow).toContainElement(screen.getByRole("button", { name: "Nộp bài" }));

    await user.click(collapseBtn);
    expect(collapseBtn).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByRole("heading", { name: "Đề HSA đầy đủ 2026" })).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "Các phần của bài thi" })).toBeInTheDocument();
  });

  it("gom nhóm và hiển thị Header môn học song ngữ cho phần nhiều môn (HSA Phần 3 Khoa học 3 môn) cả trên màn làm bài và QuestionNav (UNI-2813)", async () => {
    const enMessages = (await import("@/messages/en.json")).default;
    const multiSubjectState: AttemptStateResponse = {
      attemptId: "att-hsa-p3-sci",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề HSA tổng hợp",
      serverNow: "2026-11-21T10:00:00Z",
      choices: {
        "3": { optionCode: "SCIENCE", subjectCodes: ["LY", "HOA", "SINH"] },
      } as unknown as AttemptStateResponse["choices"],
      parts: [
        {
          ord: 1,
          partId: "p1",
          partName: "Phần 1",
          state: "CLOSED",
          items: [],
        },
        {
          ord: 2,
          partId: "p2",
          partName: "Phần 2",
          state: "CLOSED",
          items: [],
        },
        {
          ord: 3,
          partId: "p3",
          partCode: "PART_3",
          partName: "Phần 3 · Khoa học",
          state: "OPEN",
          deadlineAt: "2026-11-21T11:00:00Z",
          items: [
            { ...makeOpenMcqItem("ly-101", 101, "Câu Vật lí 101"), componentCode: "LY" },
            { ...makeOpenMcqItem("ly-102", 102, "Câu Vật lí 102"), componentCode: "LY" },
            { ...makeOpenMcqItem("hoa-103", 103, "Câu Hóa học 103"), componentCode: "HOA" },
            { ...makeOpenMcqItem("hoa-104", 104, "Câu Hóa học 104"), componentCode: "HOA" },
            { ...makeOpenMcqItem("sinh-105", 105, "Câu Sinh học 105"), componentCode: "SINH" },
          ],
        },
      ],
    };

    const viView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-hsa-p3-sci"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => multiSubjectState) })}
      />,
    );

    expect(await screen.findByText("Câu Vật lí 101")).toBeInTheDocument();
    expect(screen.getByText("Câu Hóa học 103")).toBeInTheDocument();
    expect(screen.getByText("Câu Sinh học 105")).toBeInTheDocument();

    const subjectGroups = document.querySelectorAll("[data-subject-group]");
    expect(subjectGroups).toHaveLength(3);

    const lyGroup = document.querySelector('[data-subject-group="LY"]') as HTMLElement;
    const hoaGroup = document.querySelector('[data-subject-group="HOA"]') as HTMLElement;
    const sinhGroup = document.querySelector('[data-subject-group="SINH"]') as HTMLElement;

    expect(within(lyGroup).getByRole("heading", { level: 2, name: "Môn Vật lí" })).not.toHaveAttribute(
      "data-exam-content",
    );
    expect(within(lyGroup).getByText("Câu 101–102")).toBeInTheDocument();
    expect(within(lyGroup).getByText("2 câu")).toBeInTheDocument();

    expect(within(hoaGroup).getByRole("heading", { level: 2, name: "Môn Hóa học" })).toBeInTheDocument();
    expect(within(hoaGroup).getByText("Câu 103–104")).toBeInTheDocument();

    expect(within(sinhGroup).getByRole("heading", { level: 2, name: "Môn Sinh học" })).toBeInTheDocument();
    expect(within(sinhGroup).getByText("Câu 105–105")).toBeInTheDocument();
    expect(within(sinhGroup).getByText("1 câu")).toBeInTheDocument();

    const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
    expect(within(navAside).getByRole("group", { name: "Vật lí" })).toBeInTheDocument();
    expect(within(navAside).getByRole("group", { name: "Hóa học" })).toBeInTheDocument();
    expect(within(navAside).getByRole("group", { name: "Sinh học" })).toBeInTheDocument();
    viView.unmount();

    // English locale renders translated subject titles without data-exam-content
    const enView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-hsa-p3-sci"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => multiSubjectState) })}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByText("Câu Vật lí 101")).toBeInTheDocument();
    const enLyGroup = document.querySelector('[data-subject-group="LY"]') as HTMLElement;
    expect(within(enLyGroup).getByRole("heading", { level: 2, name: "Physics" })).not.toHaveAttribute(
      "data-exam-content",
    );
    expect(within(enLyGroup).getByText("Questions 101–102")).toBeInTheDocument();
    expect(within(enLyGroup).getByText("2 questions")).toBeInTheDocument();
    const enNavAside = screen.getByRole("complementary", { name: "Question list" });
    expect(within(enNavAside).getByRole("group", { name: "Physics" })).toBeInTheDocument();
    expect(within(enNavAside).getByRole("group", { name: "Chemistry" })).toBeInTheDocument();
    expect(within(enNavAside).getByRole("group", { name: "Biology" })).toBeInTheDocument();
    enView.unmount();

    // Single-subject part does NOT render redundant subject wrapper
    const singleSubjectState: AttemptStateResponse = {
      ...multiSubjectState,
      choices: undefined,
      parts: [
        {
          ord: 1,
          partId: "p-math",
          partName: "Phần 1 · Toán",
          state: "OPEN",
          items: [
            { ...makeOpenMcqItem("m-1", 1, "Câu Toán 1"), componentCode: "TOAN" },
            { ...makeOpenMcqItem("m-2", 2, "Câu Toán 2"), componentCode: "TOAN" },
          ],
        },
      ],
    };
    renderWithProviders(
      <AttemptPlayer
        attemptId="att-single-subj"
        userId="user-1"
        deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => singleSubjectState) })}
      />,
    );
    expect(await screen.findByText("Câu Toán 1")).toBeInTheDocument();
    expect(document.querySelectorAll("[data-subject-group]")).toHaveLength(0);
  });

  it("đề FREE có phần chọn nhánh: ẩn nút Nộp bài khi đang chọn nhánh, xác nhận xong mở cả hai phần và nhảy về Phần 1 (UNI-3180)", async () => {
    const user = userEvent.setup();
    const awaitingState: AttemptStateResponse = {
      attemptId: "att-thptqg-inf",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      examName: "THPTQG Tin học",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 0,
          partId: "part-common",
          partCode: "P1",
          partName: "Phần 1 · Chung",
          state: "PENDING",
          items: [],
        },
        {
          ord: 1,
          partId: "part-branch",
          partCode: "P2",
          partName: "Phần 2 · Tự chọn định hướng",
          state: "AWAITING_CHOICE",
          choiceDeadlineAt: "2026-11-21T10:15:00Z",
          items: [],
        },
      ],
    };
    const openBothState: AttemptStateResponse = {
      ...awaitingState,
      deadlineAt: "2026-11-21T10:50:00Z",
      parts: [
        {
          ord: 0,
          partId: "part-common",
          partCode: "P1",
          partName: "Phần 1 · Chung",
          state: "OPEN",
          deadlineAt: "2026-11-21T10:50:00Z",
          items: [makeOpenMcqItem("item-common-1", 1, "Câu chung số 1")],
        },
        {
          ord: 1,
          partId: "part-branch",
          partCode: "P2",
          partName: "Phần 2 · Tự chọn định hướng",
          state: "OPEN",
          deadlineAt: "2026-11-21T10:50:00Z",
          items: [makeOpenMcqItem("item-cs-25", 25, "Câu CS số 25")],
        },
      ],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(awaitingState)
      .mockResolvedValue(openBothState);
    const confirmPartChoiceFn = vi.fn(async () => ({
      serverNow: "2026-11-21T10:00:05Z",
      attemptId: "att-thptqg-inf",
      attemptState: "IN_PROGRESS" as const,
      partId: "part-branch",
      partCode: "P2",
      state: "GENERATING" as const,
      generationTries: 1,
    }));

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-thptqg-inf"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn,
          confirmPartChoiceFn,
          loadAfterStartChoicesFn: vi.fn(async () => [
            {
              partCode: "P2",
              ord: 1,
              partName: "Phần 2 · Tự chọn định hướng",
              kind: "BRANCH",
              options: [
                { code: "CS", name: "Khoa học máy tính", kind: "BRANCH", subjects: [] },
                { code: "ICT", name: "Tin học ứng dụng", kind: "BRANCH", subjects: [] },
              ],
            },
          ]),
        })}
      />,
    );

    // Enters directly on AWAITING_CHOICE and hides Submit button until parts are OPEN
    const csRadio = await screen.findByRole("radio", { name: /Khoa học máy tính/ });
    expect(screen.queryByRole("button", { name: "Nộp bài" })).toBeNull();

    await user.click(csRadio);
    await user.click(screen.getByRole("button", { name: /Xác nhận/ }));
    await waitFor(() => expect(confirmPartChoiceFn).toHaveBeenCalledTimes(1));

    // Once both parts open, player displays all parts on one screen (Câu chung số 1 + Câu CS số 25) and shows Submit
    expect(await screen.findByText("Câu chung số 1")).toBeInTheDocument();
    expect(screen.getByText("Câu CS số 25")).toBeInTheDocument();
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Nộp bài" })).toBeEnabled();
  });

  it("FREE nhiều phần: hiện toàn bộ câu 3 phần nối tiếp trên một màn hình, không tab đổi phần, QuestionNav cuộn đúng câu, lưu đúng partId và đếm câu chưa làm mọi phần khi nộp (UNI-3249)", async () => {
    const user = userEvent.setup();
    const saveAnswersFn = vi.fn(async (_a: string, _s: string, body: attemptApi.SaveAnswersRequest) => ({
      results: (body.changes ?? []).map((c) => ({
        itemId: c.itemId,
        seq: c.seq,
        status: "SAVED" as const,
      })),
      serverNow: "2026-11-21T10:00:05Z",
    }));
    const saveAttemptMetaFn = vi.fn(async () => undefined);

    const freeThreePartsState: AttemptStateResponse = {
      attemptId: "att-free-3p",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:30:00Z",
      examName: "Đề Toán THPTQG không tách phần",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partCode: "P1",
          partName: "Phần I · Trắc nghiệm",
          state: "OPEN",
          maxPoints: 3,
          items: [
            makeOpenMcqItem("p1-q1", 1, "Câu Phần I số 1"),
            makeOpenMcqItem("p1-q2", 2, "Câu Phần I số 2"),
          ],
        },
        {
          ord: 2,
          partId: "part-2",
          partCode: "P2",
          partName: "Phần II · Đúng/Sai",
          state: "OPEN",
          maxPoints: 4,
          items: [makeOpenMcqItem("p2-q3", 3, "Câu Phần II số 3")],
        },
        {
          ord: 3,
          partId: "part-3",
          partCode: "P3",
          partName: "Phần III · Trả lời ngắn",
          state: "OPEN",
          maxPoints: 3,
          items: [
            {
              itemId: "p3-q4",
              displayNo: 4,
              unitCount: 1,
              content: "Câu Phần III số 4",
              questionType: "SHORT_ANSWER",
              answerSeq: 0,
              flagged: false,
              questionBody: { type: "SHORT_ANSWER" },
            },
            {
              itemId: "p3-q5",
              displayNo: 5,
              unitCount: 1,
              content: "Câu Phần III số 5",
              questionType: "SHORT_ANSWER",
              answerSeq: 0,
              flagged: false,
              questionBody: { type: "SHORT_ANSWER" },
            },
          ],
        },
      ],
    };

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-free-3p"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => freeThreePartsState),
          saveAnswersFn,
          saveAttemptMetaFn,
        })}
      />,
    );

    // Tất cả câu ở cả 3 phần cùng hiện trên một màn hình, không có tab phần và không có nút Hoàn thành phần
    expect(await screen.findByText("Câu Phần I số 1")).toBeInTheDocument();
    expect(screen.getByText("Câu Phần I số 2")).toBeInTheDocument();
    expect(screen.getByText("Câu Phần II số 3")).toBeInTheDocument();
    expect(screen.getByText("Câu Phần III số 4")).toBeInTheDocument();
    expect(screen.getByText("Câu Phần III số 5")).toBeInTheDocument();
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
    expect(screen.queryAllByRole("tab")).toHaveLength(0);
    expect(screen.queryByRole("navigation", { name: "Các phần của bài thi" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Hoàn thành phần" })).not.toBeInTheDocument();
    expect(screen.getAllByRole("timer")).toHaveLength(1);

    // Mỗi phần có tiêu đề phần dùng SegmentHeader (variant="part")
    const partHeaders = document.querySelectorAll("[data-part-header]");
    expect(partHeaders).toHaveLength(3);
    expect(within(partHeaders[0] as HTMLElement).getByRole("heading", { level: 2, name: "Phần I · Trắc nghiệm" })).toHaveAttribute("data-exam-content", "");
    expect(within(partHeaders[0] as HTMLElement).getByText("Câu 1–2")).toBeInTheDocument();
    expect(within(partHeaders[0] as HTMLElement).getByText("2 câu")).toBeInTheDocument();
    expect(within(partHeaders[1] as HTMLElement).getByRole("heading", { level: 2, name: "Phần II · Đúng/Sai" })).toBeInTheDocument();
    expect(within(partHeaders[2] as HTMLElement).getByRole("heading", { level: 2, name: "Phần III · Trả lời ngắn" })).toBeInTheDocument();

    // Bảng câu hỏi (QuestionNav) liệt kê đủ 5 câu thuộc cả 3 phần theo nhóm
    const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
    expect(within(navAside).getByRole("group", { name: "Phần I · Trắc nghiệm" })).toBeInTheDocument();
    expect(within(navAside).getByRole("group", { name: "Phần II · Đúng/Sai" })).toBeInTheDocument();
    expect(within(navAside).getByRole("group", { name: "Phần III · Trả lời ngắn" })).toBeInTheDocument();
    for (let n = 1; n <= 5; n++) {
      expect(within(navAside).getByRole("button", { name: new RegExp(`^${n},`) })).toBeInTheDocument();
    }

    // Bấm câu 4 (Phần III) trong bảng câu cuộn thẳng tới câu 4 và lưu vị trí đúng part-3
    const scrolledTargets: string[] = [];
    const scrollSpy = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (this: Element) {
      scrolledTargets.push(this.getAttribute("aria-labelledby") ?? this.id);
    });
    await user.click(within(navAside).getByRole("button", { name: /^4,/ }));
    expect(scrolledTargets).toContain("p3-q4-title");
    expect(within(navAside).getByRole("button", { name: /^4,/ })).toHaveAttribute("aria-current", "step");
    expect(saveAttemptMetaFn).toHaveBeenCalledWith(
      expect.objectContaining({
        lastPosition: { partId: "part-3", itemId: "p3-q4" },
      }),
    );
    scrollSpy.mockRestore();

    // Trả lời 1 câu ở Phần I và 1 câu ở Phần II -> lưu đúng itemId và cập nhật số câu đã trả lời
    const q1Region = screen.getByRole("region", { name: /Câu 1/ });
    await user.click(within(q1Region).getByText("Lựa chọn 1"));
    const q3Region = screen.getByRole("region", { name: /Câu 3/ });
    await user.click(within(q3Region).getByText("Lựa chọn 2"));

    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-free-3p",
        "sess-1",
        expect.objectContaining({
          changes: expect.arrayContaining([
            expect.objectContaining({ itemId: "p2-q3", answer: { type: "SINGLE_CHOICE", optionId: "p2-q3-b" } }),
          ]),
        }),
      ),
    );

    // Mở hộp thoại Nộp bài -> đếm đủ mọi phần: 2/5 đã làm, 3 bỏ trống, phân rã từng phần chính xác
    await user.click(screen.getByRole("button", { name: "Nộp bài" }));
    const dialog = screen.getByRole("dialog");
    expect(within(dialog).getByText("2/5 câu đã làm")).toBeInTheDocument();
    expect(within(dialog).getByText("Số câu bỏ trống: 3")).toBeInTheDocument();
    expect(within(dialog).getByText("Còn thiếu 1/2 câu")).toBeInTheDocument();
    expect(within(dialog).getByText("Còn thiếu 0/1 câu")).toBeInTheDocument();
    expect(within(dialog).getByText("Còn thiếu 2/2 câu")).toBeInTheDocument();
  });

  it("FREE nhiều phần có phần AWAITING_CHOICE ở giữa/cuối hiện khung chọn đúng vị trí và gửi đúng partId khi xác nhận (UNI-3249)", async () => {
    const user = userEvent.setup();
    const mixedState: AttemptStateResponse = {
      attemptId: "att-free-choice-inline",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:30:00Z",
      examName: "Đề FREE có phần tự chọn",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-common",
          partCode: "P1",
          partName: "Phần 1 · Chung",
          state: "OPEN",
          items: [makeOpenMcqItem("q-c1", 1, "Câu chung số 1")],
        },
        {
          ord: 2,
          partId: "part-choice",
          partCode: "P2",
          partName: "Phần 2 · Tự chọn",
          state: "AWAITING_CHOICE",
          choiceDeadlineAt: "2026-11-21T10:15:00Z",
          items: [],
        },
      ],
    };
    const afterChoiceGenerating: AttemptStateResponse = {
      ...mixedState,
      parts: [
        mixedState.parts![0]!,
        {
          ord: 2,
          partId: "part-choice",
          partCode: "P2",
          partName: "Phần 2 · Tự chọn",
          state: "GENERATING",
          items: [],
        },
      ],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(mixedState)
      .mockResolvedValue(afterChoiceGenerating);
    const confirmPartChoiceFn = vi.fn(async () => ({
      attemptId: "att-free-choice-inline",
      attemptState: "IN_PROGRESS" as const,
      generationTries: 1,
      partCode: "P2",
      partId: "part-choice",
      state: "GENERATING" as const,
      serverNow: "2026-11-21T10:01:00Z",
    }));

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-free-choice-inline"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn,
          confirmPartChoiceFn,
          loadAfterStartChoicesFn: vi.fn(async () => [
            {
              ord: 2,
              partCode: "P2",
              partName: "Phần 2 · Tự chọn",
              options: [
                { code: "CS", name: "Khoa học máy tính" },
                { code: "ICT", name: "Tin học ứng dụng" },
              ],
            },
          ]),
        })}
      />,
    );

    // Phần 1 hiện câu hỏi, Phần 2 hiện PartChoiceView ngay bên dưới đúng thứ tự phần; ẩn nút Nộp bài khi còn phần chờ chọn
    expect(await screen.findByText("Câu chung số 1")).toBeInTheDocument();
    const csRadio = await screen.findByRole("radio", { name: /Khoa học máy tính/ });
    expect(screen.queryByRole("button", { name: "Nộp bài" })).toBeNull();
    const partGroups = document.querySelectorAll("main [data-part-group]");
    expect(partGroups).toHaveLength(2);
    expect(partGroups[0]).toHaveAttribute("data-part-ord", "1");
    expect(partGroups[1]).toHaveAttribute("data-part-ord", "2");
    expect(partGroups[1]).toContainElement(csRadio);

    await user.click(csRadio);
    await user.click(screen.getByRole("button", { name: /Xác nhận/ }));

    await waitFor(() =>
      expect(confirmPartChoiceFn).toHaveBeenCalledWith(
        "att-free-choice-inline",
        "part-choice",
        "sess-1",
        expect.any(String),
        { optionCode: "CS" },
      ),
    );
    expect(await screen.findByText("Đang chuẩn bị bộ câu hỏi cho phần thi")).toBeInTheDocument();
    expect(screen.getByText("Câu chung số 1")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Nộp bài" })).toBeNull();
  });

  it("FREE nhiều phần khôi phục đúng vị trí lastPosition ở Phần 2 khi tải lại và khóa phần CLOSED nhưng giữ phần OPEN chỉnh sửa được (UNI-3249)", async () => {
    const scrollTargets: string[] = [];
    const scrollSpy = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (this: Element) {
      scrollTargets.push(this.getAttribute("aria-labelledby") ?? this.id);
    });

    try {
      const restoredState: AttemptStateResponse = {
        attemptId: "att-free-restore",
        state: "IN_PROGRESS",
        navigationMode: "FREE",
        timing: "SHARED",
        deadlineAt: "2026-11-21T11:30:00Z",
        examName: "Đề FREE khôi phục vị trí",
        serverNow: "2026-11-21T10:00:00Z",
        lastPosition: { partId: "p-2", itemId: "p2-q2" } as unknown as AttemptStateResponse["lastPosition"],
        parts: [
          {
            ord: 1,
            partId: "p-1",
            partCode: "P1",
            partName: "Phần 1",
            state: "CLOSED",
            items: [makeOpenMcqItem("p1-q1", 1, "Câu Phần 1 đã đóng")],
          },
          {
            ord: 2,
            partId: "p-2",
            partCode: "P2",
            partName: "Phần 2",
            state: "OPEN",
            items: [
              makeOpenMcqItem("p2-q1", 2, "Câu Phần 2 số 2"),
              makeOpenMcqItem("p2-q2", 3, "Câu Phần 2 số 3"),
            ],
          },
        ],
      };

      renderWithProviders(
        <AttemptPlayer
          attemptId="att-free-restore"
          userId="user-1"
          deps={makeBaseDeps({ loadAttemptStateFn: vi.fn(async () => restoredState) })}
        />,
      );

      expect(await screen.findByText("Câu Phần 2 số 3")).toBeInTheDocument();
      const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
      expect(within(navAside).getByRole("button", { name: /^3,/ })).toHaveAttribute("aria-current", "step");
      await waitFor(() => expect(scrollTargets).toContain("p2-q2-title"));

      // Phần 1 CLOSED bị khóa, Phần 2 OPEN vẫn bật
      const part1Group = document.querySelector('[data-part-ord="1"]') as HTMLElement;
      const part2Group = document.querySelector('[data-part-ord="2"]') as HTMLElement;
      expect(within(part1Group).getAllByRole("radio")[0]).toBeDisabled();
      await waitFor(() => expect(within(part2Group).getAllByRole("radio")[0]).toBeEnabled());
    } finally {
      scrollSpy.mockRestore();
    }
  });

  it("FREE nhiều phần tiếp quản phiên (takeover) khôi phục đúng vị trí lastPosition từ máy chủ và áp content-visibility: auto chỉ cho câu dưới màn hình đầu (UNI-3249)", async () => {
    const user = userEvent.setup();
    const scrollTargets: string[] = [];
    const scrollSpy = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (this: Element) {
      scrollTargets.push(this.getAttribute("aria-labelledby") ?? this.id);
    });

    try {
      const part1Items = Array.from({ length: 8 }, (_, i) =>
        makeOpenMcqItem(`p1-q-${i + 1}`, i + 1, `Câu P1 số ${i + 1}`),
      );
      const part2Items = Array.from({ length: 6 }, (_, i) =>
        makeOpenMcqItem(`p2-q-${i + 9}`, i + 9, `Câu P2 số ${i + 9}`),
      );
      const initialState: AttemptStateResponse = {
        attemptId: "att-free-takeover",
        state: "IN_PROGRESS",
        navigationMode: "FREE",
        timing: "SHARED",
        deadlineAt: "2026-11-21T11:30:00Z",
        examName: "Đề FREE takeover 14 câu",
        serverNow: "2026-11-21T10:00:00Z",
        parts: [
          { ord: 1, partId: "p-1", partName: "Phần 1", state: "OPEN", items: part1Items },
          { ord: 2, partId: "p-2", partName: "Phần 2", state: "OPEN", items: part2Items },
        ],
      };
      const serverStateAfterTakeover: AttemptStateResponse = {
        ...initialState,
        lastPosition: { partId: "p-2", itemId: "p2-q-12" } as unknown as AttemptStateResponse["lastPosition"],
      };

      const loadAttemptStateFn = vi
        .fn<() => Promise<AttemptStateResponse>>()
        .mockResolvedValueOnce(initialState)
        .mockResolvedValueOnce(serverStateAfterTakeover);
      const claimEditSessionFn = vi
        .fn()
        .mockResolvedValueOnce({
          conflict: true as const,
          code: "ATTEMPT_OPEN_ELSEWHERE",
          message: "Open elsewhere",
          lastSeenAt: "2026-11-21T09:59:00Z",
        })
        .mockResolvedValueOnce({
          conflict: false as const,
          sessionId: "sess-taken",
          serverNow: "2026-11-21T10:00:05Z",
        });

      renderWithProviders(
        <AttemptPlayer
          attemptId="att-free-takeover"
          userId="user-1"
          deps={makeBaseDeps({ loadAttemptStateFn, claimEditSessionFn })}
        />,
      );

      expect(await screen.findByText("Bài thi đang mở ở một phiên khác")).toBeInTheDocument();

      // Above-the-fold cards (index < 10) do NOT set content-visibility: auto; off-screen LEAF cards (index >= 10) do.
      const unit0 = document.getElementById("attempt-unit-0") as HTMLElement;
      const unit11 = document.getElementById("attempt-unit-11") as HTMLElement;
      expect(unit0.style.contentVisibility).toBe("");
      expect(unit11.style.contentVisibility).toBe("auto");

      await user.click(screen.getByRole("button", { name: "Tiếp tục tại đây" }));
      await waitFor(() => expect(scrollTargets).toContain("p2-q-12-title"));
      const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
      expect(within(navAside).getByRole("button", { name: /^12,/ })).toHaveAttribute("aria-current", "step");
    } finally {
      scrollSpy.mockRestore();
    }
  });

  it("FREE nhiều phần cuộn trực tiếp sang Phần 3 lưu meta và gửi position cùng đáp án, cuộn không trả lời vẫn debounce lưu position, tải lại khôi phục đúng vị trí (R1-01)", async () => {
    const user = userEvent.setup();
    const saveAnswersFn = vi.fn(async (_a: string, _s: string, body: attemptApi.SaveAnswersRequest) => ({
      results: (body.changes ?? []).map((c) => ({
        itemId: c.itemId,
        seq: c.seq,
        status: "SAVED" as const,
      })),
      serverNow: "2026-11-21T10:00:05Z",
    }));
    let persistedMeta: { lastPosition?: { partId?: string; itemId?: string } } | null = null;
    const saveAttemptMetaFn = vi.fn(async (record: { lastPosition?: { partId?: string; itemId?: string } }) => {
      persistedMeta = { lastPosition: record.lastPosition };
    });

    const freeState: AttemptStateResponse = {
      attemptId: "att-free-scroll-pos",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:30:00Z",
      examName: "Đề FREE cuộn xuyên phần",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partCode: "P1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("p1-q1", 1, "Câu Phần 1")],
        },
        {
          ord: 2,
          partId: "part-2",
          partCode: "P2",
          partName: "Phần 2",
          state: "OPEN",
          items: [makeOpenMcqItem("p2-q2", 2, "Câu Phần 2")],
        },
        {
          ord: 3,
          partId: "part-3",
          partCode: "P3",
          partName: "Phần 3",
          state: "OPEN",
          items: [makeOpenMcqItem("p3-q3", 3, "Câu Phần 3")],
        },
      ],
    };

    const firstView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-free-scroll-pos"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => freeState),
          saveAnswersFn,
          saveAttemptMetaFn,
        })}
      />,
    );

    expect(await screen.findByText("Câu Phần 3")).toBeInTheDocument();
    await waitFor(() => expect(screen.getAllByRole("radio")[0]).toBeEnabled());

    const makeRect = (top: number, height = 240): DOMRect =>
      ({
        top,
        bottom: top + height,
        left: 0,
        right: 640,
        width: 640,
        height,
        x: 0,
        y: top,
        toJSON: () => ({}),
      }) as DOMRect;

    const headerEl = document.querySelector("header") as HTMLElement;
    const sectionFor = (itemId: string) =>
      document.getElementById(`${itemId}-title`)?.closest("section") as HTMLElement;
    const s1 = sectionFor("p1-q1");
    const s2 = sectionFor("p2-q2");
    const s3 = sectionFor("p3-q3");

    let tops = { p1: 100, p2: 400, p3: 700 };
    const headerRectSpy = vi.spyOn(headerEl, "getBoundingClientRect").mockImplementation(() => makeRect(0, 64));
    const s1Spy = vi.spyOn(s1, "getBoundingClientRect").mockImplementation(() => makeRect(tops.p1));
    const s2Spy = vi.spyOn(s2, "getBoundingClientRect").mockImplementation(() => makeRect(tops.p2));
    const s3Spy = vi.spyOn(s3, "getBoundingClientRect").mockImplementation(() => makeRect(tops.p3));

    try {
      // Cuộn trực tiếp từ Phần 1 xuống Phần 3 (không bấm bảng câu hay phím chuyển câu)
      tops = { p1: -700, p2: -350, p3: 80 };
      window.dispatchEvent(new Event("scroll"));

      const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
      await waitFor(() =>
        expect(within(navAside).getByRole("button", { name: /^3,/ })).toHaveAttribute("aria-current", "step"),
      );
      expect(saveAttemptMetaFn).toHaveBeenCalledWith(
        expect.objectContaining({
          lastPosition: { partId: "part-3", itemId: "p3-q3" },
        }),
      );

      // Trả lời ngay trên thẻ Câu 3 -> payload saveAnswers chứa cả changes lẫn position của Phần 3
      const q3Region = screen.getByRole("region", { name: /Câu 3/ });
      await user.click(within(q3Region).getByText("Lựa chọn 2"));

      await waitFor(() =>
        expect(saveAnswersFn).toHaveBeenCalledWith(
          "att-free-scroll-pos",
          "sess-1",
          expect.objectContaining({
            changes: [
              expect.objectContaining({
                itemId: "p3-q3",
                answer: { type: "SINGLE_CHOICE", optionId: "p3-q3-b" },
              }),
            ],
            position: { partId: "part-3", itemId: "p3-q3" },
          }),
        ),
      );

      // Cuộn lên Phần 2 mà không trả lời -> chỉ gửi position sau debounce (400ms)
      const callsBeforeScrollToP2 = saveAnswersFn.mock.calls.length;
      tops = { p1: -400, p2: 80, p3: 450 };
      window.dispatchEvent(new Event("scroll"));
      await waitFor(() =>
        expect(within(navAside).getByRole("button", { name: /^2,/ })).toHaveAttribute("aria-current", "step"),
      );
      expect(saveAnswersFn.mock.calls.length).toBe(callsBeforeScrollToP2);
      await waitFor(
        () =>
          expect(saveAnswersFn).toHaveBeenCalledWith(
            "att-free-scroll-pos",
            "sess-1",
            expect.objectContaining({
              position: { partId: "part-2", itemId: "p2-q2" },
            }),
          ),
        { timeout: 1500 },
      );
    } finally {
      headerRectSpy.mockRestore();
      s1Spy.mockRestore();
      s2Spy.mockRestore();
      s3Spy.mockRestore();
    }

    expect(persistedMeta).toEqual({ lastPosition: { partId: "part-2", itemId: "p2-q2" } });
    firstView.unmount();

    // Tải lại trang với meta đã lưu -> khôi phục đúng Phần 2 (Câu 2) và không ghi đè meta lúc đang khôi phục
    const reloadSaveMetaFn = vi.fn(async () => undefined);
    const scrollTargets: string[] = [];
    const scrollSpy = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (this: Element) {
      scrollTargets.push(this.getAttribute("aria-labelledby") ?? this.id);
    });

    try {
      renderWithProviders(
        <AttemptPlayer
          attemptId="att-free-scroll-pos"
          userId="user-1"
          deps={makeBaseDeps({
            loadAttemptStateFn: vi.fn(async () => freeState),
            loadAttemptMetaFn: vi.fn(async () => ({
              id: "user-1::att-free-scroll-pos",
              userId: "user-1",
              attemptId: "att-free-scroll-pos",
              lastPosition: persistedMeta?.lastPosition,
              updatedAt: Date.now(),
            })),
            saveAttemptMetaFn: reloadSaveMetaFn,
          })}
        />,
      );

      expect(await screen.findByText("Câu Phần 2")).toBeInTheDocument();
      const reloadedNav = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
      expect(within(reloadedNav).getByRole("button", { name: /^2,/ })).toHaveAttribute("aria-current", "step");
      await waitFor(() => expect(scrollTargets).toContain("p2-q2-title"));

      // Sự kiện scroll phát sinh trong lúc đang khóa cuộn khôi phục không được ghi đè vị trí
      window.dispatchEvent(new Event("scroll"));
      await new Promise((r) => setTimeout(r, 60));
      expect(reloadSaveMetaFn).not.toHaveBeenCalled();
    } finally {
      scrollSpy.mockRestore();
    }
  });

  it("FREE nhiều phần không lưu vị trí cuộn khi phiên bị khóa chỉ đọc (takeover_required) (R1-01)", async () => {
    const saveAnswersFn = vi.fn(async () => ({
      results: [],
      serverNow: "2026-11-21T10:00:05Z",
    }));
    const saveAttemptMetaFn = vi.fn(async () => undefined);

    const freeState: AttemptStateResponse = {
      attemptId: "att-free-scroll-readonly",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:30:00Z",
      examName: "Đề FREE chỉ đọc khi takeover",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partName: "Phần 1",
          state: "OPEN",
          items: [makeOpenMcqItem("ro-q1", 1, "Câu chỉ đọc 1")],
        },
        {
          ord: 2,
          partId: "part-2",
          partName: "Phần 2",
          state: "OPEN",
          items: [makeOpenMcqItem("ro-q2", 2, "Câu chỉ đọc 2")],
        },
      ],
    };

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-free-scroll-readonly"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => freeState),
          claimEditSessionFn: vi.fn(async () => ({
            conflict: true as const,
            code: "ATTEMPT_OPEN_ELSEWHERE",
            message: "Open elsewhere",
            lastSeenAt: "2026-11-21T09:59:00Z",
          })),
          saveAnswersFn,
          saveAttemptMetaFn,
        })}
      />,
    );

    expect(await screen.findByText("Bài thi đang mở ở một phiên khác")).toBeInTheDocument();

    const makeRect = (top: number, height = 240): DOMRect =>
      ({
        top,
        bottom: top + height,
        left: 0,
        right: 640,
        width: 640,
        height,
        x: 0,
        y: top,
        toJSON: () => ({}),
      }) as DOMRect;
    const headerEl = document.querySelector("header") as HTMLElement;
    const s1 = document.getElementById("ro-q1-title")?.closest("section") as HTMLElement;
    const s2 = document.getElementById("ro-q2-title")?.closest("section") as HTMLElement;

    const headerSpy = vi.spyOn(headerEl, "getBoundingClientRect").mockImplementation(() => makeRect(0, 64));
    const s1Spy = vi.spyOn(s1, "getBoundingClientRect").mockImplementation(() => makeRect(-400));
    const s2Spy = vi.spyOn(s2, "getBoundingClientRect").mockImplementation(() => makeRect(80));

    try {
      window.dispatchEvent(new Event("scroll"));
      const navAside = screen.getByRole("complementary", {
        name: "Danh sách câu hỏi",
        hidden: true,
      });
      await waitFor(() =>
        expect(within(navAside).getByRole("button", { name: /^2,/, hidden: true })).toHaveAttribute(
          "aria-current",
          "step",
        ),
      );
      await new Promise((r) => setTimeout(r, 450));
      expect(saveAttemptMetaFn).not.toHaveBeenCalled();
      expect(saveAnswersFn).not.toHaveBeenCalled();
    } finally {
      headerSpy.mockRestore();
      s1Spy.mockRestore();
      s2Spy.mockRestore();
    }
  });

  it("FREE hỗn hợp: ẩn nút Nộp bài khi còn phần AWAITING_CHOICE/GENERATING/GENERATION_FAILED/GEN_FAILED và mở lại khi mọi phần sẵn sàng (R1-02)", async () => {
    const user = userEvent.setup();
    const makeMixedState = (
      part2State: string,
      part2Items: NonNullable<AttemptStateResponse["parts"]>[number]["items"] = [],
    ): AttemptStateResponse => ({
      attemptId: "att-free-submit-gate",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:30:00Z",
      examName: "Đề FREE điều kiện nộp",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partCode: "P1",
          partName: "Phần 1 · Chung",
          state: "OPEN",
          items: [makeOpenMcqItem("sg-q1", 1, "Câu Phần 1 chung")],
        },
        {
          ord: 2,
          partId: "part-2",
          partCode: "P2",
          partName: "Phần 2 · Tự chọn",
          state: part2State as NonNullable<AttemptStateResponse["parts"]>[number]["state"],
          ...(part2State === "AWAITING_CHOICE" ? { choiceDeadlineAt: "2026-11-21T10:15:00Z" } : {}),
          items: part2Items,
        },
      ],
    });

    // Kiểm tra nhanh alias GEN_FAILED cũng chặn nút Nộp bài
    const genFailedAliasView = renderWithProviders(
      <AttemptPlayer
        attemptId="att-free-gen-failed-alias"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => makeMixedState("GEN_FAILED")),
        })}
      />,
    );
    expect(await screen.findByText("Câu Phần 1 chung")).toBeInTheDocument();
    expect(screen.getByText("Chưa chuẩn bị được phần thi")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Nộp bài" })).toBeNull();
    genFailedAliasView.unmount();

    // Chuỗi trạng thái hỗn hợp: AWAITING_CHOICE -> GENERATING -> GENERATION_FAILED -> (thử lại) -> OPEN
    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(makeMixedState("AWAITING_CHOICE"))
      .mockResolvedValueOnce(makeMixedState("GENERATING"))
      .mockResolvedValueOnce(makeMixedState("GENERATION_FAILED"))
      .mockResolvedValue(makeMixedState("OPEN", [makeOpenMcqItem("sg-q2", 2, "Câu Phần 2 đã sinh")]));

    const confirmPartChoiceFn = vi.fn(async () => ({
      attemptId: "att-free-submit-gate",
      attemptState: "IN_PROGRESS" as const,
      generationTries: 1,
      partCode: "P2",
      partId: "part-2",
      state: "GENERATING" as const,
      serverNow: "2026-11-21T10:01:00Z",
    }));
    const retryPartGenerationFn = vi.fn(async () => ({
      attemptId: "att-free-submit-gate",
      attemptState: "IN_PROGRESS" as const,
      generationTries: 2,
      partCode: "P2",
      partId: "part-2",
      state: "GENERATING" as const,
      serverNow: "2026-11-21T10:02:00Z",
    }));

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-free-submit-gate"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn,
          confirmPartChoiceFn,
          retryPartGenerationFn,
          loadAfterStartChoicesFn: vi.fn(async () => [
            {
              ord: 2,
              partCode: "P2",
              partName: "Phần 2 · Tự chọn",
              options: [{ code: "CS", name: "Khoa học máy tính" }],
            },
          ]),
        })}
      />,
    );

    // 1. AWAITING_CHOICE: ẩn nút Nộp bài
    const csRadio = await screen.findByRole("radio", { name: /Khoa học máy tính/ });
    expect(screen.queryByRole("button", { name: "Nộp bài" })).toBeNull();

    // 2. Xác nhận -> GENERATING: vẫn ẩn nút Nộp bài
    await user.click(csRadio);
    await user.click(screen.getByRole("button", { name: /Xác nhận/ }));
    expect(await screen.findByText("Đang chuẩn bị bộ câu hỏi cho phần thi")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Nộp bài" })).toBeNull();

    // 3. Poll nhận GENERATION_FAILED: vẫn ẩn nút Nộp bài
    expect(await screen.findByText("Chưa chuẩn bị được phần thi", {}, { timeout: 3000 })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Nộp bài" })).toBeNull();

    // 4. Bấm Thử lại -> mọi phần OPEN: nút Nộp bài hiện và bật, hộp thoại đếm đủ 2 câu
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Câu Phần 2 đã sinh")).toBeInTheDocument();
    const submitBtn = screen.getByRole("button", { name: "Nộp bài" });
    expect(submitBtn).toBeEnabled();

    await user.click(submitBtn);
    const dialog = screen.getByRole("dialog");
    expect(within(dialog).getByText("0/2 câu đã làm")).toBeInTheDocument();
  });

  it("FREE có phần GENERATING ở giữa chuyển OPEN khi đang xem Phần 3: giữ nguyên câu đang xem và đích phím tắt (R1-03)", async () => {
    const user = userEvent.setup();
    const saveAnswersFn = vi.fn(async (_a: string, _s: string, body: attemptApi.SaveAnswersRequest) => ({
      results: (body.changes ?? []).map((c) => ({
        itemId: c.itemId,
        seq: c.seq,
        status: "SAVED" as const,
      })),
      serverNow: "2026-11-21T10:00:10Z",
    }));

    const generatingMiddleState: AttemptStateResponse = {
      attemptId: "att-free-gen-mid",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:30:00Z",
      examName: "Đề FREE phần giữa đang sinh",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partCode: "P1",
          partName: "Phần 1 · Đầu",
          state: "OPEN",
          items: [makeOpenMcqItem("p1-q1", 1, "Câu Phần 1 số 1")],
        },
        {
          ord: 2,
          partId: "part-2",
          partCode: "P2",
          partName: "Phần 2 · Giữa",
          state: "GENERATING",
          items: [],
        },
        {
          ord: 3,
          partId: "part-3",
          partCode: "P3",
          partName: "Phần 3 · Cuối",
          state: "OPEN",
          items: [makeOpenMcqItem("p3-q4", 4, "Câu Phần 3 số 4")],
        },
      ],
    };

    const allOpenState: AttemptStateResponse = {
      ...generatingMiddleState,
      serverNow: "2026-11-21T10:00:03Z",
      parts: [
        generatingMiddleState.parts![0]!,
        {
          ord: 2,
          partId: "part-2",
          partCode: "P2",
          partName: "Phần 2 · Giữa",
          state: "OPEN",
          items: [
            makeOpenMcqItem("p2-q2", 2, "Câu Phần 2 mới sinh số 2"),
            makeOpenMcqItem("p2-q3", 3, "Câu Phần 2 mới sinh số 3"),
          ],
        },
        generatingMiddleState.parts![2]!,
      ],
    };

    const loadAttemptStateFn = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce(generatingMiddleState)
      .mockResolvedValue(allOpenState);

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-free-gen-mid"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn,
          saveAnswersFn,
        })}
      />,
    );

    expect(await screen.findByText("Câu Phần 3 số 4")).toBeInTheDocument();
    await waitFor(() => expect(screen.getAllByRole("radio")[0]).toBeEnabled());

    // Chuyển sang xem Câu 4 (Phần 3, index toàn cục hiện tại = 1) và thu gọn đầu trang để thấy chip phần
    const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
    await user.click(within(navAside).getByRole("button", { name: /^4,/ }));
    expect(within(navAside).getByRole("button", { name: /^4,/ })).toHaveAttribute("aria-current", "step");
    await user.click(screen.getByTestId("attempt-header-collapse"));
    expect(screen.getByTestId("attempt-active-part-chip")).toHaveTextContent("Phần 3 · Cuối");

    // Chờ poll 1.5s trả về Phần 2 chuyển sang OPEN với 2 câu mới chèn trước Phần 3
    expect(await screen.findByText("Câu Phần 2 mới sinh số 2", {}, { timeout: 3000 })).toBeInTheDocument();
    expect(screen.getByText("Câu Phần 2 mới sinh số 3")).toBeInTheDocument();

    // Câu hiện hành và chip phần vẫn giữ nguyên ở Câu 4 (Phần 3), không bị lệch sang Câu 2 (Phần 2)
    expect(within(navAside).getByRole("button", { name: /^4,/ })).toHaveAttribute("aria-current", "step");
    expect(within(navAside).getByRole("button", { name: /^2,/ })).not.toHaveAttribute("aria-current", "step");
    expect(screen.getByTestId("attempt-active-part-chip")).toHaveTextContent("Phần 3 · Cuối");

    // Bấm phím tắt "2" (chọn phương án B) và "f" (đánh dấu) -> phải tác động vào p3-q4, không phải p2-q2
    saveAnswersFn.mockClear();
    await user.keyboard("2");
    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-free-gen-mid",
        "sess-1",
        expect.objectContaining({
          changes: [
            expect.objectContaining({
              itemId: "p3-q4",
              answer: { type: "SINGLE_CHOICE", optionId: "p3-q4-b" },
            }),
          ],
        }),
      ),
    );
    expect(
      saveAnswersFn.mock.calls.some(([, , body]) =>
        (body.changes ?? []).some((c) => c.itemId === "p2-q2"),
      ),
    ).toBe(false);

    await user.keyboard("f");
    await waitFor(() =>
      expect(saveAnswersFn).toHaveBeenCalledWith(
        "att-free-gen-mid",
        "sess-1",
        expect.objectContaining({
          flags: [{ itemId: "p3-q4", flagged: true }],
        }),
      ),
    );
  });

  it("khóa chọn phần trong lúc đang nhận phiên sửa rồi mở khóa ngay khi nhận xong (UNI-3283)", async () => {
    const user = userEvent.setup();
    type ClaimResult = Awaited<ReturnType<typeof attemptApi.claimEditSession>>;
    let resolveClaim!: (value: ClaimResult) => void;
    const claimEditSessionFn = vi.fn(
      () =>
        new Promise<ClaimResult>((resolve) => {
          resolveClaim = resolve;
        }),
    );
    const confirmPartChoiceFn = vi.fn(async () => ({
      attemptId: "att-claim-race",
      attemptState: "IN_PROGRESS" as const,
      generationTries: 1,
      partId: "part-choice",
      partCode: "SCIENCE",
      state: "GENERATING" as const,
      serverNow: "2026-11-21T10:00:02Z",
    }));

    const awaitingState: AttemptStateResponse = {
      attemptId: "att-claim-race",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề QDA Khoa học",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-choice",
          partCode: "SCIENCE",
          partName: "Khoa học",
          state: "AWAITING_CHOICE",
          choiceDeadlineAt: "2026-11-21T10:15:00Z",
          items: [],
        },
      ],
    };

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-claim-race"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => awaitingState),
          claimEditSessionFn,
          confirmPartChoiceFn,
          loadAfterStartChoicesFn: vi.fn(async () => [
            {
              ord: 1,
              partCode: "SCIENCE",
              partName: "Khoa học",
              options: [{ code: "QĐ01", name: "Tổ hợp QĐ01" }],
            },
          ]),
        })}
      />,
    );

    const confirmBtn = await screen.findByRole("button", { name: "Xác nhận chọn phần 3" });
    expect(confirmBtn).toBeDisabled();

    resolveClaim({
      conflict: false,
      sessionId: "sess-ready",
      serverNow: "2026-11-21T10:00:01Z",
    });

    await waitFor(() => expect(confirmBtn).toBeEnabled());
    await user.click(confirmBtn);
    await waitFor(() =>
      expect(confirmPartChoiceFn).toHaveBeenCalledWith(
        "att-claim-race",
        "part-choice",
        "sess-ready",
        expect.any(String),
        { optionCode: "QĐ01" },
      ),
    );
  });

  it("căn chỉnh lại bằng behavior auto sau scrollend khi câu đích trôi xuống dưới anchorY (UNI-3283)", async () => {
    const user = userEvent.setup();
    const scrollCalls: Array<{ id: string; behavior: ScrollBehavior | undefined }> = [];
    const scrollSpy = vi
      .spyOn(Element.prototype, "scrollIntoView")
      .mockImplementation(function (this: Element, arg?: boolean | ScrollIntoViewOptions) {
        const opts = typeof arg === "object" && arg !== null ? arg : undefined;
        scrollCalls.push({
          id: this.getAttribute("aria-labelledby") ?? this.id,
          behavior: opts?.behavior,
        });
      });

    try {
      const state: AttemptStateResponse = {
        attemptId: "att-scroll-realign",
        state: "IN_PROGRESS",
        navigationMode: "SEQUENTIAL",
        timing: "PER_PART",
        examName: "Đề TSA dài",
        serverNow: "2026-11-21T10:00:00Z",
        parts: [
          {
            ord: 1,
            partId: "part-1",
            partCode: "P1",
            partName: "Phần 1",
            state: "OPEN",
            deadlineAt: "2026-11-21T11:00:00Z",
            items: Array.from({ length: 15 }, (_, idx) =>
              makeOpenMcqItem(`q-${idx + 1}`, idx + 1, `Câu số ${idx + 1}`),
            ),
          },
        ],
      };

      renderWithProviders(
        <AttemptPlayer
          attemptId="att-scroll-realign"
          userId="user-1"
          deps={makeBaseDeps({
            loadAttemptStateFn: vi.fn(async () => state),
          })}
        />,
      );

      expect(await screen.findByText("Câu số 15")).toBeInTheDocument();
      const targetHeading = document.getElementById("q-15-title");
      const targetSection = targetHeading?.closest("section") as HTMLElement | null;
      expect(targetSection).not.toBeNull();

      let currentTop = 420;
      vi.spyOn(targetSection!, "getBoundingClientRect").mockImplementation(
        () =>
          ({
            top: currentTop,
            bottom: currentTop + 220,
            left: 0,
            right: 600,
            width: 600,
            height: 220,
            x: 0,
            y: currentTop,
            toJSON: () => ({}),
          }) as DOMRect,
      );

      scrollCalls.length = 0;
      const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
      await user.click(within(navAside).getByRole("button", { name: /^15,/ }));
      expect(scrollCalls).toHaveLength(1);
      expect(scrollCalls[0]).toEqual({ id: "q-15-title", behavior: "smooth" });

      // Giả lập cuộn kết thúc nhưng thẻ câu 15 vẫn bị đẩy xuống dưới anchorY (420px)
      window.dispatchEvent(new Event("scrollend"));
      expect(scrollCalls).toHaveLength(2);
      expect(scrollCalls[1]).toEqual({ id: "q-15-title", behavior: "auto" });

      // Sau khi căn lại đúng vị trí (104px), không cuộn thừa nữa
      currentTop = 104;
      window.dispatchEvent(new Event("scrollend"));
      expect(scrollCalls).toHaveLength(2);
    } finally {
      scrollSpy.mockRestore();
    }
  });

  it("hiển thị vị trí trong lưới phần hiện tại thay vì số thứ tự toàn đề ở nút Danh sách câu (UNI-3326)", async () => {
    const user = userEvent.setup();
    const state: AttemptStateResponse = {
      attemptId: "att-part2-counter",
      state: "IN_PROGRESS",
      navigationMode: "SEQUENTIAL",
      timing: "PER_PART",
      examName: "Đề HSA nhiều phần",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          partCode: "P1",
          partName: "Phần 1",
          state: "CLOSED",
          items: Array.from({ length: 15 }, (_, idx) =>
            makeOpenMcqItem(`p1-q-${idx + 1}`, idx + 1, `Câu phần 1 #${idx + 1}`),
          ),
        },
        {
          ord: 2,
          partId: "part-2",
          partCode: "P2",
          partName: "Phần 2",
          state: "OPEN",
          deadlineAt: "2026-11-21T11:00:00Z",
          items: [
            {
              itemId: "p2-qset",
              questionType: "QUESTION_SET",
              content: "Đoạn văn phần 2",
              questionBody: {
                type: "QUESTION_SET",
                passage: "<p>Passage</p>",
              },
            },
            {
              ...makeOpenMcqItem("p2-q16", 16, "Câu 16 trong chùm"),
              parentItemId: "p2-qset",
            },
            {
              ...makeOpenMcqItem("p2-q17", 17, "Câu 17 trong chùm"),
              parentItemId: "p2-qset",
            },
            makeOpenMcqItem("p2-q18", 18, "Câu 18 độc lập"),
            makeOpenMcqItem("p2-q19", 19, "Câu 19 độc lập"),
            makeOpenMcqItem("p2-q20", 20, "Câu 20 độc lập"),
          ],
        },
      ],
    };

    renderWithProviders(
      <AttemptPlayer
        attemptId="att-part2-counter"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => state),
        })}
      />,
    );

    expect(await screen.findByText("Câu 16 trong chùm")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Danh sách câu 1/5" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Danh sách câu 16/5" })).not.toBeInTheDocument();

    const navAside = screen.getByRole("complementary", { name: "Danh sách câu hỏi" });
    await user.click(within(navAside).getByRole("button", { name: /^17,/ }));
    expect(screen.getByRole("button", { name: "Danh sách câu 2/5" })).toBeInTheDocument();

    await user.click(within(navAside).getByRole("button", { name: /^20,/ }));
    expect(screen.getByRole("button", { name: "Danh sách câu 5/5" })).toBeInTheDocument();
  });

  it("AC-1 (#4 & #5): phần GENERATING giãn 1.5s sang 60s khi khỏe và tải ngay khi có tín hiệu; mốc chọn phần giữ 0.5s đầu và giãn lặp 2s sang 60s", async () => {
    vi.useFakeTimers();
    try {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      let generated = false;
      const genState: AttemptStateResponse = {
        attemptId: "att-sse-gen",
        state: "IN_PROGRESS",
        navigationMode: "SEQUENTIAL",
        timing: "PER_PART",
        examName: "Đề phần GENERATING SSE",
        serverNow: "2026-11-21T10:00:00Z",
        parts: [
          { ord: 1, partId: "p1", state: "CLOSED", items: [] },
          { ord: 2, partId: "p2", partName: "Phần 2", state: "GENERATING", items: [] },
        ],
      };
      const openState: AttemptStateResponse = {
        ...genState,
        parts: [
          { ord: 1, partId: "p1", state: "CLOSED", items: [] },
          {
            ord: 2,
            partId: "p2",
            partName: "Phần 2",
            state: "OPEN",
            items: [makeOpenMcqItem("q-gen-done", 1, "Câu phần 2 vừa sinh xong")],
          },
        ],
      };

      const loadGen = vi.fn(async () => (generated ? openState : genState));
      const vGen = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <AttemptPlayer
            attemptId="att-sse-gen"
            userId="user-1"
            deps={makeBaseDeps({ loadAttemptStateFn: loadGen })}
          />
        </RealtimeProvider>,
      );

      await act(async () => {
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadGen).toHaveBeenCalledTimes(1);

      // Healthy channel stretches 1.5s -> 60s: 10s passes without polling
      await act(async () => {
        await vi.advanceTimersByTimeAsync(10_000);
      });
      expect(loadGen).toHaveBeenCalledTimes(1);

      // Matching attempt signal triggers immediate reload
      generated = true;
      await act(async () => {
        hub.emit("attempt", "att-sse-gen");
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadGen).toHaveBeenCalledTimes(2);
      expect(screen.getByText("Câu phần 2 vừa sinh xong")).toBeInTheDocument();
      vGen.unmount();

      // #5 choice deadline: keep 0.5s first client milestone after deadline, stretch repeat 2s -> 60s when healthy,
      // and do NOT fire early on attempt signal before choiceDeadlineAt
      vi.setSystemTime(new Date("2026-11-21T10:00:00Z"));
      const deadlineState: AttemptStateResponse = {
        attemptId: "att-sse-choice",
        state: "IN_PROGRESS",
        navigationMode: "SEQUENTIAL",
        timing: "PER_PART",
        examName: "Đề hết hạn chọn phần",
        serverNow: "2026-11-21T10:00:00Z",
        parts: [
          { ord: 1, partId: "p1", state: "CLOSED", items: [] },
          {
            ord: 3,
            partId: "p3",
            state: "AWAITING_CHOICE",
            choiceDeadlineAt: "2026-11-21T10:00:05Z",
            items: [],
          },
        ],
      };
      const loadChoice = vi.fn(async () => deadlineState);
      const vChoice = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <AttemptPlayer
            attemptId="att-sse-choice"
            userId="user-1"
            deps={makeBaseDeps({ loadAttemptStateFn: loadChoice })}
          />
        </RealtimeProvider>,
      );

      await act(async () => {
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadChoice).toHaveBeenCalledTimes(1);

      // Before deadline (t = 2s): signal does NOT fire deadline-expiry refetch early
      await act(async () => {
        await vi.advanceTimersByTimeAsync(2_000);
        hub.emit("attempt", "att-sse-choice");
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadChoice).toHaveBeenCalledTimes(1);

      // Reach choiceDeadlineAt (5s) + 0.5s first milestone -> fires first post-deadline GET
      await act(async () => {
        await vi.advanceTimersByTimeAsync(3_600);
      });
      expect(loadChoice).toHaveBeenCalledTimes(2);

      // Repeat poll is stretched from 2s -> 60s while healthy: 10s passes with no extra call
      await act(async () => {
        await vi.advanceTimersByTimeAsync(10_000);
      });
      expect(loadChoice).toHaveBeenCalledTimes(2);

      // Signal AFTER deadline triggers immediate reload
      await act(async () => {
        hub.emit("attempt", "att-sse-choice");
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadChoice).toHaveBeenCalledTimes(3);
      vChoice.unmount();
    } finally {
      vi.useRealTimers();
    }
  });

  it("AC-8 (#4/#5 QC-2): 403 tài nguyên chặn 200 cũ không ghi đè; 401 + refresh 503 không đẩy login và hồi phục; 403 ATTEMPT_ACCESS_FORBIDDEN chuyển /forbidden", async () => {
    const store = createDenialStore();
    let resolveStale!: (value: AttemptStateResponse) => void;
    const baseState: AttemptStateResponse = {
      attemptId: "att-qc2-player",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề QC-2 Player",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-qc2", 1, "Câu hỏi ban đầu QC-2")],
        },
      ],
    };
    const updatedStaleState: AttemptStateResponse = {
      ...baseState,
      parts: [
        {
          ord: 1,
          partId: "p1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-qc2-stale", 1, "Câu hỏi cũ không được phép hiện")],
        },
      ],
    };

    let call = 0;
    const loadAttemptStateFn = vi.fn(() => {
      call += 1;
      if (call === 1) {
        return new Promise<AttemptStateResponse>((resolve) => {
          resolveStale = resolve;
        });
      }
      return Promise.resolve(baseState);
    });

    const vStale = renderWithProviders(
      <DenialStoreProvider store={store}>
        <AttemptPlayer
          attemptId="att-qc2-player"
          userId="user-1"
          deps={makeBaseDeps({ loadAttemptStateFn })}
        />
      </DenialStoreProvider>,
    );

    await waitFor(() => expect(call).toBe(1));
    // Record a newer 403 denial for the same source while call #1 is in flight
    act(() => {
      const src = attemptStateSource("att-qc2-player");
      const gen403 = store.begin(src);
      store.recordError(src, gen403, new ApiStatusError(403, "Forbidden", { code: "ATTEMPT_NOT_OWNER" }));
    });

    await act(async () => {
      resolveStale(updatedStaleState);
      await Promise.resolve();
    });
    expect(screen.queryByText("Câu hỏi cũ không được phép hiện")).toBeNull();
    vStale.unmount();

    // 401 + refresh 503 does NOT redirect to /login
    const nav503 = vi.fn();
    const refresh503 = vi.fn(async () => {
      throw new ApiStatusError(503, "Unavailable");
    });
    const load401 = vi
      .fn<() => Promise<AttemptStateResponse>>()
      .mockRejectedValueOnce(new ApiStatusError(401, "Unauthorized"))
      .mockResolvedValueOnce(baseState);
    const v503 = renderWithProviders(
      <AttemptPlayer
        attemptId="att-401-503"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: load401,
          refreshSessionFn: refresh503,
          navigateFn: nav503,
        })}
      />,
    );
    await waitFor(() => expect(refresh503).toHaveBeenCalledTimes(1));
    expect(nav503).not.toHaveBeenCalled();
    v503.unmount();

    // 403 ATTEMPT_ACCESS_FORBIDDEN redirects to /forbidden
    const navForb = vi.fn();
    const vForb = renderWithProviders(
      <AttemptPlayer
        attemptId="att-forb"
        userId="user-1"
        deps={makeBaseDeps({
          loadAttemptStateFn: vi.fn(async () => {
            throw new ApiStatusError(403, "Forbidden", { code: "ATTEMPT_ACCESS_FORBIDDEN" });
          }),
          navigateFn: navForb,
        })}
      />,
    );
    await waitFor(() => expect(navForb).toHaveBeenCalledWith("/forbidden"));
    vForb.unmount();
  });

  it("R1-4 (#5): rớt kênh healthy -> unhealthy hủy hẹn giờ 60s và quay về nhịp 2s ngay", async () => {
    vi.useFakeTimers();
    try {
      vi.setSystemTime(new Date("2026-11-21T10:00:00Z"));
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      const deadlineState: AttemptStateResponse = {
        attemptId: "att-r1-4-choice",
        state: "IN_PROGRESS",
        navigationMode: "SEQUENTIAL",
        timing: "PER_PART",
        examName: "Đề R1-4 choice",
        serverNow: "2026-11-21T10:00:00Z",
        parts: [
          { ord: 1, partId: "p1", state: "CLOSED", items: [] },
          {
            ord: 3,
            partId: "p3",
            state: "AWAITING_CHOICE",
            choiceDeadlineAt: "2026-11-21T10:00:05Z",
            items: [],
          },
        ],
      };
      const loadChoice = vi.fn(async () => deadlineState);
      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <AttemptPlayer
            attemptId="att-r1-4-choice"
            userId="user-1"
            deps={makeBaseDeps({ loadAttemptStateFn: loadChoice })}
          />
        </RealtimeProvider>,
      );

      // Wait for initial load to mount serverClock, then cross deadline (5s) + 0.5s + 1s so 60s timer is armed
      await act(async () => {
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadChoice).toHaveBeenCalledTimes(1);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(7_000);
      });
      const beforeDrop = loadChoice.mock.calls.length;
      expect(beforeDrop).toBe(2);

      // Drop SSE to unhealthy -> immediate fallback + 2s cadence resumes immediately (NOT stuck for 60s)
      await act(async () => {
        hub.setHealth({ kind: "unhealthy", reason: "eof" });
        await vi.advanceTimersByTimeAsync(20);
      });
      const afterDrop = loadChoice.mock.calls.length;
      expect(afterDrop).toBeGreaterThanOrEqual(beforeDrop + 1);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(10_000);
      });
      expect(loadChoice.mock.calls.length).toBeGreaterThanOrEqual(afterDrop + 3);
      view.unmount();
    } finally {
      vi.useRealTimers();
    }
  });

  it("R1-7 (#4/#5): 200 đã hiện -> 403 ẩn đề -> 503 giữ ẩn -> 200 muộn đang bay bị bỏ -> 200 mới mở lại", async () => {
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    let resolveStale!: (value: AttemptStateResponse) => void;
    const makeState = (stem: string): AttemptStateResponse => ({
      attemptId: "att-r1-7-player",
      state: "IN_PROGRESS",
      navigationMode: "FREE",
      timing: "SHARED",
      deadlineAt: "2026-11-21T11:00:00Z",
      examName: "Đề R1-7 Player",
      serverNow: "2026-11-21T10:00:00Z",
      parts: [
        {
          ord: 1,
          partId: "p1",
          state: "OPEN",
          items: [makeOpenMcqItem("q-r1-7", 1, stem)],
        },
        {
          ord: 2,
          partId: "p2",
          state: "GENERATING",
          items: [],
        },
      ],
    });
    let call = 0;
    const loadAttemptStateFn = vi.fn((): Promise<AttemptStateResponse> => {
      call += 1;
      if (call === 1) return Promise.resolve(makeState("Câu ban đầu R1-7"));
      if (call === 2) return new Promise((r) => { resolveStale = r; });
      if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "ATTEMPT_NOT_OWNER" }));
      if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
      return Promise.resolve(makeState("Câu mở lại R1-7"));
    });

    const view = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <AttemptPlayer
          attemptId="att-r1-7-player"
          userId="user-1"
          deps={makeBaseDeps({ loadAttemptStateFn })}
        />
      </RealtimeProvider>,
    );

    expect(await screen.findByText("Câu ban đầu R1-7")).toBeVisible();

    act(() => hub.emit("attempt", "att-r1-7-player"));
    await waitFor(() => expect(call).toBe(2));

    act(() => hub.emit("attempt", "att-r1-7-player"));
    await waitFor(() => expect(screen.queryByText("Câu ban đầu R1-7")).toBeNull());

    act(() => hub.emit("attempt", "att-r1-7-player"));
    await waitFor(() => expect(call).toBe(4));
    expect(screen.queryByText("Câu ban đầu R1-7")).toBeNull();

    await act(async () => {
      resolveStale(makeState("Câu cũ R1-7 bị bỏ"));
      await Promise.resolve();
    });
    expect(screen.queryByText("Câu cũ R1-7 bị bỏ")).toBeNull();

    act(() => hub.emit("attempt", "att-r1-7-player"));
    expect(await screen.findByText("Câu mở lại R1-7")).toBeVisible();
    view.unmount();
  });
});
