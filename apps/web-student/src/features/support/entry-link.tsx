"use client";

import { buttonVariants, cn } from "@thi360/ui";
import { Headset } from "lucide-react";
import Link from "next/link";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { composeLink } from "./context";
import { sessionMarker, supportApi } from "./submission";

/** Learner menu target: the ticket list while intake is open, otherwise the public contact section. */
export function useSupportHref(learnerId: string | null) {
  const [open, setOpen] = useState<string | null>(null);
  useEffect(() => {
    if (!learnerId) return;
    let live = true;
    supportApi(sessionMarker()).getMySupportIntakeState().then(
      (state) => { if (live) setOpen(state.intakeAllowed ? learnerId : null); },
      () => { if (live) setOpen(null); },
    );
    return () => { live = false; };
  }, [learnerId]);
  return learnerId && open === learnerId ? "/account/support" : "/#support";
}
/** `link`: inline text link (table rows). `button`: secondary button for a page's action group. */
export function SupportEntry({ kind, id, from, appearance = "link" }: { kind: "ORDER" | "ATTEMPT"; id: string; from: string; appearance?: "link" | "button" }) {
  const t = useTranslations("supportFlow");
  const className = appearance === "button"
    ? cn(buttonVariants({ variant: "secondary" }), "pointer-coarse:min-h-11")
    : "inline-flex min-h-11 items-center text-label font-semibold text-primary-text underline";
  return <Link prefetch={false} className={className} href={composeLink(kind, id, from)}>
    {appearance === "button" && <Headset aria-hidden />}
    {id ? t(({ ORDER: "orderHelp", ATTEMPT: "attemptHelp" } as const)[kind]) : t("newTitle")}
  </Link>;
}
