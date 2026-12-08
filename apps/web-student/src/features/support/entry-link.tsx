"use client";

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
export function SupportEntry({ kind, id, from }: { kind: "ORDER" | "ATTEMPT" | "RESULT"; id: string; from: string }) {
  const t = useTranslations("supportFlow");
  return <Link prefetch={false} className="inline-flex min-h-11 items-center text-label font-semibold text-primary-text underline" href={composeLink(kind, id, from)}>
    {id ? t(({ ORDER: "orderHelp", ATTEMPT: "attemptHelp", RESULT: "resultHelp" } as const)[kind]) : t("newTitle")}
  </Link>;
}
