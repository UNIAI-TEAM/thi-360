import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { onlineManager } from "@tanstack/react-query";

import { ExamListingView } from "@/features/exams/listing/listing-tab";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { OrderBuyersView } from "../components/order-buyers-view";
import { OrderDetailView } from "../components/order-detail-view";
import { readRememberedListHref, rememberListUrl } from "@/lib/list-return";
import {
  makeBuyerRow,
  makeBuyersResponse,
  makeOrderDetail,
  makeOrderListResponse,
  makeOrderSummary,
  renderOrdersUi,
  resetMockNavigation,
} from "./order-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});
vi.mock("next/navigation", async () => {
  const fixtures = await import("./order-fixtures");
  return fixtures.createNextNavigationMock();
});
withRealApi();

const EXAM_ID = "019a0000-0000-7000-8000-000000000201";

function mockAdminExamAndListing() {
  fakeApi.get("/api/v1/admin/exams/{id}", () =>
    ok({
      id: EXAM_ID,
      code: "IELTS-01",
      name: "IELTS Academic 01",
      kind: "HSA",
      scope: "FULL",
      status: "PUBLISHED",
      revision: 1,
      servingVersion: 1,
      hasUnpublishedChanges: false,
      questionCount: 10,
      durationMinutes: 60,
      hasEnglishOption: false,
      combinationCount: 0,
      timing: "SHARED",
      practiceScoring: "SUM",
      hasEssay: false,
      check: { status: "CHECKED", issueCount: 0 },
      attemptCount: 0,
      updatedAt: "2026-11-21T00:00:00Z",
      updatedBy: { id: "u1", username: "admin", fullName: "Admin" },
      yearsConfirmed: true,
      parts: [],
      versions: [],
    }),
  );
  fakeApi.get("/api/v1/admin/exams/{examId}/listing", () =>
    ok({
      examId: EXAM_ID,
      revision: 1,
      hasUnpublishedChanges: false,
      listPriceVnd: 299000,
      attemptsGranted: 3,
      benefitAiExplanation: true,
      benefitStrengthWeakness: false,
      checkIssues: [],
    }),
  );
}

describe("OrderBuyersView & Exam buyers link (AC-5, AC-6)", () => {
  beforeEach(() => {
    fakeApi.reset();
    resetMockNavigation("/orders/buyers", "");
  });

  afterEach(() => {
    onlineManager.setOnline(true);
  });

  it("đếm đúng số tài khoản riêng biệt, gộp nhiều đơn của cùng người mua và hiển thị tổng đã trả + lượt còn lại (AC-5 một tài khoản mua hai đơn)", async () => {
    fakeApi.get("/api/v1/admin/exams", () =>
      ok({
        items: [{ id: EXAM_ID, code: "IELTS-01", name: "IELTS Academic 01" }],
      }),
    );
    fakeApi.get("/api/v1/admin/exams/{id}/buyers", () =>
      ok(makeBuyersResponse([makeBuyerRow()], { totalBuyers: 1, totalItems: 1 })),
    );

    resetMockNavigation("/orders/buyers", `?exam=${EXAM_ID}`);
    renderOrdersUi(<OrderBuyersView />);

    expect(await screen.findByText("Nguyen Van An")).toBeInTheDocument();
    expect(screen.getByText("Số tài khoản đã mua:")).toBeInTheDocument();
    expect(screen.getByText("1")).toBeInTheDocument();
    expect(screen.getByText("2 đơn đã trả")).toBeInTheDocument();
    expect(screen.getByText("5 / 6")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "DH-261121-0002" })).toHaveAttribute(
      "href",
      "/orders/DH-261121-0002",
    );
    expect(screen.getByRole("link", { name: "DH-261120-0001" })).toHaveAttribute(
      "href",
      "/orders/DH-261120-0001",
    );
    expect(
      screen.getByRole("link", { name: "Xem đơn DH-261121-0002 của an.nguyen" }),
    ).toHaveAttribute("href", "/orders/DH-261121-0002");
  });

  it("hiện trạng thái rỗng và lỗi có nút thử lại; không gọi /admin/exams khi thiếu EXAM.VIEW", async () => {
    const user = userEvent.setup();
    let calledAdminExams = false;
    let calls = 0;

    fakeApi.get("/api/v1/admin/exams", () => {
      calledAdminExams = true;
      return fail(403, { code: "FORBIDDEN" });
    });
    fakeApi.get("/api/v1/admin/orders", () =>
      ok(makeOrderListResponse([makeOrderSummary({ examId: EXAM_ID })])),
    );
    fakeApi.get("/api/v1/admin/exams/{id}/buyers", () => {
      calls += 1;
      if (calls === 1) return fail(500, { code: "INTERNAL_ERROR", message: "err" });
      return ok(makeBuyersResponse([], { totalBuyers: 0, totalItems: 0 }));
    });

    resetMockNavigation("/orders/buyers", `?exam=${EXAM_ID}`);
    renderOrdersUi(<OrderBuyersView />, { permissions: ["ORDER.VIEW"] });

    expect(await screen.findByText("Không tải được danh sách người mua")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));

    expect(await screen.findByText("Chưa có người mua")).toBeInTheDocument();
    expect(calledAdminExams).toBe(false);
    expect(screen.queryByRole("link", { name: /Mở trang bài thi/ })).not.toBeInTheDocument();
  });

  it("hiện liên kết Người mua từ tab Thông tin bán chỉ khi có quyền ORDER.VIEW (AC-6 liên kết từ bài thi)", async () => {
    mockAdminExamAndListing();

    const { unmount } = renderOrdersUi(<ExamListingView examId={EXAM_ID} />, {
      permissions: ["EXAM.VIEW", "ORDER.VIEW"],
    });

    const link = await screen.findByRole("link", { name: /Người mua/ });
    expect(link).toHaveAttribute("href", `/orders/buyers?exam=${EXAM_ID}`);
    unmount();

    renderOrdersUi(<ExamListingView examId={EXAM_ID} />, {
      permissions: ["EXAM.VIEW", "EXAM.MODIFY"],
    });

    await screen.findByRole("form", { name: "Thông tin bán" });
    expect(screen.queryByRole("link", { name: /Người mua/ })).not.toBeInTheDocument();
  });

  it("chế độ en: dùng số ít '1 paid order' và số nhiều '2 paid orders' cùng data-exam-content trên option động (D-1, D-6)", async () => {
    const user = userEvent.setup();
    fakeApi.get("/api/v1/admin/exams", () =>
      ok({
        items: [{ id: EXAM_ID, code: "DS-HSA-01", name: "HSA Đề thi thử 01" }],
      }),
    );
    fakeApi.get("/api/v1/admin/exams/{id}/buyers", () =>
      ok(
        makeBuyersResponse(
          [
            makeBuyerRow({ userId: "u-single", username: "single.user", purchaseCount: 1 }),
            makeBuyerRow({ userId: "u-multi", username: "multi.user", purchaseCount: 2 }),
          ],
          { totalBuyers: 2, totalItems: 2 },
        ),
      ),
    );

    resetMockNavigation("/orders/buyers", `?exam=${EXAM_ID}`);
    renderOrdersUi(<OrderBuyersView />, { locale: "en" });

    expect(await screen.findByText("1 paid order")).toBeInTheDocument();
    expect(screen.getByText("2 paid orders")).toBeInTheDocument();

    const trigger = screen.getByRole("combobox", { name: "Exam" });
    await user.click(trigger);

    await waitFor(() => {
      const optionMarker = document.querySelector('[role="option"] [data-exam-content]');
      expect(optionMarker).not.toBeNull();
      expect(optionMarker).toHaveTextContent("HSA Đề thi thử 01 (DS-HSA-01)");
    });
  });

  it("khung hẹp (< 640px): ListCard hiện các liên kết mã đơn bấm được với relative z-1 (D-7)", async () => {
    const rectSpy = vi
      .spyOn(HTMLElement.prototype, "getBoundingClientRect")
      .mockReturnValue({
        width: 350,
        height: 400,
        top: 0,
        left: 0,
        bottom: 400,
        right: 350,
        x: 0,
        y: 0,
        toJSON: () => ({}),
      });

    try {
      fakeApi.get("/api/v1/admin/exams", () =>
        ok({
          items: [{ id: EXAM_ID, code: "DS-HSA-01", name: "HSA Test 01" }],
        }),
      );
      fakeApi.get("/api/v1/admin/exams/{id}/buyers", () =>
        ok(makeBuyersResponse([makeBuyerRow()], { totalBuyers: 1, totalItems: 1 })),
      );

      resetMockNavigation("/orders/buyers", `?exam=${EXAM_ID}`);
      renderOrdersUi(<OrderBuyersView />);

      const orderLink1 = await screen.findByRole("link", { name: "DH-261121-0002" });
      const orderLink2 = screen.getByRole("link", { name: "DH-261120-0001" });
      expect(orderLink1).toHaveAttribute("href", "/orders/DH-261121-0002");
      expect(orderLink2).toHaveAttribute("href", "/orders/DH-261120-0001");
      expect(orderLink1.className).toContain("relative");
      expect(orderLink1.className).toContain("z-1");
    } finally {
      rectSpy.mockRestore();
    }
  });

  it("tự động kéo page về trang hợp lệ khi URL vượt quá totalPages (R1-29)", async () => {
    const requestedPages: number[] = [];
    fakeApi.get("/api/v1/admin/exams", () =>
      ok({
        items: [{ id: EXAM_ID, code: "IELTS-01", name: "IELTS Academic 01" }],
      }),
    );
    fakeApi.get("/api/v1/admin/exams/{id}/buyers", (req) => {
      const params = req.options?.params as { query?: { page?: number } } | undefined;
      const page = Number(params?.query?.page ?? 0);
      requestedPages.push(page);
      return ok(
        makeBuyersResponse([makeBuyerRow()], {
          page: 0,
          size: 20,
          totalItems: 1,
          totalPages: 1,
          totalBuyers: 1,
        }),
      );
    });

    resetMockNavigation("/orders/buyers", `?exam=${EXAM_ID}&page=5`);
    renderOrdersUi(<OrderBuyersView />);

    expect(await screen.findByText("Nguyen Van An")).toBeInTheDocument();
    await waitFor(() => {
      expect(requestedPages).toContain(0);
    });
  });

  it("khi ngoại tuyến và đổi bài thi, hiện trạng thái ngoại tuyến thay vì giữ dữ liệu cũ (R1-42)", async () => {
    const user = userEvent.setup();
    const exam2Id = "019a0000-0000-7000-8000-000000000202";
    fakeApi.get("/api/v1/admin/exams", () =>
      ok({
        items: [
          { id: EXAM_ID, code: "IELTS-01", name: "IELTS Academic 01" },
          { id: exam2Id, code: "IELTS-02", name: "IELTS Academic 02" },
        ],
      }),
    );
    fakeApi.get("/api/v1/admin/exams/{id}/buyers", (req) => {
      const params = req.options?.params as { path?: { id?: string } } | undefined;
      if (params?.path?.id === EXAM_ID) {
        return ok(makeBuyersResponse([makeBuyerRow()], { totalBuyers: 1, totalItems: 1 }));
      }
      return ok(makeBuyersResponse([], { totalBuyers: 0, totalItems: 0 }));
    });

    resetMockNavigation("/orders/buyers", `?exam=${EXAM_ID}`);
    renderOrdersUi(<OrderBuyersView />);

    expect(await screen.findByText("Nguyen Van An")).toBeInTheDocument();

    act(() => {
      onlineManager.setOnline(false);
    });

    const selectTrigger = screen.getByRole("combobox", { name: "Bài thi" });
    await user.click(selectTrigger);
    await user.click(await screen.findByRole("option", { name: /IELTS Academic 02/ }));

    expect(await screen.findByText("Đang ngoại tuyến")).toBeInTheDocument();
    expect(screen.queryByText("Nguyen Van An")).not.toBeInTheDocument();
  });

  it("hiện lỗi tải danh sách bài thi để chọn với nút Thử lại và khôi phục khi gọi lại thành công (R1-43)", async () => {
    const user = userEvent.setup();
    let examCalls = 0;
    fakeApi.get("/api/v1/admin/exams", () => {
      examCalls += 1;
      if (examCalls === 1) {
        return fail(500, { code: "INTERNAL_ERROR", message: "boom" });
      }
      return ok({
        items: [{ id: EXAM_ID, code: "IELTS-01", name: "IELTS Academic 01" }],
      });
    });

    resetMockNavigation("/orders/buyers", "");
    renderOrdersUi(<OrderBuyersView />);

    expect(
      await screen.findByText("Không tải được danh sách bài thi để chọn."),
    ).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));

    const selectTrigger = await screen.findByRole("combobox", { name: "Bài thi" });
    await user.click(selectTrigger);
    expect(await screen.findByRole("option", { name: /IELTS Academic 01/ })).toBeInTheDocument();
  });

  it("UNI-3123 AC-3: mở đơn lẻ cũ chứa benefits.practice=true và resultView không lỗi, không hiện ôn luyện hay mức xem", async () => {
    resetMockNavigation("/orders/DH-OLD-EXAM-01", "");
    fakeApi.get("/api/v1/admin/orders/{code}", () =>
      ok(
        makeOrderDetail({
          orderId: "ord-old-exam-1",
          code: "DH-OLD-EXAM-01",
          productType: "EXAM",
          benefits: {
            aiExplanation: true,
            strengthWeakness: true,
            practice: true,
            note: "Ghi chú đơn cũ",
          } as unknown as ReturnType<typeof makeOrderDetail>["benefits"],
          ...({ resultView: "SCORE" } as Record<string, unknown>),
        }),
      ),
    );

    renderOrdersUi(<OrderDetailView code="DH-OLD-EXAM-01" />);
    expect(await screen.findByText("Đơn hàng DH-OLD-EXAM-01")).toBeInTheDocument();
    expect(screen.getAllByText("IELTS Academic Practice Test 01").length).toBeGreaterThanOrEqual(2);
    expect(screen.queryByText(/Ôn luyện bổ sung/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Mức xem kết quả/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Chỉ điểm|Chỉ xem điểm/i)).not.toBeInTheDocument();
  });

  it("ghi nhớ URL /orders/buyers theo bài thi đã chọn và nút quay lại đơn hàng dùng URL đã ghi nhớ", async () => {
    rememberListUrl("/orders", "/orders?q=buyer1&paymentStatus=SUCCEEDED");
    fakeApi.get("/api/v1/admin/exams", () =>
      ok({
        items: [{ id: EXAM_ID, code: "IELTS-01", name: "IELTS Academic 01" }],
      }),
    );
    fakeApi.get("/api/v1/admin/exams/{id}/buyers", () =>
      ok(makeBuyersResponse([makeBuyerRow()], { totalBuyers: 1, totalItems: 1 })),
    );

    const user = userEvent.setup();
    resetMockNavigation("/orders/buyers", "");
    renderOrdersUi(<OrderBuyersView />);

    const backToOrders = await screen.findByRole("link", { name: "Quay lại danh sách đơn hàng" });
    expect(backToOrders).toHaveAttribute("href", "/orders?q=buyer1&paymentStatus=SUCCEEDED");

    await user.click(screen.getByRole("combobox", { name: "Bài thi" }));
    await user.click(await screen.findByRole("option", { name: /IELTS Academic 01/ }));
    expect(window.location.search).toBe(`?exam=${EXAM_ID}`);
    expect(readRememberedListHref("/orders/buyers")).toBe(`/orders/buyers?exam=${EXAM_ID}`);
  });

  it("không hiện UUID thô ở ô chọn Bài thi khi exam trên URL chưa có trong danh sách (UNI-3380)", async () => {
    const missingUuid = "019a0000-0000-7000-8000-000000000888";
    fakeApi.get("/api/v1/admin/exams", () => ok({ items: [] }));
    fakeApi.get("/api/v1/admin/exams/{id}/buyers", () =>
      ok(makeBuyersResponse([], { totalBuyers: 0, totalItems: 0 })),
    );

    resetMockNavigation("/orders/buyers", `?exam=${missingUuid}`);
    const { container } = renderOrdersUi(<OrderBuyersView />);

    expect(await screen.findByText("Chưa có người mua")).toBeInTheDocument();
    expect(container.textContent).not.toContain(missingUuid);
    expect(screen.getByRole("combobox", { name: "Bài thi" })).toHaveTextContent("Bài thi đang lọc");
  });
});
