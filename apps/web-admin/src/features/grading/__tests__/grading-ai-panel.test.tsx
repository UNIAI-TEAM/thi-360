import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { GradingItemView } from "../components/grading-item-view";
import type { GradingAiDraftView } from "../types";
import {
  EXAM_KIND_CATALOG_FIXTURES,
  GRADER_1_ID,
  GRADER_2_ID,
  ITEM_1_ID,
  makeDetail,
  makeEssayGrade,
  renderGradingUi,
} from "./grading-fixtures";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => `/grading/${ITEM_1_ID}`,
  useSearchParams: () => new URLSearchParams(window.location.search),
}));
vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

const READY_AI_DRAFT: GradingAiDraftView = {
  state: "READY",
  decision: "REQUESTED",
  points: 7,
  summary: "Bài viết có bố cục rõ ràng, lập luận mạch lạc.",
  confidence: "HIGH",
  publishedAt: "2026-11-20T03:02:00Z",
  criteria: [
    { id: "c1", description: "Bố cục và luận điểm", points: 3, max: 4, reason: "Nêu đúng trọng tâm" },
    { id: "c2", description: "Dẫn chứng và phân tích", points: 4, max: 6, reason: "Dẫn chứng thuyết phục" },
  ],
};

beforeEach(() => {
  fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
});

describe("GradingAiDraftPanel — AC-2 & AC-3", () => {
  it("AC-2: đang giữ câu -> Dùng điểm AI điền tiêu chí 3 + 4 và nhận xét, không gọi API tới khi bấm Lưu/Chốt", async () => {
    const owned = makeDetail({
      state: "IN_PROGRESS",
      pointsMax: 10,
      rubric: [
        { id: "c1", description: "Bố cục và luận điểm", points: 1, max: 4 },
        { id: "c2", description: "Dẫn chứng và phân tích", points: 1.5, max: 6 },
      ],
      activeGrade: makeEssayGrade({ graderId: GRADER_1_ID, version: 1 }),
      aiDraft: READY_AI_DRAFT,
      canRunAi: false,
    });
    const putBodies: Array<Record<string, unknown>> = [];
    fakeApi.get("/api/v1/admin/grading/items/{itemId}", ok(owned));
    fakeApi.put("/api/v1/admin/grading/items/{itemId}", (call) => {
      putBodies.push((call.options?.body ?? {}) as Record<string, unknown>);
      return ok(
        makeEssayGrade({
          graderId: GRADER_1_ID,
          version: 2,
          points: 7,
          criteria: [
            { id: "c1", points: 3 },
            { id: "c2", points: 4 },
          ],
          comment: READY_AI_DRAFT.summary,
        }),
      );
    });

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);

    const useBtn = await screen.findByRole("button", { name: "Dùng điểm AI" });
    expect(useBtn).toBeEnabled();

    const callsBefore = fakeApi.calls.length;
    await user.click(useBtn);

    expect(screen.getByLabelText(/Tiêu chí 1\./)).toHaveValue("3");
    expect(screen.getByLabelText(/Tiêu chí 2\./)).toHaveValue("4");
    expect(screen.getByLabelText("Tổng điểm câu")).toHaveValue("7");
    expect(screen.getByLabelText("Nhận xét")).toHaveValue(READY_AI_DRAFT.summary);
    // Không có bất kỳ lời gọi API nào khi bấm Dùng điểm AI.
    expect(fakeApi.calls.length).toBe(callsBefore);

    await user.click(screen.getByRole("button", { name: "Lưu nháp" }));
    await waitFor(() => expect(putBodies).toHaveLength(1));
    expect(putBodies[0]).toMatchObject({
      points: 7,
      criteria: [
        { id: "c1", points: 3 },
        { id: "c2", points: 4 },
      ],
      comment: READY_AI_DRAFT.summary,
    });
  });

  it("R1-7: đổi activeGrade.id sau khi bấm Dùng điểm AI không tự điền đè lên bản nháp mới", async () => {
    let activeGradeId = "grade-1";
    let detailCalls = 0;

    fakeApi.get("/api/v1/admin/grading/items/{itemId}", () => {
      detailCalls += 1;
      return ok(
        makeDetail({
          state: "IN_PROGRESS",
          pointsMax: 10,
          rubric: [
            { id: "c1", description: "Bố cục và luận điểm", points: 1, max: 4 },
            { id: "c2", description: "Dẫn chứng và phân tích", points: 1.5, max: 6 },
          ],
          activeGrade: makeEssayGrade({
            id: activeGradeId,
            graderId: GRADER_1_ID,
            version: 1,
            comment: "",
          }),
          aiDraft: READY_AI_DRAFT,
          canRunAi: false,
        }),
      );
    });
    fakeApi.put("/api/v1/admin/grading/items/{itemId}", () =>
      fail(409, { code: "VERSION_CONFLICT", message: "Grade replaced" }),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);

    await user.click(await screen.findByRole("button", { name: "Dùng điểm AI" }));
    expect(screen.getByLabelText(/Tiêu chí 1\./)).toHaveValue("3");
    expect(screen.getByLabelText(/Tiêu chí 2\./)).toHaveValue("4");

    // Khi lưu nháp gặp 409 VERSION_CONFLICT, màn tự refetch chi tiết và nhận activeGrade mới (grade-2).
    activeGradeId = "grade-2";
    await user.click(screen.getByRole("button", { name: "Lưu nháp" }));

    await waitFor(() => expect(detailCalls).toBe(2));
    expect(screen.getByLabelText(/Tiêu chí 1\./)).toHaveValue("");
    expect(screen.getByLabelText(/Tiêu chí 2\./)).toHaveValue("");
    expect(screen.getByLabelText("Tổng điểm câu")).toHaveValue("");
    expect(screen.getByLabelText("Nhận xét")).toHaveValue("");
  });

  it("AC-2: chưa giữ câu (WAITING hoặc người khác giữ) -> nút Dùng điểm AI bị khoá", async () => {
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "WAITING",
          activeGrade: undefined,
          aiDraft: READY_AI_DRAFT,
          canRunAi: false,
        }),
      ),
    );

    const { unmount } = renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);
    const waitingBtn = await screen.findByRole("button", { name: "Dùng điểm AI" });
    expect(waitingBtn).toBeDisabled();
    unmount();

    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "IN_PROGRESS",
          activeGrade: makeEssayGrade({ graderId: GRADER_2_ID, claimExpired: false }),
          aiDraft: READY_AI_DRAFT,
          canRunAi: false,
        }),
      ),
    );
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);
    const otherBtn = await screen.findByRole("button", { name: "Dùng điểm AI" });
    expect(otherBtn).toBeDisabled();
  });

  it.each<{
    name: string;
    state: "WAITING" | "IN_PROGRESS" | "DONE";
    aiDraft: GradingAiDraftView;
    canRunAi: boolean;
    expectedText: RegExp;
    expectRunButton: boolean;
  }>([
    {
      name: "1. Bài không bật AI (có nút Chạy AI khi bật lại)",
      state: "WAITING",
      aiDraft: { state: "NONE", decision: "SKIPPED_EXAM_OFF" },
      canRunAi: true,
      expectedText: /Bài không bật AI/,
      expectRunButton: true,
    },
    {
      name: "2. AI tạm ngưng (không nút khi AI vẫn tắt)",
      state: "WAITING",
      aiDraft: { state: "NONE", decision: "SKIPPED_AI_PAUSED" },
      canRunAi: false,
      expectedText: /AI tạm ngưng/,
      expectRunButton: false,
    },
    {
      name: "2b. AI tạm ngưng (có nút khi AI bật lại)",
      state: "WAITING",
      aiDraft: { state: "NONE", decision: "SKIPPED_AI_PAUSED" },
      canRunAi: true,
      expectedText: /AI tạm ngưng/,
      expectRunButton: true,
    },
    {
      name: "3. Ảnh/âm thanh AI không đọc được (không bao giờ có nút)",
      state: "WAITING",
      aiDraft: { state: "NONE", decision: "SKIPPED_MEDIA" },
      canRunAi: true,
      expectedText: /AI không đọc được câu này/,
      expectRunButton: false,
    },
    {
      name: "4. Tác vụ đang chạy (không có nút)",
      state: "WAITING",
      aiDraft: { state: "GENERATING", decision: "REQUESTED" },
      canRunAi: false,
      expectedText: /AI đang chấm sơ bộ/,
      expectRunButton: false,
    },
    {
      name: "5. Tác vụ FAILED (kèm lý do và có nút Chạy AI)",
      state: "WAITING",
      aiDraft: { state: "FAILED", decision: "REQUESTED", failure: "TIMEOUT" },
      canRunAi: true,
      expectedText: /quá thời hạn/,
      expectRunButton: true,
    },
    {
      name: "6. Đã có AI nháp mức LOW (cảnh báo AI không chắc, không có nút Chạy AI)",
      state: "WAITING",
      aiDraft: { ...READY_AI_DRAFT, confidence: "LOW" },
      canRunAi: true,
      expectedText: /AI không chắc về kết quả này/,
      expectRunButton: false,
    },
    {
      name: "7. Câu đã FINAL (chỉ đọc, không có nút Chạy AI hay Dùng điểm AI)",
      state: "DONE",
      aiDraft: READY_AI_DRAFT,
      canRunAi: true,
      expectedText: /Bài viết có bố cục rõ ràng/,
      expectRunButton: false,
    },
  ])("AC-3 bảng R-4: $name", async ({ state, aiDraft, canRunAi, expectedText, expectRunButton }) => {
    const detail = {
      ...makeDetail({
        state,
        activeGrade:
          state === "DONE" ? makeEssayGrade({ state: "FINAL", points: 7 }) : undefined,
        aiDraft,
        canRunAi,
      }),
      learnerName: "Nguyễn Thị Bí Mật",
      learnerEmail: "secret.learner@thi360.test",
      learnerId: "deadbeef-0000-4000-8000-000000000001",
    };
    fakeApi.get("/api/v1/admin/grading/items/{itemId}", ok(detail));

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);
    const panel = await screen.findByTestId("grading-ai-panel");
    expect(within(panel).getByText(expectedText)).toBeInTheDocument();

    const runBtn = within(panel).queryByRole("button", { name: "Chạy AI" });
    if (expectRunButton) {
      expect(runBtn).toBeInTheDocument();
    } else {
      expect(runBtn).not.toBeInTheDocument();
    }

    if (state === "DONE") {
      expect(within(panel).queryByRole("button", { name: "Dùng điểm AI" })).not.toBeInTheDocument();
    }

    // Không lộ họ tên, email, UUID học viên
    expect(panel).not.toHaveTextContent("Nguyễn Thị Bí Mật");
    expect(panel).not.toHaveTextContent("secret.learner@thi360.test");
    expect(panel).not.toHaveTextContent("deadbeef-0000-4000-8000-000000000001");
  });

  it("R1-8: state NONE chưa có decision hiện câu trung tính, không ghi Bài không bật AI và không có nút Chạy AI", async () => {
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "WAITING",
          aiDraft: { state: "NONE" },
          canRunAi: true,
        }),
      ),
    );

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);
    const panel = await screen.findByTestId("grading-ai-panel");
    expect(within(panel).getByText("Chưa có AI nháp")).toBeInTheDocument();
    expect(within(panel).queryByText("Bài không bật AI")).not.toBeInTheDocument();
    expect(within(panel).queryByRole("button", { name: "Chạy AI" })).not.toBeInTheDocument();
  });

  it("AC-3: bấm Chạy AI gọi POST /ai-draft/run và xử lý 409 AI_DRAFT_NOT_RUNNABLE thân thiện", async () => {
    let runAttempts = 0;
    let currentAiDraft: GradingAiDraftView = {
      state: "FAILED",
      decision: "REQUESTED",
      failure: "PROVIDER_ERROR",
    };
    let currentCanRunAi = true;

    fakeApi.get("/api/v1/admin/grading/items/{itemId}", () =>
      ok(
        makeDetail({
          state: "WAITING",
          aiDraft: currentAiDraft,
          canRunAi: currentCanRunAi,
        }),
      ),
    );
    fakeApi.post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", () => {
      runAttempts += 1;
      if (runAttempts === 1) {
        return fail(409, { code: "AI_DRAFT_NOT_RUNNABLE", message: "Not runnable" });
      }
      currentAiDraft = { state: "GENERATING", decision: "REQUESTED" };
      currentCanRunAi = false;
      return ok({ state: "GENERATING" }, { status: 202 });
    });

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);
    const panel = await screen.findByTestId("grading-ai-panel");

    await user.click(within(panel).getByRole("button", { name: "Chạy AI" }));
    expect(
      await within(panel).findByText("Hiện không thể chạy AI chấm nháp cho câu này."),
    ).toBeInTheDocument();
    expect(panel).not.toHaveTextContent("AI_DRAFT_NOT_RUNNABLE");

    await user.click(within(panel).getByRole("button", { name: "Chạy AI" }));
    await waitFor(() => expect(within(panel).getByText("AI đang chấm")).toBeInTheDocument());
  });
});
