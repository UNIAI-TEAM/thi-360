import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import QuestionKitPage, { generateMetadata } from "./page";
import { KIT_SAMPLES } from "./samples";

const state = vi.hoisted(() => ({ locale: "vi" as "vi" | "en" }));

vi.mock("next-intl/server", () => ({ getLocale: async () => state.locale }));
vi.mock("next/navigation", () => ({
  notFound: () => {
    throw new Error("NEXT_HTTP_ERROR_FALLBACK;404");
  },
}));

describe("trang thử /dev/question-kit", () => {
  it("gọi notFound() khi NODE_ENV = production (AC-18)", () => {
    vi.stubEnv("NODE_ENV", "production");
    expect(() => QuestionKitPage()).toThrow("NEXT_HTTP_ERROR_FALLBACK;404");
  });

  it("tiêu đề tab theo ngôn ngữ giao diện, không cố định tiếng Anh (R1-12)", async () => {
    expect((await generateMetadata()).title).toBe("Thử bộ câu hỏi");
    state.locale = "en";
    try {
      expect((await generateMetadata()).title).toBe("Question kit");
    } finally {
      state.locale = "vi";
    }
  });

  it("ở dev hiện đủ 8 dạng câu và đổi được sang chế độ xem lại", async () => {
    vi.stubEnv("NODE_ENV", "development");
    const user = userEvent.setup();
    renderWithProviders(<QuestionKitPage />);
    expect(document.querySelectorAll("[data-sample]")).toHaveLength(KIT_SAMPLES.length);
    expect(new Set(KIT_SAMPLES.map((sample) => sample.question.body.type)).size).toBe(8);
    expect(screen.getAllByTestId(/^value-/)).toHaveLength(KIT_SAMPLES.length);
    await user.click(screen.getByRole("button", { name: "Xem lại" }));
    expect(screen.queryAllByTestId(/^value-/)).toHaveLength(0);
    expect(document.querySelectorAll("textarea, input[type=radio], input[type=checkbox]")).toHaveLength(0);
  });

  it("giá trị trả ra hiện đúng định dạng LT 4 khi chọn đáp án", async () => {
    vi.stubEnv("NODE_ENV", "development");
    const user = userEvent.setup();
    renderWithProviders(<QuestionKitPage />);
    const single = document.querySelector('[data-sample="single"]') as HTMLElement;
    await user.click(single.querySelectorAll("input[type=radio]")[0]!);
    expect(screen.getByTestId("value-single").textContent).toMatch(/^\{"optionId":"s\d"\}$/);
  });

  it("chuyển được sang chế độ kéo thả cho câu Ghép đôi và hiển thị mẫu công thức, ảnh", async () => {
    vi.stubEnv("NODE_ENV", "development");
    const user = userEvent.setup();
    renderWithProviders(<QuestionKitPage />);
    await user.click(screen.getByRole("button", { name: "Kéo thả" }));
    const matchingSample = document.querySelector('[data-sample="matching"]') as HTMLElement;
    const richSample = document.querySelector('[data-sample="matchingRich"]') as HTMLElement;
    expect(matchingSample).toBeTruthy();
    expect(richSample).toBeTruthy();
    await waitFor(() => {
      expect(matchingSample.querySelectorAll("[data-matching-slot]")).toHaveLength(4);
      expect(richSample.querySelectorAll("[data-matching-slot]")).toHaveLength(6);
    });
    expect(richSample.querySelector(".katex")).toBeTruthy();
    expect(richSample.querySelector('img[src="/logo.svg"]')).toBeTruthy();
  });

  it("hỗ trợ lọc mẫu theo tham số truy vấn ?samples=", () => {
    vi.stubEnv("NODE_ENV", "development");
    const prevUrl = `${window.location.pathname}${window.location.search}`;
    window.history.replaceState(null, "", "/dev/question-kit?samples=matching,matchingRich");
    try {
      renderWithProviders(<QuestionKitPage />);
      const keys = Array.from(document.querySelectorAll("[data-sample]")).map((el) => el.getAttribute("data-sample"));
      expect(keys).toEqual(["matching", "matchingRich"]);
    } finally {
      window.history.replaceState(null, "", prevUrl);
    }
  });
});
