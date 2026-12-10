"use client";

import { useEffect, useSyncExternalStore } from "react";

const LIST_RETURN_PREFIX = "thi360:list-return:";
const LIST_SCROLL_PREFIX = "thi360:list-scroll:";

const listeners = new Set<() => void>();

function notifyListeners(): void {
  for (const listener of listeners) {
    listener();
  }
}

export function normalizeListPath(listPath: string): string {
  const trimmed = listPath.trim();
  if (!trimmed.startsWith("/")) return "/";
  try {
    const parsed = new URL(trimmed, "https://local.invalid");
    const pathname = parsed.pathname.replace(/\/+$/, "");
    return pathname || "/";
  } catch {
    return "/";
  }
}

function returnStorageKey(listPath: string): string {
  return `${LIST_RETURN_PREFIX}${normalizeListPath(listPath)}`;
}

function scrollStorageKey(listPath: string): string {
  return `${LIST_SCROLL_PREFIX}${normalizeListPath(listPath)}`;
}

/**
 * Validates that a candidate URL is a same-origin relative URL belonging to `listPath`.
 * Prevents open redirects and cross-list bleed from corrupted `sessionStorage`.
 */
export function validateListReturnHref(listPath: string, candidate: string | null | undefined): string | null {
  if (!candidate || !candidate.startsWith("/") || candidate.startsWith("//") || /[\\\r\n]/.test(candidate)) {
    return null;
  }
  try {
    const parsed = new URL(candidate, "https://local.invalid");
    if (parsed.origin !== "https://local.invalid") return null;
    const expectedPath = normalizeListPath(listPath);
    if (normalizeListPath(parsed.pathname) !== expectedPath) return null;
    return `${expectedPath}${parsed.search}${parsed.hash}`;
  } catch {
    return null;
  }
}

export function writeListReturnUrl(listPath: string, href: string): void {
  if (typeof window === "undefined") return;
  const valid = validateListReturnHref(listPath, href);
  if (!valid) return;
  try {
    window.sessionStorage.setItem(returnStorageKey(listPath), valid);
    notifyListeners();
  } catch {
    // Ignore storage errors (private browsing, disabled storage, quota exceeded).
  }
}

export function readListReturnUrl(listPath: string): string {
  const fallback = normalizeListPath(listPath);
  if (typeof window === "undefined") return fallback;
  try {
    const raw = window.sessionStorage.getItem(returnStorageKey(listPath));
    return validateListReturnHref(listPath, raw) ?? fallback;
  } catch {
    return fallback;
  }
}

/** Records the current list URL (including active filters/search/page) for detail-screen return links. */
export function useRecordListReturn(listPath: string, href: string): void {
  useEffect(() => {
    writeListReturnUrl(listPath, href);
  }, [listPath, href]);
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  if (typeof window === "undefined") {
    return () => {
      listeners.delete(listener);
    };
  }
  const onStorage = (event: StorageEvent) => {
    if (!event.key || event.key.startsWith(LIST_RETURN_PREFIX)) {
      listener();
    }
  };
  window.addEventListener("storage", onStorage);
  return () => {
    listeners.delete(listener);
    window.removeEventListener("storage", onStorage);
  };
}

/**
 * Returns the last recorded URL for `listPath` (e.g. `/exams?kind=HSA&q=toan`),
 * falling back to `listPath` itself. Safe for SSR/hydration via `useSyncExternalStore`.
 */
export function useListReturnHref(listPath: string): string {
  const fallback = normalizeListPath(listPath);
  return useSyncExternalStore(
    subscribe,
    () => readListReturnUrl(fallback),
    () => fallback,
  );
}

interface SavedScrollPosition {
  href: string;
  y: number;
}

export function writeListScrollPosition(listPath: string, href: string, y: number): void {
  if (typeof window === "undefined") return;
  const validHref = validateListReturnHref(listPath, href);
  if (!validHref || !Number.isFinite(y) || y < 0) return;
  try {
    const payload: SavedScrollPosition = { href: validHref, y: Math.round(y) };
    window.sessionStorage.setItem(scrollStorageKey(listPath), JSON.stringify(payload));
  } catch {
    // Ignore storage errors.
  }
}

export function readListScrollPosition(listPath: string, href: string): number | null {
  if (typeof window === "undefined") return null;
  const validHref = validateListReturnHref(listPath, href);
  if (!validHref) return null;
  try {
    const raw = window.sessionStorage.getItem(scrollStorageKey(listPath));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<SavedScrollPosition>;
    if (
      parsed.href === validHref &&
      typeof parsed.y === "number" &&
      Number.isFinite(parsed.y) &&
      parsed.y >= 0
    ) {
      return parsed.y;
    }
  } catch {
    // Ignore storage or JSON parse errors.
  }
  return null;
}

export function clearListScrollPosition(listPath: string): void {
  if (typeof window === "undefined") return;
  try {
    window.sessionStorage.removeItem(scrollStorageKey(listPath));
  } catch {
    // Ignore storage errors.
  }
}

/**
 * Saves scroll position while viewing a list and restores it once when returning to the exact same filtered URL.
 */
export function useListScrollRestore(listPath: string, href: string, ready: boolean): void {
  useEffect(() => {
    if (typeof window === "undefined") return;
    let rafId: number | null = null;
    const onScroll = () => {
      if (rafId !== null) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = null;
        writeListScrollPosition(listPath, href, window.scrollY);
      });
    };
    window.addEventListener("scroll", onScroll, { passive: true });
    return () => {
      window.removeEventListener("scroll", onScroll);
      if (rafId !== null) {
        window.cancelAnimationFrame(rafId);
      }
    };
  }, [listPath, href]);

  useEffect(() => {
    if (!ready || typeof window === "undefined") return;
    const savedY = readListScrollPosition(listPath, href);
    if (savedY === null || savedY <= 0) return;
    const rafId = window.requestAnimationFrame(() => {
      try {
        window.scrollTo({ top: savedY, behavior: "instant" });
      } catch {
        // Ignore environments without full scrollTo support.
      }
      clearListScrollPosition(listPath);
    });
    return () => {
      window.cancelAnimationFrame(rafId);
    };
  }, [listPath, href, ready]);
}
