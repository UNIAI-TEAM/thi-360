"use client";

import { Button, Card, EmptyState, NavTab, NavTabs, PageHeader, Skeleton } from "@thi360/ui";
import { TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { createContext, use, useMemo, type ReactNode } from "react";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import {
  getAllowedGradingTabs,
  gradingTabFromPathname,
  gradingTabHref,
  isPlatformAdminSession,
} from "../grading-tabs";

const GradingLayoutContext = createContext<boolean>(false);

export function useIsInsideGradingLayout(): boolean {
  return use(GradingLayoutContext);
}

export function GradingLayoutView({ children }: { children: ReactNode }) {
  const t = useTranslations("grading");
  const commonT = useTranslations("common");
  const sessionState = useSession();
  const { permissions } = usePermissions();
  const pathname = usePathname();

  const platformAdmin = isPlatformAdminSession(sessionState);
  const allowedTabs = useMemo(
    () => getAllowedGradingTabs(permissions, platformAdmin),
    [permissions, platformAdmin],
  );
  const activeTab = gradingTabFromPathname(pathname);

  if (sessionState.status === "loading") {
    return (
      <div role="status" aria-label={commonT("loading")} className="flex flex-col gap-4">
        <Skeleton className="h-8 w-56" />
        <Skeleton className="h-10 w-80" />
        <Skeleton className="h-72" />
      </div>
    );
  }

  if (sessionState.status === "error") {
    return (
      <Card padding="md">
        <EmptyState
          icon={<TriangleAlert />}
          title={t("list.errorTitle")}
          description={t("errors.GENERIC")}
          action={
            <Button variant="secondary" onClick={sessionState.retry}>
              {t("list.retry")}
            </Button>
          }
        />
      </Card>
    );
  }

  if (allowedTabs.length === 0) {
    return <ForbiddenView />;
  }

  // Detail routes (/grading/[itemId]) render their own DetailHeader without top-level tabs.
  if (activeTab === null) {
    return <GradingLayoutContext value={false}>{children}</GradingLayoutContext>;
  }

  const tabAllowed = allowedTabs.includes(activeTab);

  return (
    <GradingLayoutContext value={true}>
      <div className="flex flex-col gap-5">
        <PageHeader title={t("list.title")} description={t(`tabsDescription.${activeTab}`)} />

        <NavTabs aria-label={t("tabs.ariaLabel")}>
          {allowedTabs.map((tabKey) => (
            <NavTab key={tabKey} asChild current={tabKey === activeTab}>
              <Link href={gradingTabHref(tabKey)}>{t(`tabs.${tabKey}`)}</Link>
            </NavTab>
          ))}
        </NavTabs>

        {tabAllowed ? (
          <div key={pathname} className="animate-route-in motion-reduce:animate-none">
            {children}
          </div>
        ) : (
          <ForbiddenView />
        )}
      </div>
    </GradingLayoutContext>
  );
}
