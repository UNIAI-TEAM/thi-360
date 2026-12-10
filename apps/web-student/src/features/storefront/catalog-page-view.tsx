"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import { Button, cn, EmptyState, focusRing, Input, Select, type SelectOption, Skeleton } from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { FileText, Search, SearchX, TriangleAlert } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState, useTransition } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { clearListScrollPosition, useListScrollRestore, useRecordListReturn } from "@/lib/list-return";
import { studentContainer, touchFieldText } from "@/lib/styles";
import { AccessAction, AccessStatus, isOwnedAccess } from "./access-action";
import {
  CATALOG_FORMATS,
  CATALOG_PATH,
  CATALOG_SORTS,
  type CatalogQuery,
  catalogHref,
  catalogSearch,
  EMPTY_CATALOG_QUERY,
  hasActiveFilters,
  toApiQuery,
} from "./catalog-query";
import styles from "./catalog-page-view.module.css";
import { useExamAccess } from "./exam-access";
import { isBundleProduct } from "./format";
import { ProductCard } from "./product-card";
import type { Loaded, ProductPage, StorefrontFilters } from "./types";

const ALL = "ALL";
const SEARCH_DEBOUNCE_MS = 400;
const SKELETON_COUNT = 8;
const SAVED_PROGRESS_KEY = "thi360.catalog.loaded";

export type CatalogPageState =
  | { kind: "loading" }
  | { kind: "error" }
  /** Chưa có bài nào đang mở bán (không kèm điều kiện lọc): bộ lọc ẩn. */
  | { kind: "empty" }
  | { kind: "noResults" }
  | { kind: "ready"; page: ProductPage };

interface SavedCatalogProgress {
  key: string;
  upToPage: number;
}

function readSavedProgress(key: string): number | null {
  try {
    const raw = window.sessionStorage.getItem(SAVED_PROGRESS_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<SavedCatalogProgress>;
    if (parsed.key === key && typeof parsed.upToPage === "number" && Number.isInteger(parsed.upToPage)) {
      return parsed.upToPage;
    }
  } catch {
    // Bỏ qua lỗi lưu trữ trình duyệt (chế độ riêng tư, tắt storage).
  }
  return null;
}

function writeSavedProgress(key: string, upToPage: number): void {
  try {
    window.sessionStorage.setItem(SAVED_PROGRESS_KEY, JSON.stringify({ key, upToPage }));
  } catch {
    // Bỏ qua lỗi lưu trữ trình duyệt.
  }
}

function clearSavedProgress(): void {
  try {
    window.sessionStorage.removeItem(SAVED_PROGRESS_KEY);
  } catch {
    // Bỏ qua lỗi lưu trữ trình duyệt.
  }
}

/** Tải một trang danh mục ở trình duyệt (cùng API công khai với máy chủ), dùng cho nút "Xem thêm bài thi". */
export async function loadCatalogPage(query: CatalogQuery, page: number): Promise<ProductPage> {
  const { data, response } = await createBrowserApiClient().GET("/api/v1/public/storefront/products", {
    cache: "no-cache",
    params: { query: toApiQuery({ ...query, page }) },
  });
  if (!response.ok || !data) throw new Error(`storefront: catalog page ${page} failed (${response.status})`);
  return data;
}

function PlaceholderCard() {
  return (
    <div className={styles.placeholder}>
      <Skeleton className="aspect-[2.05] w-full rounded-none" />
      <div className="flex flex-1 flex-col gap-3 p-4">
        <Skeleton className="h-4 w-1/2" />
        <Skeleton className="h-6 w-full" />
        <Skeleton className="h-4 w-3/4" />
        <Skeleton className="mt-auto h-11 w-full" />
      </div>
    </div>
  );
}

function CatalogGridSkeleton({ label }: { label: string }) {
  return (
    <div role="status" aria-busy="true" aria-label={label} className={styles.grid}>
      {Array.from({ length: SKELETON_COUNT }, (_, index) => (
        <div className={styles.cell} key={index}>
          <PlaceholderCard />
        </div>
      ))}
    </div>
  );
}

export const CATALOG_INFINITE_QUERY_KEY = (queryKey: string, initialPage: number) =>
  ["storefront", "catalog", queryKey, initialPage] as const;

function CatalogGrid({
  page,
  query,
  loadPage = loadCatalogPage,
}: {
  page: ProductPage;
  query: CatalogQuery;
  loadPage?: (query: CatalogQuery, page: number) => Promise<ProductPage>;
}) {
  const t = useTranslations("storefront.catalog");
  const queryKey = catalogSearch(query);
  const currentHref = catalogHref(query);
  const initialPage = page.page + 1;

  const infiniteQuery = useInfiniteQuery({
    queryKey: CATALOG_INFINITE_QUERY_KEY(queryKey, initialPage),
    queryFn: ({ pageParam }) => loadPage(query, pageParam),
    initialPageParam: initialPage,
    getNextPageParam: (lastPage) => {
      const next = lastPage.page + 2;
      return next <= lastPage.totalPages ? next : undefined;
    },
    initialData: {
      pages: [page],
      pageParams: [initialPage],
    },
    initialDataUpdatedAt: () => Date.now(),
    staleTime: 60_000,
    gcTime: 10 * 60_000,
    refetchOnMount: false,
    retry: false,
  });

  const pages = infiniteQuery.data.pages;
  const items = useMemo(() => {
    const seen = new Set<string>();
    const merged: ProductPage["items"] = [];
    for (const entry of pages) {
      for (const item of entry.items) {
        if (!seen.has(item.code)) {
          seen.add(item.code);
          merged.push(item);
        }
      }
    }
    return merged;
  }, [pages]);

  const lastPage = pages[pages.length - 1] ?? page;
  const lastLoadedPage = lastPage.page + 1;
  const totalPages = lastPage.totalPages;
  const totalItems = lastPage.totalItems;
  const hasMore = Boolean(infiniteQuery.hasNextPage);
  const loadingMore = infiniteQuery.isFetchingNextPage;
  const loadError = infiniteQuery.isFetchNextPageError;
  const access = useExamAccess(items.map((item) => item.code));
  const restoringRef = useRef(false);

  // Dự phòng khi tải lại toàn trang (cache React Query trống): nạp lại đủ số trang đã mở từ sessionStorage.
  useEffect(() => {
    const savedUpTo = readSavedProgress(queryKey);
    if (!savedUpTo) return;
    const targetPage = Math.min(savedUpTo, totalPages);
    if (targetPage <= lastLoadedPage || restoringRef.current) return;
    restoringRef.current = true;
    let cancelled = false;
    async function restorePages() {
      try {
        let currentLoaded = lastLoadedPage;
        while (!cancelled && currentLoaded < targetPage) {
          const result = await infiniteQuery.fetchNextPage();
          if (cancelled || result.isError) break;
          const nextPages = result.data?.pages ?? [];
          const newest = nextPages[nextPages.length - 1];
          const nextLoaded = newest ? newest.page + 1 : currentLoaded + 1;
          if (nextLoaded <= currentLoaded) break;
          currentLoaded = nextLoaded;
        }
      } finally {
        restoringRef.current = false;
      }
    }
    void restorePages();
    return () => {
      cancelled = true;
    };
    // Chỉ phục hồi một lần cho mỗi `CatalogGrid` (khóa theo `queryKey`).
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [queryKey]);

  const savedTarget = Math.min(readSavedProgress(queryKey) ?? initialPage, totalPages);
  useListScrollRestore(CATALOG_PATH, currentHref, !loadingMore && lastLoadedPage >= savedTarget);

  const loadMore = useCallback(async () => {
    if (infiniteQuery.isFetchingNextPage || !infiniteQuery.hasNextPage) return;
    const result = await infiniteQuery.fetchNextPage();
    if (!result.isError) {
      const nextPages = result.data?.pages ?? [];
      const newest = nextPages[nextPages.length - 1];
      if (newest) {
        writeSavedProgress(queryKey, newest.page + 1);
      }
    }
  }, [infiniteQuery, queryKey]);

  const firstItem = page.page * page.size + 1;

  return (
    <div className={cn(styles.results, "motion-safe:animate-content-in")}>
      <p role="status" className={styles.resultsHead}>
        {t("showing", { from: firstItem, to: firstItem + items.length - 1, total: totalItems })}
      </p>

      <div aria-busy={loadingMore || undefined} className={styles.grid}>
        {items.map((product) => {
          const accessView = access.view(product.code);
          return (
            <div key={product.code} className={cn(styles.cell, "motion-safe:animate-content-in")}>
              <ProductCard
                product={product}
                status={isOwnedAccess(accessView) ? <AccessStatus view={accessView} /> : undefined}
                action={
                  <AccessAction
                    variant="card"
                    product={{
                      code: product.code,
                      versionNo: product.versionNo,
                      price: product.price,
                      isBundle: isBundleProduct(product),
                    }}
                    view={accessView}
                    onReload={access.reload}
                  />
                }
              />
            </div>
          );
        })}
      </div>

      {hasMore && (
        <div className={styles.loadMoreRow}>
          {loadError ? (
            <div
              role="alert"
              className="flex flex-wrap items-center justify-center gap-3 rounded-xl border border-danger/30 bg-danger-bg px-4 py-3 text-danger"
            >
              <TriangleAlert aria-hidden className="size-5 shrink-0" />
              <span className="text-field-label">{t("loadMoreError")}</span>
              <Button variant="secondary" className="h-11 text-danger" onClick={() => void loadMore()}>
                {t("loadMoreRetry")}
              </Button>
            </div>
          ) : (
            <Button
              type="button"
              variant="secondary"
              size="lg"
              loading={loadingMore}
              onClick={() => void loadMore()}
            >
              {t("loadMore")}
            </Button>
          )}
        </div>
      )}
    </div>
  );
}

/** Phần kết quả của trang Chọn bài thi (`/exams`): đủ bốn trạng thái + không có kết quả. */
export function CatalogGridResults({
  view,
  onRetry,
  onClearFilters,
  query,
  loadPage,
}: {
  view: CatalogPageState;
  onRetry: () => void;
  onClearFilters: () => void;
  query: CatalogQuery;
  loadPage?: (query: CatalogQuery, page: number) => Promise<ProductPage>;
}) {
  const t = useTranslations("storefront.catalog");
  const common = useTranslations("common");

  switch (view.kind) {
    case "loading":
      return <CatalogGridSkeleton label={t("loading")} />;
    case "error":
      return (
        <div
          role="alert"
          className="flex flex-wrap items-center gap-3 rounded-xl border border-danger/30 bg-danger-bg px-4 py-3.5 text-danger"
        >
          <TriangleAlert aria-hidden className="size-5 shrink-0" />
          <span className="min-w-0 flex-1 basis-52">{t("errorMessage")}</span>
          <Button variant="secondary" className="h-11 text-danger" onClick={onRetry}>
            {common("retry")}
          </Button>
        </div>
      );
    case "empty":
      return (
        <div className="rounded-xl border border-border bg-surface">
          <EmptyState headingLevel={2} icon={<FileText />} title={t("emptyTitle")} />
        </div>
      );
    case "noResults":
      return (
        <div className="rounded-xl border border-border bg-surface">
          <EmptyState
            headingLevel={2}
            icon={<SearchX />}
            title={t("noResultsTitle")}
            description={t("noResultsDescription")}
            action={
              <Button variant="secondary" className="h-11" onClick={onClearFilters}>
                {t("clearFilters")}
              </Button>
            }
          />
        </div>
      );
    case "ready":
      return <CatalogGrid key={catalogSearch(query)} page={view.page} query={query} loadPage={loadPage} />;
  }
}

function partValue(kind: string, code: string) {
  return `P:${kind}:${code}`;
}

/**
 * Trang "Chọn bài thi" riêng (`/exams`, UNI-3163): thanh tìm kiếm và bộ lọc lưu trên URL `/exams?q=&kind=…`,
 * lưới thẻ nhiều cột theo bề rộng, nút "Xem thêm bài thi" giữ vị trí khi quay lại từ chi tiết bài thi.
 */
export function CatalogPageView({
  query,
  filters,
  products,
  loadPage,
}: {
  query: CatalogQuery;
  filters: Loaded<StorefrontFilters>;
  products: Loaded<ProductPage>;
  /** Tải trang kế khi bấm "Xem thêm bài thi"; mặc định gọi API công khai (thay được trong test). */
  loadPage?: (query: CatalogQuery, page: number) => Promise<ProductPage>;
}) {
  const t = useTranslations("storefront.catalog");
  const formatT = useTranslations("storefront.format");
  const locale = useLocale();
  const router = useRouter();
  const [pending, startTransition] = useTransition();
  const [search, setSearch] = useState(query.q);
  const pushedSearch = useRef(query.q);
  const latestQuery = useRef(query);
  useEffect(() => {
    latestQuery.current = query;
  });

  const currentHref = catalogHref(query);
  useRecordListReturn(CATALOG_PATH, currentHref);

  function go(next: CatalogQuery) {
    clearSavedProgress();
    clearListScrollPosition(CATALOG_PATH);
    const url = catalogHref(next);
    startTransition(() => {
      router.replace(url, { scroll: false });
    });
  }

  // Ô tìm kiếm áp dụng sau khi ngừng gõ; đổi điều kiện tìm thì về trang 1.
  useEffect(() => {
    if (search === query.q) return;
    const handle = window.setTimeout(() => {
      pushedSearch.current = search;
      go({ ...latestQuery.current, q: search, page: 1 });
    }, SEARCH_DEBOUNCE_MS);
    return () => window.clearTimeout(handle);
    // `go` chỉ đọc điều kiện mới nhất qua `latestQuery`; chỉ gõ chữ mới đặt lại hẹn giờ.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [search]);

  // URL đổi từ nơi khác (Xóa bộ lọc, nút Back) thì ô tìm kiếm theo URL; trừ giá trị chính nó vừa ghi (đang gõ tiếp).
  useEffect(() => {
    if (query.q !== pushedSearch.current) {
      pushedSearch.current = query.q;
      setSearch(query.q);
    }
  }, [query.q]);

  const filtersData = filters.status === "ok" ? filters.data : null;
  const kindItems =
    filtersData?.catalogKinds && filtersData.catalogKinds.length > 0
      ? filtersData.catalogKinds
      : (filtersData?.kinds ?? []);

  const formatOptions: SelectOption[] = [
    { value: ALL, label: t("formatAll") },
    ...CATALOG_FORMATS.filter((code) => (filtersData?.formats ?? []).some((item) => item.code === code)).map((code) => ({
      value: code,
      label: formatT(code),
    })),
  ];
  const partOptions: SelectOption[] = [
    { value: ALL, label: t("partAll") },
    ...(filtersData?.parts ?? [])
      .filter((part) => !query.kind || part.kindCode === query.kind)
      .map((part) => {
        // Tên phần (PART) là nội dung đề (DESIGN mục 8): bọc data-exam-content như chip trên thẻ; Radix dựng
        // nhãn này cả trong danh sách lẫn ở nút đang chọn, `textValue` giữ gõ tìm theo chữ thuần.
        const text = query.kind ? part.name : `${part.kindCode} · ${part.name}`;
        return { value: partValue(part.kindCode, part.code), label: <span data-exam-content>{text}</span>, textValue: text };
      }),
    // Tên môn (SUBJECT) qua pickName từ danh mục song ngữ: không đánh dấu, phép kiểm lẫn ngôn ngữ vẫn áp.
    ...(filtersData?.subjects ?? []).map((subject) => ({
      value: `S:${subject.code}`,
      label: pickName(subject, locale),
    })),
  ];
  const partSelected = query.part ? partValue(query.kind, query.part) : query.subject ? `S:${query.subject}` : ALL;

  function onPartChange(value: string) {
    if (value === ALL) return go({ ...query, part: "", subject: "", page: 1 });
    if (value.startsWith("S:")) return go({ ...query, part: "", subject: value.slice(2), page: 1 });
    const [, kind = "", code = ""] = value.split(":");
    // Mã phần chỉ có nghĩa trong một kỳ thi: chọn phần thì kỳ thi theo phần đó.
    go({ ...query, kind, part: code, subject: "", page: 1 });
  }

  // Trang vượt trang cuối (bookmark cũ, danh mục đã nhỏ lại): đưa về trang cuối và hiện khung tải cho tới khi dữ liệu về.
  const overLastPage =
    products.status === "ok" && products.data.totalPages >= 1 && query.page > products.data.totalPages;
  useEffect(() => {
    if (overLastPage && products.status === "ok") {
      go({ ...query, page: products.data.totalPages });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [overLastPage, query, products]);

  const emptyCatalog =
    products.status === "ok" && products.data.totalItems === 0 && !hasActiveFilters(query);
  const view: CatalogPageState = pending || overLastPage
    ? { kind: "loading" }
    : products.status === "error" || filters.status === "error"
      ? { kind: "error" }
      : emptyCatalog
        ? { kind: "empty" }
        : products.data.totalItems === 0
          ? { kind: "noResults" }
          : { kind: "ready", page: products.data };

  function clearFilters() {
    pushedSearch.current = "";
    setSearch("");
    go(EMPTY_CATALOG_QUERY);
  }

  const chipClass = cn(styles.kind, focusRing);

  return (
    <section aria-labelledby="catalog-title" className={cn(studentContainer, styles.page)}>
      <div className={styles.header}>
        <h1 id="catalog-title" className={styles.title}>
          {t("title")}
        </h1>
        <p className={styles.description}>{t("pageDescription")}</p>
      </div>

      {!emptyCatalog && (
        <form
          role="search"
          aria-label={t("filtersLabel")}
          onSubmit={(event) => event.preventDefault()}
          className={styles.filterCard}
        >
          {kindItems.length > 0 && (
            <div role="group" aria-label={t("kindLabel")} className={styles.kinds}>
              <button
                type="button"
                aria-pressed={!query.kind}
                onClick={() => go({ ...query, kind: "", part: "", page: 1 })}
                className={chipClass}
              >
                {t("kindAll")}
              </button>
              {kindItems.map((kind) => {
                const active = query.kind === kind.code;
                return (
                  <button
                    key={kind.code}
                    type="button"
                    aria-pressed={active}
                    onClick={() => go({ ...query, kind: kind.code, part: "", page: 1 })}
                    className={chipClass}
                  >
                    {kind.code}
                  </button>
                );
              })}
            </div>
          )}

          <div className={styles.fields}>
            <div className={styles.search}>
              <label htmlFor="catalog-q" className="sr-only">
                {t("searchLabel")}
              </label>
              <Input
                id="catalog-q"
                type="search"
                value={search}
                onChange={(event) => setSearch(event.target.value)}
                placeholder={t("searchPlaceholder")}
                leadingIcon={<Search />}
                className={cn("min-h-11", touchFieldText)}
              />
            </div>

            <div>
              <label htmlFor="catalog-format" className="sr-only">
                {t("formatLabel")}
              </label>
              <Select
                id="catalog-format"
                className="min-h-11"
                aria-describedby="catalog-format-hint"
                options={formatOptions}
                value={query.format || ALL}
                onValueChange={(value) =>
                  go({ ...query, format: value === ALL ? "" : (value as CatalogQuery["format"]), page: 1 })
                }
              />
            </div>

            <div>
              <label htmlFor="catalog-part" className="sr-only">
                {t("partLabel")}
              </label>
              <Select
                id="catalog-part"
                className="min-h-11"
                options={partOptions}
                value={partSelected}
                onValueChange={onPartChange}
              />
            </div>

            <div>
              <label htmlFor="catalog-sort" className="sr-only">
                {t("sortLabel")}
              </label>
              <Select
                id="catalog-sort"
                className="min-h-11"
                options={CATALOG_SORTS.map((sort) => ({ value: sort, label: t(`sort.${sort}`) }))}
                value={query.sort}
                onValueChange={(value) => go({ ...query, sort: value as CatalogQuery["sort"], page: 1 })}
              />
            </div>

            <button type="button" className={cn(styles.reset, focusRing)} onClick={clearFilters}>
              {t("clearFilters")}
            </button>
          </div>

          <p id="catalog-format-hint" className={styles.hint}>
            <strong>{t("formatHintLabel")}</strong> {t("formatHint")}
          </p>
        </form>
      )}

      <CatalogGridResults
        view={view}
        query={query}
        loadPage={loadPage}
        onRetry={() => startTransition(() => router.refresh())}
        onClearFilters={clearFilters}
      />
    </section>
  );
}
