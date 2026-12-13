import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";
import { GradingSettingsDialog } from "../components/grading-settings-dialog";
import { GradingStatsView } from "../components/grading-stats-view";
import type { GradingStatsResponse } from "../types";
import { EXAM_KIND_CATALOG_FIXTURES, makeSession, renderGradingUi } from "./grading-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

withRealApi();

const SAMPLE_STATS: GradingStatsResponse = {
  backlog: { waiting: 5, inProgress: 2, overdue: 1 },
  finalized: 4,
  regraded: 1,
  durationMedianMinutes: 150,
  durationP90Minutes: 600,
  onTimeRate: 0.75,
  ai: { count: 2, matchRate: 0.5, meanAbsDiff: 1.5 },
  appeals: { submitted: 3, approved: 2, rejected: 1, changed: 1, increased: 1, decreased: 0 },
  perGrader: [
    {
      fullName: "Nguyễn Thị Lan",
      email: "lan@thi360.test",
      finalized: 4,
      durationMedianMinutes: 90,
      lateCount: 1,
      activeCount: 2,
    },
  ],
};

const EMPTY_STATS: GradingStatsResponse = {
  backlog: { waiting: 0, inProgress: 0, overdue: 0 },
  finalized: 0,
  regraded: 0,
  perGrader: [],
  ai: { count: 0 },
  appeals: { submitted: 0, approved: 0, rejected: 0, changed: 0, increased: 0, decreased: 0 },
};

beforeEach(() => {
  fakeApi.get("/api/v1/catalog/options", ok(EXAM_KIND_CATALOG_FIXTURES));
});

describe("AC-7: Tab Thống kê (4 trạng thái + số liệu ĐT 58) & Modal Cài đặt", () => {
  it("hiển thị đủ 4 trạng thái: đang tải, lỗi + thử lại, rỗng, và dữ liệu đầy đủ không lộ ID", async () => {
    // 1. Đang tải
    fakeApi.pending("/api/v1/admin/grading/stats");
    const { unmount: unmountLoading } = renderGradingUi(<GradingStatsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });
    expect(screen.getByRole("status", { name: "Đang tải thống kê chấm tự luận…" })).toBeInTheDocument();
    unmountLoading();

    // 2. Lỗi + Thử lại
    let calls = 0;
    fakeApi.get("/api/v1/admin/grading/stats", () => {
      calls += 1;
      if (calls === 1) return fail(500, { code: "INTERNAL_ERROR" });
      return ok(EMPTY_STATS);
    });
    const { unmount: unmountError } = renderGradingUi(<GradingStatsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });
    expect(await screen.findByText("Không tải được thống kê chấm")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    // 3. Rỗng sau khi thử lại
    expect(await screen.findByText("Chưa có dữ liệu thống kê")).toBeInTheDocument();
    unmountError();

    // 4. Có dữ liệu theo ĐT 58
    fakeApi.get("/api/v1/admin/grading/stats", ok(SAMPLE_STATS));
    renderGradingUi(<GradingStatsView />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    expect(await screen.findByText("2 giờ 30 phút")).toBeInTheDocument();
    expect(screen.getByText("75%")).toBeInTheDocument();
    expect(screen.getByText("50%")).toBeInTheDocument();
    expect(screen.getByText("1,5")).toBeInTheDocument();

    const table = screen.getByRole("table", { name: "Thống kê theo người chấm" });
    expect(within(table).getByText("Nguyễn Thị Lan")).toBeInTheDocument();
    expect(within(table).getByText("lan@thi360.test")).toBeInTheDocument();
    expect(within(table).getByText("1 giờ 30 phút")).toBeInTheDocument();
  });

  it("không gọi API thống kê khi phiên không có GRADING.MANAGE", async () => {
    fakeApi.get("/api/v1/admin/grading/stats", ok(SAMPLE_STATS));
    renderGradingUi(<GradingStatsView />, {
      session: makeSession({ permissions: ["GRADING.VIEW", "GRADING.MODIFY"] }),
    });
    await waitFor(() => {
      expect(
        fakeApi.calls.some((call) => call.path === "/api/v1/admin/grading/stats"),
      ).toBe(false);
    });
  });

  it("Modal Cài đặt: kiểm khoảng 1–30, trạng thái lỗi/thử lại, gửi PUT /grading/settings với version và đóng modal", async () => {
    const putBodies: Array<Record<string, unknown>> = [];
    let getCalls = 0;
    fakeApi.get("/api/v1/admin/grading/settings", () => {
      getCalls += 1;
      if (getCalls === 1) return fail(500, { code: "INTERNAL_ERROR" });
      return ok({ defaultWorkingDays: 3, version: 5 });
    });
    fakeApi.put("/api/v1/admin/grading/settings", (call) => {
      const body = (call.options?.body ?? {}) as Record<string, unknown>;
      putBodies.push(body);
      return ok({ defaultWorkingDays: Number(body.defaultWorkingDays), version: 6 });
    });

    const onOpenChange = vi.fn();
    const user = userEvent.setup();
    renderGradingUi(<GradingSettingsDialog open onOpenChange={onOpenChange} />, {
      session: makeSession({ permissions: ["GRADING.MANAGE"] }),
    });

    expect(await screen.findByText("Không tải được cài đặt chấm")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));

    const input = await screen.findByLabelText("Số ngày làm việc mặc định");
    expect(input).toHaveValue("3");

    await user.clear(input);
    await user.type(input, "31");
    await user.click(screen.getByRole("button", { name: "Lưu cài đặt" }));
    expect(
      await screen.findByText("Số ngày làm việc phải nằm trong khoảng từ 1 đến 30."),
    ).toBeInTheDocument();
    expect(putBodies).toHaveLength(0);
    expect(onOpenChange).not.toHaveBeenCalled();

    await user.clear(input);
    await user.type(input, "2");
    await user.click(screen.getByRole("button", { name: "Lưu cài đặt" }));
    await waitFor(() => expect(putBodies).toEqual([{ defaultWorkingDays: 2, version: 5 }]));
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
  });
});
