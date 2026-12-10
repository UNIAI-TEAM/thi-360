import { QueryClient } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type * as SessionApi from "@/features/session/api";
import { readListReturnUrl, writeListScrollPosition } from "@/lib/list-return";
import enMessages from "@/messages/en.json";
import { FULL_CARD, FULL_DETAIL, PART_CARD } from "@/test/storefront-fixtures";
import { renderWithProviders } from "@/test/render";
import { EMPTY_CATALOG_QUERY } from "./catalog-query";
import { CatalogGridResults, CatalogPageView } from "./catalog-page-view";
import styles from "./catalog-page-view.module.css";
import { ExamDetailView } from "./exam-detail-view";
import type { Loaded, ProductPage, StorefrontFilters } from "./types";

const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router, usePathname: () => "/exams" }));
vi.mock("@/features/session/api", async () => {
  const actual = await vi.importActual<typeof SessionApi>("@/features/session/api");
  return { ...actual, loadOptionalSession: async () => null };
});

const FILTERS: Loaded<StorefrontFilters> = {
  status: "ok",
  data: {
    kinds: [
      { code: "HSA", nameVi: "Danh gia nang luc", nameEn: "Aptitude", count: 5 },
      { code: "QDA", nameVi: "Quan doi", nameEn: "Army", count: 2 },
    ],
    formats: [
      { code: "FULL", count: 3 },
      { code: "PART", count: 2 },
    ],
    parts: [{ kindCode: "HSA", code: "TOAN", name: "Toan hoc va Xu li so lieu", count: 2 }],
    subjects: [{ code: "TOAN", nameVi: "Toan", nameEn: "Math", count: 4 }],
  },
};

function page(overrides: Partial<ProductPage> = {}): Loaded<ProductPage> {
  return {
    status: "ok",
    data: { items: [FULL_CARD, PART_CARD], page: 0, size: 12, totalItems: 30, totalPages: 3, ...overrides },
  };
}

beforeEach(() => {
  router.push.mockReset();
  router.replace.mockReset();
  router.refresh.mockReset();
  window.sessionStorage.clear();
});

describe("CatalogGridResults · bốn trạng thái", () => {
  const handlers = { onRetry: vi.fn(), onClearFilters: vi.fn(), query: EMPTY_CATALOG_QUERY };

  it("đang tải: dựng khung lưới giữ chỗ với trạng thái bận", () => {
    renderWithProviders(<CatalogGridResults view={{ kind: "loading" }} {...handlers} />);

    const loading = screen.getByRole("status", { name: "Đang tải danh mục" });
    expect(loading).toHaveAttribute("aria-busy", "true");
    expect(loading).toHaveClass(styles.grid!);
    expect(loading.children).toHaveLength(8);
    expect(within(loading).queryByRole("article")).toBeNull();
  });

  it("chưa có bài nào: hiện EmptyState cấp h2", () => {
    renderWithProviders(<CatalogGridResults view={{ kind: "empty" }} {...handlers} />);

    expect(screen.getByRole("heading", { level: 2, name: "Hiện chưa có bài thi nào đang mở bán" })).toBeInTheDocument();
  });

  it("không có kết quả: hiện thông báo kèm nút Xóa bộ lọc", async () => {
    const onClearFilters = vi.fn();
    renderWithProviders(<CatalogGridResults view={{ kind: "noResults" }} {...handlers} onClearFilters={onClearFilters} />);

    expect(screen.getByRole("heading", { level: 2, name: "Không tìm thấy bài thi phù hợp" })).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Xóa bộ lọc" }));
    expect(onClearFilters).toHaveBeenCalledTimes(1);
  });

  it("lỗi tải: hiện cảnh báo và nút Thử lại", async () => {
    const onRetry = vi.fn();
    renderWithProviders(<CatalogGridResults view={{ kind: "error" }} {...handlers} onRetry={onRetry} />);

    expect(screen.getByRole("alert")).toHaveTextContent("Chưa tải được danh mục bài thi. Bộ lọc của bạn vẫn được giữ.");
    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });
});

describe("CatalogPageView · trang Chọn bài thi riêng (/exams)", () => {
  it("dựng tiêu đề h1, mô tả ngắn, lưới thẻ ProductCard và nút Xem thêm bài thi", () => {
    renderWithProviders(
      <CatalogPageView query={EMPTY_CATALOG_QUERY} filters={FILTERS} products={page()} />,
    );

    expect(screen.getByRole("heading", { level: 1, name: "Chọn bài thi" })).toBeInTheDocument();
    expect(screen.getByText(/Tìm và lọc bài thi thử, bài ôn và bộ đề/)).toBeInTheDocument();
    expect(screen.getByText("Hiển thị 1–2 trong 30 bài thi đang mở bán")).toBeInTheDocument();
    expect(screen.getAllByRole("article")).toHaveLength(2);
    expect(screen.getByRole("button", { name: "Xem thêm bài thi" })).toBeInTheDocument();
  });

  it("bấm chip Kỳ thi ghi kind lên URL /exams?kind=… và về trang 1", async () => {
    const withCatalogKinds: Loaded<StorefrontFilters> = {
      status: "ok",
      data: {
        ...FILTERS.data,
        catalogKinds: [
          { code: "HSA", nameVi: "ĐGNL ĐHQG Hà Nội", nameEn: "HSA" },
          { code: "VSAT", nameVi: "ĐGNL V-SAT", nameEn: "V-SAT" },
          { code: "TSA", nameVi: "Đánh giá tư duy (TSA)", nameEn: "TSA" },
        ],
      },
    };
    renderWithProviders(
      <CatalogPageView query={{ ...EMPTY_CATALOG_QUERY, page: 2 }} filters={withCatalogKinds} products={page({ page: 1 })} />,
    );

    const kindGroup = screen.getByRole("group", { name: "Kỳ thi" });
    expect(within(kindGroup).getAllByRole("button").map((btn) => btn.textContent)).toEqual([
      "Tất cả kỳ thi",
      "HSA",
      "VSAT",
      "TSA",
    ]);
    await userEvent.click(within(kindGroup).getByRole("button", { name: "TSA" }));
    expect(router.replace).toHaveBeenCalledWith("/exams?kind=TSA", { scroll: false });
  });

  it("đổi hình thức, phần/môn, tìm kiếm và Xóa bộ lọc đều cập nhật URL dưới /exams", async () => {
    const withBundle: Loaded<StorefrontFilters> = {
      status: "ok",
      data: { ...FILTERS.data, formats: [...FILTERS.data.formats, { code: "BUNDLE", count: 1 }] },
    };
    const view = renderWithProviders(
      <CatalogPageView query={{ ...EMPTY_CATALOG_QUERY, kind: "HSA", page: 2 }} filters={withBundle} products={page({ page: 1 })} />,
    );

    await userEvent.click(screen.getByRole("combobox", { name: "Hình thức" }));
    await userEvent.click(await screen.findByRole("option", { name: "Bộ đề" }));
    expect(router.replace).toHaveBeenCalledWith("/exams?kind=HSA&format=BUNDLE", { scroll: false });

    await userEvent.click(screen.getByRole("combobox", { name: "Phần/môn" }));
    await userEvent.click(await screen.findByRole("option", { name: "Toan hoc va Xu li so lieu" }));
    expect(router.replace).toHaveBeenCalledWith("/exams?kind=HSA&part=TOAN", { scroll: false });

    await userEvent.type(screen.getByRole("searchbox", { name: "Tìm theo tên hoặc mã" }), "hsa");
    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/exams?q=hsa&kind=HSA", { scroll: false }), {
      timeout: 2000,
    });

    await userEvent.click(within(screen.getByRole("search")).getByRole("button", { name: "Xóa bộ lọc" }));
    expect(router.replace).toHaveBeenCalledWith("/exams", { scroll: false });
    expect(screen.getByRole("searchbox", { name: "Tìm theo tên hoặc mã" })).toHaveValue("");
    view.unmount();
  });

  it("bấm Xem thêm bài thi tải trang kế, nối vào lưới, cập nhật bộ đếm và ẩn nút khi hết trang", async () => {
    const query = { ...EMPTY_CATALOG_QUERY, kind: "HSA", sort: "PRICE_ASC" as const };
    const third = { ...FULL_CARD, code: "HSA-THIRD", name: "Bài thi thứ ba" };
    const loadPage = vi.fn(async () => ({ items: [PART_CARD, third], page: 1, size: 12, totalItems: 3, totalPages: 2 }));

    renderWithProviders(
      <CatalogPageView
        query={query}
        filters={FILTERS}
        products={page({ totalItems: 3, totalPages: 2 })}
        loadPage={loadPage}
      />,
    );

    expect(screen.getAllByRole("article")).toHaveLength(2);
    await userEvent.click(screen.getByRole("button", { name: "Xem thêm bài thi" }));

    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(3));
    expect(loadPage).toHaveBeenCalledTimes(1);
    expect(loadPage).toHaveBeenCalledWith(query, 2);
    expect(screen.getByText("Hiển thị 1–3 trong 3 bài thi đang mở bán")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Xem thêm bài thi" })).toBeNull();
  });

  it("tải thêm bị lỗi hiện cảnh báo và nút Tải lại; tải lại thành công nối đúng trang đó", async () => {
    const loadPage = vi
      .fn()
      .mockRejectedValueOnce(new Error("boom"))
      .mockResolvedValue({ items: [{ ...FULL_CARD, code: "HSA-THIRD", name: "Bài thi thứ ba" }], page: 1, size: 12, totalItems: 3, totalPages: 2 });

    renderWithProviders(
      <CatalogPageView
        query={EMPTY_CATALOG_QUERY}
        filters={FILTERS}
        products={page({ totalItems: 3, totalPages: 2 })}
        loadPage={loadPage}
      />,
    );

    await userEvent.click(screen.getByRole("button", { name: "Xem thêm bài thi" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa tải được thêm bài thi.");

    await userEvent.click(screen.getByRole("button", { name: "Tải lại" }));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(3));
    expect(loadPage.mock.calls.map((call) => call[1])).toEqual([2, 2]);
  });

  it("giữ vị trí khi quay lại: tự nạp lại các trang đã mở từ sessionStorage theo đúng bộ lọc", async () => {
    const third = { ...FULL_CARD, code: "HSA-THIRD", name: "Bài thi thứ ba" };
    const loadPage = vi.fn(async () => ({ items: [third], page: 1, size: 12, totalItems: 3, totalPages: 2 }));

    const firstMount = renderWithProviders(
      <CatalogPageView
        query={EMPTY_CATALOG_QUERY}
        filters={FILTERS}
        products={page({ totalItems: 3, totalPages: 2 })}
        loadPage={loadPage}
      />,
    );
    await userEvent.click(screen.getByRole("button", { name: "Xem thêm bài thi" }));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(3));
    firstMount.unmount();

    // Giả lập quay lại trang `/exams`: máy chủ trả trang 1, client tự nạp lại trang 2 đã mở.
    loadPage.mockClear();
    renderWithProviders(
      <CatalogPageView
        query={EMPTY_CATALOG_QUERY}
        filters={FILTERS}
        products={page({ totalItems: 3, totalPages: 2 })}
        loadPage={loadPage}
      />,
    );
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(3));
    expect(loadPage).toHaveBeenCalledWith(EMPTY_CATALOG_QUERY, 2);
  });

  it("đổi bộ lọc trong lúc đang tải thêm không nối kết quả cũ vào danh sách mới", async () => {
    const pending = Promise.withResolvers<ProductPage>();
    const loadPage = vi.fn(() => pending.promise);
    const view = renderWithProviders(
      <CatalogPageView query={EMPTY_CATALOG_QUERY} filters={FILTERS} products={page()} loadPage={loadPage} />,
    );

    await userEvent.click(screen.getByRole("button", { name: "Xem thêm bài thi" }));
    await waitFor(() => expect(loadPage).toHaveBeenCalledWith(EMPTY_CATALOG_QUERY, 2));

    const filtered = { ...PART_CARD, code: "QDA-01", name: "QDA 01", examKind: { ...PART_CARD.examKind, code: "QDA" } };
    view.rerender(
      <CatalogPageView
        query={{ ...EMPTY_CATALOG_QUERY, kind: "QDA" }}
        filters={FILTERS}
        products={page({ items: [filtered], totalItems: 1, totalPages: 1 })}
        loadPage={loadPage}
      />,
    );

    await act(() => {
      pending.resolve({ items: [FULL_CARD], page: 1, size: 12, totalItems: 30, totalPages: 3 });
      return pending.promise.then(() => {});
    });
    expect(screen.getAllByRole("article")).toHaveLength(1);
    expect(screen.getByRole("heading", { name: "QDA 01" })).toBeInTheDocument();
  });

  it("trang vượt trang cuối: đưa về trang cuối dưới /exams?page=…", async () => {
    renderWithProviders(
      <CatalogPageView
        query={{ ...EMPTY_CATALOG_QUERY, page: 5 }}
        filters={FILTERS}
        products={page({ items: [], page: 4, totalItems: 24, totalPages: 2 })}
      />,
    );

    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/exams?page=2", { scroll: false }));
    expect(screen.getByRole("status", { name: "Đang tải danh mục" })).toBeInTheDocument();
  });

  it("chưa có bài nào và không lọc: ẩn bộ lọc, chỉ hiện trạng thái rỗng", () => {
    renderWithProviders(
      <CatalogPageView
        query={EMPTY_CATALOG_QUERY}
        filters={FILTERS}
        products={page({ items: [], totalItems: 0, totalPages: 0 })}
      />,
    );

    expect(screen.getByRole("heading", { level: 2, name: "Hiện chưa có bài thi nào đang mở bán" })).toBeInTheDocument();
    expect(screen.queryByRole("search")).toBeNull();
  });

  it("tiếng Anh: giữ đúng ngôn ngữ, tên phần nằm trong data-exam-content và tên môn dùng pickName", async () => {
    renderWithProviders(
      <CatalogPageView query={EMPTY_CATALOG_QUERY} filters={FILTERS} products={page()} />,
      { locale: "en", messages: enMessages },
    );

    expect(screen.getByRole("heading", { level: 1, name: "Choose an exam" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Load more exams" })).toBeInTheDocument();

    await userEvent.click(screen.getByRole("combobox", { name: "Section/subject" }));
    const partLabel = within(await screen.findByRole("listbox")).getByText("HSA · Toan hoc va Xu li so lieu");
    expect(partLabel).toHaveAttribute("data-exam-content");
    const subjectOption = screen.getByRole("option", { name: "Math" });
    expect(within(subjectOption).queryByText("Math")).not.toHaveAttribute("data-exam-content");
  });

  it("UNI-3209: lưu URL đã lọc cho breadcrumb chi tiết, quay lại dùng cache React Query ngay lập tức và khôi phục vị trí cuộn", async () => {
    const query = { ...EMPTY_CATALOG_QUERY, kind: "HSA", q: "toan" };
    const third = { ...FULL_CARD, code: "HSA-THIRD", name: "Bài thi thứ ba" };
    const loadPage = vi.fn(async () => ({ items: [third], page: 1, size: 12, totalItems: 3, totalPages: 2 }));
    const sharedClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const scrollTo = vi.fn();
    vi.spyOn(window, "scrollTo").mockImplementation(scrollTo);

    const firstMount = renderWithProviders(
      <CatalogPageView
        query={query}
        filters={FILTERS}
        products={page({ totalItems: 3, totalPages: 2 })}
        loadPage={loadPage}
      />,
      { client: sharedClient },
    );

    expect(readListReturnUrl("/exams")).toBe("/exams?q=toan&kind=HSA");
    await userEvent.click(screen.getByRole("button", { name: "Xem thêm bài thi" }));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(3));
    writeListScrollPosition("/exams", "/exams?q=toan&kind=HSA", 640);
    firstMount.unmount();

    // Màn chi tiết bài thi: breadcrumb "Chọn bài thi" dẫn về đúng URL danh mục đã lọc
    const detail = renderWithProviders(<ExamDetailView product={FULL_DETAIL} />, { client: sharedClient });
    expect(screen.getByRole("link", { name: "Chọn bài thi" })).toHaveAttribute("href", "/exams?q=toan&kind=HSA");
    detail.unmount();

    // Quay lại danh mục cùng QueryClient: hiện ngay 3 bài đã tải từ cache (không gọi lại loadPage) và khôi phục cuộn
    loadPage.mockClear();
    renderWithProviders(
      <CatalogPageView
        query={query}
        filters={FILTERS}
        products={page({ totalItems: 3, totalPages: 2 })}
        loadPage={loadPage}
      />,
      { client: sharedClient },
    );

    expect(screen.getAllByRole("article")).toHaveLength(3);
    expect(loadPage).not.toHaveBeenCalled();
    await waitFor(() => expect(scrollTo).toHaveBeenCalledWith({ top: 640, behavior: "instant" }));
  });
});
