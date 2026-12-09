"use client";

import { Skeleton } from "@thi360/ui";
import { useTranslations } from "next-intl";

/**
 * Khung chờ vùng nội dung bên trong `#main` của `AppShell` khi chuyển giữa các mục menu quản trị.
 * Không phủ thanh bên và thanh trên.
 */
export function ShellContentSkeleton() {
  const common = useTranslations("common");
  return (
    <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-4">
      <Skeleton className="h-10 w-64 max-w-full" />
      <Skeleton className="h-20 w-full" />
      <Skeleton className="h-80 w-full" />
    </div>
  );
}

/** Khung chờ phần nội dung tab bên trong `RbacLayoutView` (giữ nguyên tiêu đề và thanh tab Phân quyền). */
export function RbacTabSkeleton() {
  const common = useTranslations("common");
  return (
    <div role="status" aria-busy="true" aria-label={common("loading")}>
      <Skeleton className="h-72 w-full" />
    </div>
  );
}
