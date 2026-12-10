"use client";

import { usePathname, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { normalizeListPath, rememberListUrl, useRememberListUrl } from "./list-return";

export interface UseListUrlStateOptions<T> {
  /** Đường dẫn gốc của danh sách (mặc định lấy `usePathname()`). */
  listPath?: string;
  /** Đọc chuỗi query (không có `?` đầu) thành trạng thái bộ lọc. */
  parse: (search: string) => T;
  /**
   * Chuyển trạng thái bộ lọc thành chuỗi query (không có `?` đầu).
   * `baseSearch` là `window.location.search` hiện tại để giữ lại tham số ngoài phạm vi bộ lọc (vd. `tab`).
   */
  serialize: (state: T, baseSearch: string) => string;
  /** Hàm áp dụng thay đổi từng phần (vd. đặt lại `page = 1` khi đổi bộ lọc). */
  applyPatch?: (current: T, patch: Partial<T>) => T;
  /**
   * Tự ghi nhớ URL danh sách vào `sessionStorage` để màn chi tiết/breadcrumb quay về đúng bộ lọc.
   * Mặc định `true`. Đặt `false` cho bảng con bên trong trang chi tiết.
   */
  remember?: boolean;
  /** Đã có dữ liệu cho việc khôi phục vị trí cuộn (mặc định `true`). */
  ready?: boolean;
  /** Tắt khôi phục vị trí cuộn nếu không cần (mặc định `true`). */
  restoreScroll?: boolean;
}

export interface ListUrlStateResult<T> {
  state: T;
  /** Cập nhật một phần bộ lọc (áp `applyPatch` nếu có) và ghi lên URL bằng `history.replaceState`. */
  update: (patch: Partial<T>) => void;
  /** Thay toàn bộ trạng thái bộ lọc (dùng cho nút Xóa bộ lọc) và ghi lên URL bằng `history.replaceState`. */
  replace: (nextState: T) => void;
}

/**
 * Hook dùng chung cho mọi màn danh sách quản trị:
 * - State sống trong React (khởi tạo từ `useSearchParams()`), đồng bộ tức thì lên URL bằng `history.replaceState`
 *   (không `push`, không gọi RSC vòng lặp như `router.replace` — tránh lỗi VIS-1 của Next production).
 * - Theo dõi thay đổi từ bên ngoài (bấm menu bên trái mở sạch, nút Back/Forward của trình duyệt qua `popstate`),
 *   bỏ qua tiếng vọng từ chính lệnh ghi của mình.
 * - Tự ghi nhớ URL danh sách vào `sessionStorage` (khi `remember !== false`) để màn chi tiết và Breadcrumb quay lại đúng.
 */
export function useListUrlState<T>(options: UseListUrlStateOptions<T>): ListUrlStateResult<T> {
  const {
    listPath,
    parse,
    serialize,
    applyPatch,
    remember = true,
    ready = true,
    restoreScroll = true,
  } = options;

  const pathname = usePathname() || (typeof window !== "undefined" ? window.location.pathname : "/");
  const searchParams = useSearchParams();
  const urlSearch =
    searchParams?.toString() ??
    (typeof window !== "undefined" ? window.location.search.replace(/^\?/, "") : "");
  const effectiveListPath = normalizeListPath(listPath ?? pathname);

  const parseRef = useRef(parse);
  const serializeRef = useRef(serialize);
  const applyPatchRef = useRef(applyPatch);

  useEffect(() => {
    parseRef.current = parse;
    serializeRef.current = serialize;
    applyPatchRef.current = applyPatch;
  });

  const [state, setState] = useState<T>(() => parse(urlSearch));
  const stateRef = useRef<T>(state);
  const seenUrlSearchRef = useRef<string>(urlSearch);
  const pendingWritesRef = useRef<string[]>([]);

  useRememberListUrl(remember ? effectiveListPath : "", { ready, restoreScroll });

  useEffect(() => {
    if (seenUrlSearchRef.current === urlSearch) return;
    seenUrlSearchRef.current = urlSearch;
    const echoIndex = pendingWritesRef.current.lastIndexOf(urlSearch);
    if (echoIndex >= 0) {
      pendingWritesRef.current.splice(0, echoIndex + 1);
      return;
    }
    pendingWritesRef.current = [];
    const next = parseRef.current(urlSearch);
    stateRef.current = next;
    setState(next);
  }, [urlSearch]);

  useEffect(() => {
    if (typeof window === "undefined") return;
    const handlePopState = () => {
      const nextSearch = window.location.search.replace(/^\?/, "");
      pendingWritesRef.current = [];
      seenUrlSearchRef.current = nextSearch;
      const next = parseRef.current(nextSearch);
      stateRef.current = next;
      setState(next);
    };
    window.addEventListener("popstate", handlePopState);
    return () => window.removeEventListener("popstate", handlePopState);
  }, []);

  const commitState = useCallback(
    (next: T) => {
      stateRef.current = next;
      setState(next);
      const baseSearch = typeof window !== "undefined" ? window.location.search : "";
      const nextQuery = serializeRef.current(next, baseSearch);
      const nextHref = nextQuery ? `${pathname}?${nextQuery}` : pathname;
      if (typeof window !== "undefined") {
        const currentSearch = window.location.search.replace(/^\?/, "");
        if (nextQuery !== currentSearch || nextQuery !== seenUrlSearchRef.current) {
          pendingWritesRef.current.push(nextQuery);
          window.history.replaceState(window.history.state, "", nextHref);
        }
      }
      if (remember && effectiveListPath && normalizeListPath(pathname) === effectiveListPath) {
        rememberListUrl(effectiveListPath, nextHref);
      }
    },
    [effectiveListPath, pathname, remember],
  );

  const update = useCallback(
    (patch: Partial<T>) => {
      const next = applyPatchRef.current
        ? applyPatchRef.current(stateRef.current, patch)
        : { ...stateRef.current, ...patch };
      commitState(next);
    },
    [commitState],
  );

  const replace = useCallback(
    (nextState: T) => {
      commitState(nextState);
    },
    [commitState],
  );

  return useMemo(() => ({ state, update, replace }), [state, update, replace]);
}

export interface DebouncedSearchResult {
  /** Giá trị hiển thị trong ô tìm kiếm. */
  value: string;
  /** Gọi khi người dùng gõ: hoãn `delayMs` trước khi commit, xóa rỗng thì commit ngay. */
  onChange: (next: string) => void;
  /** Hủy hẹn giờ đang chờ và trả về chuỗi đã trim hiện tại (dùng khi bấm bộ lọc khác trước lúc hết debounce). */
  flush: () => string;
  /** Hủy hẹn giờ đang chờ mà không commit. */
  cancel: () => void;
  /** Đặt lại ô nhập theo giá trị mới (mặc định `""`) và hủy hẹn giờ đang chờ. */
  reset: () => void;
}

/**
 * Điều khiển ô tìm kiếm có hoãn (mặc định 300ms) đồng bộ với giá trị `committedValue` trên URL:
 * - Xóa trống (`""`) áp dụng ngay để phản hồi nhanh.
 * - Khi URL đổi từ bên ngoài (bấm menu bên trái, nút Back/Forward, Xóa bộ lọc), tự đồng bộ lại ô nhập.
 */
export function useDebouncedSearch(
  committedValue: string,
  onCommit: (trimmedValue: string) => void,
  delayMs = 300,
): DebouncedSearchResult {
  const [draft, setDraft] = useState<string | null>(null);
  const draftRef = useRef<string | null>(null);
  const committedRef = useRef<string>(committedValue);
  const onCommitRef = useRef(onCommit);
  const ownCommitRef = useRef<string | null>(null);
  const timerRef = useRef<number | null>(null);

  useEffect(() => {
    committedRef.current = committedValue;
    onCommitRef.current = onCommit;
  });

  const cancel = useCallback(() => {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current);
      timerRef.current = null;
    }
  }, []);

  useEffect(() => {
    if (ownCommitRef.current === committedValue) {
      ownCommitRef.current = null;
      return;
    }
    ownCommitRef.current = null;
    cancel();
    draftRef.current = null;
    setDraft(null);
  }, [cancel, committedValue]);

  useEffect(() => cancel, [cancel]);

  const onChange = useCallback(
    (next: string) => {
      cancel();
      draftRef.current = next;
      setDraft(next);
      const trimmed = next.trim();
      if (next === "") {
        draftRef.current = null;
        setDraft(null);
        if (committedRef.current !== "") {
          ownCommitRef.current = "";
          onCommitRef.current("");
        }
        return;
      }
      if (trimmed === committedRef.current) return;
      timerRef.current = window.setTimeout(() => {
        timerRef.current = null;
        ownCommitRef.current = trimmed;
        onCommitRef.current(trimmed);
      }, delayMs);
    },
    [cancel, delayMs],
  );

  const flush = useCallback(() => {
    cancel();
    const current = (draftRef.current ?? committedRef.current).trim();
    draftRef.current = null;
    setDraft(null);
    return current;
  }, [cancel]);

  const reset = useCallback(() => {
    cancel();
    ownCommitRef.current = null;
    draftRef.current = null;
    setDraft(null);
  }, [cancel]);

  return useMemo(
    () => ({
      value: draft ?? committedValue,
      onChange,
      flush,
      cancel,
      reset,
    }),
    [cancel, committedValue, draft, flush, onChange, reset],
  );
}
