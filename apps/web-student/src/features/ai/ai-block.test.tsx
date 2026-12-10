import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { AiBlock, formatAiTimestamp } from "./ai-block";
import { buildAiFeedbackHref } from "./ai-feedback-link";
import type { AiBlockState, AiFailureReason, AiOutput } from "./types";

const SAMPLE_OUTPUT: AiOutput<string> = {
  id: "11111111-1111-4111-8111-111111111111",
  createdAt: "2026-12-08T07:30:00Z",
  content: "Công sai bằng 3. Từ số hạng đầu đến số hạng thứ năm có bốn bước.",
  underReview: false,
};

const NEW_OUTPUT: AiOutput<string> = {
  id: "22222222-2222-4222-8222-222222222222",
  createdAt: "2026-12-09T02:15:00Z",
  content: "Bản giải thích mới sau khi cập nhật.",
  underReview: true,
};

describe("AiBlock", () => {
  it("định dạng thời điểm theo giờ Việt Nam (dd/MM/yyyy · HH:mm)", () => {
    expect(formatAiTimestamp("2026-12-08T07:30:00Z")).toBe("08/12/2026 · 14:30");
    expect(formatAiTimestamp("2026-12-08T17:05:00Z")).toBe("09/12/2026 · 00:05");
  });

  it.each<{ name: string; state: AiBlockState<string> }>([
    { name: "Hidden", state: { kind: "Hidden" } },
    { name: "NoBenefit", state: { kind: "NoBenefit" } },
    { name: "MediaUnsupported", state: { kind: "MediaUnsupported" } },
  ])("AC-1: trạng thái $name không vẽ khối AI và không có nút tạo", ({ state }) => {
    const onCreate = vi.fn();
    const onOpen = vi.fn();
    const { container } = renderWithProviders(
      <AiBlock
        state={state}
        title="Giải thích của AI"
        onCreate={onCreate}
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );

    expect(container).toBeEmptyDOMElement();
    expect(onCreate).not.toHaveBeenCalled();
    expect(onOpen).not.toHaveBeenCalled();
  });

  it.each<{
    name: string;
    state: AiBlockState<string>;
    expectedText: string[];
    expectedButton?: string;
    absentText?: string[];
    liveMessage: string;
    showsOutput: boolean;
  }>([
    {
      name: "Creatable",
      state: { kind: "Creatable" },
      expectedText: ["Chưa có nội dung AI cho mục này."],
      expectedButton: "Tạo nội dung AI",
      liveMessage: "",
      showsOutput: false,
    },
    {
      name: "Generating (chưa có bản cũ)",
      state: { kind: "Generating" },
      expectedText: ["AI đang soạn nội dung, chờ trong giây lát…"],
      absentText: ["Đang cập nhật", "Thử lại"],
      liveMessage: "AI đang soạn nội dung, chờ trong giây lát…",
      showsOutput: false,
    },
    {
      name: "Generating (có bản cũ)",
      state: { kind: "Generating", previous: SAMPLE_OUTPUT },
      expectedText: ["Đang cập nhật", SAMPLE_OUTPUT.content, "Bản ngày 08/12/2026 · 14:30"],
      absentText: ["AI đang soạn nội dung, chờ trong giây lát…", "Thử lại"],
      liveMessage: "Đang cập nhật",
      showsOutput: true,
    },
    {
      name: "Failed TIMEOUT (chưa có bản cũ)",
      state: { kind: "Failed", failure: "TIMEOUT" },
      expectedText: ["Lỗi dịch vụ"],
      expectedButton: "Thử lại",
      absentText: [SAMPLE_OUTPUT.content],
      liveMessage: "Lỗi dịch vụ",
      showsOutput: false,
    },
    {
      name: "Failed INVALID_RESULT (có bản cũ)",
      state: { kind: "Failed", failure: "INVALID_RESULT", previous: SAMPLE_OUTPUT },
      expectedText: ["Không cập nhật được", SAMPLE_OUTPUT.content, "Bản ngày 08/12/2026 · 14:30"],
      expectedButton: "Thử lại",
      liveMessage: "Không cập nhật được",
      showsOutput: true,
    },
    {
      name: "Ready",
      state: { kind: "Ready", output: SAMPLE_OUTPUT },
      expectedText: [SAMPLE_OUTPUT.content, "Bản ngày 08/12/2026 · 14:30"],
      absentText: ["Đang cập nhật", "Thử lại", "Nội dung câu này đang được kiểm tra lại"],
      liveMessage: "Nội dung AI đã sẵn sàng",
      showsOutput: true,
    },
    {
      name: "Outdated (refresh=CREATE)",
      state: { kind: "Outdated", previous: SAMPLE_OUTPUT, refresh: "CREATE" },
      expectedText: ["Đang cập nhật", SAMPLE_OUTPUT.content, "Bản ngày 08/12/2026 · 14:30"],
      absentText: ["Thử lại"],
      liveMessage: "Đang cập nhật",
      showsOutput: true,
    },
    {
      name: "Outdated (refresh=NONE)",
      state: { kind: "Outdated", previous: SAMPLE_OUTPUT, refresh: "NONE" },
      expectedText: [SAMPLE_OUTPUT.content, "Bản ngày 08/12/2026 · 14:30"],
      absentText: ["Đang cập nhật", "Thử lại", "Tạo nội dung AI"],
      liveMessage: "",
      showsOutput: true,
    },
    {
      name: "Paused",
      state: { kind: "Paused" },
      expectedText: ["Tính năng AI tạm ngưng", "Chưa có bản nội dung AI."],
      absentText: ["Tạo nội dung AI", "Thử lại"],
      liveMessage: "Tính năng AI tạm ngưng",
      showsOutput: false,
    },
    {
      name: "NotEnoughData",
      state: {
        kind: "NotEnoughData",
        reasons: [
          "18/25 câu khác nhau qua 2 lượt, cần thêm 7 câu mới.",
          "Mạch Xác suất có 3/5 câu, cần thêm 2 câu.",
        ],
      },
      expectedText: [
        "Chưa đủ dữ liệu",
        "18/25 câu khác nhau qua 2 lượt, cần thêm 7 câu mới.",
        "Mạch Xác suất có 3/5 câu, cần thêm 2 câu.",
      ],
      absentText: ["Tạo nội dung AI", "Thử lại"],
      liveMessage: "Chưa đủ dữ liệu",
      showsOutput: false,
    },
  ])(
    "AC-1 & AC-5: trạng thái $name vẽ đúng chữ, nút và LiveStatus theo D-06, D-09",
    async ({ state, expectedText, expectedButton, absentText, liveMessage, showsOutput }) => {
      const user = userEvent.setup();
      const onCreate = vi.fn();
      const onRetry = vi.fn();

      renderWithProviders(
        <AiBlock
          state={state}
          title="Giải thích của AI"
          onCreate={onCreate}
          onRetry={onRetry}
          renderContent={(output) => <p>{output.content}</p>}
          reportHref={(id) => buildAiFeedbackHref(id, "/history")}
        />,
      );

      expect(screen.getByRole("heading", { name: "Giải thích của AI" })).toBeVisible();

      for (const text of expectedText) {
        expect(screen.getAllByText(text).length).toBeGreaterThan(0);
      }
      for (const text of absentText ?? []) {
        expect(screen.queryByText(text)).not.toBeInTheDocument();
      }

      const liveStatus = screen.getByRole("status");
      expect(liveStatus).toHaveTextContent(liveMessage);

      if (expectedButton) {
        const button = screen.getByRole("button", { name: expectedButton });
        await user.click(button);
        if (expectedButton === "Tạo nội dung AI") {
          expect(onCreate).toHaveBeenCalledTimes(1);
        } else {
          expect(onRetry).toHaveBeenCalledTimes(1);
        }
      } else {
        expect(screen.queryByRole("button")).not.toBeInTheDocument();
      }

      if (showsOutput) {
        const reportLink = screen.getByRole("link", { name: "Báo nội dung AI chưa đúng" });
        expect(reportLink).toHaveAttribute(
          "href",
          buildAiFeedbackHref(SAMPLE_OUTPUT.id, "/history"),
        );
      } else {
        expect(screen.queryByRole("link")).not.toBeInTheDocument();
      }
    },
  );

  it.each<AiFailureReason>([
    "TIMEOUT",
    "PROVIDER_UNAVAILABLE",
    "INVALID_RESULT",
    "SOURCE_UNAVAILABLE",
  ])("AC-1: mọi mã lỗi %s khi chưa có bản cũ đều hiện Lỗi dịch vụ + Thử lại", (failure) => {
    renderWithProviders(
      <AiBlock<string>
        state={{ kind: "Failed", failure }}
        title="Giải thích của AI"
        onRetry={vi.fn()}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );

    expect(screen.getAllByText("Lỗi dịch vụ").length).toBeGreaterThan(0);
    expect(screen.getByRole("button", { name: "Thử lại" })).toBeVisible();
  });

  it("hiện dòng kiểm tra lại khi underReview = true", () => {
    renderWithProviders(
      <AiBlock
        state={{ kind: "Ready", output: NEW_OUTPUT }}
        title="Giải thích của AI"
        renderContent={(output) => <p>{output.content}</p>}
        reportHref={buildAiFeedbackHref(NEW_OUTPUT.id)}
      />,
    );

    expect(screen.getByText("Nội dung câu này đang được kiểm tra lại")).toBeVisible();
    expect(screen.getByText("Bản ngày 09/12/2026 · 09:15")).toBeVisible();
  });

  it("hiện hành động tiêu đề (headerAction) khi truyền từ màn gọi", async () => {
    const user = userEvent.setup();
    const onCollapse = vi.fn();

    renderWithProviders(
      <AiBlock
        state={{ kind: "Ready", output: SAMPLE_OUTPUT }}
        title="Giải thích của AI"
        headerAction={
          <button type="button" onClick={onCollapse}>
            Thu gọn
          </button>
        }
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );

    await user.click(screen.getByRole("button", { name: "Thu gọn" }));
    expect(onCollapse).toHaveBeenCalledTimes(1);
  });

  it("AC-4: gọi onOpen đúng một lần mỗi outputId khi mở nội dung, không gọi lại khi polling đổi trạng thái", () => {
    const onOpen = vi.fn();
    const { rerender } = renderWithProviders(
      <AiBlock<string>
        state={{ kind: "Generating" }}
        title="Nhận xét của AI"
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    expect(onOpen).not.toHaveBeenCalled();

    rerender(
      <AiBlock
        state={{ kind: "Ready", output: { ...SAMPLE_OUTPUT } }}
        title="Nhận xét của AI"
        open={false}
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    expect(onOpen).not.toHaveBeenCalled();

    rerender(
      <AiBlock
        state={{ kind: "Ready", output: { ...SAMPLE_OUTPUT } }}
        title="Nhận xét của AI"
        open
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    expect(onOpen).toHaveBeenCalledTimes(1);
    expect(onOpen).toHaveBeenCalledWith(SAMPLE_OUTPUT.id);

    rerender(
      <AiBlock
        state={{ kind: "Outdated", previous: { ...SAMPLE_OUTPUT }, refresh: "CREATE" }}
        title="Nhận xét của AI"
        open
        onOpen={(id) => onOpen(id)}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    rerender(
      <AiBlock
        state={{ kind: "Generating", previous: { ...SAMPLE_OUTPUT } }}
        title="Nhận xét của AI"
        open
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    rerender(
      <AiBlock
        state={{ kind: "Failed", failure: "TIMEOUT", previous: { ...SAMPLE_OUTPUT } }}
        title="Nhận xét của AI"
        open
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    rerender(
      <AiBlock
        state={{ kind: "Ready", output: { ...SAMPLE_OUTPUT } }}
        title="Nhận xét của AI"
        open={false}
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    rerender(
      <AiBlock
        state={{ kind: "Ready", output: { ...SAMPLE_OUTPUT } }}
        title="Nhận xét của AI"
        open
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    expect(onOpen).toHaveBeenCalledTimes(1);

    rerender(
      <AiBlock
        state={{ kind: "Ready", output: NEW_OUTPUT }}
        title="Nhận xét của AI"
        open
        onOpen={onOpen}
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    expect(onOpen).toHaveBeenCalledTimes(2);
    expect(onOpen).toHaveBeenLastCalledWith(NEW_OUTPUT.id);
  });

  it("AC-5: hỗ trợ tiếng Anh (en) và cập nhật LiveStatus khi đổi trạng thái", () => {
    const { rerender } = renderWithProviders(
      <AiBlock<string>
        state={{ kind: "Generating" }}
        title="AI explanation"
        renderContent={(output) => <p>{output.content}</p>}
      />,
      { locale: "en", messages: en },
    );

    expect(screen.getByRole("status")).toHaveTextContent("AI is writing this, just a moment…");

    rerender(
      <AiBlock
        state={{ kind: "Failed", failure: "PROVIDER_UNAVAILABLE", previous: NEW_OUTPUT }}
        title="AI explanation"
        onRetry={vi.fn()}
        renderContent={(output) => <p>{output.content}</p>}
        reportHref={(id) => buildAiFeedbackHref(id)}
      />,
    );

    expect(screen.getByRole("status")).toHaveTextContent("Could not update");
    expect(screen.getByRole("button", { name: "Retry" })).toBeVisible();
    expect(screen.getByText("This question's content is currently under review")).toBeVisible();
    expect(screen.getByText("Generated on 09/12/2026 · 09:15")).toBeVisible();
    expect(screen.getByRole("link", { name: "Report inaccurate AI content" })).toBeVisible();

    rerender(
      <AiBlock<string>
        state={{ kind: "Paused" }}
        title="AI explanation"
        renderContent={(output) => <p>{output.content}</p>}
      />,
    );
    expect(screen.getByRole("status")).toHaveTextContent("AI features are temporarily paused");
  });
});
