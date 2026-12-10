"use client";

import { useQuery } from "@tanstack/react-query";
import { Skeleton } from "@thi360/ui";
import { useTranslations } from "next-intl";
import type { ReactNode } from "react";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { StudentWorkspaceMain } from "@/components/student-workspace";
import { loadSession, SESSION_QUERY_KEY, type SessionLoader } from "@/features/session/api";

/**
 * Khung chờ vùng nội dung khi chuyển giữa các trang trong nhóm `(student)`.
 * Nằm bên trong `StudentWorkspaceMain`, không phủ `StudentHeader`.
 */
export function StudentWorkspaceSkeleton() {
  const common = useTranslations("common");
  return (
    <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-6">
      <div className="flex flex-col gap-1.5">
        <Skeleton className="h-9.5 w-64 max-w-full" />
        <Skeleton className="h-5.25 w-80 max-w-full" />
      </div>
      <Skeleton className="h-56 w-full rounded-xl" />
    </div>
  );
}

/**
 * Khung không gian học viên đặt ở `app/(student)/layout.tsx`: dựng `StudentHeader` và `StudentWorkspaceMain`
 * đúng một lần cho mọi trang con, đọc phiên bằng `SESSION_QUERY_KEY` dùng chung với từng màn để không gọi trùng
 * và không nháy header khi chuyển trang.
 */
export function StudentWorkspaceShell({
  children,
  loadCurrentSession = loadSession,
}: {
  children: ReactNode;
  loadCurrentSession?: SessionLoader;
}) {
  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 60_000,
  });

  const account: HeaderAccount = sessionQuery.data
    ? { kind: "user", session: sessionQuery.data }
    : sessionQuery.isLoading && !sessionQuery.isPaused
      ? { kind: "loading" }
      : { kind: "none" };

  return (
    <div className="student-workspace min-h-screen bg-page text-text">
      <StudentHeader account={account} skipTo="#student-work" />
      <StudentWorkspaceMain>{children}</StudentWorkspaceMain>
    </div>
  );
}
