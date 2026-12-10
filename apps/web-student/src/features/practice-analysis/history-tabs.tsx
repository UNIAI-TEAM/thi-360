"use client";

import { NavTab, NavTabs } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";

export function HistoryNavTabs({ active }: { active: "history" | "analysis" }) {
  const t = useTranslations("analysis.tabs");

  return (
    <NavTabs aria-label={t("label")} className="border-b border-border pb-1">
      <NavTab asChild current={active === "history"}>
        <Link href="/history">{t("history")}</Link>
      </NavTab>
      <NavTab asChild current={active === "analysis"}>
        <Link href="/history/analysis">{t("analysis")}</Link>
      </NavTab>
    </NavTabs>
  );
}
