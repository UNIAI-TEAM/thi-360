import * as apiClient from "@thi360/api-client";
import { screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { Board } from "./board";
import * as reportModel from "./model";

const searchParamsMock = vi.hoisted(() => ({ value: new URLSearchParams("group=COMMERCE") }));

vi.mock("next/navigation", () => ({
  useSearchParams: () => searchParamsMock.value,
}));

vi.mock("@/features/session/session-provider", () => ({
  useSession: () => ({
    status: "ready",
    session: {
      id: "admin-1",
      realm: "MASTER",
      permissions: ["REPORT.VIEW", "ORDER.VIEW", "REPORT.EXPORT"],
    },
  }),
}));

describe("Reports Board", () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    // 2026-12-03T18:00:00Z = 04/12/2026 01:00 giờ Việt Nam (Asia/Ho_Chi_Minh).
    // 7 ngày gần nhất = 28/11/2026 -> 04/12/2026 (vượt ranh giới đầu tháng).
    vi.setSystemTime(new Date("2026-12-03T18:00:00Z"));
    searchParamsMock.value = new URLSearchParams("group=COMMERCE");
    window.history.replaceState(null, "", "/reports?group=COMMERCE");
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it("mặc định khoảng ngày là 7 ngày gần nhất theo giờ Việt Nam (hôm nay - 6 đến hôm nay) và hiển thị dd/MM/yyyy", async () => {
    vi.spyOn(apiClient, "getReportDictionary").mockResolvedValue([
      { group: "COMMERCE", key: "gross", family: "MONEY", unit: "VND" },
    ]);
    const applySpy = vi.spyOn(reportModel, "apply").mockResolvedValue("snap-1");

    renderWithProviders(<Board />);

    const fromInput = (await screen.findByLabelText("Từ ngày")) as HTMLInputElement;
    const toInput = (await screen.findByLabelText("Đến ngày")) as HTMLInputElement;

    expect(fromInput.type).toBe("text");
    expect(fromInput.value).toBe("28/11/2026");
    expect(toInput.value).toBe("04/12/2026");

    await waitFor(() => {
      expect(applySpy).toHaveBeenCalledWith(
        expect.anything(),
        {
          group: "COMMERCE",
          fromDate: "2026-11-28",
          toDate: "2026-12-04",
          zone: "Asia/Ho_Chi_Minh",
        },
        "totals",
      );
    });
  });

  it("hiển thị kỳ báo cáo và mốc chốt dữ liệu dạng dd/MM/yyyy ở cả vi và en", async () => {
    searchParamsMock.value = new URLSearchParams("snapshot=snap-1&mode=totals&group=COMMERCE");
    vi.spyOn(apiClient, "getReportDictionary").mockResolvedValue([
      { group: "COMMERCE", key: "gross", family: "MONEY", unit: "VND" },
    ]);
    vi.spyOn(reportModel, "reopen").mockResolvedValue({
      kind: "totals",
      group: "COMMERCE",
      summary: {
        snapshotId: "snap-1",
        asOf: "2026-12-04T02:15:09Z", // 04/12/2026 09:15:09 UTC+7
        filter: {
          group: "COMMERCE",
          fromDate: "2026-11-28",
          toDate: "2026-12-04",
          zone: "Asia/Ho_Chi_Minh",
        },
        dictionary: [{ group: "COMMERCE", key: "gross", family: "MONEY", unit: "VND" }],
        totals: { gross: { availability: "DATA", value: 100000 } },
      },
    });

    const { unmount } = renderWithProviders(<Board />, { locale: "vi" });
    expect(await screen.findByText("28/11/2026")).toBeInTheDocument();
    expect(screen.getByText("04/12/2026")).toBeInTheDocument();
    expect(screen.getAllByText(/04\/12\/2026 09:15:09/).length).toBeGreaterThan(0);
    unmount();

    renderWithProviders(<Board />, { locale: "en" });
    expect(await screen.findByText("28/11/2026")).toBeInTheDocument();
    expect(screen.getByText("04/12/2026")).toBeInTheDocument();
    expect(screen.getAllByText(/04\/12\/2026 09:15:09/).length).toBeGreaterThan(0);
  });
});
