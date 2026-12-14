"use client";

import { NavTab, NavTabs } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";

export function BulkImportNavTabs({ active }: { active: "upload" | "history" }) {
  const t = useTranslations("bulkImport");

  return (
    <NavTabs aria-label={t("tabs.ariaLabel")}>
      <NavTab asChild current={active === "upload"}>
        <Link href="/users/bulk-import">{t("tabs.upload")}</Link>
      </NavTab>
      <NavTab asChild current={active === "history"}>
        <Link href="/users/bulk-import/history">{t("tabs.history")}</Link>
      </NavTab>
    </NavTabs>
  );
}
