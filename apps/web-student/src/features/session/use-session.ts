"use client";

import { useQuery, type UseQueryResult } from "@tanstack/react-query";
import { useSyncExternalStore } from "react";
import { loadSession, SESSION_QUERY_KEY, type SessionLoader, type StudentSession } from "./api";

const emptySubscribe = () => () => {};
const getClientSnapshot = () => true;
const getServerSnapshot = () => false;

/**
 * Phiên cho các màn nằm trong `<Suspense>` dưới `StudentWorkspaceShell`: giữ trạng thái đang tải trong lượt
 * hydrate đầu tiên (khớp HTML từ SSR) kể cả khi `StudentWorkspaceShell` ở ngoài `<Suspense>` đã nạp xong
 * `SESSION_QUERY_KEY` trước khi ranh giới `<Suspense>` kịp hydrate (tránh React #418). Khi điều hướng phía
 * trình duyệt sau hydrate, `useSyncExternalStore` trả `true` ngay nên không nháy khung chờ.
 */
export function useStudentSession(
  loadCurrentSession: SessionLoader = loadSession,
): UseQueryResult<StudentSession, Error> {
  const hydrated = useSyncExternalStore(emptySubscribe, getClientSnapshot, getServerSnapshot);
  const query = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 60_000,
  });
  if (!hydrated) {
    return {
      ...query,
      data: undefined,
      error: null,
      isError: false,
      isLoading: true,
      isLoadingError: false,
      isPending: true,
      isPlaceholderData: false,
      isRefetchError: false,
      isSuccess: false,
      status: "pending",
    } as UseQueryResult<StudentSession, Error>;
  }
  return query;
}
