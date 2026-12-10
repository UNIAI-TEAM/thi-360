"use client";

import { Breadcrumb, LocaleSwitcher, ThemeToggle } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import { useListBackHref } from "@/lib/list-return";
import { NAVIGATION, resolveBreadcrumb } from "@/lib/navigation";
import { usePermissions } from "@/features/session/session-provider";
import { useBreadcrumbLeaf } from "./breadcrumb-leaf";
import { NavDrawer } from "./nav-drawer";
import { BrandMark } from "./sidebar";
import styles from "./shell.module.css";
import { UserMenu } from "./user-menu";

/**
 * Thanh trên cao 56px: nút mở menu (tới 800px) và breadcrumb bên trái, nút sáng/tối, ngôn ngữ và menu avatar luôn ở
 * bên phải, kể cả khi trang không có breadcrumb (DESIGN 5.8). Dưới `sm` breadcrumb chỉ còn trang hiện tại và menu
 * avatar chỉ còn avatar, để cả thanh vừa một hàng ở 360px.
 */
export function Topbar({ rightSlot }: { rightSlot?: ReactNode } = {}) {
  const t = useTranslations();
  const pathname = usePathname();
  const { permissions, entries } = usePermissions();
  const trail = resolveBreadcrumb(NAVIGATION, pathname, entries ? { permissions, entries } : undefined);
  const rememberedListHref = useListBackHref(trail?.item.href);
  const leaf = useBreadcrumbLeaf();
  const leafLabel = trail && pathname !== trail.item.href ? leaf : null;
  const items = trail
    ? [
        { label: t(`nav.groups.${trail.group.id}`) },
        leafLabel
          ? { label: t(`nav.items.${trail.item.id}.label`), href: rememberedListHref || trail.item.href }
          : { label: t(`nav.items.${trail.item.id}.label`) },
        ...(leafLabel ? [{ label: leafLabel }] : []),
      ]
    : leaf
      ? [{ label: leaf }]
      : [];

  return (
    <header className={styles.bar}>
      <div className={styles.brandCell}>
        <BrandMark className={styles.brandClip} />
      </div>
      {/* `flex-1 min-w-0`: nhóm trái chiếm phần còn lại và co được, breadcrumb cắt chữ thay vì đẩy nhóm phải ra ngoài. */}
      <div className={styles.crumbs + " flex min-w-0 flex-1 items-center gap-2 sm:gap-3"}>
        <NavDrawer />
        <Breadcrumb
          aria-label={t("shell.breadcrumbLabel")}
          items={items}
          linkComponent={Link}
          collapseOnNarrow
        />
      </div>
      <div className="flex shrink-0 items-center gap-2 sm:gap-3">
        {rightSlot}
        <div className="flex items-center gap-2">
          <ThemeToggle />
          <LocaleSwitcher />
        </div>
        <UserMenu />
      </div>
    </header>
  );
}
