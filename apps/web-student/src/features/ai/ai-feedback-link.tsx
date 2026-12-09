"use client";

import { cn, focusRing } from "@thi360/ui";
import { Flag } from "lucide-react";
import Link from "next/link";
import { useTranslations } from "next-intl";
import { composeLink } from "@/features/support/context";

export function buildAiFeedbackHref(outputId: string, from = "/account/support"): string {
  return composeLink("AI", outputId, from);
}

export type AiFeedbackLinkProps = (
  | { outputId: string; from?: string; href?: never }
  | { href: string; outputId?: never; from?: never }
) & {
  className?: string;
};

export function AiFeedbackLink(props: AiFeedbackLinkProps) {
  const t = useTranslations("ai");
  const targetHref = props.href !== undefined ? props.href : buildAiFeedbackHref(props.outputId, props.from);

  return (
    <Link
      prefetch={false}
      href={targetHref}
      className={cn(
        "inline-flex min-h-11 items-center gap-1.5 rounded-sm text-caption font-semibold text-primary-text underline-offset-4 hover:underline",
        focusRing,
        props.className,
      )}
    >
      <Flag aria-hidden className="size-4 shrink-0" />
      <span>{t("reportLink")}</span>
    </Link>
  );
}
