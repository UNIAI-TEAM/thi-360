import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { GradingAppealsView } from "../components/regrade-cases-view";
import type { AppealCaseView, GraderOptionView } from "../types";
import {
  GRADER_1_ID,
  GRADER_2_ID,
  ITEM_1_ID,
  makeDetail,
  makeEssayGrade,
  makeSession,
  renderGradingUi,
} from "./grading-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

const APPEAL_OLD_ID = "66666666-6666-4666-8666-666666666661";
const APPEAL_NEW_ID = "66666666-6666-4666-8666-666666666662";
const OLD_GRADER: GraderOptionView = {
  userId: GRADER_1_ID,
  fullName: "Phạm Minh Châu",
  email: "chau@thi360.vn",
};
const OTHER_GRADER: GraderOptionView = {
  userId: GRADER_2_ID,
  fullName: "Đỗ Hải Nam",
  email: "nam@thi360.vn",
};

function makeAppeal(overrides: Partial<AppealCaseView> = {}): AppealCaseView {
  return {
    id: APPEAL_OLD_ID,
    attemptCode: "AA001122",
    examName: "Đề thi THPTQG Ngữ văn 01",
    items: [{ itemId: ITEM_1_ID, number: 41, points: 6 }],
    reason: "Em đã phân tích đủ hai luận điểm trong đề bài, mong thầy cô xem xét lại.",
    submittedAt: "2026-12-10T02:00:00Z",
    state: "SUBMITTED",
    version: 1,
    ...overrides,
  };
}

describe("AC-3 (T11): Tab Phúc khảo — cũ nhất lên đầu, ẩn danh, không có cột hạn, cảnh báo trùng người chấm cũ (A-8)", () => {
  it("mặc định lọc SUBMITTED (giữ chip Tất cả), giữ đúng thứ tự cũ nhất lên đầu theo máy chủ, không có cột hạn hay người gửi/UUID", async () => {
    const olderAppeal = makeAppeal({
      id: APPEAL_OLD_ID,
      attemptCode: "AA001122",
      examName: "Đề cũ hơn",
      submittedAt: "2026-12-10T02:00:00Z",
      state: "SUBMITTED",
    });
    const newerAppeal = makeAppeal({
      id: APPEAL_NEW_ID,
      attemptCode: "BB998877",
      examName: "Đề mới hơn",
      submittedAt: "2026-12-12T09:00:00Z",
      state: "SUBMITTED",
    });

    fakeApi.get(
      "/api/v1/admin/grading/appeals",
      ok({
        items: [olderAppeal, newerAppeal],
        page: 0,
        size: 20,
        totalItems: 2,
        totalPages: 1,
      }),
    );

    const user = userEvent.setup();
    const { container } = renderGradingUi(<GradingAppealsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    const table = await screen.findByRole("table", { name: "Danh sách yêu cầu phúc khảo ẩn danh" });
    const firstGet = fakeApi.calls.find(
      (c) => c.method === "GET" && c.path === "/api/v1/admin/grading/appeals",
    );
    expect(firstGet?.options?.params).toEqual({
      query: { state: "SUBMITTED", page: 0, size: 20 },
    });

    const headers = within(table)
      .getAllByRole("columnheader")
      .map((th) => th.textContent?.trim());

    expect(headers).toEqual([
      "Mã lượt",
      "Bài thi",
      "Các câu",
      "Lý do của học viên",
      "Lúc gửi",
      "Trạng thái",
      "Thao tác",
    ]);
    expect(
      headers.some((h) => /hạn|deadline|người gửi|họ tên|email|tên đăng nhập/i.test(h ?? "")),
    ).toBe(false);

    const rows = within(table).getAllByRole("row").slice(1);
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent("#AA001122");
    expect(rows[1]).toHaveTextContent("#BB998877");

    expect(container.textContent).not.toContain(APPEAL_OLD_ID);
    expect(container.textContent).not.toContain(APPEAL_NEW_ID);
    expect(container.textContent).not.toContain(ITEM_1_ID);

    await user.click(screen.getByRole("button", { name: "Tất cả" }));
    await waitFor(() => {
      const allCalls = fakeApi.calls.filter(
        (c) => c.method === "GET" && c.path === "/api/v1/admin/grading/appeals",
      );
      expect(allCalls.at(-1)?.options?.params).toEqual({
        query: { page: 0, size: 20 },
      });
    });
  });

  it("duyệt phúc khảo: chọn trùng người chấm cũ hiện cảnh báo A-8 trước khi xác nhận nhưng vẫn cho phép xác nhận; đổi người khác thì hết cảnh báo", async () => {
    const appeal = makeAppeal();
    fakeApi.get(
      "/api/v1/admin/grading/appeals",
      ok({ items: [appeal], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    );
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          itemId: ITEM_1_ID,
          state: "DONE",
          activeGrade: makeEssayGrade({
            state: "FINAL",
            graderId: GRADER_1_ID,
            graderName: OLD_GRADER.fullName,
            points: 6,
          }),
          assignment: {
            assignee: { fullName: OLD_GRADER.fullName, email: OLD_GRADER.email },
            dueAt: "2026-12-11T02:00:00Z",
            overdue: false,
            round: "FIRST",
            version: 1,
          },
        }),
      ),
    );
    fakeApi.get("/api/v1/admin/grading/graders", ok([OLD_GRADER, OTHER_GRADER]));
    fakeApi.post(
      "/api/v1/admin/grading/appeals/{id}/decision",
      ok({ ...appeal, state: "APPROVED", version: 2 }),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingAppealsView />, {
      session: makeSession({ realm: "MASTER", permissions: [] }),
    });

    await user.click(await screen.findByRole("button", { name: "Duyệt" }));
    const dialog = await screen.findByRole("dialog", { name: "Duyệt yêu cầu phúc khảo" });

    // Mặc định chọn sẵn người được giao gần nhất (trùng người chấm cũ) -> hiện cảnh báo A-8.
    const warning = await within(dialog).findByTestId("same-grader-warning");
    expect(warning).toHaveTextContent("Phạm Minh Châu");

    // Đổi sang người chấm khác -> cảnh báo biến mất.
    await user.click(within(dialog).getByRole("combobox", { name: "Chọn người chấm" }));
    await user.click(await screen.findByRole("option", { name: /Đỗ Hải Nam/ }));
    expect(within(dialog).queryByTestId("same-grader-warning")).not.toBeInTheDocument();

    // Chọn lại người chấm cũ -> cảnh báo xuất hiện lại và vẫn xác nhận được (A-8 không cấm).
    await user.click(within(dialog).getByRole("combobox", { name: "Chọn người chấm" }));
    await user.click(await screen.findByRole("option", { name: /Phạm Minh Châu/ }));
    expect(await within(dialog).findByTestId("same-grader-warning")).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Xác nhận duyệt" }));

    await waitFor(() => {
      const postCall = fakeApi.calls.find(
        (c) =>
          c.method === "POST" && c.path === "/api/v1/admin/grading/appeals/{id}/decision",
      );
      expect(postCall?.options?.params).toEqual({ path: { id: APPEAL_OLD_ID } });
      expect(postCall?.options?.body).toEqual({
        decision: "APPROVE",
        regraderId: GRADER_1_ID,
        version: 1,
      });
    });
  });

  it("từ chối phúc khảo gặp VERSION_CONFLICT thì đóng hộp thoại, refetch nhận version mới và lần gửi sau mang version mới", async () => {
    let currentVersion = 1;
    fakeApi.get("/api/v1/admin/grading/appeals", () =>
      ok({
        items: [makeAppeal({ version: currentVersion })],
        page: 0,
        size: 20,
        totalItems: 1,
        totalPages: 1,
      }),
    );
    fakeApi.post("/api/v1/admin/grading/appeals/{id}/decision", () => {
      if (currentVersion === 1) {
        currentVersion = 2;
        return fail(409, { code: "VERSION_CONFLICT", message: "Version mismatch" });
      }
      return ok(makeAppeal({ state: "REJECTED", version: 3 }));
    });

    const user = userEvent.setup();
    renderGradingUi(<GradingAppealsView />, {
      locale: "en",
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    await user.click(await screen.findByRole("button", { name: "Reject" }));
    const dialog = await screen.findByRole("dialog", { name: "Reject appeal" });
    const confirmBtn = within(dialog).getByRole("button", { name: "Confirm rejection" });
    const reasonField = within(dialog).getByLabelText(/Rejection reason/);

    await user.click(confirmBtn);
    await waitFor(() => expect(reasonField).toHaveFocus());
    expect(fakeApi.calls.filter((c) => c.path.endsWith("/decision"))).toHaveLength(0);

    await user.type(reasonField, "Score matches the official rubric");
    await user.click(confirmBtn);

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("This grade was updated elsewhere. Latest data has been reloaded.");
    expect(alert).not.toHaveTextContent("VERSION_CONFLICT");

    await user.click(await screen.findByRole("button", { name: "Reject" }));
    const retryDialog = await screen.findByRole("dialog", { name: "Reject appeal" });
    const retryReason = within(retryDialog).getByLabelText(/Rejection reason/);
    await user.type(retryReason, "Score matches the official rubric");
    await user.click(within(retryDialog).getByRole("button", { name: "Confirm rejection" }));

    await waitFor(() => {
      const decisionCalls = fakeApi.calls.filter((c) => c.path.endsWith("/decision"));
      expect(decisionCalls).toHaveLength(2);
      expect(decisionCalls[0]?.options?.body).toEqual({
        decision: "REJECT",
        reason: "Score matches the official rubric",
        version: 1,
      });
      expect(decisionCalls[1]?.options?.body).toEqual({
        decision: "REJECT",
        reason: "Score matches the official rubric",
        version: 2,
      });
    });
  });

  it("hỗ trợ đủ trạng thái đang tải, rỗng theo lọc mặc định/tất cả và lỗi với nút thử lại", async () => {
    fakeApi.pending("/api/v1/admin/grading/appeals");
    const loadingView = renderGradingUi(<GradingAppealsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });
    expect(
      loadingView.container.querySelector('[aria-busy="true"][aria-label="Đang tải danh sách phúc khảo…"]'),
    ).not.toBeNull();
    loadingView.unmount();

    fakeApi.reset();
    fakeApi.get(
      "/api/v1/admin/grading/appeals",
      ok({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 }),
    );
    const emptyUser = userEvent.setup();
    const emptyView = renderGradingUi(<GradingAppealsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });
    expect(
      await screen.findByText("Không có phúc khảo khớp trạng thái đã chọn"),
    ).toBeInTheDocument();
    await emptyUser.click(screen.getByRole("button", { name: "Xem tất cả" }));
    expect(await screen.findByText("Chưa có yêu cầu phúc khảo")).toBeInTheDocument();
    emptyView.unmount();

    fakeApi.reset();
    let failFirst = true;
    fakeApi.get("/api/v1/admin/grading/appeals", () =>
      failFirst
        ? fail(500, { code: "INTERNAL_ERROR" })
        : ok({ items: [makeAppeal()], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    );
    const user = userEvent.setup();
    renderGradingUi(<GradingAppealsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });
    expect(await screen.findByText("Không tải được danh sách phúc khảo")).toBeInTheDocument();
    failFirst = false;
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("#AA001122")).toBeInTheDocument();
  });

  it("VERSION_CONFLICT khi refetch thất bại không báo đã tải lại (en) và chỉ báo một kênh alert", async () => {
    let getCount = 0;
    fakeApi.get("/api/v1/admin/grading/appeals", () => {
      getCount += 1;
      if (getCount === 2) {
        return fail(500, { code: "INTERNAL_ERROR" });
      }
      return ok({
        items: [makeAppeal({ version: 1 })],
        page: 0,
        size: 20,
        totalItems: 1,
        totalPages: 1,
      });
    });
    fakeApi.post(
      "/api/v1/admin/grading/appeals/{id}/decision",
      fail(409, { code: "VERSION_CONFLICT", message: "Stale" }),
    );

    const user = userEvent.setup();
    renderGradingUi(<GradingAppealsView />, {
      locale: "en",
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    await user.click(await screen.findByRole("button", { name: "Reject" }));
    const dialog = await screen.findByRole("dialog", { name: "Reject appeal" });
    await user.type(within(dialog).getByLabelText(/Rejection reason/), "Rubric matches");
    await user.click(within(dialog).getByRole("button", { name: "Confirm rejection" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    const alerts = await screen.findAllByRole("alert");
    expect(alerts).toHaveLength(1);
    expect(alerts[0]).toHaveTextContent(
      "This data was updated elsewhere. Could not reload the latest list; please try again.",
    );
    expect(alerts[0]).not.toHaveTextContent("has been reloaded");
  });
});
