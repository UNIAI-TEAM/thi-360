"use client";

import { Button, Card, cn, EmptyState, focusRing, PageHeader, Skeleton } from "@thi360/ui";
import { TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { canAccessGrading } from "@/features/grading/grading-tabs";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { OperationsDashboard } from "./operations-dashboard";
import { NAVIGATION, shortcutItems } from "@/lib/navigation";

/**
 * Trang chủ quản trị: báo cáo theo quyền vận hành; vai trò khác giữ các lối tắt được phép.
 * Bốn trạng thái: đang tải, lỗi, rỗng (không có lối tắt nào: chỉ lời chào), có dữ liệu.
 */
export function DashboardView() {
  const t = useTranslations();
  const state = useSession();
  const { permissions, entries } = usePermissions();

  if (state.status === "loading") {
    return (
      <div role="status" aria-label={t("common.loading")} className="flex flex-col gap-3">
        <Skeleton className="h-7.5 w-64" />
        <Skeleton className="h-5 w-96 max-w-full" />
        <div className="mt-2 grid grid-cols-[repeat(auto-fit,minmax(min(16.25rem,100%),1fr))] gap-3">
          <Skeleton className="h-24" />
          <Skeleton className="h-24" />
        </div>
      </div>
    );
  }

  if (state.status === "error") {
    return (
      <EmptyState
        icon={<TriangleAlert />}
        title={t("dashboard.errorTitle")}
        description={t("dashboard.errorDescription")}
        action={<Button onClick={state.retry}>{t("common.retry")}</Button>}
      />
    );
  }

  if (
    ["ATTEMPT.VIEW", "ORDER.VIEW", "AUDIT.VIEW"].some((code) => permissions.has(code)) ||
    canAccessGrading(permissions)
  ) {
    return <OperationsDashboard permissions={permissions}/>;
  }

  const shortcuts = shortcutItems(NAVIGATION, permissions, entries);
  const name = state.session.fullName.trim() || state.session.username;

  return (
    <>
      <PageHeader title={t("dashboard.greeting", { name })} description={t("dashboard.intro")} />
      {shortcuts.length > 0 && (
        <section aria-labelledby="dashboard-shortcuts" className="flex flex-col gap-2.5">
          <h2 id="dashboard-shortcuts" className="text-title font-semibold">
            {t("dashboard.shortcuts")}
          </h2>
          <ul className="grid grid-cols-[repeat(auto-fit,minmax(min(16.25rem,100%),1fr))] gap-3">
            {shortcuts.map((item) => {
              const Icon = item.icon;
              return (
                <li key={item.id}>
                  <Card padding="none">
                    <Link
                      href={item.href}
                      className={cn(
                        "flex gap-3.5 rounded-lg p-4.5 text-text transition-colors duration-150 hover:bg-subtle motion-reduce:transition-none",
                        focusRing,
                      )}
                    >
                      <span
                        aria-hidden
                        className="flex size-10 shrink-0 items-center justify-center rounded-md bg-primary-50 text-primary-700"
                      >
                        <Icon className="size-5" />
                      </span>
                      <span className="flex min-w-0 flex-col wrap-break-word">
                        <span className="font-semibold">{t(`nav.items.${item.id}.label`)}</span>
                        <span className="text-caption text-text-muted">
                          {t(`nav.items.${item.id}.description`)}
                        </span>
                      </span>
                    </Link>
                  </Card>
                </li>
              );
            })}
          </ul>
        </section>
      )}
    </>
  );
}
