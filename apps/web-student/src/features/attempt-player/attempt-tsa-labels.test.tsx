import { screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { AttemptPlayer, type AttemptPlayerDeps } from "./attempt-player";
import type { AttemptStateResponse } from "./mappers";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/attempts/att-tsa-1",
}));

function makeDeps(state: AttemptStateResponse): AttemptPlayerDeps {
  return {
    loadAttemptStateFn: vi.fn(async () => state),
    claimEditSessionFn: vi.fn(async () => ({
      conflict: false as const,
      sessionId: "sess-tsa-1",
      serverNow: state.serverNow,
    })),
    sendHeartbeatFn: vi.fn(async () => ({
      serverNow: state.serverNow,
      state: "IN_PROGRESS" as const,
    })),
    saveAnswersFn: vi.fn(async () => ({
      results: [],
      serverNow: state.serverNow,
    })),
    finishPartFn: vi.fn(),
    submitAttemptFn: vi.fn(),
    confirmPartChoiceFn: vi.fn(),
    retryPartGenerationFn: vi.fn(),
    loadAfterStartChoicesFn: vi.fn(async () => []),
    loadAttemptSubjectsFn: vi.fn(async () => []),
    loadDraftsFn: vi.fn(async () => []),
    saveItemDraftFn: vi.fn(async () => undefined),
    deleteItemDraftFn: vi.fn(async () => undefined),
    saveAttemptMetaFn: vi.fn(async () => undefined),
    loadAttemptMetaFn: vi.fn(async () => null),
    clearAttemptDraftsFn: vi.fn(async () => undefined),
    loadAttemptStartContextFn: vi.fn(async () => null),
    saveAttemptStartContextFn: vi.fn(async () => undefined),
    startAttemptFn: vi.fn(),
    refreshSessionFn: vi.fn(async () => undefined),
    navigateFn: vi.fn(),
    createTabLockChannelFn: () => null,
  };
}

function buildStateFixture(withScoring: boolean): AttemptStateResponse {
  return {
    attemptId: "att-tsa-1",
    state: "IN_PROGRESS",
    navigationMode: "SEQUENTIAL",
    timing: "PER_PART",
    examName: "Đề TSA minh họa",
    serverNow: "2026-12-01T08:00:00Z",
    ...(withScoring
      ? {
          scoringPresentation: {
            wholeItem: ["TRUE_FALSE", "MATCHING"],
            matchingLabel: "DRAG_DROP",
          },
        }
      : {}),
    parts: [
      {
        ord: 1,
        partId: "p-math",
        partCode: "TSA_MATH",
        partName: "Tư duy Toán học",
        state: "OPEN",
        deadlineAt: "2026-12-01T09:00:00Z",
        items: [
          {
            itemId: "item-sc",
            displayNo: 1,
            unitCount: 1,
            content: "<p>Câu một lựa chọn</p>",
            questionType: "SINGLE_CHOICE",
            answerSeq: 0,
            flagged: false,
            questionBody: {
              type: "SINGLE_CHOICE",
              options: [
                { id: "o1", content: "<p>A</p>" },
                { id: "o2", content: "<p>B</p>" },
              ],
            },
          },
          {
            itemId: "item-tf",
            displayNo: 2,
            unitCount: 1,
            content: "<p>Câu đúng sai độc lập</p>",
            questionType: "TRUE_FALSE",
            answerSeq: 0,
            flagged: false,
            questionBody: {
              type: "TRUE_FALSE",
              statements: [
                { id: "s1", content: "<p>Mệnh đề 1</p>" },
                { id: "s2", content: "<p>Mệnh đề 2</p>" },
                { id: "s3", content: "<p>Mệnh đề 3</p>" },
              ],
            },
          },
          {
            itemId: "item-match",
            displayNo: 3,
            unitCount: 1,
            content: "<p>Câu ghép đôi độc lập</p>",
            questionType: "MATCHING",
            answerSeq: 0,
            flagged: false,
            questionBody: {
              type: "MATCHING",
              reuseRight: false,
              left: [{ id: "l1", content: "<p>Trái 1</p>" }],
              right: [
                { id: "r1", content: "<p>Phải 1</p>" },
                { id: "r2", content: "<p>Phải 2</p>" },
              ],
            },
          },
          {
            itemId: "item-set",
            displayNo: 4,
            unitCount: 2,
            questionType: "QUESTION_SET",
            questionBody: {
              type: "QUESTION_SET",
              passage: "<p>Ngữ liệu chung cho câu 4–5.</p>",
            },
          },
          {
            itemId: "item-set-tf",
            parentItemId: "item-set",
            displayNo: 4,
            unitCount: 1,
            content: "<p>Câu con đúng sai</p>",
            questionType: "TRUE_FALSE",
            answerSeq: 0,
            flagged: false,
            questionBody: {
              type: "TRUE_FALSE",
              statements: [
                { id: "cs1", content: "<p>Ý con 1</p>" },
                { id: "cs2", content: "<p>Ý con 2</p>" },
                { id: "cs3", content: "<p>Ý con 3</p>" },
              ],
            },
          },
          {
            itemId: "item-set-match",
            parentItemId: "item-set",
            displayNo: 5,
            unitCount: 1,
            content: "<p>Câu con kéo thả</p>",
            questionType: "MATCHING",
            answerSeq: 0,
            flagged: false,
            questionBody: {
              type: "MATCHING",
              reuseRight: false,
              left: [{ id: "cl1", content: "<p>Cặp con 1</p>" }],
              right: [
                { id: "cr1", content: "<p>Đích con 1</p>" },
                { id: "cr2", content: "<p>Đích con 2</p>" },
              ],
            },
          },
        ],
      },
    ],
  };
}

describe("AttemptPlayer nhãn Kéo thả và ghi chú trọn câu TSA", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("vi: state có scoringPresentation hiện Kéo thả và ghi chú trọn câu cho câu đơn lẫn câu con; thiếu thì giữ Ghép đôi", async () => {
    const tsaView = renderWithProviders(
      <AttemptPlayer attemptId="att-tsa-1" userId="user-1" deps={makeDeps(buildStateFixture(true))} />,
    );

    expect(await screen.findByText("Câu một lựa chọn")).toBeInTheDocument();
    expect(await screen.findAllByText("Kéo thả")).toHaveLength(2);
    expect(screen.queryByText("Ghép đôi")).not.toBeInTheDocument();
    expect(screen.getAllByText("Đúng trọn câu mới được điểm")).toHaveLength(4);

    const scSection = screen.getByText("Câu một lựa chọn").closest("section")!;
    expect(within(scSection).queryByText("Đúng trọn câu mới được điểm")).not.toBeInTheDocument();
    tsaView.unmount();

    const normalView = renderWithProviders(
      <AttemptPlayer attemptId="att-tsa-1" userId="user-1" deps={makeDeps(buildStateFixture(false))} />,
    );

    expect(await screen.findByText("Câu một lựa chọn")).toBeInTheDocument();
    expect(await screen.findAllByText("Ghép đôi")).toHaveLength(2);
    expect(screen.queryByText("Kéo thả")).not.toBeInTheDocument();
    expect(screen.queryByText("Đúng trọn câu mới được điểm")).not.toBeInTheDocument();
    normalView.unmount();
  });

  it("en: state có scoringPresentation hiện Drag and drop và ghi chú tiếng Anh", async () => {
    renderWithProviders(
      <AttemptPlayer attemptId="att-tsa-1" userId="user-1" deps={makeDeps(buildStateFixture(true))} />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByText("Câu một lựa chọn")).toBeInTheDocument();
    expect(await screen.findAllByText("Drag and drop")).toHaveLength(2);
    expect(screen.queryByText("Matching")).not.toBeInTheDocument();
    expect(screen.getAllByText("Full credit only when every part is correct")).toHaveLength(4);
  });
});
