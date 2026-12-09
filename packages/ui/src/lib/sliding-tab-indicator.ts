"use client";

import { useEffect, useLayoutEffect, type RefObject } from "react";

const useIsomorphicLayoutEffect = typeof window !== "undefined" ? useLayoutEffect : useEffect;

export type TabIndicatorMode = "underline" | "pill" | "vertical";

/**
 * Đo vị trí mục đang chọn trong `list` và cập nhật MỘT phần tử chỉ báo duy nhất bằng `transform`
 * (`translate3d` / `scaleX`). Lần dựng đầu đặt tức thời (`data-animated="false"`), chỉ chạy lò xo `snappy`
 * khi người dùng đổi sang mục khác; tự cập nhật không nảy khi đổi kích thước, đổi ngôn ngữ hoặc nạp font.
 *
 * - `"underline"`: gạch chân ngang 2px thụt 12px hai đầu (`Tabs variant="content"`, `NavTabs`).
 * - `"pill"`: nền nổi ôm trọn mục đang chọn (`Tabs variant="segmented"`, `StatusFilterTabs`).
 * - `"vertical"`: vạch dọc 2px ở mép trái, thụt 8px trên/dưới (mục đang mở ở thanh bên).
 *
 * Khi phần tử chưa có kích thước thật (SSR, container ẩn, jsdom chưa giả lập layout), không bật
 * `data-indicator-ready` để dấu hiệu dự phòng (`::after` / `::before`) vẫn hiển thị.
 */
export function useSlidingTabIndicator(
  listRef: RefObject<HTMLElement | null>,
  indicatorRef: RefObject<HTMLElement | null>,
  activeSelector: string,
  attribute: string,
  mode: TabIndicatorMode,
) {
  useIsomorphicLayoutEffect(() => {
    const list = listRef.current;
    const indicator = indicatorRef.current;
    if (!list || !indicator) return;

    let hasMeasured = false;
    let lastActive: HTMLElement | null = null;
    let lastTransform = "";
    let lastWidth = "";
    let lastHeight = "";
    let resizeObserver: ResizeObserver | null = null;
    let observedActive: HTMLElement | null = null;
    let cancelled = false;

    const syncObservedActive = (active: HTMLElement | null) => {
      if (!resizeObserver || observedActive === active) return;
      if (observedActive) resizeObserver.unobserve(observedActive);
      observedActive = active;
      if (active) resizeObserver.observe(active);
    };

    const measure = (allowAnimate: boolean) => {
      if (cancelled) return;
      const active = list.querySelector<HTMLElement>(activeSelector);

      if (!active) {
        syncObservedActive(null);
        delete list.dataset.indicatorReady;
        indicator.dataset.animated = "false";
        indicator.style.opacity = "0";
        lastActive = null;
        lastTransform = "";
        lastWidth = "";
        lastHeight = "";
        return;
      }

      const listRect = list.getBoundingClientRect();
      const tabRect = active.getBoundingClientRect();
      if (listRect.width <= 0 || listRect.height <= 0 || tabRect.width <= 0 || tabRect.height <= 0) {
        syncObservedActive(active);
        delete list.dataset.indicatorReady;
        indicator.dataset.animated = "false";
        indicator.style.opacity = "0";
        lastTransform = "";
        lastWidth = "";
        lastHeight = "";
        return;
      }

      // Khử hệ số co giãn từ phần tử cha (vd. Dialog mở với `scale: 0.96 -> 1`): `getBoundingClientRect()` trả
      // tọa độ sau transform, còn `offsetWidth`/`offsetHeight` là kích thước bố cục gốc. Nếu không chia lại,
      // chỉ báo bị đặt ngắn/lệch 4% và đứng yên sau khi dialog ổn định vì ResizeObserver không bắn khi scale đổi.
      const scaleX = list.offsetWidth > 0 ? listRect.width / list.offsetWidth : 1;
      const scaleY = list.offsetHeight > 0 ? listRect.height / list.offsetHeight : 1;
      const left = (tabRect.left - listRect.left) / scaleX + list.scrollLeft - list.clientLeft;
      const top = (tabRect.top - listRect.top) / scaleY + list.scrollTop - list.clientTop;
      const width = tabRect.width / scaleX;
      const height = tabRect.height / scaleY;

      let nextWidth: string;
      let nextHeight: string;
      let nextTransform: string;

      if (mode === "pill") {
        nextWidth = `${width}px`;
        nextHeight = `${height}px`;
        nextTransform = `translate3d(${left}px, ${top}px, 0px)`;
      } else if (mode === "vertical") {
        // Khớp `before:inset-y-2 before:left-0 before:border-l-2` (thụt 8px trên/dưới, dày 2px ở mép trái).
        const insetY = Math.min(8, height / 4);
        const barHeight = Math.max(0, height - insetY * 2);
        const x = left;
        const y = top + insetY;
        nextWidth = "2px";
        nextHeight = `${barHeight}px`;
        nextTransform = `translate3d(${x}px, ${y}px, 0px)`;
      } else {
        // Khớp `after:inset-x-3 after:bottom-1` (thụt 12px hai đầu, cách đáy 4px, viền dày 2px).
        const insetX = Math.min(12, width / 4);
        const lineWidth = Math.max(0, width - insetX * 2);
        const x = left + insetX;
        const y = top + height - 6;
        nextWidth = "1px";
        nextHeight = "2px";
        nextTransform = `translate3d(${x}px, ${y}px, 0px) scaleX(${lineWidth})`;
      }

      // Bỏ qua các lần đo lặp (ví dụ callback khởi tạo của ResizeObserver) khi hình học không đổi,
      // tránh xóa `data-animated="true"` làm đứt chuyển động trượt đang chạy.
      if (
        hasMeasured &&
        lastActive === active &&
        nextTransform === lastTransform &&
        nextWidth === lastWidth &&
        nextHeight === lastHeight
      ) {
        syncObservedActive(active);
        return;
      }

      const shouldAnimate = allowAnimate && hasMeasured && lastActive !== null && lastActive !== active;
      indicator.dataset.animated = shouldAnimate ? "true" : "false";
      indicator.style.width = nextWidth;
      indicator.style.height = nextHeight;
      indicator.style.transform = nextTransform;
      indicator.style.opacity = "1";
      list.dataset.indicatorReady = "true";

      hasMeasured = true;
      lastActive = active;
      lastTransform = nextTransform;
      lastWidth = nextWidth;
      lastHeight = nextHeight;
      // Gắn ResizeObserver sau khi đã lưu mốc đo mới để callback khởi tạo đồng bộ không ghi đè `data-animated`.
      syncObservedActive(active);
    };

    measure(false);

    if (typeof ResizeObserver !== "undefined") {
      resizeObserver = new ResizeObserver(() => measure(false));
      resizeObserver.observe(list);
      syncObservedActive(list.querySelector<HTMLElement>(activeSelector));
    }

    let mutationObserver: MutationObserver | null = null;
    if (typeof MutationObserver !== "undefined") {
      mutationObserver = new MutationObserver((records) => {
        // Chỉ chạy chuyển động trượt khi thuộc tính trạng thái đổi hoặc danh sách con đổi sang mục khác;
        // đổi chữ/ngôn ngữ (`characterData`) cập nhật ngay không nảy.
        const stateChanged = records.some(
          (record) => record.type === "attributes" && record.attributeName === attribute,
        );
        measure(stateChanged);
      });
      mutationObserver.observe(list, {
        attributes: true,
        attributeFilter: [attribute],
        childList: true,
        subtree: true,
        characterData: true,
      });
    }

    const onWindowResize = () => measure(false);
    window.addEventListener("resize", onWindowResize);

    if (typeof document !== "undefined" && "fonts" in document && document.fonts?.ready) {
      void document.fonts.ready.then(() => {
        if (!cancelled) measure(false);
      });
    }

    return () => {
      cancelled = true;
      resizeObserver?.disconnect();
      mutationObserver?.disconnect();
      window.removeEventListener("resize", onWindowResize);
      delete list.dataset.indicatorReady;
    };
  }, [listRef, indicatorRef, activeSelector, attribute, mode]);
}
