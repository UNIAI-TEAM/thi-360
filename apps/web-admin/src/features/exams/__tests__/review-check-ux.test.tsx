import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { SessionProvider } from "@/features/session/session-provider";
import { renderWithProviders } from "@/test/render";
import { mapExamDetail } from "../api-mapping";
import { ExamReviewCheck } from "../components/exam-review-check";
import { ExamReviewView } from "../components/exam-review-view";
import { checkResultWire, EXAM_ID, EXAM_PATH, examDetailWire, FakeServer } from "./fake-exams-server";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const nav = vi.hoisted(() => ({ pathname: "/exams/test/review", search: "" }));
vi.mock("next/navigation", () => ({
  usePathname: () => nav.pathname,
  useSearchParams: () => new URLSearchParams(nav.search),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}));

const CHECK_PATH = `${EXAM_PATH}/check`;

function adminSession(permissions: string[] = ["EXAM.VIEW", "EXAM.MODIFY", "EXAM.PUBLISH"]) {
  return async () => ({
    id: "u-admin",
    realm: "APP" as const,
    username: "admin",
    fullName: "Admin",
    access: "MANAGE" as const,
    permissions,
    homeUrl: "/exams",
  });
}

function isBefore(a: Element, b: Element): boolean {
  return Boolean(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING);
}

const STRUCTURE_ERROR_1 = {
  key: "err-struct-1",
  code: "SECTION_INCOMPLETE",
  severity: "ERROR",
  group: "STRUCTURE",
  subjectCode: "MATH",
  partId: "part-1",
  sectionId: "sec-1",
  affectedCodes: [],
};

const STRUCTURE_ERROR_2 = {
  key: "err-struct-2",
  code: "ITEM_SHAPE_SHORTAGE",
  severity: "ERROR",
  group: "SOURCE",
  subjectCode: "MATH",
  partId: "part-1",
  sectionId: "sec-1",
  blockId: "blk-1",
  blockName: "Choice",
  required: 5,
  available: 2,
  affectedCodes: [],
};

const STRUCTURE_WARNING = {
  key: "warn-struct-1",
  code: "COMBINATION_LIST_CHANGED",
  severity: "WARNING",
  group: "STRUCTURE",
  partId: "part-1",
  affectedCodes: [],
};

const LISTING_ERROR_1 = {
  key: "LISTING:PRICE",
  code: "LISTING_PRICE_MISSING",
  severity: "ERROR",
  group: "LISTING",
  field: "listPriceVnd",
};

const LISTING_ERROR_2 = {
  key: "LISTING:DESC",
  code: "LISTING_DESCRIPTION_MISSING",
  severity: "ERROR",
  group: "LISTING",
  field: "description",
};

const LISTING_WARNING = {
  key: "LISTING:COVER",
  code: "LISTING_COVER_MISSING",
  severity: "WARNING",
  group: "LISTING",
  field: "coverAssetId",
};

function mockMatchMedia(reduced: boolean) {
  Object.defineProperty(window, "matchMedia", {
    writable: true,
    configurable: true,
    value: vi.fn().mockImplementation((query: string) => ({
      matches: query.includes("prefers-reduced-motion") ? reduced : false,
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })),
  });
}

let scrollIntoViewSpy: ReturnType<typeof vi.fn>;

beforeEach(() => {
  nav.pathname = `/exams/${EXAM_ID}/review`;
  nav.search = "";
  window.history.replaceState(null, "", nav.pathname);
  mockMatchMedia(false);
  scrollIntoViewSpy = vi.fn();
  Element.prototype.scrollIntoView = scrollIntoViewSpy as unknown as typeof Element.prototype.scrollIntoView;
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("UNI-3219: thứ tự nghiêm trọng, thu gọn cảnh báo và bảng đạt", () => {
  it("xếp Lỗi chặn công bố (gộp Cấu trúc + Thông tin bán) trước Cảnh báo thu gọn, rồi mới tới các bảng chi tiết", async () => {
    const checkBody = {
      ...checkResultWire("INVALID"),
      issueCount: 2,
      sectionStates: [{ partId: "part-1", sectionId: "sec-1", subjectCode: "MATH", state: "CHECKED" }],
      groups: [
        { group: "STRUCTURE", status: "FAIL", issues: [STRUCTURE_ERROR_1, STRUCTURE_WARNING] },
      ],
      paths: [
        {
          pathId: "default",
          choices: [],
          result: "VALID",
          totalQuestions: 50,
          totalMinutes: 60,
          totalPoints: 50,
          blocks: [],
          subjects: [],
          selections: [{ subjectCodes: ["MATH"], counts: [50], result: "VALID", issues: [] }],
          issues: [],
        },
      ],
      listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1, LISTING_WARNING] },
    };
    new FakeServer().on("GET", CHECK_PATH, { status: 200, body: checkBody }).install();

    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);

    const sticky = await screen.findByTestId("review-sticky-summary");
    const errors = screen.getByTestId("findings-errors");
    const warnings = screen.getByTestId("findings-warnings");
    const paths = document.getElementById("review-paths")!;
    const selections = document.getElementById("review-selections-section-default")!;

    expect(isBefore(sticky, errors)).toBe(true);
    expect(isBefore(errors, warnings)).toBe(true);
    expect(isBefore(warnings, paths)).toBe(true);
    expect(isBefore(paths, selections)).toBe(true);

    // Gộp 1 lỗi cấu trúc + 1 lỗi Thông tin bán = 2 lỗi chặn, nhóm theo nguồn, giữ hành động sẵn có.
    expect(within(errors).getByText("Lỗi · chặn công bố (2)")).toBeInTheDocument();
    expect(within(errors).getByTestId("findings-source-structure")).toBeInTheDocument();
    expect(within(errors).getByTestId("findings-source-listing")).toBeInTheDocument();
    expect(within(errors).getByRole("link", { name: /^Mở chỗ lỗi:/ })).toHaveAttribute(
      "href",
      `/exams/${EXAM_ID}/structure?section=sec-1&from=review`,
    );
    expect(within(errors).getByRole("link", { name: "Đến chỗ sửa Giá bán" })).toHaveAttribute(
      "href",
      `/exams/${EXAM_ID}/listing?field=listPriceVnd&from=review`,
    );
    // Không lặp khối Thông tin bán riêng khi đã có lỗi ở danh sách trên.
    expect(document.getElementById("review-listing")).toBeNull();

    // Cảnh báo mặc định thu gọn thành 1 dòng với aria-expanded="false".
    const warningsToggle = within(warnings).getByRole("button", { expanded: false });
    expect(warningsToggle).toHaveTextContent("2 cảnh báo · Xem");
    expect(within(warnings).queryByText(/Chưa có ảnh bìa/)).not.toBeInTheDocument();

    // Mở cảnh báo ra thấy cả cảnh báo cấu trúc và cảnh báo Thông tin bán, đóng lại được.
    const user = userEvent.setup();
    await user.click(warningsToggle);
    expect(within(warnings).getByRole("button", { expanded: true })).toHaveTextContent("2 cảnh báo · Thu gọn");
    expect(within(warnings).getByText(/Chưa có ảnh bìa/)).toBeInTheDocument();
    await user.click(within(warnings).getByRole("button", { expanded: true }));
    expect(within(warnings).getByRole("button", { expanded: false })).toHaveTextContent("2 cảnh báo · Xem");
  });

  it("các bảng chi tiết toàn đạt thu thành 1 dòng xanh Xem chi tiết; nhóm có lỗi hoặc chưa xác nhận tự mở sẵn", async () => {
    const user = userEvent.setup();
    // 1. Toàn bộ đạt -> thu gọn hết.
    const allValidBody = {
      ...checkResultWire("VALID"),
      sectionStates: [{ partId: "part-1", sectionId: "sec-1", subjectCode: "MATH", state: "CHECKED" }],
      groups: [{ group: "STRUCTURE", status: "PASS", issues: [] }],
      paths: [
        {
          pathId: "default",
          choices: [],
          result: "VALID",
          totalQuestions: 50,
          totalMinutes: 60,
          totalPoints: 50,
          blocks: [],
          subjects: [],
          selections: [{ subjectCodes: ["MATH"], counts: [50], result: "VALID", issues: [] }],
          issues: [],
        },
      ],
      listingCheck: { group: "LISTING", status: "PASS", issues: [] },
    };
    new FakeServer().on("GET", CHECK_PATH, { status: 200, body: allValidBody }).install();

    const first = renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);
    await screen.findByTestId("review-sticky-summary");

    for (const id of [
      "review-listing",
      "review-section-states",
      "review-unit-table",
      "review-paths",
      "review-selections-section-default",
      "review-groups",
    ]) {
      const section = document.getElementById(id)!;
      expect(within(section).getByRole("button", { expanded: false })).toBeInTheDocument();
    }
    expect(screen.getByText("Tất cả 1 môn đều hợp lệ")).toBeInTheDocument();
    expect(screen.getByText("Tất cả 1 đường lựa chọn đều hợp lệ")).toBeInTheDocument();
    expect(screen.getByText("Tất cả 1 trường hợp bộ môn đều hợp lệ")).toBeInTheDocument();
    expect(screen.queryByRole("table", { name: "Theo mã và phần" })).not.toBeInTheDocument();

    // Bấm Xem chi tiết mở được bảng.
    await user.click(within(document.getElementById("review-unit-table")!).getByRole("button", { expanded: false }));
    expect(screen.getByRole("table", { name: "Theo mã và phần" })).toBeInTheDocument();
    first.unmount();

    // 2. Nhóm có lỗi / chưa xác nhận -> tự mở sẵn.
    const failingBody = {
      ...allValidBody,
      status: "INVALID",
      sectionStates: [{ partId: "part-1", sectionId: "sec-1", subjectCode: "MATH", state: "INCOMPLETE" }],
      groups: [{ group: "STRUCTURE", status: "FAIL", issues: [STRUCTURE_ERROR_1] }],
      paths: [
        {
          ...allValidBody.paths[0],
          result: "UNCONFIRMED",
          selections: [{ subjectCodes: ["MATH"], counts: [50], result: "INVALID", issues: [STRUCTURE_ERROR_1] }],
        },
      ],
    };
    new FakeServer().on("GET", CHECK_PATH, { status: 200, body: failingBody }).install();
    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);

    await screen.findByTestId("findings-errors");
    for (const id of [
      "review-section-states",
      "review-unit-table",
      "review-paths",
      "review-selections-section-default",
      "review-groups",
    ]) {
      const section = document.getElementById(id)!;
      expect(within(section).getByRole("button", { expanded: true })).toBeInTheDocument();
    }
    expect(screen.getByRole("table", { name: "Theo mã và phần" })).toBeInTheDocument();
    expect(screen.getByRole("table", { name: /Kết quả kiểm tra của 1 đường lựa chọn/ })).toBeInTheDocument();
  });
});

describe("UNI-3219: thanh tóm tắt dính, chip cuộn+focus+highlight và nút Lỗi tiếp theo vòng lại", () => {
  it("bấm chip mở nhóm (nếu đang đóng), cuộn tới, đặt focus và làm nổi bật ngắn; tôn trọng reduced-motion", async () => {
    const user = userEvent.setup();
    const checkBody = {
      ...checkResultWire("INVALID"),
      sectionStates: [{ partId: "part-1", sectionId: "sec-1", subjectCode: "MATH", state: "CHECKED" }],
      groups: [{ group: "STRUCTURE", status: "WARN", issues: [STRUCTURE_WARNING] }],
      paths: [{ pathId: "default", choices: [], result: "VALID", totalQuestions: 50, totalMinutes: 60, totalPoints: 50, blocks: [], subjects: [], selections: [], issues: [] }],
      listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1, LISTING_ERROR_2] },
    };
    new FakeServer().on("GET", CHECK_PATH, { status: 200, body: checkBody }).install();

    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);

    const sticky = await screen.findByTestId("review-sticky-summary");
    expect(within(sticky).getByRole("button", { name: "2 lỗi chặn công bố" })).toBeInTheDocument();
    expect(within(sticky).getByRole("button", { name: "1 cảnh báo" })).toBeInTheDocument();
    expect(within(sticky).getByRole("button", { name: "môn 1/1" })).toBeInTheDocument();
    expect(within(sticky).getByRole("button", { name: "đường lựa chọn 1/1" })).toBeInTheDocument();

    // Bấm chip cảnh báo -> tự mở mục Cảnh báo, cuộn smooth, đặt focus tiêu đề và bật highlight.
    await user.click(within(sticky).getByRole("button", { name: "1 cảnh báo" }));
    const warningsSection = screen.getByTestId("findings-warnings");
    expect(within(warningsSection).getByRole("button", { expanded: true })).toBeInTheDocument();
    expect(document.getElementById("review-warnings-title")).toHaveFocus();
    expect(warningsSection).toHaveAttribute("data-check-highlight", "true");
    expect(scrollIntoViewSpy).toHaveBeenLastCalledWith({ behavior: "smooth", block: "start" });

    // Bật reduced-motion -> bấm chip đường lựa chọn dùng behavior: "auto".
    mockMatchMedia(true);
    await user.click(within(sticky).getByRole("button", { name: "đường lựa chọn 1/1" }));
    expect(document.getElementById("review-paths-title")).toHaveFocus();
    expect(document.getElementById("review-paths")).toHaveAttribute("data-check-highlight", "true");
    expect(scrollIntoViewSpy).toHaveBeenLastCalledWith({ behavior: "auto", block: "start" });
  });

  it("nút Lỗi tiếp theo duyệt lần lượt qua từng lỗi chặn (Cấu trúc -> Thông tin bán) và vòng lại đầu khi hết", async () => {
    const user = userEvent.setup();
    const checkBody = {
      ...checkResultWire("INVALID"),
      groups: [{ group: "STRUCTURE", status: "FAIL", issues: [STRUCTURE_ERROR_1, STRUCTURE_ERROR_2] }],
      paths: [{ pathId: "default", result: "INVALID", issues: [] }],
      listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1] },
    };
    new FakeServer().on("GET", CHECK_PATH, { status: 200, body: checkBody }).install();

    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);

    const nextBtn = await screen.findByRole("button", { name: "Lỗi tiếp theo" });
    const items = Array.from(document.querySelectorAll<HTMLElement>("[data-blocking-error-item]"));
    expect(items).toHaveLength(3);

    await user.click(nextBtn);
    expect(items[0]).toHaveFocus();
    expect(items[0]).toHaveAttribute("data-check-highlight", "true");

    await user.click(nextBtn);
    expect(items[1]).toHaveFocus();
    expect(items[1]).toHaveAttribute("data-check-highlight", "true");
    expect(items[0]).not.toHaveAttribute("data-check-highlight");

    await user.click(nextBtn);
    expect(items[2]).toHaveFocus();
    expect(items[2]).toHaveTextContent("Chưa nhập giá bán.");

    // Hết danh sách -> vòng lại lỗi đầu tiên.
    await user.click(nextBtn);
    expect(items[0]).toHaveFocus();
  });

  it("một finding ảnh hưởng nhiều mã: khử trùng đích theo khoá khi nhóm theo Mã, bộ đếm/chip/aria-live khớp và giữ vị trí khi đổi cách nhóm", async () => {
    const user = userEvent.setup();
    const multiCodeError = {
      ...STRUCTURE_ERROR_1,
      key: "err-multi-code",
      affectedCodes: ["A00", "A01"],
    };
    const checkBody = {
      ...checkResultWire("INVALID"),
      groups: [{ group: "STRUCTURE", status: "FAIL", issues: [multiCodeError] }],
      paths: [{ pathId: "default", result: "INVALID", issues: [] }],
      listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1] },
    };
    new FakeServer().on("GET", CHECK_PATH, { status: 200, body: checkBody }).install();

    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);

    const sticky = await screen.findByTestId("review-sticky-summary");
    expect(within(sticky).getByRole("button", { name: "2 lỗi chặn công bố" })).toBeInTheDocument();

    // Đổi sang "Nhóm theo: Mã" -> 1 lỗi cấu trúc hiện ở 2 nhóm mã (A00, A01) + 1 lỗi Thông tin bán = 3 dòng DOM, nhưng chỉ 2 đích duy nhất.
    await user.click(screen.getByRole("tab", { name: "Mã" }));
    expect(document.querySelectorAll("[data-blocking-error-item]")).toHaveLength(3);
    expect(within(sticky).getByRole("button", { name: "2 lỗi chặn công bố" })).toBeInTheDocument();

    const nextBtn = within(sticky).getByRole("button", { name: "Lỗi tiếp theo" });
    const liveRegion = screen.getByRole("status");

    // Bấm 1 -> lỗi cấu trúc đầu tiên (1/2).
    await user.click(nextBtn);
    const firstMultiCodeItem = document.querySelector<HTMLElement>('[data-blocking-error-item="structure:err-multi-code"]');
    expect(firstMultiCodeItem).toHaveFocus();
    expect(within(sticky).getByText("1/2")).toBeInTheDocument();
    expect(liveRegion).toHaveTextContent("Đang chọn lỗi chặn 1/2");

    // Bấm 2 -> bỏ qua bản lặp ở mã thứ 2, nhảy thẳng tới lỗi Thông tin bán (2/2).
    await user.click(nextBtn);
    const listingItem = document.querySelector<HTMLElement>('[data-blocking-error-item="listing:LISTING:PRICE"]');
    expect(listingItem).toHaveFocus();
    expect(within(sticky).getByText("2/2")).toBeInTheDocument();
    expect(liveRegion).toHaveTextContent("Đang chọn lỗi chặn 2/2");

    // Bấm 3 -> hết danh sách duy nhất, vòng lại 1/2 (không bao giờ hiện 3/2 hay 3/3).
    await user.click(nextBtn);
    expect(firstMultiCodeItem).toHaveFocus();
    expect(within(sticky).getByText("1/2")).toBeInTheDocument();
    expect(within(sticky).queryByText("3/2")).not.toBeInTheDocument();
    expect(liveRegion).toHaveTextContent("Đang chọn lỗi chặn 1/2");

    // Đổi cách nhóm từ "Mã" về "Môn" khi đang ở lỗi cấu trúc (1/2) -> giữ vị trí theo khoá, bấm tiếp sẽ sang lỗi 2/2 thay vì lặp lại 1/2.
    await user.click(screen.getByRole("tab", { name: "Môn" }));
    expect(within(sticky).getByText("1/2")).toBeInTheDocument();
    await user.click(nextBtn);
    expect(document.querySelector<HTMLElement>('[data-blocking-error-item="listing:LISTING:PRICE"]')).toHaveFocus();
    expect(within(sticky).getByText("2/2")).toBeInTheDocument();

    // Đổi lại sang "Mã" khi đang ở lỗi Thông tin bán (2/2) -> giữ vị trí 2/2, bấm tiếp vòng về 1/2.
    await user.click(screen.getByRole("tab", { name: "Mã" }));
    expect(within(sticky).getByText("2/2")).toBeInTheDocument();
    await user.click(nextBtn);
    expect(document.querySelector<HTMLElement>('[data-blocking-error-item="structure:err-multi-code"]')).toHaveFocus();
    expect(within(sticky).getByText("1/2")).toBeInTheDocument();
  });

  it("đo chiều cao thực toolbar + thanh tóm tắt bằng ResizeObserver cho scroll-margin-top và giữ reduced-motion", async () => {
    const user = userEvent.setup();
    const heights = new Map<Element, number>();
    const observed: Array<{ callback: ResizeObserverCallback; elements: Set<Element> }> = [];

    class FakeResizeObserver {
      private readonly entry: { callback: ResizeObserverCallback; elements: Set<Element> };
      constructor(callback: ResizeObserverCallback) {
        this.entry = { callback, elements: new Set() };
        observed.push(this.entry);
      }
      observe(target: Element) {
        this.entry.elements.add(target);
      }
      unobserve(target: Element) {
        this.entry.elements.delete(target);
      }
      disconnect() {
        this.entry.elements.clear();
      }
    }
    vi.stubGlobal("ResizeObserver", FakeResizeObserver);

    const rectSpy = vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (
      this: HTMLElement,
    ) {
      const h = heights.get(this) ?? (this.dataset.testid === "review-toolbar" ? 124 : this.dataset.testid === "review-sticky-summary" ? 76 : 0);
      return {
        x: 0,
        y: 0,
        top: 0,
        left: 0,
        right: 390,
        bottom: h,
        width: 390,
        height: h,
        toJSON: () => ({}),
      } as DOMRect;
    });

    const checkBody = {
      ...checkResultWire("INVALID"),
      groups: [{ group: "STRUCTURE", status: "FAIL", issues: [STRUCTURE_ERROR_1, STRUCTURE_WARNING] }],
      paths: [{ pathId: "default", choices: [], result: "VALID", totalQuestions: 50, totalMinutes: 60, totalPoints: 50, blocks: [], subjects: [], selections: [], issues: [] }],
      listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1] },
    };
    new FakeServer()
      .on("GET", EXAM_PATH, {
        status: 200,
        body: examDetailWire({ status: "DRAFT", servingVersion: undefined, check: { status: "INVALID", issueCount: 1 } }),
      })
      .on("GET", CHECK_PATH, { status: 200, body: checkBody })
      .install();

    renderWithProviders(
      <SessionProvider loadSession={adminSession()}>
        <ExamReviewView examId={EXAM_ID} />
      </SessionProvider>,
    );

    const toolbar = await screen.findByTestId("review-toolbar");
    const sticky = await screen.findByTestId("review-sticky-summary");
    const checkRoot = screen.getByTestId("review-check-root");
    const viewWrapper = toolbar.closest("[style*='--review-sticky-top']") as HTMLElement;

    expect(viewWrapper).not.toBeNull();
    expect(viewWrapper.style.getPropertyValue("--review-sticky-top")).toBe("124px");
    expect(checkRoot.style.getPropertyValue("--review-summary-height")).toBe("76px");
    expect(checkRoot.style.getPropertyValue("--review-scroll-margin")).toBe(
      "calc(var(--main-pad-top, 0px) + var(--review-sticky-top, 0px) + 76px + 32px)",
    );
    expect(sticky.style.top).toBe("calc(var(--review-sticky-top, 124px) + 16px)");

    // Giả lập màn hẹp làm toolbar và thanh tóm tắt xuống nhiều dòng -> ResizeObserver cập nhật khoảng chừa thực tế.
    heights.set(toolbar, 168);
    heights.set(sticky, 112);
    act(() => {
      for (const observer of observed) {
        if (observer.elements.size > 0) {
          observer.callback([], {} as ResizeObserver);
        }
      }
    });

    expect(viewWrapper.style.getPropertyValue("--review-sticky-top")).toBe("168px");
    expect(checkRoot.style.getPropertyValue("--review-summary-height")).toBe("112px");
    expect(checkRoot.style.getPropertyValue("--review-scroll-margin")).toBe(
      "calc(var(--main-pad-top, 0px) + var(--review-sticky-top, 0px) + 112px + 32px)",
    );
    expect(sticky.style.top).toBe("calc(var(--review-sticky-top, 168px) + 16px)");

    // Không còn scroll-mt-36 cố định; mọi đích cuộn dùng biến --review-scroll-margin.
    expect(document.querySelectorAll(".scroll-mt-36")).toHaveLength(0);
    for (const target of [
      document.getElementById("review-blocking-errors"),
      document.getElementById("review-blocking-errors-title"),
      document.querySelector("[data-blocking-error-item]"),
      document.getElementById("review-warnings-title"),
      document.getElementById("review-paths"),
      document.getElementById("review-blocks-title"),
    ]) {
      expect(target).not.toBeNull();
      expect(target).toHaveClass("scroll-mt-[var(--review-scroll-margin,1rem)]");
    }

    // Kiểm tra vẫn tôn trọng prefers-reduced-motion khi cuộn.
    mockMatchMedia(true);
    await user.click(within(sticky).getByRole("button", { name: "Lỗi tiếp theo" }));
    expect(scrollIntoViewSpy).toHaveBeenLastCalledWith({ behavior: "auto", block: "center" });

    rectSpy.mockRestore();
  });
});

describe("UNI-3219: tự cuộn và focus lỗi đầu tiên sau khi bấm Kiểm tra", () => {
  it("bấm Kiểm tra cấu hình trả về lỗi chặn -> tự cuộn và focus lỗi đầu tiên", async () => {
    const user = userEvent.setup();
    const invalidResult = {
      ...checkResultWire("VALID"),
      listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1, LISTING_ERROR_2] },
    };
    new FakeServer()
      .on("GET", CHECK_PATH, { status: 204 })
      .on("POST", CHECK_PATH, { status: 200, body: invalidResult })
      .install();

    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);
    await user.click(await screen.findByRole("button", { name: "Kiểm tra cấu hình" }));

    await waitFor(() => {
      const firstError = document.querySelector<HTMLElement>("[data-blocking-error-item]");
      expect(firstError).not.toBeNull();
      expect(firstError).toHaveFocus();
    });
    expect(scrollIntoViewSpy).toHaveBeenCalled();
  });

  it("bấm Kiểm tra cấu hình không có lỗi chặn -> không cuộn", async () => {
    const user = userEvent.setup();
    const validResult = {
      ...checkResultWire("VALID"),
      listingCheck: { group: "LISTING", status: "PASS", issues: [] },
    };
    new FakeServer()
      .on("GET", CHECK_PATH, { status: 204 })
      .on("POST", CHECK_PATH, { status: 200, body: validResult })
      .install();

    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(examDetailWire())} onPreview={() => {}} active />);
    await user.click(await screen.findByRole("button", { name: "Kiểm tra cấu hình" }));

    expect(await screen.findByText("Công bố được. Không có lỗi chặn.")).toBeInTheDocument();
    expect(scrollIntoViewSpy).not.toHaveBeenCalled();
  });
});

describe("UNI-3219: lý do khoá nút Công bố và badge đỏ trên tab Kiểm tra cấu hình", () => {
  it("lỗi Thông tin bán: hiện badge đỏ trên tab, lý do nối aria-describedby với nút Công bố, bấm từ tab Xem trước nhảy về lỗi đầu tiên", async () => {
    const user = userEvent.setup();
    const checkBody = {
      ...checkResultWire("VALID"),
      listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1, LISTING_ERROR_2] },
    };
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: examDetailWire({ status: "DRAFT", servingVersion: undefined, check: { status: "VALID", issueCount: 0 } }) })
      .on("GET", CHECK_PATH, { status: 200, body: checkBody })
      .install();

    renderWithProviders(
      <SessionProvider loadSession={adminSession()}>
        <ExamReviewView examId={EXAM_ID} />
      </SessionProvider>,
    );

    const badge = await screen.findByTestId("review-check-tab-badge");
    expect(badge).toHaveTextContent("2");

    const publishBtn = screen.getByRole("button", { name: "Công bố bài thi" });
    expect(publishBtn).toBeDisabled();
    const reasonLink = screen.getByTestId("publish-blocked-reason");
    expect(reasonLink).toHaveTextContent("Chưa công bố được: 2 lỗi ở Thông tin bán");
    expect(publishBtn).toHaveAttribute("aria-describedby", reasonLink.id);

    // Chuyển sang tab Đề xem trước, bấm lý do -> quay về tab Kiểm tra cấu hình và focus lỗi đầu tiên.
    await user.click(screen.getByRole("tab", { name: "Đề xem trước" }));
    expect(screen.getByRole("tab", { name: "Đề xem trước" })).toHaveAttribute("aria-selected", "true");

    await user.click(reasonLink);
    expect(screen.getByRole("tab", { name: /Kiểm tra cấu hình/ })).toHaveAttribute("aria-selected", "true");
    await waitFor(() => {
      const firstError = document.querySelector<HTMLElement>("[data-blocking-error-item]");
      expect(firstError).not.toBeNull();
      expect(firstError).toHaveFocus();
    });
  });

  it("lỗi cả Cấu trúc và Thông tin bán, cần kiểm tra lại và khi hợp lệ (ẩn badge + ẩn lý do)", async () => {
    // Cả hai nguồn đều có lỗi.
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: examDetailWire({ status: "DRAFT", servingVersion: undefined, check: { status: "INVALID", issueCount: 1 } }) })
      .on("GET", CHECK_PATH, {
        status: 200,
        body: {
          ...checkResultWire("INVALID"),
          groups: [{ group: "STRUCTURE", status: "FAIL", issues: [STRUCTURE_ERROR_1] }],
          paths: [{ pathId: "default", result: "INVALID", issues: [] }],
          listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1] },
        },
      })
      .install();

    const both = renderWithProviders(
      <SessionProvider loadSession={adminSession()}>
        <ExamReviewView examId={EXAM_ID} />
      </SessionProvider>,
    );
    expect(await screen.findByTestId("review-check-tab-badge")).toHaveTextContent("2");
    expect(screen.getByTestId("publish-blocked-reason")).toHaveTextContent(
      "Chưa công bố được: 1 lỗi Cấu trúc và 1 lỗi Thông tin bán",
    );
    both.unmount();

    // Cần kiểm tra lại (stale).
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: examDetailWire({ status: "DRAFT", servingVersion: undefined, check: { status: "NEEDS_RECHECK", issueCount: 0 } }) })
      .on("GET", CHECK_PATH, {
        status: 200,
        body: { ...checkResultWire("VALID"), stale: true, listingCheck: { group: "LISTING", status: "PASS", issues: [] } },
      })
      .install();
    const stale = renderWithProviders(
      <SessionProvider loadSession={adminSession()}>
        <ExamReviewView examId={EXAM_ID} />
      </SessionProvider>,
    );
    expect(await screen.findByTestId("publish-blocked-reason")).toHaveTextContent("Chưa công bố được: cần kiểm tra lại");
    expect(screen.queryByTestId("review-check-tab-badge")).not.toBeInTheDocument();
    stale.unmount();

    // Hợp lệ hoàn toàn -> mở nút Công bố, ẩn lý do và ẩn badge.
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: examDetailWire({ status: "DRAFT", servingVersion: undefined, check: { status: "VALID", issueCount: 0 } }) })
      .on("GET", CHECK_PATH, {
        status: 200,
        body: { ...checkResultWire("VALID"), listingCheck: { group: "LISTING", status: "PASS", issues: [] } },
      })
      .install();
    renderWithProviders(
      <SessionProvider loadSession={adminSession()}>
        <ExamReviewView examId={EXAM_ID} />
      </SessionProvider>,
    );
    await waitFor(() => expect(screen.getByRole("button", { name: "Công bố bài thi" })).toBeEnabled());
    expect(screen.queryByTestId("publish-blocked-reason")).not.toBeInTheDocument();
    expect(screen.queryByTestId("review-check-tab-badge")).not.toBeInTheDocument();
  });

  it("ngôn ngữ en: thanh tóm tắt, badge tab và lý do khoá nút Công bố hiển thị hoàn toàn tiếng Anh", async () => {
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: examDetailWire({ status: "DRAFT", servingVersion: undefined, check: { status: "VALID", issueCount: 0 } }) })
      .on("GET", CHECK_PATH, {
        status: 200,
        body: {
          ...checkResultWire("VALID"),
          listingCheck: { group: "LISTING", status: "FAIL", issues: [LISTING_ERROR_1, LISTING_ERROR_2] },
        },
      })
      .install();

    renderWithProviders(
      <SessionProvider loadSession={adminSession()}>
        <ExamReviewView examId={EXAM_ID} />
      </SessionProvider>,
      { locale: "en", messages: en },
    );

    expect(await screen.findByTestId("review-check-tab-badge")).toHaveTextContent("2");
    expect(screen.getByTestId("publish-blocked-reason")).toHaveTextContent("Cannot publish yet: 2 errors in Listing");
    expect(screen.getByRole("button", { name: "2 blocking errors" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Next error" })).toBeInTheDocument();
  });
});
