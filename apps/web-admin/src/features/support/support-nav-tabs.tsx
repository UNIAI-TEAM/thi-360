"use client";

import { NavTab, NavTabs } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";

export type SupportTab = "tickets" | "incidents";

export function SupportNavTabs({ active }: { active: SupportTab }) {
  const t = useTranslations("desk");

  return (
    <NavTabs aria-label={t("supportTabsLabel")}>
      <NavTab asChild current={active === "tickets"}>
        <Link href="/support">{t("tabTickets")}</Link>
      </NavTab>
      <NavTab asChild current={active === "incidents"}>
        <Link href="/support/incidents">{t("tabIncidents")}</Link>
      </NavTab>
    </NavTabs>
  );
}
