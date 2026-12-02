import { screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { AttemptPlayer, type AttemptPlayerDeps } from "./attempt-player";
import type { AttemptStateResponse } from "./mappers";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/attempts/att-shortage-1",
}));

function makeDeps(state: AttemptStateResponse): AttemptPlayerDeps {
  return {
    loadAttemptStateFn: vi.fn(async () => state),
    claimEditSessionFn: vi.fn(),
    sendHeartbeatFn: vi.fn(),
    saveAnswersFn: vi.fn(),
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

function buildAbortedShortageState(
  shortage: NonNullable<AttemptStateResponse["shortage"]>,
): AttemptStateResponse {
  return {
    attemptId: "att-shortage-1",
    state: "ABORTED",
    abortReason: "GENERATION_FAILED",
    retryable: true,
    shortage,
    navigationMode: "SEQUENTIAL",
    timing: "PER_PART",
    examName: "Đề TSA minh họa",
    serverNow: "2026-12-02T10:00:00Z",
    parts: [],
  };
}

const CASES = [
  {
    name: "vi với shortage có position",
    locale: "vi" as const,
    messages: viMessages,
    shortage: { partName: "Tư duy Toán học", position: 26 },
    expectedText: "Đề chưa đủ câu ở Tư duy Toán học · vị trí 26. Lượt của bạn không bị trừ.",
  },
  {
    name: "en với shortage có position",
    locale: "en" as const,
    messages: enMessages,
    shortage: { partName: "Tư duy Toán học", position: 26 },
    expectedText:
      "This exam is short of questions at Tư duy Toán học · position 26. Your attempt was not deducted.",
  },
  {
    name: "vi với shortage có rowNo",
    locale: "vi" as const,
    messages: viMessages,
    shortage: { partName: "Tư duy Đọc hiểu", rowNo: 3 },
    expectedText: "Đề chưa đủ câu ở Tư duy Đọc hiểu · dòng 3. Lượt của bạn không bị trừ.",
  },
  {
    name: "en với shortage có rowNo",
    locale: "en" as const,
    messages: enMessages,
    shortage: { partName: "Tư duy Đọc hiểu", rowNo: 3 },
    expectedText:
      "This exam is short of questions at Tư duy Đọc hiểu · row 3. Your attempt was not deducted.",
  },
] as const;

describe("AttemptPlayer mở thẳng URL lượt ABORTED có shortage (D-125)", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  for (const tc of CASES) {
    it(`${tc.name}: hiện đúng thông điệp thiếu câu và không rơi về lỗi chung GENERATION_FAILED`, async () => {
      const state = buildAbortedShortageState(tc.shortage);
      renderWithProviders(
        <AttemptPlayer attemptId="att-shortage-1" userId="user-shortage-1" deps={makeDeps(state)} />,
        { locale: tc.locale, messages: tc.messages },
      );

      const alertBox = await screen.findByRole("alert", {
        name: tc.messages.attempt.shortage.reasonLabel,
      });
      expect(alertBox).toHaveTextContent(tc.expectedText);
      expect(alertBox).not.toHaveTextContent(tc.messages.attempt.abortReasons.GENERATION_FAILED);
    });
  }
});
