import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Question, type AnswerValue, type MatchingAnswer } from "@thi360/ui/question";
import { useState } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiStatusError } from "@/lib/api/client";
import { renderWithProviders } from "@/test/render";
import * as attemptApi from "./api";
import { AttemptPlayer, type AttemptPlayerDeps } from "./attempt-player";
import type { TabLockChannel } from "./edit-session";
import { toApiAnswer, toKitQuestion, type AttemptStateResponse } from "./mappers";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/attempts/att-match",
}));

type SaveBody = attemptApi.SaveAnswersRequest;
type Step = { kind: "pair"; left: number; right: string } | { kind: "clear"; left: number };

const RIGHT = [
  { id: "r1", content: "Phương án A" },
  { id: "r2", content: "Phương án B" },
  { id: "r3", content: "Phương án C" },
];
const SERVER_NOW = "2026-11-21T10:00:00Z";

function matchingItem(reuseRight: boolean, savedPairs?: Record<string, string>) {
  return {
    itemId: "m1",
    displayNo: 1,
    unitCount: 1,
    content: "Ghép các mục",
    questionType: "MATCHING" as const,
    answerSeq: savedPairs ? 1 : 0,
    flagged: false,
    ...(savedPairs ? { answer: { type: "MATCHING" as const, pairs: savedPairs } } : {}),
    questionBody: {
      type: "MATCHING" as const,
      left: [
        { id: "l1", content: "Mục một" },
        { id: "l2", content: "Mục hai" },
      ],
      right: RIGHT,
      reuseRight,
    },
  };
}

type MatchingItem = ReturnType<typeof matchingItem>;

function stateWith(item: MatchingItem, { asChild = false, deadlineAt = "2026-11-21T11:00:00Z" } = {}): AttemptStateResponse {
  return {
    attemptId: "att-match",
    state: "IN_PROGRESS",
    navigationMode: "FREE",
    timing: "SHARED",
    deadlineAt,
    examName: "V-SAT",
    serverNow: SERVER_NOW,
    parts: [
      {
        ord: 1,
        partId: "part-1",
        partName: "Phần 1",
        state: "OPEN",
        items: asChild
          ? [
              {
                itemId: "set-1",
                questionType: "QUESTION_SET",
                content: "Ngữ liệu chung",
                questionBody: { type: "QUESTION_SET", passage: "<p>Ngữ liệu chung</p>" },
              },
              { ...item, parentItemId: "set-1" },
            ]
          : [item],
      },
      {
        ord: 2,
        partId: "part-2",
        partName: "Phần 2",
        state: "OPEN",
        items: [],
      },
    ],
  };
}

function makeSave() {
  return vi.fn(async (_attemptId: string, _sessionId: string, body: SaveBody) => ({
    results: (body.changes ?? []).map((change) => ({
      itemId: change.itemId!,
      seq: change.seq!,
      status: "SAVED" as const,
    })),
    serverNow: SERVER_NOW,
  }));
}

function makeDeps(overrides: Partial<AttemptPlayerDeps>): AttemptPlayerDeps {
  return {
    claimEditSessionFn: vi.fn(async () => ({ conflict: false as const, sessionId: "sess-1", serverNow: SERVER_NOW })),
    sendHeartbeatFn: vi.fn(async () => ({ serverNow: SERVER_NOW, state: "IN_PROGRESS" as const })),
    loadDraftsFn: vi.fn(async () => []),
    saveItemDraftFn: vi.fn(async () => undefined),
    deleteItemDraftFn: vi.fn(async () => undefined),
    saveAttemptMetaFn: vi.fn(async () => undefined),
    loadAttemptMetaFn: vi.fn(async () => null),
    clearAttemptDraftsFn: vi.fn(async () => undefined),
    loadAttemptStartContextFn: vi.fn(async () => null),
    saveAttemptStartContextFn: vi.fn(async () => undefined),
    refreshSessionFn: vi.fn(async () => undefined),
    navigateFn: vi.fn(),
    createTabLockChannelFn: () => null,
    ...overrides,
  };
}

function renderPlayer(state: AttemptStateResponse, overrides: Partial<AttemptPlayerDeps> = {}) {
  const save = makeSave();
  const view = renderWithProviders(
    <AttemptPlayer
      attemptId="att-match"
      userId="user-1"
      deps={makeDeps({ loadAttemptStateFn: vi.fn(async () => state), saveAnswersFn: save, ...overrides })}
    />,
  );
  return { ...view, save };
}

const sentAnswers = (save: ReturnType<typeof makeSave>) =>
  save.mock.calls.flatMap(([, , body]) => (body.changes ?? []).map((change) => change.answer));
const card = (id: string) => document.querySelector<HTMLButtonElement>(`[data-matching-card="${id}"]`)!;
const slot = (id: string) => document.querySelector<HTMLButtonElement>(`[data-matching-slot-button="${id}"]`)!;
const slotBox = (id: string) => document.querySelector<HTMLElement>(`[data-matching-slot="${id}"]`)!;

async function waitForBoard() {
  await waitFor(() => expect(document.querySelector("[data-matching-tray]")).not.toBeNull());
  expect(screen.queryByRole("combobox", { name: /mục/i })).toBeNull();
}

const clearButton = (left: number) => screen.getByRole("button", { name: new RegExp(`bỏ ghép.*${left}`, "i") });

function LegacyMatching({ item, onSent }: { item: MatchingItem; onSent: (answer: unknown) => void }) {
  const [value, setValue] = useState<MatchingAnswer>({ pairs: {} });
  return (
    <Question
      mode="answer"
      matchUi="select"
      question={toKitQuestion(item, "att-match")}
      value={value}
      onChange={(next: AnswerValue) => {
        setValue(next as MatchingAnswer);
        onSent(toApiAnswer("MATCHING", next));
      }}
    />
  );
}

async function runLegacy(item: MatchingItem, steps: Step[]) {
  const user = userEvent.setup();
  const sent: unknown[] = [];
  const view = renderWithProviders(<LegacyMatching item={item} onSent={(answer) => sent.push(answer)} />);
  for (const step of steps) {
    if (step.kind === "clear") {
      await user.click(clearButton(step.left));
    } else {
      await user.click(screen.getAllByRole("combobox")[step.left - 1]!);
      const content = RIGHT.find((option) => option.id === step.right)!.content;
      await user.click(await screen.findByRole("option", { name: new RegExp(content) }));
    }
  }
  view.unmount();
  return sent;
}

async function runDrag(item: MatchingItem, steps: Step[], asChild: boolean) {
  const user = userEvent.setup();
  const { save, unmount } = renderPlayer(stateWith(item, { asChild }));
  await waitForBoard();
  for (const [index, step] of steps.entries()) {
    if (step.kind === "clear") {
      await user.click(clearButton(step.left));
    } else {
      await user.click(card(step.right));
      await user.click(slot(`l${step.left}`));
    }
    await waitFor(() => expect(sentAnswers(save)).toHaveLength(index + 1));
  }
  const sent = sentAnswers(save);
  unmount();
  return sent;
}

const EXCLUSIVE_STEPS: Step[] = [
  { kind: "pair", left: 1, right: "r1" },
  { kind: "pair", left: 2, right: "r2" },
  { kind: "pair", left: 1, right: "r3" },
  { kind: "clear", left: 2 },
  { kind: "pair", left: 2, right: "r1" },
  { kind: "clear", left: 1 },
  { kind: "clear", left: 2 },
];
const REUSE_STEPS: Step[] = [
  { kind: "pair", left: 1, right: "r2" },
  { kind: "pair", left: 2, right: "r2" },
  { kind: "clear", left: 1 },
  { kind: "clear", left: 2 },
];

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe("Ghép đôi: thân gửi API của kéo thả bằng ô chọn (T10 AC-1)", () => {
  it.each([
    { name: "câu đơn, mỗi lựa chọn một lần", reuse: false, asChild: false, steps: EXCLUSIVE_STEPS },
    { name: "câu con của chùm, mỗi lựa chọn một lần", reuse: false, asChild: true, steps: EXCLUSIVE_STEPS },
    { name: "câu đơn, dùng lại lựa chọn", reuse: true, asChild: false, steps: REUSE_STEPS },
    { name: "câu con của chùm, dùng lại lựa chọn", reuse: true, asChild: true, steps: REUSE_STEPS },
  ])("$name: cùng chuỗi ghép, cùng thân gửi", async ({ reuse, asChild, steps }) => {
    const item = matchingItem(reuse);
    const legacy = await runLegacy(item, steps);
    const drag = await runDrag(item, steps, asChild);
    expect(drag).toEqual(legacy);
    expect(drag[0]).toEqual({ type: "MATCHING", pairs: { l1: steps[0]!.kind === "pair" ? steps[0]!.right : "" } });
    expect(drag.at(-1)).toEqual({ type: "MATCHING", pairs: {} });
  });

  it.each([false, true])("lượt dở của giao diện cũ hiện đúng cặp trong ô thả (câu con: %s)", async (asChild) => {
    renderPlayer(stateWith(matchingItem(false, { l2: "r3" }), { asChild }));
    await waitForBoard();
    expect(within(slotBox("l2")).getByText("Phương án C")).toBeInTheDocument();
    expect(slotBox("l1")).toHaveAttribute("data-slot-filled", "false");
    expect(card("r3")).toBeNull();
  });

  it("phím mũi tên trong bảng đổi focus, không chuyển câu", async () => {
    const user = userEvent.setup();
    const state = stateWith(matchingItem(false));
    state.parts![0]!.items!.push({ ...matchingItem(false), itemId: "m2", displayNo: 2 });
    renderPlayer(state);
    await waitForBoard();
    card("r1").focus();
    await user.keyboard("{ArrowRight}");
    expect(card("r2")).toHaveFocus();
    const current = document.querySelector('button[aria-current]');
    expect(current?.getAttribute("aria-label") ?? current?.textContent).toMatch(/^1/);
  });
});

function rect(left: number, top: number, width: number, height: number): DOMRect {
  return { x: left, y: top, left, top, right: left + width, bottom: top + height, width, height, toJSON: () => ({}) };
}

async function startMouseDrag() {
  vi.spyOn(document.querySelector("[data-matching-tray]")!, "getBoundingClientRect").mockReturnValue(rect(200, 0, 120, 160));
  vi.spyOn(card("r1"), "getBoundingClientRect").mockReturnValue(rect(208, 16, 104, 44));
  vi.spyOn(slotBox("l2"), "getBoundingClientRect").mockReturnValue(rect(10, 0, 100, 50));
  fireEvent.mouseDown(card("r1"), { button: 0, clientX: 220, clientY: 20 });
  fireEvent.mouseMove(document, { clientX: 230, clientY: 20 });
  await waitFor(() => expect(document.querySelector("[data-matching-drag-overlay]")).not.toBeNull());
  fireEvent.mouseMove(document, { clientX: 30, clientY: 10 });
}

const GRABS = [
  { grab: "bấm", hold: async () => fireEvent.click(card("r1")), release: () => fireEvent.click(slot("l2")) },
  { grab: "Enter", hold: async () => { card("r1").focus(); await userEvent.keyboard("{Enter}"); }, release: () => { slot("l2").focus(); fireEvent.click(slot("l2")); } },
  { grab: "kéo chuột", hold: startMouseDrag, release: () => fireEvent.mouseUp(document, { clientX: 30, clientY: 10 }) },
];

describe("Ghép đôi: khóa giữa thao tác không gửi yêu cầu lưu (T10 AC-3)", () => {
  it.each(GRABS)("đối chứng, $grab: không khóa thì thả ghi cặp", async ({ hold, release }) => {
    const { save } = renderPlayer(stateWith(matchingItem(false)));
    await waitForBoard();
    await hold();
    release();
    await waitFor(() => expect(sentAnswers(save)).toEqual([{ type: "MATCHING", pairs: { l2: "r1" } }]));
  });

  it.each(GRABS)("đồng hồ về 0 khi đang $grab, trước khi máy chủ đóng phần", async ({ hold, release }) => {
    // Trạng thái tải lại vẫn IN_PROGRESS: chỉ đồng hồ khóa bảng, đúng khoảng chờ máy chủ đóng phần.
    const { save } = renderPlayer(stateWith(matchingItem(false), { deadlineAt: "2026-11-21T10:00:04Z" }));
    await waitForBoard();
    await hold();
    await waitFor(() => expect(card("r1")).toBeDisabled(), { timeout: 8_000 });
    expect(document.querySelector("[data-matching-drag-overlay]")).toBeNull();
    release();
    await act(() => new Promise((resolve) => setTimeout(resolve, 1_000)));
    expect(sentAnswers(save)).toEqual([]);
    expect(slotBox("l2")).toHaveAttribute("data-slot-filled", "false");
  }, 15_000);

  it.each(GRABS)("phiên bị tiếp quản khi đang $grab: thẻ bị gỡ, không gửi yêu cầu", async ({ hold, release }) => {
    const slowTicks: (() => void)[] = [];
    const realSetInterval = window.setInterval.bind(window);
    vi.spyOn(window, "setInterval").mockImplementation(((fn: () => void, ms?: number) => {
      if ((ms ?? 0) >= 10_000) slowTicks.push(fn);
      return realSetInterval(fn, ms);
    }) as typeof window.setInterval);
    const { save } = renderPlayer(stateWith(matchingItem(false)), {
      sendHeartbeatFn: vi.fn(async () => {
        throw new ApiStatusError(409, "revoked", { code: "ATTEMPT_SESSION_REVOKED" });
      }),
    });
    await waitForBoard();
    await hold();
    const target = slot("l2");
    await act(async () => slowTicks.forEach((tick) => tick()));
    await waitFor(() => expect(document.querySelector("[data-matching-tray]")).toBeNull());
    fireEvent.click(target);
    if (slot("l2")) release();
    else fireEvent.mouseUp(document, { clientX: 30, clientY: 10 });
    await act(() => new Promise((resolve) => setTimeout(resolve, 200)));
    expect(sentAnswers(save)).toEqual([]);
  });

  it.each(GRABS)("tab chuyển sang chỉ xem khi đang $grab: bảng còn gắn nhưng khóa, giữ nguyên ô", async ({ hold, release }) => {
    let channel: TabLockChannel | null = null;
    let claimedPrimary = false;
    const claimEditSessionFn = vi.fn(async () => ({
      conflict: false as const,
      sessionId: "sess-1",
      serverNow: SERVER_NOW,
    }));
    const { save } = renderPlayer(stateWith(matchingItem(false, { l2: "r3" })), {
      claimEditSessionFn,
      createTabLockChannelFn: () => {
        channel = {
          onmessage: null,
          postMessage(message: unknown) {
            if ((message as { type?: string } | null)?.type === "OWNER_CLAIMED") {
              claimedPrimary = true;
            }
          },
          close() {},
        };
        return channel;
      },
    });
    await waitForBoard();
    await waitFor(() => expect(claimedPrimary).toBe(true));
    await waitFor(() => expect(claimEditSessionFn).toHaveBeenCalledTimes(1));
    await act(async () => {});
    expect(card("r1")).toBeEnabled();

    await hold();
    act(() => {
      channel?.onmessage?.({ data: { type: "FORCE_CLAIM", tabId: "other-tab" } } as MessageEvent<unknown>);
    });

    await waitFor(() => expect(card("r1")).toBeDisabled());
    expect(document.querySelector("[data-matching-tray]")).not.toBeNull();
    expect(card("r1")).toHaveAttribute("aria-pressed", "false");
    expect(document.querySelector("[data-matching-drag-overlay]")).toBeNull();

    release();
    await act(() => new Promise((resolve) => setTimeout(resolve, 1_000)));
    expect(save).not.toHaveBeenCalled();
    expect(within(slotBox("l2")).getByText("Phương án C")).toBeInTheDocument();
    expect(within(slotBox("l2")).queryByText("Phương án A")).toBeNull();
  });
});
