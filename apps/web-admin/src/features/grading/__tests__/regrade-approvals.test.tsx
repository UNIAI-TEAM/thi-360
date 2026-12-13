import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { RegradeApprovalsView } from "../components/regrade-cases-view";
import type { GraderOptionView, RegradeCaseView } from "../types";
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

const CASE_1_ID = "77777777-7777-4777-8777-777777777771";
const GRADER_1: GraderOptionView = {
  userId: GRADER_1_ID,
  fullName: "Nguyễn Thị Lan",
  email: "lan@thi360.vn",
};
const GRADER_2: GraderOptionView = {
  userId: GRADER_2_ID,
  fullName: "Trần Văn Minh",
  email: "minh@thi360.vn",
};

function makeRegradeCase(overrides: Partial<RegradeCaseView> = {}): RegradeCaseView {
  return {
    id: CASE_1_ID,
    attemptCode: "AB12CD34",
    examName: "Đề thi Ngữ văn BCA",
    items: [{ itemId: ITEM_1_ID, number: 25, points: 7 }],
    requester: { fullName: "Lê Quốc Anh", email: "anh@thi360.vn" },
    reason: "Cần xem lại tiêu chí lập luận câu 25",
    submittedAt: "2026-12-12T04:00:00Z",
    state: "PENDING",
    version: 3,
    ...overrides,
  };
}

describe("AC-2 (T11): Tab Chờ duyệt — duyệt/từ chối yêu cầu chấm lại và lỗi song ngữ", () => {
  it("duyệt chọn sẵn người được giao gần nhất còn đủ điều kiện, bắt buộc chọn người nếu bỏ chọn, và gọi đúng endpoint", async () => {
    const reqCase = makeRegradeCase();
    fakeApi.get(
      "/api/v1/admin/grading/regrade-requests",
      ok({ items: [reqCase], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    );
    fakeApi.get(
      "/api/v1/admin/grading/items/{itemId}",
      ok(
        makeDetail({
          itemId: ITEM_1_ID,
          state: "DONE",
          activeGrade: makeEssayGrade({
            state: "FINAL",
            graderId: GRADER_2_ID,
            graderName: GRADER_2.fullName,
            points: 7,
          }),
          assignment: {
            assignee: { fullName: GRADER_1.fullName, email: GRADER_1.email },
            dueAt: "2026-12-15T04:00:00Z",
            overdue: false,
            round: "FIRST",
            version: 1,
          },
        }),
      ),
    );
    fakeApi.get("/api/v1/admin/grading/graders", ok([GRADER_1, GRADER_2]));
    fakeApi.post(
      "/api/v1/admin/grading/regrade-requests/{id}/decision",
      ok({ ...reqCase, state: "APPROVED", version: 4 }),
    );

    const user = userEvent.setup();
    renderGradingUi(<RegradeApprovalsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    expect(await screen.findByText("#AB12CD34")).toBeInTheDocument();
    expect(screen.getByText("Đề thi Ngữ văn BCA")).toBeInTheDocument();
    expect(screen.getByText("Lê Quốc Anh")).toBeInTheDocument();
    expect(screen.getByText("anh@thi360.vn")).toBeInTheDocument();
    expect(screen.queryByText(CASE_1_ID)).not.toBeInTheDocument();
    expect(screen.queryByText(ITEM_1_ID)).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Duyệt" }));
    const dialog = await screen.findByRole("dialog", { name: "Duyệt yêu cầu chấm lại" });

    // Tự động chọn sẵn người được giao gần nhất còn đủ điều kiện.
    await waitFor(() => {
      expect(within(dialog).getByText("Nguyễn Thị Lan (lan@thi360.vn)")).toBeInTheDocument();
    });

    // Bỏ chọn người chấm -> bấm Xác nhận duyệt bị chặn tại chỗ, không gọi API.
    await user.click(within(dialog).getByRole("button", { name: "Xóa người chấm đã chọn" }));
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận duyệt" }));
    expect(
      await within(dialog).findByText("Vui lòng chọn người chấm lại trước khi duyệt."),
    ).toBeInTheDocument();
    expect(
      fakeApi.calls.filter((c) => c.path.endsWith("/decision")),
    ).toHaveLength(0);

    // Chọn lại người chấm và duyệt.
    await user.click(within(dialog).getByRole("combobox", { name: "Chọn người chấm" }));
    await user.click(await screen.findByRole("option", { name: /Nguyễn Thị Lan/ }));
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận duyệt" }));

    await waitFor(() => {
      const postCall = fakeApi.calls.find(
        (c) =>
          c.method === "POST" &&
          c.path === "/api/v1/admin/grading/regrade-requests/{id}/decision",
      );
      expect(postCall?.options?.params).toEqual({ path: { id: CASE_1_ID } });
      expect(postCall?.options?.body).toEqual({
        decision: "APPROVE",
        regraderId: GRADER_1_ID,
        version: 3,
      });
    });
  });

  it("từ chối bắt buộc lý do qua ConfirmDialog và gửi đúng payload", async () => {
    const reqCase = makeRegradeCase();
    fakeApi.get(
      "/api/v1/admin/grading/regrade-requests",
      ok({ items: [reqCase], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    );
    fakeApi.post(
      "/api/v1/admin/grading/regrade-requests/{id}/decision",
      ok({ ...reqCase, state: "REJECTED", version: 4 }),
    );

    const user = userEvent.setup();
    renderGradingUi(<RegradeApprovalsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    const table = await screen.findByRole("table", {
      name: "Danh sách yêu cầu chấm lại chờ duyệt",
    });
    await user.click(within(table).getByRole("button", { name: "Từ chối" }));
    const dialog = await screen.findByRole("dialog", { name: "Từ chối yêu cầu chấm lại" });
    const confirmBtn = within(dialog).getByRole("button", { name: "Xác nhận từ chối" });
    const reasonField = within(dialog).getByLabelText(/Lý do từ chối/);

    await user.click(confirmBtn);
    await waitFor(() => expect(reasonField).toHaveFocus());
    expect(reasonField).toHaveAttribute("aria-invalid", "true");
    expect(fakeApi.calls.filter((c) => c.path.endsWith("/decision"))).toHaveLength(0);

    await user.type(reasonField, "  Điểm cũ đã đúng đáp án  ");
    await user.click(confirmBtn);

    await waitFor(() => {
      const postCall = fakeApi.calls.find((c) => c.path.endsWith("/decision"));
      expect(postCall?.options?.body).toEqual({
        decision: "REJECT",
        reason: "Điểm cũ đã đúng đáp án",
        version: 3,
      });
    });
  });

  it("chặn lý do từ chối vượt quá 1.000 ký tự và không gọi API", async () => {
    const reqCase = makeRegradeCase();
    fakeApi.get(
      "/api/v1/admin/grading/regrade-requests",
      ok({ items: [reqCase], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    );

    const user = userEvent.setup();
    renderGradingUi(<RegradeApprovalsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    await user.click(await screen.findByRole("button", { name: "Từ chối" }));
    const dialog = await screen.findByRole("dialog", { name: "Từ chối yêu cầu chấm lại" });
    const reasonField = within(dialog).getByLabelText(/Lý do từ chối/);
    await user.click(reasonField);
    await user.paste("a".repeat(1001));
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận từ chối" }));

    const alert = await within(dialog).findByRole("alert");
    expect(alert).toHaveTextContent("Lý do từ chối không được vượt quá 1.000 ký tự.");
    expect(fakeApi.calls.filter((c) => c.path.endsWith("/decision"))).toHaveLength(0);
  });

  it("lỗi REOPEN_SELF_APPROVAL, REGRADE_BASIS_CHANGED, VERSION_CONFLICT hiện câu thân thiện song ngữ vi và en", async () => {
    const cases: Array<{
      code: string;
      closesDialog: boolean;
      viText: string;
      enText: string;
    }> = [
      {
        code: "REOPEN_SELF_APPROVAL",
        closesDialog: false,
        viText: "Bạn không thể tự duyệt yêu cầu chấm lại do chính mình gửi.",
        enText: "You cannot approve a regrade request that you submitted yourself.",
      },
      {
        code: "REGRADE_BASIS_CHANGED",
        closesDialog: true,
        viText: "Điểm gốc của ít nhất một câu trong yêu cầu đã thay đổi.",
        enText: "The baseline grade of at least one question in this request has changed.",
      },
      {
        code: "VERSION_CONFLICT",
        closesDialog: true,
        viText: "Dữ liệu đã được cập nhật ở nơi khác.",
        enText: "This grade was updated elsewhere.",
      },
    ];

    for (const locale of ["vi", "en"] as const) {
      for (const errCase of cases) {
        fakeApi.reset();
        const reqCase = makeRegradeCase();
        fakeApi.get(
          "/api/v1/admin/grading/regrade-requests",
          ok({ items: [reqCase], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
        );
        fakeApi.get(
          "/api/v1/admin/grading/items/{itemId}",
          ok(
            makeDetail({
              itemId: ITEM_1_ID,
              state: "DONE",
              assignment: {
                assignee: { fullName: GRADER_1.fullName, email: GRADER_1.email },
                dueAt: "2026-12-15T04:00:00Z",
                overdue: false,
                round: "FIRST",
                version: 1,
              },
            }),
          ),
        );
        fakeApi.get("/api/v1/admin/grading/graders", ok([GRADER_1]));
        fakeApi.post(
          "/api/v1/admin/grading/regrade-requests/{id}/decision",
          fail(409, { code: errCase.code, message: errCase.code }),
        );

        const user = userEvent.setup();
        const { unmount } = renderGradingUi(<RegradeApprovalsView />, {
          locale,
          session: makeSession({ permissions: ["GRADING.MANAGE"] }),
        });

        await user.click(
          await screen.findByRole("button", { name: locale === "vi" ? "Duyệt" : "Approve" }),
        );
        const dialog = await screen.findByRole("dialog");
        await waitFor(() => {
          expect(within(dialog).getByText("Nguyễn Thị Lan (lan@thi360.vn)")).toBeInTheDocument();
        });
        await user.click(
          within(dialog).getByRole("button", {
            name: locale === "vi" ? "Xác nhận duyệt" : "Confirm approval",
          }),
        );

        if (errCase.closesDialog) {
          await waitFor(() => {
            expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
          });
          const alert = await screen.findByRole("alert");
          expect(alert).toHaveTextContent(locale === "vi" ? errCase.viText : errCase.enText);
          expect(alert).not.toHaveTextContent(errCase.code);
          expect(
            fakeApi.calls.filter(
              (c) => c.method === "GET" && c.path === "/api/v1/admin/grading/regrade-requests",
            ).length,
          ).toBeGreaterThanOrEqual(2);
        } else {
          const alert = await within(dialog).findByRole("alert");
          expect(alert).toHaveTextContent(locale === "vi" ? errCase.viText : errCase.enText);
          expect(alert).not.toHaveTextContent(errCase.code);
        }
        unmount();
      }
    }
  });

  it("hỗ trợ đủ trạng thái đang tải, rỗng và lỗi với nút thử lại", async () => {
    fakeApi.pending("/api/v1/admin/grading/regrade-requests");
    const loadingView = renderGradingUi(<RegradeApprovalsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });
    expect(
      loadingView.container.querySelector('[aria-busy="true"][aria-label="Đang tải danh sách yêu cầu chấm lại…"]'),
    ).not.toBeNull();
    loadingView.unmount();

    fakeApi.reset();
    fakeApi.get(
      "/api/v1/admin/grading/regrade-requests",
      ok({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 }),
    );
    const emptyView = renderGradingUi(<RegradeApprovalsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });
    expect(
      await screen.findByText("Không có yêu cầu khớp trạng thái đã chọn"),
    ).toBeInTheDocument();
    emptyView.unmount();

    fakeApi.reset();
    let failedOnce = true;
    fakeApi.get("/api/v1/admin/grading/regrade-requests", () =>
      failedOnce
        ? fail(500, { code: "INTERNAL_ERROR" })
        : ok({ items: [makeRegradeCase()], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    );
    const user = userEvent.setup();
    renderGradingUi(<RegradeApprovalsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });
    expect(
      await screen.findByText("Không tải được danh sách yêu cầu chấm lại"),
    ).toBeInTheDocument();
    failedOnce = false;
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("#AB12CD34")).toBeInTheDocument();
  });

  it("xung đột khi refetch thất bại không khẳng định đã tải lại, và banner xung đột tự xóa khi đổi trang", async () => {
    let getCount = 0;
    fakeApi.get("/api/v1/admin/grading/regrade-requests", (call) => {
      getCount += 1;
      const query = (call.options?.params as { query?: Record<string, unknown> } | undefined)?.query;
      if (getCount === 2) {
        return fail(500, { code: "INTERNAL_ERROR" });
      }
      return ok({
        items: [
          makeRegradeCase({
            id: query?.page === 1 ? "77777777-7777-4777-8777-777777777772" : CASE_1_ID,
            attemptCode: query?.page === 1 ? "CD34EF56" : "AB12CD34",
          }),
        ],
        page: typeof query?.page === "number" ? query.page : 0,
        size: 20,
        totalItems: 25,
        totalPages: 2,
      });
    });
    fakeApi.post(
      "/api/v1/admin/grading/regrade-requests/{id}/decision",
      fail(409, { code: "REGRADE_BASIS_CHANGED", message: "Basis changed" }),
    );

    const user = userEvent.setup();
    renderGradingUi(<RegradeApprovalsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    await user.click(await screen.findByRole("button", { name: "Từ chối" }));
    const dialog = await screen.findByRole("dialog", { name: "Từ chối yêu cầu chấm lại" });
    await user.type(within(dialog).getByLabelText(/Lý do từ chối/), "Điểm cũ hợp lý");
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận từ chối" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    const alerts = await screen.findAllByRole("alert");
    expect(alerts).toHaveLength(1);
    expect(alerts[0]).toHaveTextContent(
      "Điểm gốc của ít nhất một câu trong yêu cầu đã thay đổi. Không thể tải lại danh sách mới nhất, vui lòng thử lại.",
    );
    expect(alerts[0]).not.toHaveTextContent("đã tải lại");

    await user.click(screen.getByRole("button", { name: "Sau" }));
    await waitFor(() => {
      expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    });
    expect(await screen.findByText("#CD34EF56")).toBeInTheDocument();
  });
});
