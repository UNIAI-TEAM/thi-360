import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { onlineManager } from "@tanstack/react-query";

import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { ReconciliationStatus } from "../components/reconciliation-status";
import { makeReconciliationLatest, renderOrdersUi } from "./order-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});
withRealApi();

describe("ReconciliationStatus (AC-22, UNI-3161)", () => {
  beforeEach(() => {
    fakeApi.reset();
    onlineManager.setOnline(true);
  });

  afterEach(() => {
    onlineManager.setOnline(true);
  });

  it("gọn một dòng: ngày đối soát, giờ tạo và chỉ các mục lệch", async () => {
    fakeApi.get("/api/v1/admin/reconciliation-reports/latest", () =>
      ok(makeReconciliationLatest()),
    );

    renderOrdersUi(<ReconciliationStatus />);

    const line = await screen.findByText(/Đối soát ngày 20\/11\/2026/);
    expect(line).toBeInTheDocument();
    const mismatches = screen.getByText(/Đã thu tiền chưa cấp quyền: 1/);
    expect(mismatches).toHaveTextContent(
      "Đã thu tiền chưa cấp quyền: 1 · Giao dịch treo quá hạn: 2 · Khoản thu thừa chưa hoàn: 3 · Tiền về muộn chờ xử lý: 4",
    );
    expect(mismatches.className).toContain("text-warning");
    expect(screen.queryByText("Báo cáo được tạo tự động bởi tác vụ đối soát cuối ngày.")).not.toBeInTheDocument();
  });

  it("bỏ mục bằng 0 và nêu rõ không có ngoại lệ nội bộ (không phải khớp sao kê ngân hàng)", async () => {
    const zeroLatest = makeReconciliationLatest();
    if (zeroLatest.available && zeroLatest.report) {
      zeroLatest.report.paidUnfulfilledCount = 0;
      zeroLatest.report.unknownPaymentCount = 0;
      zeroLatest.report.unrefundedExcessCount = 0;
      zeroLatest.report.pendingLateSuccessCount = 0;
    }
    fakeApi.get("/api/v1/admin/reconciliation-reports/latest", () => ok(zeroLatest));

    renderOrdersUi(<ReconciliationStatus />);

    expect(
      await screen.findByText("không có ngoại lệ nội bộ (không phải khớp sao kê ngân hàng)"),
    ).toBeInTheDocument();
    expect(screen.queryByText(/Đã thu tiền chưa cấp quyền/)).not.toBeInTheDocument();
  });

  it("hiện trạng thái bình tĩnh khi chưa có báo cáo (available = false)", async () => {
    fakeApi.get("/api/v1/admin/reconciliation-reports/latest", () =>
      ok({ available: false }),
    );

    renderOrdersUi(<ReconciliationStatus />);

    expect(await screen.findByText("Chưa chạy đối soát ngày")).toBeInTheDocument();
  });

  it("hiện cảnh báo nội tuyến và cho thử lại khi API báo cáo lỗi 500", async () => {
    const user = userEvent.setup();
    let calls = 0;
    fakeApi.get("/api/v1/admin/reconciliation-reports/latest", () => {
      calls += 1;
      if (calls === 1) {
        return fail(500, { code: "INTERNAL_ERROR", message: "boom" });
      }
      return ok(makeReconciliationLatest());
    });

    renderOrdersUi(<ReconciliationStatus />);

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Không tải được báo cáo đối soát gần nhất.");

    await user.click(screen.getByRole("button", { name: "Thử tải lại" }));

    await waitFor(() => {
      expect(screen.getByText(/20\/11\/2026/)).toBeInTheDocument();
    });
    expect(calls).toBe(2);
  });

  it("hiện thông báo ngoại tuyến và nút Thử tải lại khi offline thay vì skeleton vô hạn (R1-42)", async () => {
    const user = userEvent.setup();
    fakeApi.get("/api/v1/admin/reconciliation-reports/latest", () =>
      ok(makeReconciliationLatest()),
    );

    try {
      act(() => {
        onlineManager.setOnline(false);
      });

      renderOrdersUi(<ReconciliationStatus />);

      const alert = await screen.findByRole("alert");
      expect(alert).toHaveTextContent("Thiết bị đang ngoại tuyến, chưa tải được báo cáo đối soát.");

      act(() => {
        onlineManager.setOnline(true);
      });
      await user.click(screen.getByRole("button", { name: "Thử tải lại" }));

      expect(await screen.findByText(/20\/11\/2026/)).toBeInTheDocument();
    } finally {
      act(() => {
        onlineManager.setOnline(true);
      });
    }
  });
});
