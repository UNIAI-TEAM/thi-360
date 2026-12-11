import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { mapExamDetail } from "../api-mapping";
import { ExamReviewCheck } from "../components/exam-review-check";
import { checkResultWire, EXAM_ID, EXAM_PATH, examDetailWire, FakeServer } from "./fake-exams-server";

vi.mock("next/navigation", () => ({
  usePathname: () => `/exams/${EXAM_ID}/review`,
  useSearchParams: () => new URLSearchParams(),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}));

const CHECK_PATH = `${EXAM_PATH}/check`;

type ListingIssue = { code: string; severity?: "ERROR" | "WARNING"; field: string; minPriceVnd?: number };

const issue = (code: string, field: string, extra: Partial<ListingIssue> = {}) => ({
  key: `LISTING:${code}`,
  code,
  severity: "ERROR" as const,
  group: "LISTING",
  field,
  ...extra,
});

/** Kết quả kiểm tra đạt: tám nhóm cấu hình trong `groups[]` và nhóm Thông tin bán ở trường riêng `listingCheck`. */
function checkWire(listing: ReturnType<typeof issue>[] | null, extra: Record<string, unknown> = {}) {
  const status = listing === null ? undefined : listing.some((item) => item.severity === "ERROR") ? "FAIL" : listing.length > 0 ? "WARN" : "PASS";
  return {
    ...checkResultWire("VALID"),
    groups: ["INFO", "STRUCTURE", "MATRIX", "SOURCE", "QUESTION_SET", "OVERLAP", "POINTS", "DISPLAY"].map((group) => ({ group, status: "PASS", issues: [] })),
    ...(listing === null ? {} : { listingCheck: { group: "LISTING", status, issues: listing } }),
    ...extra,
  };
}

function renderCheck(wire: unknown) {
  new FakeServer().on("GET", CHECK_PATH, { status: 200, body: wire }).install();
  return renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);
}

const listingSection = async () => {
  await screen.findByRole("heading", { name: "Kết quả theo đường lựa chọn" });
  const section = document.getElementById("review-listing");
  if (!section) throw new Error("không có nhóm Thông tin bán");
  return within(section);
};

beforeEach(() => {
  window.history.replaceState(null, "", "/");
});

describe("tab Kiểm tra: nhóm Thông tin bán", () => {
  it.each([
    ["LISTING_PRICE_MISSING", "listPriceVnd", "Chưa nhập giá bán.", "Giá bán"],
    ["LISTING_PRICE_ZERO", "listPriceVnd", "Giá bán phải lớn hơn 0 đồng. Bài thi chỉ miễn phí qua voucher.", "Giá bán"],
    ["LISTING_ATTEMPTS_MISSING", "attemptsGranted", "Chưa nhập số lượt mỗi lần mua.", "Số lượt mỗi lần mua"],
    ["LISTING_DESCRIPTION_MISSING", "description", "Chưa có mô tả.", "Mô tả"],
  ])("%s là lỗi chặn: hiện trong danh sách Lỗi · chặn công bố (nguồn Thông tin bán) và không lặp ở khối riêng", async (code, field, text, rowName) => {
    renderCheck(checkWire([issue(code, field)]));
    const source = within(await screen.findByTestId("findings-source-listing"));

    expect(source.getByText("Thông tin bán (1)")).toBeInTheDocument();
    expect(source.getByText(rowName)).toBeInTheDocument();
    expect(source.getByText(text)).toBeInTheDocument();
    expect(source.getByRole("link", { name: `Đến chỗ sửa ${rowName}` })).toHaveAttribute(
      "href",
      `/exams/${EXAM_ID}/listing?field=${field}&from=review`,
    );
    expect(document.getElementById("review-listing")).toBeNull();
  });

  it("LISTING_PRICE_BELOW_MIN nêu mức tối thiểu máy chủ trả, không viết cứng", async () => {
    renderCheck(checkWire([issue("LISTING_PRICE_BELOW_MIN", "listPriceVnd", { minPriceVnd: 12000 })]));
    const source = within(await screen.findByTestId("findings-source-listing"));
    expect(source.getByText("Giá bán thấp hơn mức tối thiểu 12.000 đ của cổng thanh toán.")).toBeInTheDocument();
  });

  it("thiếu ảnh bìa chỉ là cảnh báo: nằm trong mục Cảnh báo thu gọn, không chặn công bố", async () => {
    const user = userEvent.setup();
    renderCheck(checkWire([issue("LISTING_COVER_MISSING", "coverAssetId", { severity: "WARNING" })]));
    const warningsSection = await screen.findByTestId("findings-warnings");
    expect(screen.getByText("Công bố được. Không có lỗi chặn.")).toBeInTheDocument();

    const toggle = within(warningsSection).getByRole("button", { expanded: false });
    expect(toggle).toHaveTextContent("1 cảnh báo · Xem");
    await user.click(toggle);

    expect(within(warningsSection).getByText("Ảnh bìa")).toBeInTheDocument();
    expect(within(warningsSection).getByText("Chưa có ảnh bìa; thẻ dùng ảnh mặc định. Không chặn công bố.")).toBeInTheDocument();
    expect(screen.queryByTestId("findings-errors")).not.toBeInTheDocument();
  });

  it("đủ điều kiện: khối Thông tin bán thu gọn 1 dòng xanh, mở ra hiện đủ 4 mục Đạt", async () => {
    const user = userEvent.setup();
    renderCheck(checkWire([]));
    const group = await listingSection();
    expect(group.getByText("Tất cả 4 mục đều hợp lệ")).toBeInTheDocument();
    expect(group.getByRole("link", { name: /Sửa thông tin bán/ })).toHaveAttribute("href", `/exams/${EXAM_ID}/listing?from=review`);

    await user.click(group.getByRole("button", { expanded: false }));
    expect(group.getAllByText("Đạt")).toHaveLength(4);
    expect(group.getByText("Đã có ảnh bìa.")).toBeInTheDocument();
  });

  it("R-10.2: Các nhóm kiểm tra giữ đúng 8 nhóm cấu hình, không nhân bản Thông tin bán", async () => {
    const user = userEvent.setup();
    renderCheck(checkWire([issue("LISTING_PRICE_MISSING", "listPriceVnd")]));
    const heading = await screen.findByRole("heading", { name: "Các nhóm kiểm tra" });
    const section = heading.closest("section")!;
    await user.click(within(section).getByRole("button", { expanded: false }));
    const tiles = within(section).getAllByRole("listitem");
    expect(tiles).toHaveLength(8);
    expect(tiles.map((tile) => tile.textContent).join(" ")).not.toContain("Thông tin bán");
    expect(tiles.map((tile) => tile.textContent).join(" ")).not.toContain("Chưa nhập giá bán.");
    const source = within(screen.getByTestId("findings-source-listing"));
    expect(source.getByText("Chưa nhập giá bán.")).toBeInTheDocument();
  });
});

describe("tab Kiểm tra: cảnh báo Có câu chấm tay", () => {
  const manual = {
    key: "manual-1",
    code: "MANUAL_GRADING_REQUIRED",
    severity: "WARNING",
    group: "STRUCTURE",
    partName: "Phần 1 · Ngữ văn",
    subjectCode: "VAN",
    blockId: "blk-1",
    blockName: "Ngữ văn · Tự luận",
    affectedCodes: ["CA1", "CA2", "CA3", "CA4"],
  };
  const withManual = (listing: ReturnType<typeof issue>[] = []) =>
    checkWire(listing, {
      groups: [{ group: "STRUCTURE", status: "WARN", issues: [manual] }],
    });

  async function expandWarnings() {
    const user = userEvent.setup();
    const warningsSection = await screen.findByTestId("findings-warnings");
    await user.click(within(warningsSection).getByRole("button", { expanded: false }));
    return warningsSection;
  }

  it("mặc định thu gọn trong Cảnh báo; mở ra hiện tiêu đề, câu mô tả, phần, môn, khối, mã bị ảnh hưởng và lối mở khối", async () => {
    renderCheck(withManual());
    await expandWarnings();
    const heading = await screen.findByRole("heading", { name: "Có câu chấm tay" });
    const section = within(heading.closest("section")!);

    expect(section.getByText("Cảnh báo · không chặn công bố")).toBeInTheDocument();
    expect(section.getByText("Bài có câu tự luận. Điểm tổng hiện sau khi người chấm chấm xong.")).toBeInTheDocument();
    const table = section.getByRole("table", { name: "Phần, môn và khối có câu tự luận" });
    const row = within(table).getByText("Phần 1 · Ngữ văn").closest("tr")!;
    expect(within(row).getByText("Ngữ văn · Tự luận")).toBeInTheDocument();
    expect(within(row).getByText("Chấm tay")).toBeInTheDocument();
    expect(within(row).getByText("CA1, CA2, CA3, CA4")).toBeInTheDocument();
    expect(within(row).getByRole("link", { name: "Mở khối Ngữ văn · Tự luận ở Cấu trúc và ma trận" })).toHaveAttribute(
      "href",
      `/exams/${EXAM_ID}/structure?block=blk-1&from=review`,
    );
  });

  it("nằm trong mục Cảnh báo, trước nhóm Thông tin bán (trạng thái đạt) và kết quả theo đường", async () => {
    renderCheck(withManual());
    const warnings = await screen.findByTestId("findings-warnings");
    const listing = screen.getByRole("heading", { name: "Thông tin bán", level: 2 });
    const paths = screen.getByRole("heading", { name: "Kết quả theo đường lựa chọn" });
    const before = (a: HTMLElement, b: HTMLElement) => Boolean(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING);
    expect(before(warnings, listing)).toBe(true);
    expect(before(listing, paths)).toBe(true);
  });

  it("dưới 640 px (dạng thẻ): phần, khối và các mã chữ do admin đặt có data-exam-content", async () => {
    const rect = vi.spyOn(Element.prototype, "getBoundingClientRect").mockReturnValue({ width: 390, height: 40 } as DOMRect);
    try {
      renderCheck(withManual());
      await expandWarnings();
      const heading = await screen.findByRole("heading", { name: "Có câu chấm tay" });
      const section = within(heading.closest("section")!);
      expect(section.queryByRole("table")).not.toBeInTheDocument();
      for (const text of ["Phần 1 · Ngữ văn", "Ngữ văn · Tự luận", "CA1, CA2, CA3, CA4"]) {
        expect(section.getByText(text)).toHaveAttribute("data-exam-content");
      }
    } finally {
      rect.mockRestore();
    }
  });

  it("cảnh báo không chặn công bố: thanh tóm tắt vẫn là Công bố được", async () => {
    renderCheck(withManual([]));
    await screen.findByTestId("findings-warnings");
    expect(screen.getByText("Công bố được. Không có lỗi chặn.")).toBeInTheDocument();
  });

  it("bài không có câu tự luận: không hiện mục này", async () => {
    renderCheck(checkWire([]));
    await listingSection();
    expect(screen.queryByRole("heading", { name: "Có câu chấm tay" })).not.toBeInTheDocument();
  });
});
