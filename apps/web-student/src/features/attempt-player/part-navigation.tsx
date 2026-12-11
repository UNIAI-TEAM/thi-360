"use client";

import { cn } from "@thi360/ui";
import { Check, Lock } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef } from "react";
import type { AttemptPartStateView } from "./mappers";

export interface PartNavigationProps {
  parts: AttemptPartStateView[];
  currentPartOrd: number | null;
  choiceMap?: Record<number, { name: string }>;
}

type NormalizedPartState =
  | "PENDING"
  | "AWAITING_CHOICE"
  | "GENERATING"
  | "GENERATION_FAILED"
  | "OPEN"
  | "CLOSED"
  | "SKIPPED";

function normalizePartState(state?: string): NormalizedPartState {
  if (state === "GEN_FAILED" || state === "GENERATION_FAILED") {
    return "GENERATION_FAILED";
  }
  switch (state) {
    case "AWAITING_CHOICE":
    case "GENERATING":
    case "OPEN":
    case "CLOSED":
    case "SKIPPED":
      return state;
    case "PENDING":
    default:
      return "PENDING";
  }
}

export function PartNavigation({
  parts,
  currentPartOrd,
  choiceMap = {},
}: PartNavigationProps) {
  const t = useTranslations("attempt.parts");
  const stripRef = useRef<HTMLElement | null>(null);

  // Dải phần cuộn ngang không hiện thanh cuộn (UNI-2826): tự đưa phần đang làm vào tầm nhìn khi đổi phần.
  useEffect(() => {
    const strip = stripRef.current;
    const current = strip?.querySelector<HTMLElement>('[aria-current="step"]');
    if (!strip || !current) return;
    const left = current.offsetLeft - strip.offsetLeft;
    const right = left + current.offsetWidth;
    if (left < strip.scrollLeft) strip.scrollLeft = left;
    else if (right > strip.scrollLeft + strip.clientWidth) strip.scrollLeft = right - strip.clientWidth;
  }, [currentPartOrd]);

  const sortedParts = [...parts].sort((a, b) => (a.ord ?? 0) - (b.ord ?? 0));

  function resolvePartLabel(part: AttemptPartStateView, index: number): string {
    const ord = part.ord ?? index + 1;
    const chosenName = choiceMap[ord]?.name?.trim();
    if (chosenName) return chosenName;
    if (part.partName?.trim()) return part.partName.trim();
    return part.partCode?.trim() || `#${ord}`;
  }

  return (
    <nav
      ref={(el) => {
        stripRef.current = el;
      }}
      aria-label={t("navLabel")}
      className="overflow-x-auto py-0.5 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
    >
      <ol className="flex items-center gap-1.5">
        {sortedParts.map((part, index) => {
          const ord = part.ord ?? index + 1;
          const normState = normalizePartState(part.state);
          const isCurrent = ord === currentPartOrd;
          const isClosed = normState === "CLOSED" || normState === "SKIPPED";
          const partLabel = resolvePartLabel(part, index);

          return (
            <li
              key={part.partId ?? ord}
              aria-current={isCurrent ? "step" : undefined}
              className={cn(
                "inline-flex shrink-0 items-center gap-1.5 rounded-lg border px-2.5 py-1 text-caption font-medium",
                isCurrent
                  ? "border-primary-600 bg-primary-50 text-primary-800"
                  : isClosed
                    ? "border-success bg-success-bg text-success"
                    : "border-border bg-subtle text-text-muted",
              )}
            >
              {isClosed ? (
                <Check className="size-3.5 shrink-0" aria-hidden="true" />
              ) : !isCurrent ? (
                <Lock className="size-3.5 shrink-0" aria-hidden="true" />
              ) : null}
              <span data-exam-content="">{partLabel}</span>
              <span className="rounded bg-surface px-1.5 py-0.5 text-caption text-text-muted">
                {t(`states.${normState}`)}
              </span>
            </li>
          );
        })}
      </ol>
    </nav>
  );
}
