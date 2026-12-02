import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { AttemptPrepareResponse, AttemptStateResponse, StartAttemptResponse } from "./api";
import { PrepareView } from "./prepare-view";
import { PreparingScreen } from "./preparing-screen";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/prepare/ent-1",
}));

describe("PreparingScreen", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    window.localStorage.clear();
    window.sessionStorage.clear();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("hỏi lại trạng thái mỗi 1 giây, gọi onReady khi IN_PROGRESS; quá 90 giây hiện 'Hệ thống đang bận' và hỏi lại mỗi 5 giây (AC-3)", async () => {
    const onReady = vi.fn();
    const pollState = vi
      .fn<(id: string) => Promise<AttemptStateResponse>>()
      .mockResolvedValueOnce({
        attemptId: "att-1",
        state: "STARTING",
        serverNow: "2026-11-21T13:00:01Z",
      })
      .mockResolvedValueOnce({
        attemptId: "att-1",
        state: "IN_PROGRESS",
        serverNow: "2026-11-21T13:00:02Z",
      });

    const firstView = renderWithProviders(
      <PreparingScreen
        attemptId="att-1"
        examName="Đề luyện tập HSA FULL số 01"
        examKindLabel="HSA"
        scopeLabel="Bài thi FULL"
        firstPartName="Phần 1 · Toán học"
        firstPartDurationMinutes={75}
        pollState={pollState}
        onReady={onReady}
      />,
    );

    expect(screen.getByRole("heading", { level: 1, name: "Đang chuẩn bị đề" })).toBeInTheDocument();
    expect(screen.getByText("Chưa tính giờ")).toBeInTheDocument();
    expect(pollState).toHaveBeenCalledTimes(0);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(pollState).toHaveBeenCalledTimes(1);
    expect(onReady).not.toHaveBeenCalled();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(pollState).toHaveBeenCalledTimes(2);
    expect(onReady).toHaveBeenCalledWith("att-1");
    firstView.unmount();

    // Second scenario: stays STARTING past 90s and survives transient network error
    const slowPoll = vi.fn<(id: string) => Promise<AttemptStateResponse>>(async () => ({
      attemptId: "att-2",
      state: "STARTING",
      serverNow: "2026-11-21T13:02:00Z",
    }));
    slowPoll.mockRejectedValueOnce(new Error("transient network error"));

    renderWithProviders(
      <PreparingScreen
        attemptId="att-2"
        examName="Đề HSA"
        pollState={slowPoll}
        onReady={vi.fn()}
      />,
    );

    // Advance 89s -> 89 polls (1 every 1000ms), still in waiting state
    await act(async () => {
      await vi.advanceTimersByTimeAsync(89_000);
    });
    expect(slowPoll).toHaveBeenCalledTimes(89);
    expect(screen.getByRole("heading", { level: 1, name: "Đang chuẩn bị đề" })).toBeInTheDocument();

    // Advance to 90s -> 90th poll + switches to "Hệ thống đang bận"
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(slowPoll).toHaveBeenCalledTimes(90);
    expect(screen.getByRole("heading", { level: 1, name: "Hệ thống đang bận" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Về Bài thi của tôi" })).toHaveAttribute("href", "/home");

    // Verify 5000ms cadence: +4000ms should NOT fire a poll, +1000ms fires #91, +5000ms fires #92
    await act(async () => {
      await vi.advanceTimersByTimeAsync(4000);
    });
    expect(slowPoll).toHaveBeenCalledTimes(90);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(slowPoll).toHaveBeenCalledTimes(91);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(5000);
    });
    expect(slowPoll).toHaveBeenCalledTimes(92);
  });

  it("hiện lý do riêng cho từng mã ABORTED và nút Thử lại (AC-4)", async () => {
    const reasons = [
      ["GENERATION_FAILED", viMessages.attempt.abortReasons.GENERATION_FAILED],
      ["GENERATION_TIMEOUT", viMessages.attempt.abortReasons.GENERATION_TIMEOUT],
      ["GENERATION_BUSY", viMessages.attempt.abortReasons.GENERATION_BUSY],
      ["STALE_STARTING", viMessages.attempt.abortReasons.STALE_STARTING],
      ["AUDIO_ASSET_MISSING", viMessages.attempt.abortReasons.AUDIO_ASSET_MISSING],
      ["AUDIO_ASSET_INVALID", viMessages.attempt.abortReasons.AUDIO_ASSET_INVALID],
    ] as const;

    for (const [reason, message] of reasons) {
      const pollState = vi.fn(async (): Promise<AttemptStateResponse> => ({
        attemptId: `att-${reason}`,
        state: "ABORTED",
        abortReason: reason,
        retryable: true,
        serverNow: "2026-11-21T13:00:01Z",
      }));

      const view = renderWithProviders(
        <PreparingScreen
          attemptId={`att-${reason}`}
          examName="Đề thử nghiệm"
          pollState={pollState}
          onReady={vi.fn()}
          onRetry={vi.fn()}
        />,
      );

      await act(async () => {
        await vi.advanceTimersByTimeAsync(1000);
      });

      expect(screen.getByRole("heading", { level: 1, name: "Chưa chuẩn bị được đề" })).toBeInTheDocument();
      expect(screen.getByText(message)).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Thử lại" })).toBeInTheDocument();
      view.unmount();
    }
  });

  it("bấm Thử lại gửi Idempotency-Key mới qua startAttempt và chuyển sang lượt mới (AC-4)", async () => {
    vi.useRealTimers();
    const user = userEvent.setup();

    const prepare: AttemptPrepareResponse = {
      entitlementId: "ent-retry",
      examId: "exam-1",
      examCode: "HSA-FULL-01",
      examName: "Đề luyện tập HSA FULL số 01",
      examKind: { id: "k1", code: "HSA", nameVi: "HSA", nameEn: "HSA" },
      scope: "FULL",
      buildMode: "STANDARD",
      timing: "PER_PART",
      durationMinutes: 195,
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
          durationMinutes: 75,
          questionCount: 50,
          maxPoints: 50,
        },
      ],
      afterStartChoices: [],
      answerFormats: ["SINGLE_CHOICE"],
    };

    const startCalls: Array<{ body: unknown; idempotencyKey: string }> = [];
    const onStartAttempt = vi.fn(
      async (body: unknown, idempotencyKey: string): Promise<StartAttemptResponse> => {
        startCalls.push({ body, idempotencyKey });
        const attemptId = startCalls.length === 1 ? "att-first" : "att-second";
        return {
          attemptId,
          state: startCalls.length === 1 ? "ABORTED" : "STARTING",
          abortReason: startCalls.length === 1 ? "GENERATION_FAILED" : undefined,
          resumed: false,
          retryable: startCalls.length === 1,
        };
      },
    );

    const pollAttemptState = vi.fn(async (attemptId: string): Promise<AttemptStateResponse> => ({
      attemptId,
      state: "IN_PROGRESS",
      serverNow: "2026-11-21T13:01:00Z",
    }));

    const navigate = vi.fn();

    renderWithProviders(
      <PrepareView
        entitlementId="ent-retry"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => prepare}
        onStartAttempt={onStartAttempt}
        pollAttemptState={pollAttemptState}
        navigate={navigate}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Bắt đầu bài thi" }));
    expect(await screen.findByRole("heading", { level: 1, name: "Chưa chuẩn bị được đề" })).toBeInTheDocument();
    expect(screen.getByText(viMessages.attempt.abortReasons.GENERATION_FAILED)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Thử lại" }));

    await waitFor(() => expect(startCalls).toHaveLength(2));
    expect(startCalls[0]!.idempotencyKey).toBeTruthy();
    expect(startCalls[1]!.idempotencyKey).toBeTruthy();
    expect(startCalls[1]!.idempotencyKey).not.toBe(startCalls[0]!.idempotencyKey);
    expect(await screen.findByRole("heading", { level: 1, name: "Đang chuẩn bị đề" })).toBeInTheDocument();
  });

  const VIETNAMESE_DIACRITIC_RE =
    /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

  it.each([
    {
      locale: "vi" as const,
      messages: viMessages,
      expectedShortageText: "Đề chưa đủ câu ở Tư duy Toán học · vị trí 26. Lượt của bạn không bị trừ.",
      expectedNoDeductionPart: "không bị trừ",
      expectedRefundPart: viMessages.attempt.waiting.failedRefundNote,
      retryLabel: "Thử lại",
    },
    {
      locale: "en" as const,
      messages: enMessages,
      expectedShortageText:
        "This exam is short of questions at Tư duy Toán học · position 26. Your attempt was not deducted.",
      expectedNoDeductionPart: "not deducted",
      expectedRefundPart: enMessages.attempt.waiting.failedRefundNote,
      retryLabel: "Try again",
    },
  ])(
    "tách biệt 3 thông điệp lỗi (shortage, timeout, lỗi chung), không trừ lượt, có role/tên truy cập và nút thử lại ($locale, R-11, AC-57)",
    async ({ locale, messages, expectedShortageText, expectedNoDeductionPart, expectedRefundPart, retryLabel }) => {
      vi.useRealTimers();
      const user = userEvent.setup();

      const observedTexts: string[] = [];

      // (a) GENERATION_FAILED có shortage (position ưu tiên hơn rowNo)
      const retryShortage = vi.fn();
      const shortageView = renderWithProviders(
        <PreparingScreen
          attemptId={`att-shortage-${locale}`}
          examName="Đề TSA mẫu"
          initialState="ABORTED"
          initialAbortReason="GENERATION_FAILED"
          initialShortage={{ partName: "Tư duy Toán học", rowNo: 26, position: 26 }}
          onReady={vi.fn()}
          onRetry={retryShortage}
        />,
        { locale, messages },
      );

      const shortageAlert = screen.getByRole("alert", { name: messages.attempt.shortage.reasonLabel });
      const shortageText = shortageAlert.textContent ?? "";
      expect(shortageText).toBe(expectedShortageText);
      expect(shortageText).toContain(expectedNoDeductionPart);
      observedTexts.push(shortageText);

      if (locale === "en") {
        const examPart = shortageAlert.querySelector("[data-exam-content]");
        expect(examPart).toHaveTextContent("Tư duy Toán học");
        const clone = shortageView.container.cloneNode(true) as HTMLElement;
        for (const node of clone.querySelectorAll("[data-exam-content]")) {
          node.remove();
        }
        expect(VIETNAMESE_DIACRITIC_RE.test(clone.textContent ?? "")).toBe(false);
      }

      await user.click(screen.getByRole("button", { name: retryLabel }));
      expect(retryShortage).toHaveBeenCalledTimes(1);
      shortageView.unmount();

      // (b) GENERATION_TIMEOUT (kể cả khi có dữ liệu shortage lạc cũng không được hiện thiếu câu)
      const retryTimeout = vi.fn();
      const timeoutView = renderWithProviders(
        <PreparingScreen
          attemptId={`att-timeout-${locale}`}
          examName="Đề TSA mẫu"
          initialState="ABORTED"
          initialAbortReason="GENERATION_TIMEOUT"
          initialShortage={{ partName: "Tư duy Toán học", position: 26 }}
          onReady={vi.fn()}
          onRetry={retryTimeout}
        />,
        { locale, messages },
      );

      const timeoutAlert = screen.getByRole("alert", { name: messages.attempt.shortage.reasonLabel });
      const timeoutText = timeoutAlert.textContent ?? "";
      expect(timeoutText).toContain(messages.attempt.abortReasons.GENERATION_TIMEOUT);
      expect(timeoutText).toContain(expectedRefundPart);
      expect(timeoutText).not.toMatch(/thiếu câu|chưa đủ câu|short of questions|vị trí|position/i);
      observedTexts.push(timeoutText);

      await user.click(screen.getByRole("button", { name: retryLabel }));
      expect(retryTimeout).toHaveBeenCalledTimes(1);
      timeoutView.unmount();

      // (c) GENERATION_FAILED không shortage
      const retryGeneric = vi.fn();
      const genericView = renderWithProviders(
        <PreparingScreen
          attemptId={`att-generic-${locale}`}
          examName="Đề TSA mẫu"
          initialState="ABORTED"
          initialAbortReason="GENERATION_FAILED"
          onReady={vi.fn()}
          onRetry={retryGeneric}
        />,
        { locale, messages },
      );

      const genericAlert = screen.getByRole("alert", { name: messages.attempt.shortage.reasonLabel });
      const genericText = genericAlert.textContent ?? "";
      expect(genericText).toContain(messages.attempt.abortReasons.GENERATION_FAILED);
      expect(genericText).toContain(expectedRefundPart);
      expect(genericText).not.toMatch(/thiếu câu|chưa đủ câu|short of questions|vị trí|position/i);
      observedTexts.push(genericText);

      await user.click(screen.getByRole("button", { name: retryLabel }));
      expect(retryGeneric).toHaveBeenCalledTimes(1);
      genericView.unmount();

      // Cả 3 thông điệp khác nhau từng đôi
      expect(new Set(observedTexts).size).toBe(3);
    },
  );

  it("nhận nhãn shortage từ phản hồi poll GET state ABORTED và gọi onRetry khi bấm Thử lại", async () => {
    const onRetry = vi.fn();
    const pollState = vi.fn(async (): Promise<AttemptStateResponse> => ({
      attemptId: "att-poll-shortage",
      state: "ABORTED",
      abortReason: "GENERATION_FAILED",
      retryable: true,
      serverNow: "2026-12-02T10:00:01Z",
      shortage: {
        partName: "Tư duy Toán học",
        position: 26,
      },
    }));

    renderWithProviders(
      <PreparingScreen
        attemptId="att-poll-shortage"
        examName="Đề TSA chuẩn"
        pollState={pollState}
        onReady={vi.fn()}
        onRetry={onRetry}
      />,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });

    const alertBox = screen.getByRole("alert", { name: viMessages.attempt.shortage.reasonLabel });
    expect(alertBox).toHaveTextContent("Đề chưa đủ câu ở Tư duy Toán học · vị trí 26. Lượt của bạn không bị trừ.");

    vi.useRealTimers();
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("ghép nhãn có subjectName và rowNo hoặc chỉ subjectName (bảng chuyên đề), bọc data-exam-content ở vi và en", () => {
    vi.useRealTimers();

    for (const [locale, messages] of [
      ["vi", viMessages],
      ["en", enMessages],
    ] as const) {
      const rowView = renderWithProviders(
        <PreparingScreen
          attemptId={`att-row-${locale}`}
          examName="Đề TSA mẫu"
          initialState="ABORTED"
          initialAbortReason="GENERATION_FAILED"
          initialShortage={{
            partName: "Tư duy Khoa học",
            subjectName: "Hóa học",
            rowNo: 3,
          }}
          onReady={vi.fn()}
          onRetry={vi.fn()}
        />,
        { locale, messages },
      );

      const rowAlert = screen.getByRole("alert", { name: messages.attempt.shortage.reasonLabel });
      expect(rowAlert.textContent).toBe(
        locale === "vi"
          ? "Đề chưa đủ câu ở Tư duy Khoa học · Hóa học · dòng 3. Lượt của bạn không bị trừ."
          : "This exam is short of questions at Tư duy Khoa học · Hóa học · row 3. Your attempt was not deducted.",
      );
      const examNodes = Array.from(rowAlert.querySelectorAll("[data-exam-content]")).map((el) => el.textContent);
      expect(examNodes).toEqual(["Tư duy Khoa học", "Hóa học"]);

      if (locale === "en") {
        const clone = rowView.container.cloneNode(true) as HTMLElement;
        for (const node of clone.querySelectorAll("[data-exam-content]")) {
          node.remove();
        }
        expect(VIETNAMESE_DIACRITIC_RE.test(clone.textContent ?? "")).toBe(false);
      }
      rowView.unmount();

      const subjectOnlyView = renderWithProviders(
        <PreparingScreen
          attemptId={`att-subject-${locale}`}
          examName="Đề TSA mẫu"
          initialState="ABORTED"
          initialAbortReason="GENERATION_FAILED"
          initialShortage={{
            partName: "Tư duy Khoa học",
            subjectName: "Vật lý",
          }}
          onReady={vi.fn()}
          onRetry={vi.fn()}
        />,
        { locale, messages },
      );

      const subjectAlert = screen.getByRole("alert", { name: messages.attempt.shortage.reasonLabel });
      expect(subjectAlert.textContent).toBe(
        locale === "vi"
          ? "Đề chưa đủ câu ở Tư duy Khoa học · Vật lý. Lượt của bạn không bị trừ."
          : "This exam is short of questions at Tư duy Khoa học · Vật lý. Your attempt was not deducted.",
      );
      const subjectNodes = Array.from(subjectAlert.querySelectorAll("[data-exam-content]")).map(
        (el) => el.textContent,
      );
      expect(subjectNodes).toEqual(["Tư duy Khoa học", "Vật lý"]);
      subjectOnlyView.unmount();
    }
  });

  it("PrepareView truyền shortage từ phản hồi POST start ABORTED vào PreparingScreen và gửi lại khi bấm Thử lại", async () => {
    vi.useRealTimers();
    const user = userEvent.setup();

    const prepare: AttemptPrepareResponse = {
      entitlementId: "ent-tsa-shortage",
      examId: "exam-tsa-1",
      examCode: "TSA-FULL-01",
      examName: "Đề TSA chuẩn",
      examKind: { id: "k-tsa", code: "TSA", nameVi: "TSA", nameEn: "TSA" },
      scope: "FULL",
      buildMode: "STANDARD",
      timing: "PER_PART",
      durationMinutes: 150,
      navigationMode: "SEQUENTIAL",
      attemptsLeft: 1,
      servingStatus: "PUBLISHED",
      omittedGroups: [],
      parts: [
        {
          partCode: "TOAN",
          ord: 0,
          name: "Tư duy Toán học",
          required: true,
          choiceTiming: "NONE",
          durationMinutes: 60,
          questionCount: 40,
          maxPoints: 40,
        },
      ],
      afterStartChoices: [],
      answerFormats: ["SINGLE_CHOICE"],
    };

    const idempotencyKeys: string[] = [];
    const onStartAttempt = vi.fn(
      async (_body: unknown, idempotencyKey: string): Promise<StartAttemptResponse> => {
        idempotencyKeys.push(idempotencyKey);
        if (idempotencyKeys.length === 1) {
          return {
            attemptId: "att-tsa-abort",
            state: "ABORTED",
            abortReason: "GENERATION_FAILED",
            resumed: false,
            retryable: true,
            shortage: {
              partName: "Tư duy Toán học",
              position: 26,
            },
          };
        }
        return {
          attemptId: "att-tsa-retry",
          state: "STARTING",
          resumed: false,
          retryable: false,
        };
      },
    );

    renderWithProviders(
      <PrepareView
        entitlementId="ent-tsa-shortage"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => prepare}
        onStartAttempt={onStartAttempt}
        pollAttemptState={async (attemptId) => ({
          attemptId,
          state: "IN_PROGRESS",
          serverNow: "2026-12-02T10:01:00Z",
        })}
        navigate={vi.fn()}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Bắt đầu bài thi" }));
    const alertBox = await screen.findByRole("alert", { name: viMessages.attempt.shortage.reasonLabel });
    expect(alertBox).toHaveTextContent("Đề chưa đủ câu ở Tư duy Toán học · vị trí 26. Lượt của bạn không bị trừ.");

    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(idempotencyKeys).toHaveLength(2));
    expect(idempotencyKeys[1]).not.toBe(idempotencyKeys[0]);
    expect(await screen.findByRole("heading", { level: 1, name: "Đang chuẩn bị đề" })).toBeInTheDocument();
  });

  it("lượt mới sau Thử lại (STARTING rồi ABORTED GENERATION_TIMEOUT) không còn nhãn thiếu câu của lượt trước", async () => {
    vi.useRealTimers();
    const user = userEvent.setup();

    const prepare: AttemptPrepareResponse = {
      entitlementId: "ent-tsa-retry-timeout",
      examId: "exam-tsa-1",
      examCode: "TSA-FULL-01",
      examName: "Đề TSA chuẩn",
      examKind: { id: "k-tsa", code: "TSA", nameVi: "TSA", nameEn: "TSA" },
      scope: "FULL",
      buildMode: "STANDARD",
      timing: "PER_PART",
      durationMinutes: 150,
      navigationMode: "SEQUENTIAL",
      attemptsLeft: 2,
      servingStatus: "PUBLISHED",
      omittedGroups: [],
      parts: [
        {
          partCode: "TOAN",
          ord: 0,
          name: "Tư duy Toán học",
          required: true,
          choiceTiming: "NONE",
          durationMinutes: 60,
          questionCount: 40,
          maxPoints: 40,
        },
      ],
      afterStartChoices: [],
      answerFormats: ["SINGLE_CHOICE"],
    };

    const idempotencyKeys: string[] = [];
    const onStartAttempt = vi.fn(
      async (_body: unknown, idempotencyKey: string): Promise<StartAttemptResponse> => {
        idempotencyKeys.push(idempotencyKey);
        if (idempotencyKeys.length === 1) {
          return {
            attemptId: "att-tsa-prev",
            state: "ABORTED",
            abortReason: "GENERATION_FAILED",
            resumed: false,
            retryable: true,
            shortage: {
              partName: "Tư duy Toán học",
              position: 26,
            },
          };
        }
        return {
          attemptId: "att-tsa-next",
          state: "STARTING",
          resumed: false,
          retryable: false,
        };
      },
    );

    const pollAttemptState = vi.fn(async (attemptId: string): Promise<AttemptStateResponse> => ({
      attemptId,
      state: "ABORTED",
      abortReason: "GENERATION_TIMEOUT",
      retryable: true,
      serverNow: "2026-12-02T10:02:00Z",
    }));

    renderWithProviders(
      <PrepareView
        entitlementId="ent-tsa-retry-timeout"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => prepare}
        onStartAttempt={onStartAttempt}
        pollAttemptState={pollAttemptState}
        navigate={vi.fn()}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Bắt đầu bài thi" }));
    const firstAlert = await screen.findByRole("alert", { name: viMessages.attempt.shortage.reasonLabel });
    expect(firstAlert).toHaveTextContent("Đề chưa đủ câu ở Tư duy Toán học · vị trí 26. Lượt của bạn không bị trừ.");

    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(idempotencyKeys).toHaveLength(2));
    expect(idempotencyKeys[1]).not.toBe(idempotencyKeys[0]);

    expect(await screen.findByRole("heading", { level: 1, name: "Đang chuẩn bị đề" })).toBeInTheDocument();
    expect(screen.queryByRole("alert")).toBeNull();
    expect(screen.queryByText(/Đề chưa đủ câu|vị trí 26/)).toBeNull();

    await waitFor(() => expect(pollAttemptState).toHaveBeenCalledWith("att-tsa-next"), { timeout: 3000 });
    const nextAlert = await screen.findByRole(
      "alert",
      { name: viMessages.attempt.shortage.reasonLabel },
      { timeout: 3000 },
    );
    expect(nextAlert).toHaveTextContent(viMessages.attempt.abortReasons.GENERATION_TIMEOUT);
    expect(nextAlert).toHaveTextContent(viMessages.attempt.waiting.failedRefundNote);
    expect(nextAlert.textContent).not.toMatch(/Đề chưa đủ câu|vị trí 26|Tư duy Toán học/);
  });
});
