import * as apiClient from "@thi360/api-client";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { AppliedScope } from "./applied-scope";
import { Board } from "./board";
import * as filterOptions from "./filter-options";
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
      permissions: ["REPORT.VIEW", "ORDER.VIEW", "REPORT.EXPORT", "EXAM.VIEW", "PROMOTION.VIEW"],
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

  it("Bộ lọc khác dùng ô chọn có tìm kiếm cho voucher/sản phẩm/phiên bản/đề/môn và select cho trạng thái (UNI-3326 #7)", async () => {
    const voucherId = "11111111-1111-4111-8111-111111111111";
    const examId = "22222222-2222-4222-8222-222222222222";
    const versionId = "33333333-3333-4333-8333-333333333333";
    const subjectId = "44444444-4444-4444-8444-444444444444";

    searchParamsMock.value = new URLSearchParams("snapshot=snap-0&mode=totals&group=COMMERCE");
    vi.spyOn(apiClient, "getReportDictionary").mockResolvedValue([
      { group: "COMMERCE", key: "gross", family: "MONEY", unit: "VND" },
      { group: "EXAM_LEARNING", key: "started", family: "ATTEMPT", unit: "attempt" },
    ]);
    vi.spyOn(reportModel, "reopen").mockResolvedValue({
      kind: "totals",
      group: "COMMERCE",
      summary: {
        snapshotId: "snap-0",
        asOf: "2026-12-04T02:15:09Z",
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
    const applySpy = vi.spyOn(reportModel, "apply").mockResolvedValue("snap-1");
    vi.spyOn(filterOptions, "fetchReportVouchers").mockResolvedValue([
      { value: voucherId, label: "GIAM50 · Giảm 50%", textValue: "GIAM50 Giảm 50%" },
    ]);
    vi.spyOn(filterOptions, "fetchReportExams").mockResolvedValue([
      { value: examId, label: "HSA-01 · Đề HSA số 1", textValue: "HSA-01 Đề HSA số 1" },
    ]);
    vi.spyOn(filterOptions, "fetchReportSubjects").mockResolvedValue([
      { value: subjectId, label: "TOAN · Toán học", textValue: "TOAN Toán học" },
    ]);
    vi.spyOn(filterOptions, "fetchReportExamVersions").mockResolvedValue([
      { value: versionId, label: "Phiên bản #2 · Đang phát hành", textValue: "Phiên bản #2 v2" },
    ]);

    renderWithProviders(<Board />);
    const toggle = await screen.findByRole("button", { name: /Bộ lọc khác/ });
    fireEvent.click(toggle);

    const voucherSelect = await screen.findByRole("combobox", { name: "Mã voucher" });
    const productSelect = screen.getByRole("combobox", { name: "Mã sản phẩm" });
    const versionSelect = screen.getByRole("combobox", { name: "Phiên bản sản phẩm" });
    const examSelect = screen.getByRole("combobox", { name: "Mã đề" });
    const subjectSelect = screen.getByRole("combobox", { name: "Mã môn" });
    const statusSelect = screen.getByRole("combobox", { name: "Trạng thái" });

    expect(productSelect).toBeInTheDocument();
    expect(versionSelect).toBeDisabled();

    // Chọn voucher bằng ô tìm kiếm
    fireEvent.click(voucherSelect);
    fireEvent.click(await screen.findByRole("option", { name: "GIAM50 · Giảm 50%" }));

    // Chọn đề thi -> mở khóa ô chọn phiên bản
    fireEvent.click(examSelect);
    fireEvent.click(await screen.findByRole("option", { name: "HSA-01 · Đề HSA số 1" }));
    await waitFor(() => expect(versionSelect).toBeEnabled());

    // Chọn phiên bản, môn và trạng thái thật
    fireEvent.click(versionSelect);
    fireEvent.click(await screen.findByRole("option", { name: "Phiên bản #2 · Đang phát hành" }));

    fireEvent.click(subjectSelect);
    fireEvent.click(await screen.findByRole("option", { name: "TOAN · Toán học" }));

    fireEvent.click(statusSelect);
    fireEvent.click(await screen.findByRole("option", { name: "Đã có điểm" }));

    applySpy.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "Xem báo cáo" }));

    await waitFor(() => {
      expect(applySpy).toHaveBeenCalledWith(
        expect.anything(),
        expect.objectContaining({
          group: "COMMERCE",
          voucherId,
          dimensions: {
            examId,
            productVersionId: versionId,
            subjectId,
            status: "SCORED",
          },
        }),
        "totals",
      );
    });
  });

  it("bộ lọc báo cáo hỗ trợ hiển thị tên nhóm tìm kiếm được theo vi/en, gửi teamId và không hiện UUID", async () => {
    const paymentTeamId = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
    const intakeTeamId = "e25691d1-54c0-42b9-a3e8-dc44167a0d96";
    searchParamsMock.value = new URLSearchParams("snapshot=snap-sup&mode=totals&group=SUPPORT");
    vi.spyOn(apiClient, "getReportDictionary").mockResolvedValue([
      { group: "SUPPORT", key: "received", family: "SUPPORT", unit: "ticket" },
    ]);
    vi.spyOn(reportModel, "reopen").mockResolvedValue({
      kind: "totals",
      group: "SUPPORT",
      summary: {
        snapshotId: "snap-sup",
        asOf: "2026-12-04T02:15:09Z",
        filter: {
          group: "SUPPORT",
          fromDate: "2026-11-28",
          toDate: "2026-12-04",
          zone: "Asia/Ho_Chi_Minh",
          teamId: paymentTeamId,
        },
        dictionary: [{ group: "SUPPORT", key: "received", family: "SUPPORT", unit: "ticket" }],
        totals: { received: { availability: "DATA", value: 12 } },
      },
    });
    const applySpy = vi.spyOn(reportModel, "apply").mockResolvedValue("snap-sup-2");
    vi.spyOn(filterOptions, "fetchReportSupportTeams").mockResolvedValue([
      {
        value: intakeTeamId,
        label: "Tiếp nhận chung",
        textValue: "Tiếp nhận chung General intake",
      },
      {
        value: paymentTeamId,
        label: "Hỗ trợ thanh toán",
        textValue: "Hỗ trợ thanh toán Payment support",
      },
    ]);

    renderWithProviders(<Board />);

    const teamSelect = await screen.findByRole("combobox", { name: "Nhóm hỗ trợ" });
    await waitFor(() => expect(teamSelect).toHaveTextContent("Hỗ trợ thanh toán"));

    fireEvent.click(teamSelect);
    const searchInput = await screen.findByRole("combobox", { name: "Lọc danh sách" });
    fireEvent.change(searchInput, { target: { value: "Payment" } });

    expect(await screen.findByRole("option", { name: "Hỗ trợ thanh toán" })).toBeInTheDocument();
    expect(screen.queryByRole("option", { name: "Tiếp nhận chung" })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("option", { name: "Hỗ trợ thanh toán" }));
    fireEvent.click(screen.getByRole("button", { name: "Xem báo cáo" }));

    await waitFor(() => {
      expect(applySpy).toHaveBeenCalledWith(
        expect.anything(),
        expect.objectContaining({
          group: "SUPPORT",
          teamId: paymentTeamId,
        }),
        "totals",
      );
    });

    const resultRegion = screen.getByRole("region", { name: "Kết quả báo cáo" });
    await waitFor(() => expect(resultRegion).toHaveTextContent("Hỗ trợ thanh toán"));
    expect(resultRegion.textContent).not.toContain(paymentTeamId);
    expect(resultRegion.textContent).not.toContain("NH-");
  });

  it("hộp thoại Xuất báo cáo hỗ trợ lọc theo nhóm hiển thị tên nhóm, không chứa UUID", async () => {
    const paymentTeamId = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
    searchParamsMock.value = new URLSearchParams("snapshot=snap-sup-export&mode=totals&group=SUPPORT");
    vi.spyOn(apiClient, "getReportDictionary").mockResolvedValue([
      { group: "SUPPORT", key: "received", family: "SUPPORT", unit: "ticket" },
    ]);
    vi.spyOn(reportModel, "reopen").mockResolvedValue({
      kind: "totals",
      group: "SUPPORT",
      summary: {
        snapshotId: "snap-sup-export",
        asOf: "2026-12-04T02:15:09Z",
        filter: {
          group: "SUPPORT",
          fromDate: "2026-11-28",
          toDate: "2026-12-04",
          zone: "Asia/Ho_Chi_Minh",
          teamId: paymentTeamId,
        },
        dictionary: [{ group: "SUPPORT", key: "received", family: "SUPPORT", unit: "ticket" }],
        totals: { received: { availability: "DATA", value: 12 } },
      },
    });
    vi.spyOn(filterOptions, "fetchReportSupportTeams").mockResolvedValue([
      {
        value: paymentTeamId,
        label: "Hỗ trợ thanh toán",
        textValue: "Hỗ trợ thanh toán Payment support",
      },
    ]);

    renderWithProviders(<Board />);

    const teamSelect = await screen.findByRole("combobox", { name: "Nhóm hỗ trợ" });
    await waitFor(() => expect(teamSelect).toHaveTextContent("Hỗ trợ thanh toán"));

    fireEvent.click(screen.getByRole("button", { name: "Xuất CSV" }));

    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("Hỗ trợ thanh toán");
    expect(dialog.textContent).not.toContain(paymentTeamId);
    expect(within(dialog).queryByText("Xem giá trị đã lọc")).toBeNull();
  });

  function setupSupportSnapshot(teamId: string) {
    searchParamsMock.value = new URLSearchParams("snapshot=snap-sup-r2&mode=totals");
    window.history.replaceState(null, "", "/reports?snapshot=snap-sup-r2&mode=totals");
    vi.spyOn(apiClient, "getReportDictionary").mockResolvedValue([
      { group: "SUPPORT", key: "received", family: "SUPPORT", unit: "ticket" },
    ]);
    vi.spyOn(reportModel, "reopen").mockResolvedValue({
      kind: "totals",
      group: "SUPPORT",
      summary: {
        snapshotId: "snap-sup-r2",
        asOf: "2026-12-04T02:15:09Z",
        filter: {
          group: "SUPPORT",
          fromDate: "2026-11-28",
          toDate: "2026-12-04",
          zone: "Asia/Ho_Chi_Minh",
          teamId,
        },
        dictionary: [{ group: "SUPPORT", key: "received", family: "SUPPORT", unit: "ticket" }],
        totals: { received: { availability: "DATA", value: 12 } },
      },
    });
  }

  it("không lộ UUID nhóm ở vùng kết quả và hộp Xuất khi danh sách nhóm đang tải (R2-1)", async () => {
    const paymentTeamId = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
    setupSupportSnapshot(paymentTeamId);
    vi.spyOn(filterOptions, "fetchReportSupportTeams").mockImplementation(() => new Promise(() => {}));

    renderWithProviders(<Board />);

    const resultRegion = await screen.findByRole("region", { name: "Kết quả báo cáo" });
    await within(resultRegion).findByText("Bộ lọc báo cáo");
    expect(resultRegion).toHaveTextContent("Đang tải…");
    expect(resultRegion.textContent).not.toContain(paymentTeamId);
    expect(within(resultRegion).queryByText("Xem giá trị đã lọc")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Xuất CSV" }));
    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("Đang tải…");
    expect(dialog.textContent).not.toContain(paymentTeamId);
    expect(within(dialog).queryByText("Xem giá trị đã lọc")).toBeNull();
  });

  it("không lộ UUID nhóm ở vùng kết quả và hộp Xuất khi tải danh sách nhóm bị lỗi 500 hoặc lỗi mạng (R2-1)", async () => {
    const paymentTeamId = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
    setupSupportSnapshot(paymentTeamId);
    vi.spyOn(filterOptions, "fetchReportSupportTeams").mockResolvedValue([]);

    const first = renderWithProviders(<Board />);
    const result500 = await screen.findByRole("region", { name: "Kết quả báo cáo" });
    await waitFor(() => expect(result500).toHaveTextContent("Chưa có mô tả"));
    expect(result500.textContent).not.toContain(paymentTeamId);
    expect(within(result500).queryByText("Xem giá trị đã lọc")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Xuất CSV" }));
    const dialog500 = await screen.findByRole("dialog");
    expect(dialog500).toHaveTextContent("Chưa có mô tả");
    expect(dialog500.textContent).not.toContain(paymentTeamId);
    expect(within(dialog500).queryByText("Xem giá trị đã lọc")).toBeNull();
    first.unmount();

    vi.restoreAllMocks();
    setupSupportSnapshot(paymentTeamId);
    vi.spyOn(filterOptions, "fetchReportSupportTeams").mockRejectedValue(new TypeError("Failed to fetch"));

    renderWithProviders(<Board />);
    const resultNet = await screen.findByRole("region", { name: "Kết quả báo cáo" });
    await waitFor(() => expect(resultNet).toHaveTextContent("Chưa có mô tả"));
    expect(resultNet.textContent).not.toContain(paymentTeamId);
    expect(within(resultNet).queryByText("Xem giá trị đã lọc")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Xuất CSV" }));
    const dialogNet = await screen.findByRole("dialog");
    expect(dialogNet).toHaveTextContent("Chưa có mô tả");
    expect(dialogNet.textContent).not.toContain(paymentTeamId);
    expect(within(dialogNet).queryByText("Xem giá trị đã lọc")).toBeNull();
  });

  it("không lộ UUID nhóm khi teamId không có trong danh sách trả về ở cả vùng kết quả và hộp Xuất (R2-1)", async () => {
    const unknownTeamId = "f9999999-54c0-42b9-a3e8-dc44167a0d99";
    setupSupportSnapshot(unknownTeamId);
    vi.spyOn(filterOptions, "fetchReportSupportTeams").mockResolvedValue([
      {
        value: "d15691d1-54c0-42b9-a3e8-dc44167a0d95",
        label: "Hỗ trợ thanh toán",
        textValue: "Hỗ trợ thanh toán Payment support",
      },
    ]);

    renderWithProviders(<Board />);

    const resultRegion = await screen.findByRole("region", { name: "Kết quả báo cáo" });
    await waitFor(() => expect(resultRegion).toHaveTextContent("Chưa có mô tả"));
    expect(resultRegion.textContent).not.toContain(unknownTeamId);
    expect(within(resultRegion).queryByText("Xem giá trị đã lọc")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Xuất CSV" }));
    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("Chưa có mô tả");
    expect(dialog.textContent).not.toContain(unknownTeamId);
    expect(within(dialog).queryByText("Xem giá trị đã lọc")).toBeNull();
  });

  it("nhóm đã tạm ngưng vẫn hiển thị đúng tên nhóm ở vùng kết quả và hộp Xuất, không lộ UUID (R2-1)", async () => {
    const suspendedTeamId = "c8888888-54c0-42b9-a3e8-dc44167a0d88";
    const fakeClient = {
      GET: vi.fn().mockResolvedValue({
        response: { ok: true },
        data: [
          {
            id: suspendedTeamId,
            nameVi: "Hỗ trợ cũ đã tạm ngưng",
            nameEn: "Suspended support",
            active: false,
          },
        ],
      }),
    } as unknown as apiClient.ApiClient;
    const fetched = await filterOptions.fetchReportSupportTeams(fakeClient, "vi");
    expect(fetched).toEqual([
      {
        value: suspendedTeamId,
        label: "Hỗ trợ cũ đã tạm ngưng",
        textValue: "Hỗ trợ cũ đã tạm ngưng Suspended support",
      },
    ]);

    setupSupportSnapshot(suspendedTeamId);
    vi.spyOn(filterOptions, "fetchReportSupportTeams").mockResolvedValue(fetched);

    renderWithProviders(<Board />);

    const resultRegion = await screen.findByRole("region", { name: "Kết quả báo cáo" });
    await waitFor(() => expect(resultRegion).toHaveTextContent("Hỗ trợ cũ đã tạm ngưng"));
    expect(resultRegion.textContent).not.toContain(suspendedTeamId);

    fireEvent.click(screen.getByRole("button", { name: "Xuất CSV" }));
    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("Hỗ trợ cũ đã tạm ngưng");
    expect(dialog.textContent).not.toContain(suspendedTeamId);
    expect(within(dialog).queryByText("Xem giá trị đã lọc")).toBeNull();
  });

  it("không lộ UUID cho các khoá *Id khác (voucherId, productId, examId, productVersionId, subjectId) khi không phân giải được (R2-1)", async () => {
    const ids = {
      voucherId: "11111111-1111-4111-8111-111111111111",
      productId: "22222222-2222-4222-8222-222222222222",
      examId: "33333333-3333-4333-8333-333333333333",
      productVersionId: "44444444-4444-4444-8444-444444444444",
      subjectId: "55555555-5555-4555-8555-555555555555",
    };
    searchParamsMock.value = new URLSearchParams("snapshot=snap-com-r2&mode=totals");
    window.history.replaceState(null, "", "/reports?snapshot=snap-com-r2&mode=totals");
    vi.spyOn(apiClient, "getReportDictionary").mockResolvedValue([
      { group: "COMMERCE", key: "gross", family: "MONEY", unit: "VND" },
    ]);
    vi.spyOn(reportModel, "reopen").mockResolvedValue({
      kind: "totals",
      group: "COMMERCE",
      summary: {
        snapshotId: "snap-com-r2",
        asOf: "2026-12-04T02:15:09Z",
        filter: {
          group: "COMMERCE",
          fromDate: "2026-11-28",
          toDate: "2026-12-04",
          zone: "Asia/Ho_Chi_Minh",
          voucherId: ids.voucherId,
          product: { type: "EXAM", id: ids.productId },
          dimensions: {
            examId: ids.examId,
            productVersionId: ids.productVersionId,
            subjectId: ids.subjectId,
          },
        },
        dictionary: [{ group: "COMMERCE", key: "gross", family: "MONEY", unit: "VND" }],
        totals: { gross: { availability: "DATA", value: 100000 } },
      },
    });
    vi.spyOn(filterOptions, "fetchReportVouchers").mockResolvedValue([]);
    vi.spyOn(filterOptions, "fetchReportExams").mockResolvedValue([]);
    vi.spyOn(filterOptions, "fetchReportExamVersions").mockResolvedValue([]);
    vi.spyOn(filterOptions, "fetchReportSubjects").mockResolvedValue([]);

    renderWithProviders(<Board />);

    const resultRegion = await screen.findByRole("region", { name: "Kết quả báo cáo" });
    await waitFor(() => expect(within(resultRegion).getAllByText("Chưa có mô tả")).toHaveLength(5));
    for (const uuid of Object.values(ids)) {
      expect(resultRegion.textContent).not.toContain(uuid);
    }
    expect(within(resultRegion).queryByText("Xem giá trị đã lọc")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Xuất CSV" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getAllByText("Chưa có mô tả")).toHaveLength(5);
    for (const uuid of Object.values(ids)) {
      expect(dialog.textContent).not.toContain(uuid);
    }
    expect(within(dialog).queryByText("Xem giá trị đã lọc")).toBeNull();
  });

  it("AppliedScope không bao giờ in giá trị thô của teamId hay khoá *Id khác khi thiếu resolvedLabels (R2-1)", () => {
    const teamId = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
    const voucherId = "11111111-1111-4111-8111-111111111111";
    const t = (key: string) =>
      ({
        SUPPORT: "Hỗ trợ",
        level: "Mức chi tiết",
        totals: "Tổng hợp",
        teamId: "Nhóm hỗ trợ",
        voucherId: "Mã voucher",
        cut: "Dữ liệu ghi nhận lúc",
        vietnamTime: "giờ Việt Nam",
        sourceCuts: "Mốc dữ liệu từng nguồn",
        noSourceCut: "Chưa ghi nhận mốc",
        unspecified: "Chưa có mô tả",
        showFilterValue: "Xem giá trị đã lọc",
      })[key] ?? key;

    const { container } = renderWithProviders(
      <AppliedScope
        mode="totals"
        t={t}
        saved={{
          kind: "totals",
          group: "SUPPORT",
          summary: {
            snapshotId: "snap-direct",
            asOf: "2026-12-04T02:15:09Z",
            filter: {
              group: "SUPPORT",
              fromDate: "2026-11-28",
              toDate: "2026-12-04",
              zone: "Asia/Ho_Chi_Minh",
              teamId,
              voucherId,
            },
            dictionary: [],
            totals: {},
          },
        }}
      />,
    );

    expect(container.textContent).not.toContain(teamId);
    expect(container.textContent).not.toContain(voucherId);
    expect(within(container).queryByText("Xem giá trị đã lọc")).toBeNull();
    expect(within(container).getAllByText("Chưa có mô tả")).toHaveLength(2);
  });
});
