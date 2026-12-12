import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import type { UsagePeriod, UsageRowData } from "./model";
import { UsagePanel } from "./usage-panel";

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

const SAMPLE_ROWS: UsageRowData[] = [
  {
    usageFeature: "EXPLANATION",
    model: "gpt-6.1-terra",
    calls: 8,
    inputTokens: 16000,
    outputTokens: 1200,
    unknownTokenCalls: 0,
    audioCalls: 0,
    audioSeconds: 0,
    audioUnreadableCalls: 0,
  },
  {
    usageFeature: "CONNECTION_TEST",
    model: "gpt-6.1-terra",
    calls: 1,
    inputTokens: 300,
    outputTokens: 10,
    unknownTokenCalls: 0,
    audioCalls: 0,
    audioSeconds: 0,
    audioUnreadableCalls: 0,
  },
  {
    usageFeature: "AUDIO_TRANSCRIPT",
    model: "scribe_v2",
    calls: 2,
    inputTokens: null,
    outputTokens: null,
    unknownTokenCalls: 2,
    audioCalls: 2,
    audioSeconds: 3,
    audioUnreadableCalls: 1,
  },
];

describe("UsagePanel (AC-8)", () => {
  it("hiển thị tổng giây âm thanh và cờ không đọc được thời lượng khi audioUnreadableCalls > 0", () => {
    const onPeriodChange = vi.fn();
    renderWithProviders(
      <UsagePanel
        period="TODAY"
        onPeriodChange={onPeriodChange}
        rows={SAMPLE_ROWS}
        loading={false}
        refreshing={false}
        error={false}
        onRetry={vi.fn()}
      />,
      { locale: "vi", messages: viMessages },
    );

    expect(screen.getByText("Giải thích")).toBeInTheDocument();
    expect(screen.getByText("Kiểm tra kết nối")).toBeInTheDocument();
    expect(screen.getByText("Chép lời âm thanh")).toBeInTheDocument();
    expect(screen.getByText("scribe_v2")).toBeInTheDocument();

    expect(screen.getAllByText("3 giây").length).toBeGreaterThanOrEqual(2);
    expect(screen.getAllByText("không đọc được thời lượng").length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText("16.000").length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText("1.200").length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText(/Không rõ token/i)).not.toBeInTheDocument();

    expect(screen.getAllByText("không rõ").length).toBeGreaterThanOrEqual(2);
    expect(screen.getAllByText("—").length).toBeGreaterThanOrEqual(2);
  });

  it("chuyển kỳ thống kê Hôm nay / 30 ngày / Toàn bộ gọi onPeriodChange đúng mã kỳ", async () => {
    const user = userEvent.setup();
    const calls: UsagePeriod[] = [];
    function ControlledUsage() {
      const [period, setPeriod] = useState<UsagePeriod>("TODAY");
      return (
        <UsagePanel
          period={period}
          onPeriodChange={(next) => {
            calls.push(next);
            setPeriod(next);
          }}
          rows={SAMPLE_ROWS}
          loading={false}
          refreshing={false}
          error={false}
          onRetry={vi.fn()}
        />
      );
    }
    renderWithProviders(<ControlledUsage />, { locale: "vi", messages: viMessages });

    await user.click(screen.getByRole("tab", { name: "30 ngày" }));
    await waitFor(() => {
      expect(screen.getByRole("tab", { name: "30 ngày" })).toHaveAttribute("aria-selected", "true");
    });

    await user.click(screen.getByRole("tab", { name: "Toàn bộ" }));
    await waitFor(() => {
      expect(screen.getByRole("tab", { name: "Toàn bộ" })).toHaveAttribute("aria-selected", "true");
    });
    expect(Array.from(new Set(calls))).toEqual(["D30", "ALL"]);
  });

  it("hiển thị trạng thái rỗng và lỗi có nút Thử lại", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    const { rerender } = renderWithProviders(
      <UsagePanel
        period="TODAY"
        onPeriodChange={vi.fn()}
        rows={[]}
        loading={false}
        refreshing={false}
        error={false}
        onRetry={onRetry}
      />,
      { locale: "vi", messages: viMessages },
    );

    expect(screen.getByText("Chưa có dữ liệu sử dụng")).toBeInTheDocument();

    rerender(
      <UsagePanel
        period="TODAY"
        onPeriodChange={vi.fn()}
        rows={[]}
        loading={false}
        refreshing={false}
        error={true}
        onRetry={onRetry}
      />,
    );

    expect(screen.getByText("Không tải được thống kê token")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("tách hai dòng cùng (usageFeature, model) khi có cả lời gọi rõ token và không rõ token (AC-10d)", () => {
    const splitRows: UsageRowData[] = [
      {
        usageFeature: "AUDIO_TRANSCRIPT",
        model: "whisper-1",
        calls: 1,
        inputTokens: 12,
        outputTokens: 3,
        unknownTokenCalls: 0,
        audioCalls: 1,
        audioSeconds: 42,
        audioUnreadableCalls: 0,
      },
      {
        usageFeature: "AUDIO_TRANSCRIPT",
        model: "whisper-1",
        calls: 2,
        inputTokens: null,
        outputTokens: null,
        unknownTokenCalls: 2,
        audioCalls: 2,
        audioSeconds: 42,
        audioUnreadableCalls: 1,
      },
    ];
    renderWithProviders(
      <UsagePanel
        period="TODAY"
        onPeriodChange={vi.fn()}
        rows={splitRows}
        loading={false}
        refreshing={false}
        error={false}
        onRetry={vi.fn()}
      />,
      { locale: "vi", messages: viMessages },
    );

    expect(screen.getAllByText("Chép lời âm thanh")).toHaveLength(2);
    expect(screen.getAllByText("whisper-1")).toHaveLength(2);
    expect(screen.getAllByText("84 giây").length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText("không đọc được thời lượng").length).toBeGreaterThanOrEqual(1);
  });

  it("bản tiếng Anh không lẫn dấu tiếng Việt, định dạng số theo chuẩn en và hiện đúng cờ unreadable duration", () => {
    const enRows: UsageRowData[] = [
      ...SAMPLE_ROWS.slice(0, 2),
      { ...SAMPLE_ROWS[2]!, audioSeconds: 1234.5 },
    ];
    const { container } = renderWithProviders(
      <UsagePanel
        period="D30"
        onPeriodChange={vi.fn()}
        rows={enRows}
        loading={false}
        refreshing={false}
        error={false}
        onRetry={vi.fn()}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(screen.getByText("Token usage")).toBeInTheDocument();
    expect(screen.getByText("Audio transcription")).toBeInTheDocument();
    expect(screen.getAllByText("16,000").length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText("1,200").length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByText("1,234.5 s").length).toBeGreaterThanOrEqual(2);
    expect(screen.getAllByText("unreadable duration").length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText(/Unknown tokens/i)).not.toBeInTheDocument();
    expect(VIETNAMESE_DIACRITIC_RE.test(container.textContent ?? "")).toBe(false);
  });

  it("hiển thị đúng nhãn tính năng ESSAY_DRAFT bằng tiếng Việt và tiếng Anh", () => {
    const essayRow: UsageRowData[] = [
      {
        usageFeature: "ESSAY_DRAFT",
        model: "gpt-6.1-terra",
        calls: 5,
        inputTokens: 4000,
        outputTokens: 600,
        unknownTokenCalls: 0,
        audioCalls: 0,
        audioSeconds: 0,
        audioUnreadableCalls: 0,
      },
    ];
    const { unmount } = renderWithProviders(
      <UsagePanel
        period="TODAY"
        onPeriodChange={vi.fn()}
        rows={essayRow}
        loading={false}
        refreshing={false}
        error={false}
        onRetry={vi.fn()}
      />,
      { locale: "vi", messages: viMessages },
    );
    expect(screen.getByText("Chấm nháp tự luận")).toBeInTheDocument();
    unmount();

    const { container } = renderWithProviders(
      <UsagePanel
        period="TODAY"
        onPeriodChange={vi.fn()}
        rows={essayRow}
        loading={false}
        refreshing={false}
        error={false}
        onRetry={vi.fn()}
      />,
      { locale: "en", messages: enMessages },
    );
    expect(screen.getByText("Essay draft grading")).toBeInTheDocument();
    expect(VIETNAMESE_DIACRITIC_RE.test(container.textContent ?? "")).toBe(false);
  });
});
