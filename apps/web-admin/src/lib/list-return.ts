"use client";

import { usePathname, useSearchParams } from "next/navigation";
import { useEffect, useRef, useState, useSyncExternalStore } from "react";

const STORAGE_PREFIX = "thi360:list-return:";

export interface RememberedListState {
  href: string;
  scrollTop?: number;
}

const listeners = new Set<() => void>();

function emitChange(): void {
  for (const listener of listeners) {
    listener();
  }
}

function subscribe(callback: () => void): () => void {
  listeners.add(callback);
  if (typeof window === "undefined") {
    return () => {
      listeners.delete(callback);
    };
  }
  const onStorage = (event: StorageEvent) => {
    if (!event.key || event.key.startsWith(STORAGE_PREFIX)) {
      callback();
    }
  };
  window.addEventListener("storage", onStorage);
  return () => {
    listeners.delete(callback);
    window.removeEventListener("storage", onStorage);
  };
}

/** Chuẩn hóa đường dẫn gốc của màn danh sách (bỏ query, hash và dấu `/` cuối). */
export function normalizeListPath(listPath: string): string {
  const trimmed = listPath.trim();
  if (!trimmed) return "";
  const pathOnly = trimmed.split(/[?#]/, 1)[0] ?? trimmed;
  if (pathOnly.length > 1 && pathOnly.endsWith("/")) {
    return pathOnly.slice(0, -1);
  }
  return pathOnly || "/";
}

function storageKey(listPath: string): string {
  return `${STORAGE_PREFIX}${normalizeListPath(listPath)}`;
}

/** Chỉ chấp nhận href thuộc đúng `listPath` (chặn lưu/đọc URL sai tuyến hoặc ngoài origin). */
function isValidHrefForListPath(normalizedListPath: string, href: string): boolean {
  if (!normalizedListPath || !href || href.startsWith("//")) return false;
  if (href === normalizedListPath) return true;
  if (!href.startsWith(normalizedListPath)) return false;
  const boundary = href[normalizedListPath.length];
  return boundary === "?" || boundary === "#";
}

function safeReadStorage(key: string): string | null {
  if (typeof window === "undefined") return null;
  try {
    return window.sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function safeWriteStorage(key: string, value: string): void {
  if (typeof window === "undefined") return;
  try {
    window.sessionStorage.setItem(key, value);
  } catch {
    // Bỏ qua khi trình duyệt chặn sessionStorage hoặc đầy bộ nhớ.
  }
}

function safeRemoveStorage(key: string): void {
  if (typeof window === "undefined") return;
  try {
    window.sessionStorage.removeItem(key);
  } catch {
    // Bỏ qua khi trình duyệt chặn sessionStorage.
  }
}

/** Đọc trạng thái danh sách đã ghi nhớ (URL và vị trí cuộn nếu có) cho `listPath`. */
export function readRememberedListState(listPath: string): RememberedListState | null {
  const normalized = normalizeListPath(listPath);
  if (!normalized) return null;
  const raw = safeReadStorage(storageKey(normalized));
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (typeof parsed !== "object" || parsed === null || !("href" in parsed)) return null;
    const href = (parsed as { href?: unknown }).href;
    if (typeof href !== "string" || !isValidHrefForListPath(normalized, href)) return null;
    const rawScrollTop = (parsed as { scrollTop?: unknown }).scrollTop;
    const scrollTop =
      typeof rawScrollTop === "number" && Number.isFinite(rawScrollTop) && rawScrollTop >= 0
        ? rawScrollTop
        : undefined;
    return scrollTop !== undefined ? { href, scrollTop } : { href };
  } catch {
    return null;
  }
}

/** Đọc URL danh sách đã ghi nhớ cho `listPath`, hoặc `null` nếu chưa có / không hợp lệ. */
export function readRememberedListHref(listPath: string): string | null {
  return readRememberedListState(listPath)?.href ?? null;
}

/** Ghi nhớ URL (và tùy chọn vị trí cuộn) của màn danh sách vào `sessionStorage`. */
export function rememberListUrl(listPath: string, href: string, scrollTop?: number): void {
  const normalized = normalizeListPath(listPath);
  if (!isValidHrefForListPath(normalized, href)) return;
  const existing = readRememberedListState(normalized);
  const nextScrollTop =
    scrollTop !== undefined
      ? Number.isFinite(scrollTop) && scrollTop >= 0
        ? Math.round(scrollTop)
        : undefined
      : existing?.href === href
        ? existing.scrollTop
        : undefined;
  const payload: RememberedListState =
    nextScrollTop !== undefined && nextScrollTop > 0
      ? { href, scrollTop: nextScrollTop }
      : { href };
  safeWriteStorage(storageKey(normalized), JSON.stringify(payload));
  emitChange();
}

/** Xóa URL đã ghi nhớ của màn danh sách (dùng khi bấm mục menu bên trái để mở sạch). */
export function clearRememberedListUrl(listPath: string): void {
  const normalized = normalizeListPath(listPath);
  if (!normalized) return;
  safeRemoveStorage(storageKey(normalized));
  emitChange();
}

function getScrollContainer(): HTMLElement | null {
  if (typeof document === "undefined") return null;
  return document.getElementById("main");
}

function readCurrentScrollTop(): number {
  if (typeof window === "undefined") return 0;
  const main = getScrollContainer();
  if (main) return main.scrollTop;
  return window.scrollY || 0;
}

function writeCurrentScrollTop(top: number): void {
  if (typeof window === "undefined") return;
  const main = getScrollContainer();
  if (main) {
    main.scrollTop = top;
    return;
  }
  window.scrollTo({ top, behavior: "auto" });
}

export interface RememberListUrlOptions {
  /**
   * Đã có dữ liệu để khôi phục vị trí cuộn (mặc định `true`).
   * Truyền `Boolean(query.data)` nếu muốn đợi danh sách nạp xong rồi mới cuộn lại vị trí cũ.
   */
  ready?: boolean;
  /** Tắt khôi phục vị trí cuộn nếu màn tự quản lý cuộn. Mặc định `true`. */
  restoreScroll?: boolean;
}

/**
 * Đặt trong màn danh sách để ghi nhớ `pathname + search` hiện tại (cùng vị trí cuộn của `#main`)
 * vào `sessionStorage` theo `listPath`. Khi quay lại cùng URL, tự khôi phục vị trí cuộn một lần sau khi dữ liệu có.
 */
export function useRememberListUrl(listPath: string, options?: RememberListUrlOptions): void {
  const pathname = usePathname() || (typeof window !== "undefined" ? window.location.pathname : "/");
  const searchParams = useSearchParams();
  const normalized = normalizeListPath(listPath);
  const search = searchParams?.toString() ?? (typeof window !== "undefined" ? window.location.search.replace(/^\?/, "") : "");
  const currentHref = search ? `${pathname}?${search}` : pathname;
  const ready = options?.ready ?? true;
  const restoreScroll = options?.restoreScroll ?? true;

  const scrollTopRef = useRef(0);
  const [initialScrollTop] = useState<number | null>(() => {
    if (typeof window === "undefined" || !restoreScroll || normalizeListPath(pathname) !== normalized) {
      return null;
    }
    const remembered = readRememberedListState(normalized);
    const liveSearch =
      normalizeListPath(window.location.pathname) === normalized
        ? window.location.search.replace(/^\?/, "")
        : "";
    const liveHref = liveSearch ? `${normalized}?${liveSearch}` : normalized;
    if (
      remembered &&
      (remembered.href === currentHref || remembered.href === liveHref) &&
      remembered.scrollTop &&
      remembered.scrollTop > 0 &&
      !window.location.hash
    ) {
      return remembered.scrollTop;
    }
    return null;
  });
  const pendingScrollRef = useRef<number | null>(initialScrollTop);

  useEffect(() => {
    if (!normalized || normalizeListPath(pathname) !== normalized) return;
    const href = search ? `${normalized}?${search}` : normalized;
    rememberListUrl(normalized, href);
  }, [normalized, pathname, search]);

  useEffect(() => {
    if (!normalized) return;
    const main = getScrollContainer();
    const target: EventTarget = main ?? window;
    const onScroll = () => {
      scrollTopRef.current = readCurrentScrollTop();
    };
    scrollTopRef.current = readCurrentScrollTop();
    target.addEventListener("scroll", onScroll, { passive: true });
    return () => {
      target.removeEventListener("scroll", onScroll);
      if (scrollTopRef.current > 0) {
        const current = readRememberedListHref(normalized);
        if (current) {
          rememberListUrl(normalized, current, scrollTopRef.current);
        }
      }
    };
  }, [normalized]);

  useEffect(() => {
    if (!restoreScroll || !ready || pendingScrollRef.current === null) return;
    const targetTop = pendingScrollRef.current;
    pendingScrollRef.current = null;
    if (typeof window === "undefined" || window.location.hash) return;
    const frame = window.requestAnimationFrame(() => {
      writeCurrentScrollTop(targetTop);
    });
    return () => window.cancelAnimationFrame(frame);
  }, [ready, restoreScroll]);
}

/**
 * Lối quay lại màn danh sách: trả về URL có bộ lọc đã ghi nhớ nếu có, ngược lại trả `listPath`.
 * Dùng cho `DetailHeader back`, liên kết quay lại ở trạng thái lỗi/404 và mục danh sách trên Breadcrumb.
 */
export function useListBackHref(listPath: string | null | undefined): string {
  const normalized = listPath ? normalizeListPath(listPath) : "";
  return useSyncExternalStore(
    subscribe,
    () => (normalized ? (readRememberedListHref(normalized) ?? normalized) : ""),
    () => normalized,
  );
}
