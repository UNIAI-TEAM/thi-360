"use client";

import { Button, cn, EmptyState, focusRing, Input, prefersReducedMotion, Select, type SelectOption, Skeleton } from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { ChevronLeft, ChevronRight, FileText, Search, SearchX, TriangleAlert } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import {
  useCallback,
  useEffect,
  useRef,
  useState,
  useTransition,
  type KeyboardEvent,
} from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { touchFieldText } from "@/lib/styles";
import { AccessAction, AccessStatus, isOwnedAccess } from "./access-action";
import {
  CATALOG_ANCHOR_ID,
  CATALOG_FORMATS,
  CATALOG_SORTS,
  type CatalogQuery,
  catalogSearch,
  EMPTY_CATALOG_QUERY,
  hasActiveFilters,
  toApiQuery,
} from "./catalog-query";
import styles from "./catalog-section.module.css";
import { useExamAccess } from "./exam-access";
import { isBundleProduct } from "./format";
import { ProductCard } from "./product-card";
import type { Loaded, ProductPage, StorefrontFilters } from "./types";
import { useCatalogDrag } from "./use-catalog-drag";

const ALL = "ALL";
const SEARCH_DEBOUNCE_MS = 400;

export type CatalogView =
  | { kind: "loading" }
  | { kind: "error" }
  /** Chưa có bài nào đang mở bán (không kèm điều kiện lọc): bộ lọc ẩn. */
  | { kind: "empty" }
  | { kind: "noResults" }
  | { kind: "ready"; page: ProductPage };

function PlaceholderCard({ label }: { label?: string }) {
  return (
    <div className={styles.placeholder} role={label ? "status" : undefined} aria-label={label}>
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

function CatalogSkeleton({ label }: { label: string }) {
  return (
    <div role="status" aria-busy="true" aria-label={label} className={cn(styles.rail, styles.placeholders)}>
      {Array.from({ length: 5 }, (_, index) => (
        <div className={styles.slot} key={index}><PlaceholderCard /></div>
      ))}
    </div>
  );
}

function scrollBehavior(): ScrollBehavior {
  return prefersReducedMotion() ? "instant" : "smooth";
}

/** Tải một trang danh mục ở trình duyệt (cùng API công khai với máy chủ), dùng khi cuộn tới gần cuối dải thẻ. */
export async function loadCatalogPage(query: CatalogQuery, page: number): Promise<ProductPage> {
  const { data, response } = await createBrowserApiClient().GET("/api/v1/public/storefront/products", {
    cache: "no-cache",
    params: { query: toApiQuery({ ...query, page }) },
  });
  if (!response.ok || !data) throw new Error(`storefront: catalog page ${page} failed (${response.status})`);
  return data;
}

/** Còn cách mép phải ít hơn chừng này (khoảng hai thẻ) thì tải trang kế. */
const LOAD_AHEAD_PX = 720;
/** Kéo chuột vượt mép cuối thêm chừng này thì vòng về đầu. */
const WRAP_DRAG_PX = 80;

/**
 * Dải thẻ cuộn ngang không phân trang (UNI-2888): bắt đầu từ trang trên URL, cuộn gần hết thì tự tải trang kế và nối
 * vào cuối. Đã tải hết thì đi tiếp (nút →, phím →, kéo chuột vượt mép cuối) vòng về thẻ đầu; ← ở đầu nhảy tới cuối.
 */
function CatalogCarousel({
  page,
  query,
  loadPage = loadCatalogPage,
}: {
  page: ProductPage;
  query: CatalogQuery;
  loadPage?: (query: CatalogQuery, page: number) => Promise<ProductPage>;
}) {
  const t = useTranslations("storefront.catalog");
  const [items, setItems] = useState(page.items);
  const [nextPage, setNextPage] = useState(page.page + 2);
  const [loadingMore, setLoadingMore] = useState(false);
  const [loadError, setLoadError] = useState(false);
  const loadingRef = useRef(false);
  // Trang kế đọc qua ref: lệnh hẹn giờ (requestAnimationFrame) của lần dựng cũ không được tải lại trang đã có.
  const nextPageRef = useRef(nextPage);
  const hasMore = nextPage <= page.totalPages;
  const access = useExamAccess(items.map((item) => item.code));
  const scrollerRef = useRef<HTMLDivElement | null>(null);
  const [hasOverflow, setHasOverflow] = useState(false);
  const drag = useCatalogDrag(hasOverflow, (el, left) => {
    if (!hasMore && left > el.scrollWidth - el.clientWidth + WRAP_DRAG_PX) {
      el.scrollTo({ left: 0, behavior: scrollBehavior() });
    }
  });

  // Điều kiện lọc đổi thì máy chủ trả trang mới: bỏ các trang đã nối và về đầu dải.
  const [shownPage, setShownPage] = useState(page);
  if (shownPage !== page) {
    setShownPage(page);
    setItems(page.items);
    setNextPage(page.page + 2);
    setLoadError(false);
  }
  useEffect(() => {
    nextPageRef.current = page.page + 2;
    if (scrollerRef.current) scrollerRef.current.scrollLeft = 0;
  }, [page]);

  const loadMore = useCallback(async () => {
    const pageToLoad = nextPageRef.current;
    if (loadingRef.current || pageToLoad > page.totalPages) return;
    loadingRef.current = true;
    setLoadingMore(true);
    setLoadError(false);
    try {
      const next = await loadPage(query, pageToLoad);
      setItems((current) => {
        const seen = new Set(current.map((item) => item.code));
        return [...current, ...next.items.filter((item) => !seen.has(item.code))];
      });
      nextPageRef.current = pageToLoad + 1;
      setNextPage(pageToLoad + 1);
    } catch {
      setLoadError(true);
    } finally {
      loadingRef.current = false;
      setLoadingMore(false);
    }
  }, [loadPage, page.totalPages, query]);

  const loadNearEnd = useCallback((el: HTMLDivElement) => {
    if (hasMore && !loadError && el.scrollWidth - el.clientWidth - el.scrollLeft < LOAD_AHEAD_PX) void loadMore();
  }, [hasMore, loadError, loadMore]);

  useEffect(() => {
    const el = scrollerRef.current;
    if (!el) return;
    const onResize = () => {
      setHasOverflow(el.scrollWidth - el.clientWidth > 4);
      loadNearEnd(el);
    };
    const raf = window.requestAnimationFrame(onResize);
    window.addEventListener("resize", onResize);
    let observer: ResizeObserver | null = null;
    if (typeof ResizeObserver !== "undefined") {
      observer = new ResizeObserver(onResize);
      observer.observe(el);
    }
    return () => {
      window.cancelAnimationFrame(raf);
      window.removeEventListener("resize", onResize);
      observer?.disconnect();
    };
  }, [items, loadNearEnd]);

  function scrollByStep(direction: -1 | 1) {
    const el = scrollerRef.current;
    if (!el) return;
    const maxScroll = Math.max(0, el.scrollWidth - el.clientWidth);
    if (direction === 1 && el.scrollLeft >= maxScroll - 4) {
      // Ở cuối: còn trang thì tải tiếp, hết rồi thì vòng về đầu.
      if (hasMore) void loadMore();
      else el.scrollTo({ left: 0, behavior: scrollBehavior() });
      return;
    }
    if (direction === -1 && el.scrollLeft <= 4) {
      el.scrollTo({ left: maxScroll, behavior: scrollBehavior() });
      return;
    }
    const first = el.firstElementChild as HTMLElement | null;
    const second = first?.nextElementSibling as HTMLElement | null;
    if (first && second) {
      el.scrollBy({ left: direction * (second.offsetLeft - first.offsetLeft), behavior: scrollBehavior() });
    }
  }

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.target !== event.currentTarget) return;
    if (event.key === "ArrowLeft") {
      event.preventDefault();
      scrollByStep(-1);
    } else if (event.key === "ArrowRight") {
      event.preventDefault();
      scrollByStep(1);
    }
  }

  // Mọi bài đã nằm gọn một hàng và không còn trang sau: không có gì để kéo, ẩn nút và gợi ý.
  const canScroll = hasOverflow || hasMore;
  const firstItem = page.page * page.size + 1;
  const navClass = cn(styles.arrow, focusRing);

  return (
    <div className="motion-safe:animate-content-in">
      <div className={styles.resultsHead}>
        <p role="status">
          {t("showing", { from: firstItem, to: firstItem + items.length - 1, total: page.totalItems })}
        </p>
        {canScroll && (
          <div className={styles.controls}>
            <span className={styles.swipeHint}>{t("carouselHint")}</span>
            <button type="button" aria-label={t("scrollPrev")} disabled={!hasOverflow}
              onClick={() => scrollByStep(-1)} className={navClass}>
              <ChevronLeft aria-hidden className="size-4.5" />
            </button>
            <button type="button" aria-label={t("scrollNext")}
              onClick={() => scrollByStep(1)} className={navClass}>
              <ChevronRight aria-hidden className="size-4.5" />
            </button>
          </div>
        )}
      </div>

      <div
        ref={scrollerRef}
        role="region"
        aria-label={t("carouselLabel")}
        aria-busy={loadingMore || undefined}
        tabIndex={0}
        onScroll={(event) => loadNearEnd(event.currentTarget)}
        onKeyDown={handleKeyDown}
        data-scrollable={hasOverflow || undefined}
        {...drag}
        className={cn(styles.rail, focusRing)}
      >
        {items.map((product) => {
          const accessView = access.view(product.code);
          return (
            <div key={product.code} className={cn(styles.slot, "motion-safe:animate-content-in")}>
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
        {/* Ô chờ chỉ hiện khi đang tải hoặc lỗi, để màn không bị coi là chưa tải xong. */}
        {hasMore && (loadingMore || loadError) && (
          <div className={styles.slot}>
            {loadError ? (
              <div className="flex min-h-64 w-full flex-col items-center justify-center gap-3 rounded-lg border border-danger/30 bg-danger-bg p-4 text-center text-danger">
                <TriangleAlert aria-hidden className="size-5" />
                <span className="text-field-label">{t("loadMoreError")}</span>
                <Button variant="secondary" className="h-11" onClick={() => void loadMore()}>
                  {t("loadMoreRetry")}
                </Button>
              </div>
            ) : (
              <PlaceholderCard label={t("loadingMore")} />
            )}
          </div>
        )}
      </div>

    </div>
  );
}

/** Phần kết quả của danh mục: đủ bốn trạng thái (đang tải, rỗng, lỗi, có dữ liệu) cộng "không có kết quả". */
export function CatalogResults({
  view,
  onRetry,
  onClearFilters,
  query,
  loadPage,
}: {
  view: CatalogView;
  onRetry: () => void;
  onClearFilters: () => void;
  /** Điều kiện đang lọc: dải thẻ tải trang kế theo đúng điều kiện này. */
  query: CatalogQuery;
  loadPage?: (query: CatalogQuery, page: number) => Promise<ProductPage>;
}) {
  const t = useTranslations("storefront.catalog");
  const common = useTranslations("common");

  switch (view.kind) {
    case "loading":
      return <CatalogSkeleton label={t("loading")} />;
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
      return <EmptyState headingLevel={3} icon={<FileText />} title={t("emptyTitle")} />;
    case "noResults":
      return (
        <EmptyState
          headingLevel={3}
          icon={<SearchX />}
          title={t("noResultsTitle")}
          description={t("noResultsDescription")}
          action={
            <Button variant="secondary" className="h-11" onClick={onClearFilters}>
              {t("clearFilters")}
            </Button>
          }
        />
      );
    case "ready":
      return <CatalogCarousel key={catalogSearch(query)} page={view.page} query={query} loadPage={loadPage} />;
  }
}

function partValue(kind: string, code: string) {
  return `P:${kind}:${code}`;
}

/**
 * Khối "Chọn bài thi" của trang giới thiệu (TM 11.2). Điều kiện nằm trên URL: đổi điều kiện thì ghi URL mới và máy
 * chủ dựng lại danh sách với giá hiện tại; đổi điều kiện về trang 1, chuyển trang giữ điều kiện.
 */
export function CatalogSection({
  query,
  filters,
  products,
  loadPage,
}: {
  query: CatalogQuery;
  filters: Loaded<StorefrontFilters>;
  products: Loaded<ProductPage>;
  /** Tải trang kế khi cuộn; mặc định gọi API công khai (thay được trong test). */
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

  function go(next: CatalogQuery) {
    const url = `/${catalogSearch(next)}`;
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
  const view: CatalogView = pending || overLastPage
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
    <section id={CATALOG_ANCHOR_ID} aria-labelledby="catalog-title" className={styles.section}>
      <h2 id="catalog-title" className={styles.heading}>{t("title")}</h2>

      {!emptyCatalog && (
        <form
          role="search"
          aria-label={t("filtersLabel")}
          onSubmit={(event) => event.preventDefault()}
          className={styles.form}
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

      <CatalogResults
        view={view}
        query={query}
        loadPage={loadPage}
        onRetry={() => startTransition(() => router.refresh())}
        onClearFilters={clearFilters}
      />
    </section>
  );
}
