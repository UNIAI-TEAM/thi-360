"use client";

import { useTranslations } from "next-intl";
import type { ReactNode } from "react";
import "./student-workspace.css";

export function StudentWorkspaceMain({ children }: { children: ReactNode }) {
  const t = useTranslations("workspace");
  return (
    <main id="student-work" tabIndex={-1} className="workspace-page mx-auto flex w-[90%] flex-col gap-5 py-5 outline-hidden sm:gap-6 sm:py-7">
      <p className="text-caption font-medium text-text-muted">{t("context")}</p>
      {children}
    </main>
  );
}
