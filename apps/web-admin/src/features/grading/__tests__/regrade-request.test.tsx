import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { GradingItemView } from "../components/grading-item-view";
import {
  ATTEMPT_1_ID,
  EXAM_1_ID,
  EXAM_KIND_CATALOG_FIXTURES,
  GRADER_1_ID,
  ITEM_1_ID,
  makeDetail,
  makeEssayGrade,
  makeQueueItem,
  makeSession,
  renderGradingUi,
} from "./grading-fixtures";

const ITEM_2_ID = "88888888-8888-4888-8888-888888888888";
const ITEM_3_ID = "77777777-7777-4777-8777-777777777777";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => `/grading/${ITEM_1_ID}`,
  useSearchParams: () => new URLSearchParams(),
}));
vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

beforeEach(() => {
  fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
  fakeApi.get(
    "/api/v1/admin/grading/items",
    ok({
      items: [
        makeQueueItem({
          itemId: ITEM_1_ID,
          attemptId: ATTEMPT_1_ID,
          examId: EXAM_1_ID,
          displayNo: 25,
          earnedPoints: 7,
          pointsMax: 10,
          state: "DONE",
        }),
        makeQueueItem({
          itemId: ITEM_2_ID,
          attemptId: ATTEMPT_1_ID,
          examId: EXAM_1_ID,
          displayNo: 26,
          earnedPoints: 8,
          pointsMax: 10,
          state: "DONE",
        }),
      ],
      page: 0,
      size: 20,
      totalItems: 2,
      totalPages: 1,
    }),
  );
});

describe("AC-1 (T11): Yêu cầu chấm lại ở chi tiết câu và bỏ nút Mở lại cũ", () => {
  it("không còn nút Mở lại cũ; lý do 5 ký tự báo lỗi tại chỗ và không gọi API; lý do hợp lệ gửi đúng endpoint", async () => {
    let submitted = false;
    fakeApi.get("/api/v1/admin/grading/items/{itemId}", () =>
      ok(
        makeDetail({
          state: "DONE",
          activeGrade: makeEssayGrade({ state: "FINAL", points: 7, version: 2 }),
          regrade: submitted
            ? { openCaseId: "case-1", lastRequest: { state: "PENDING" } }
            : undefined,
        }),
      ),
    );
    fakeApi.post("/api/v1/admin/grading/regrade-requests", () => {
      submitted = true;
      return ok({
        id: "case-1",
        attemptCode: "ABCDEF12",
        examName: "BCA Literature Mock 01",
        items: [
          { itemId: ITEM_1_ID, number: 25, points: 7 },
          { itemId: ITEM_2_ID, number: 26, points: 8 },
        ],
        requester: { fullName: "Grader One", email: "grader1@thi360.vn" },
        reason: "Cần rà soát lại thang điểm hai câu tự luận.",
        submittedAt: "2026-12-12T08:00:00Z",
        state: "PENDING",
        version: 1,
      });
    });

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);

    expect(await screen.findByRole("heading", { level: 2, name: "Đã chốt điểm" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Mở lại/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Yêu cầu chấm lại" }));
    const dialog = await screen.findByRole("dialog", { name: "Yêu cầu chấm lại" });

    expect(within(dialog).getByLabelText("Câu 25")).toBeChecked();
    const q26 = await within(dialog).findByLabelText("Câu 26");
    expect(q26).not.toBeChecked();
    const listCall = fakeApi.calls.find(
      (c) => c.method === "GET" && c.path === "/api/v1/admin/grading/items",
    );
    expect(listCall?.options?.params).toEqual({
      query: { state: "DONE", attempt: ATTEMPT_1_ID, page: 0, size: 20 },
    });
    expect(dialog.textContent).not.toContain(ITEM_1_ID);
    expect(dialog.textContent).not.toContain(ATTEMPT_1_ID);

    const reasonInput = within(dialog).getByLabelText(/Lý do chấm lại/);
    await user.type(reasonInput, "Ngắn!");
    await user.click(within(dialog).getByRole("button", { name: "Gửi yêu cầu" }));

    expect(await within(dialog).findByText("Lý do cần tối thiểu 10 ký tự.")).toBeInTheDocument();
    expect(reasonInput).toHaveAttribute("aria-invalid", "true");
    expect(reasonInput).toHaveFocus();
    expect(
      fakeApi.calls.filter((c) => c.path === "/api/v1/admin/grading/regrade-requests"),
    ).toHaveLength(0);

    await user.click(q26);
    await user.clear(reasonInput);
    await user.type(reasonInput, "  Cần rà soát lại thang điểm hai câu tự luận.  ");
    await user.click(within(dialog).getByRole("button", { name: "Gửi yêu cầu" }));

    await waitFor(() => {
      const postCall = fakeApi.calls.find(
        (c) => c.method === "POST" && c.path === "/api/v1/admin/grading/regrade-requests",
      );
      expect(postCall?.options?.body).toEqual({
        attemptId: ATTEMPT_1_ID,
        itemIds: [ITEM_1_ID, ITEM_2_ID],
        reason: "Cần rà soát lại thang điểm hai câu tự luận.",
      });
    });

    expect(await screen.findByTestId("regrade-status-banner")).toHaveTextContent(
      "Đang có yêu cầu chấm lại chờ duyệt.",
    );
    expect(screen.queryByRole("button", { name: "Yêu cầu chấm lại" })).not.toBeInTheDocument();
  });

  it("hiện kết quả bị từ chối 'Bị từ chối: <lý do>' ở chi tiết câu song ngữ vi/en và cho phép super admin gửi yêu cầu", async () => {
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "DONE",
          activeGrade: makeEssayGrade({ state: "FINAL", points: 7, version: 2 }),
          regrade: {
            lastRequest: {
              state: "REJECTED",
              rejectReason: "Điểm đã khớp biểu điểm chuẩn",
            },
          },
        }),
      ),
    );

    const { unmount } = renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, {
      locale: "vi",
      session: makeSession({ id: GRADER_1_ID, realm: "MASTER", permissions: [] }),
    });

    const rejectedBanner = await screen.findByTestId("regrade-rejected-banner");
    expect(rejectedBanner).toHaveTextContent("Bị từ chối: Điểm đã khớp biểu điểm chuẩn");
    expect(screen.getByText("Điểm đã khớp biểu điểm chuẩn").closest("[data-exam-content]")).not.toBeNull();
    expect(screen.getByRole("button", { name: "Yêu cầu chấm lại" })).toBeInTheDocument();
    unmount();

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, {
      locale: "en",
      session: makeSession({ id: GRADER_1_ID, permissions: ["GRADING.MODIFY"] }),
    });
    expect(await screen.findByTestId("regrade-rejected-banner")).toHaveTextContent(
      "Rejected: Điểm đã khớp biểu điểm chuẩn",
    );
    expect(screen.getByRole("button", { name: "Request regrade" })).toBeInTheDocument();
  });

  it("chặn khi bỏ chọn hết câu và hiện lỗi máy chủ REGRADE_ALREADY_OPEN thân thiện", async () => {
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "DONE",
          activeGrade: makeEssayGrade({ state: "FINAL", points: 7, version: 2 }),
        }),
      ),
    );
    fakeApi.post(
      "/api/v1/admin/grading/regrade-requests",
      fail(409, { code: "REGRADE_ALREADY_OPEN", message: "Already open" }),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);
    await user.click(await screen.findByRole("button", { name: "Yêu cầu chấm lại" }));
    const dialog = await screen.findByRole("dialog");

    await user.click(within(dialog).getByLabelText("Câu 25"));
    await user.type(within(dialog).getByLabelText(/Lý do chấm lại/), "Lý do hợp lệ trên mười ký tự");
    await user.click(within(dialog).getByRole("button", { name: "Gửi yêu cầu" }));
    expect(await within(dialog).findByText("Vui lòng chọn ít nhất một câu tự luận.")).toBeInTheDocument();
    expect(
      fakeApi.calls.filter((c) => c.path === "/api/v1/admin/grading/regrade-requests"),
    ).toHaveLength(0);

    await user.click(within(dialog).getByLabelText("Câu 25"));
    await user.click(within(dialog).getByRole("button", { name: "Gửi yêu cầu" }));

    const alert = await within(dialog).findByRole("alert");
    expect(alert).toHaveTextContent(
      "Lượt thi này đang có một yêu cầu chấm lại hoặc phúc khảo chưa kết thúc.",
    );
    expect(alert).not.toHaveTextContent("REGRADE_ALREADY_OPEN");
  });

  it("hiện câu trung tính khi có openCaseId mà không suy ra được loại (không có lastRequest hoặc lastRequest đã REJECTED)", async () => {
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "DONE",
          activeGrade: makeEssayGrade({ state: "FINAL", points: 7, version: 2 }),
          regrade: {
            openCaseId: "appeal-open-1",
          },
        }),
      ),
    );

    const { unmount } = renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, { locale: "vi" });
    const neutralVi = await screen.findByTestId("regrade-status-banner");
    expect(neutralVi).toHaveTextContent("Lượt này đang có một việc chấm lại chưa kết thúc.");
    expect(neutralVi).not.toHaveTextContent("chờ duyệt");
    expect(screen.queryByRole("button", { name: "Yêu cầu chấm lại" })).not.toBeInTheDocument();
    unmount();

    const enView = renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, { locale: "en" });
    expect(await screen.findByTestId("regrade-status-banner")).toHaveTextContent(
      "This attempt already has an open regrade case.",
    );
    enView.unmount();

    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "DONE",
          activeGrade: makeEssayGrade({ state: "FINAL", points: 7, version: 2 }),
          regrade: {
            openCaseId: "appeal-open-2",
            lastRequest: {
              state: "REJECTED",
              rejectReason: "Lý do từ chối trước đó",
            },
          },
        }),
      ),
    );

    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />, { locale: "vi" });
    const neutralWithRejected = await screen.findByTestId("regrade-status-banner");
    expect(neutralWithRejected).toHaveTextContent(
      "Lượt này đang có một việc chấm lại chưa kết thúc.",
    );
    expect(screen.queryByTestId("regrade-rejected-banner")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Yêu cầu chấm lại" })).not.toBeInTheDocument();
  });

  it("phân trang đủ khi lượt có nhiều trang câu DONE lọc theo tham số attempt", async () => {
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          state: "DONE",
          activeGrade: makeEssayGrade({ state: "FINAL", points: 7, version: 2 }),
        }),
      ),
    );
    fakeApi.get("/api/v1/admin/grading/items", (call) => {
      const query = (call.options?.params as { query?: Record<string, unknown> } | undefined)?.query;
      if (query?.page === 1) {
        return ok({
          items: [
            makeQueueItem({
              itemId: ITEM_3_ID,
              attemptId: ATTEMPT_1_ID,
              examId: EXAM_1_ID,
              displayNo: 27,
              earnedPoints: 9,
              pointsMax: 10,
              state: "DONE",
            }),
          ],
          page: 1,
          size: 20,
          totalItems: 3,
          totalPages: 2,
        });
      }
      return ok({
        items: [
          makeQueueItem({
            itemId: ITEM_1_ID,
            attemptId: ATTEMPT_1_ID,
            examId: EXAM_1_ID,
            displayNo: 25,
            earnedPoints: 7,
            pointsMax: 10,
            state: "DONE",
          }),
          makeQueueItem({
            itemId: ITEM_2_ID,
            attemptId: ATTEMPT_1_ID,
            examId: EXAM_1_ID,
            displayNo: 26,
            earnedPoints: 8,
            pointsMax: 10,
            state: "DONE",
          }),
        ],
        page: 0,
        size: 20,
        totalItems: 3,
        totalPages: 2,
      });
    });
    fakeApi.post(
      "/api/v1/admin/grading/regrade-requests",
      ok({
        id: "case-paged",
        attemptCode: "ABCDEF12",
        examName: "BCA Literature Mock 01",
        items: [
          { itemId: ITEM_1_ID, number: 25, points: 7 },
          { itemId: ITEM_3_ID, number: 27, points: 9 },
        ],
        requester: { fullName: "Grader One", email: "grader1@thi360.vn" },
        reason: "Cần chấm lại cả câu ở trang hai.",
        submittedAt: "2026-12-12T08:00:00Z",
        state: "PENDING",
        version: 0,
      }),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingItemView itemId={ITEM_1_ID} />);
    await user.click(await screen.findByRole("button", { name: "Yêu cầu chấm lại" }));
    const dialog = await screen.findByRole("dialog", { name: "Yêu cầu chấm lại" });

    const q27 = await within(dialog).findByLabelText("Câu 27");
    expect(within(dialog).getByLabelText("Câu 26")).toBeInTheDocument();

    const listCalls = fakeApi.calls.filter(
      (c) => c.method === "GET" && c.path === "/api/v1/admin/grading/items",
    );
    expect(listCalls.map((c) => c.options?.params)).toEqual([
      { query: { state: "DONE", attempt: ATTEMPT_1_ID, page: 0, size: 20 } },
      { query: { state: "DONE", attempt: ATTEMPT_1_ID, page: 1, size: 20 } },
    ]);

    await user.click(q27);
    await user.type(within(dialog).getByLabelText(/Lý do chấm lại/), "Cần chấm lại cả câu ở trang hai.");
    await user.click(within(dialog).getByRole("button", { name: "Gửi yêu cầu" }));

    await waitFor(() => {
      const postCall = fakeApi.calls.find(
        (c) => c.method === "POST" && c.path === "/api/v1/admin/grading/regrade-requests",
      );
      expect(postCall?.options?.body).toEqual({
        attemptId: ATTEMPT_1_ID,
        itemIds: [ITEM_1_ID, ITEM_3_ID],
        reason: "Cần chấm lại cả câu ở trang hai.",
      });
    });
  });
});
