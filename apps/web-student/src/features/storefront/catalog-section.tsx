"use client";

import { Button, cn, EmptyState, focusRing, prefersReducedMotion } from "@thi360/ui";
import { ArrowRight, ChevronLeft, ChevronRight, FileText, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState, useTransition, type KeyboardEvent } from "react";
import { AccessAction, AccessStatus, isOwnedAccess } from "./access-action";
import { CATALOG_ANCHOR_ID, CATALOG_PATH, CATALOG_PREVIEW_SIZE } from "./catalog-query";
import styles from "./catalog-section.module.css";
import { useExamAccess } from "./exam-access";
import { isBundleProduct } from "./format";
import { ProductCard } from "./product-card";
import type { Loaded, ProductPage } from "./types";
import { useCatalogDrag } from "./use-catalog-drag";

function scrollBehavior(): ScrollBehavior {
  return prefersReducedMotion() ? "instant" : "smooth";
}

/** Kéo chuột vượt mép cuối thêm chừng này thì vòng về đầu. */
const WRAP_DRAG_PX = 80;

/**
 * Dải thẻ xem trước cuộn ngang trên trang giới thiệu (UNI-2888, UNI-3163): chỉ hiện một lát cắt giới hạn
 * (`CATALOG_PREVIEW_SIZE`) và dẫn sang trang `/exams` để xem đầy đủ và lọc.
 */
function CatalogPreviewCarousel({ page }: { page: ProductPage }) {
  const t = useTranslations("storefront.catalog");
  const items = page.items.slice(0, CATALOG_PREVIEW_SIZE);
  const access = useExamAccess(items.map((item) => item.code));
  const scrollerRef = useRef<HTMLDivElement | null>(null);
  const [hasOverflow, setHasOverflow] = useState(false);
  const drag = useCatalogDrag(hasOverflow, (el, left) => {
    if (left > el.scrollWidth - el.clientWidth + WRAP_DRAG_PX) {
      el.scrollTo({ left: 0, behavior: scrollBehavior() });
    }
  });

  useEffect(() => {
    const el = scrollerRef.current;
    if (!el) return;
    const onResize = () => {
      setHasOverflow(el.scrollWidth - el.clientWidth > 4);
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
  }, [items.length]);

  function scrollByStep(direction: -1 | 1) {
    const el = scrollerRef.current;
    if (!el) return;
    const maxScroll = Math.max(0, el.scrollWidth - el.clientWidth);
    if (direction === 1 && el.scrollLeft >= maxScroll - 4) {
      el.scrollTo({ left: 0, behavior: scrollBehavior() });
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

  const navClass = cn(styles.arrow, focusRing);

  return (
    <div className="motion-safe:animate-content-in">
      <div className={styles.resultsHead}>
        <p role="status">
          {t("showing", { from: 1, to: items.length, total: page.totalItems })}
        </p>
        {hasOverflow && (
          <div className={styles.controls}>
            <span className={styles.swipeHint}>{t("carouselHint")}</span>
            <button
              type="button"
              aria-label={t("scrollPrev")}
              onClick={() => scrollByStep(-1)}
              className={navClass}
            >
              <ChevronLeft aria-hidden className="size-4.5" />
            </button>
            <button
              type="button"
              aria-label={t("scrollNext")}
              onClick={() => scrollByStep(1)}
              className={navClass}
            >
              <ChevronRight aria-hidden className="size-4.5" />
            </button>
          </div>
        )}
      </div>

      <div
        ref={scrollerRef}
        role="region"
        aria-label={t("carouselLabel")}
        tabIndex={0}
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
      </div>
    </div>
  );
}

/**
 * Khối xem trước "Chọn bài thi" trên trang giới thiệu (`/`): hiện tối đa `CATALOG_PREVIEW_SIZE` bài thi trong dải
 * cuộn ngang kèm nút phụ "Xem tất cả bài thi" dẫn sang trang danh mục riêng `/exams`.
 */
export function CatalogSection({ products }: { products: Loaded<ProductPage> }) {
  const t = useTranslations("storefront.catalog");
  const common = useTranslations("common");
  const router = useRouter();
  const [, startTransition] = useTransition();

  const emptyCatalog = products.status === "ok" && products.data.totalItems === 0;

  return (
    <section id={CATALOG_ANCHOR_ID} aria-labelledby="catalog-title" className={styles.section}>
      <div className={styles.header}>
        <h2 id="catalog-title" className={styles.heading}>
          {t("title")}
        </h2>
        {!emptyCatalog && (
          <Button asChild variant="secondary" className={styles.viewAll}>
            <Link href={CATALOG_PATH}>
              {t("viewAll")}
              <ArrowRight aria-hidden />
            </Link>
          </Button>
        )}
      </div>

      {products.status === "error" ? (
        <div
          role="alert"
          className="mt-4 flex flex-wrap items-center gap-3 rounded-xl border border-danger/30 bg-danger-bg px-4 py-3.5 text-danger"
        >
          <TriangleAlert aria-hidden className="size-5 shrink-0" />
          <span className="min-w-0 flex-1 basis-52">{t("previewErrorMessage")}</span>
          <Button
            variant="secondary"
            className="h-11 text-danger"
            onClick={() => startTransition(() => router.refresh())}
          >
            {common("retry")}
          </Button>
        </div>
      ) : emptyCatalog ? (
        <EmptyState headingLevel={3} icon={<FileText />} title={t("emptyTitle")} />
      ) : (
        <CatalogPreviewCarousel page={products.data} />
      )}
    </section>
  );
}
