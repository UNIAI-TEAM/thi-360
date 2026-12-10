"use client";

import { Chip, cn } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { formatLevelChipText, type LevelChipData } from "./format";

export interface LevelChipProps {
  level: LevelChipData | undefined;
  includeRange?: boolean;
  showNotEnough?: boolean;
  className?: string;
}

export function LevelChip({
  level,
  includeRange = true,
  showNotEnough = false,
  className,
}: LevelChipProps) {
  const t = useTranslations("analysis");
  const text = formatLevelChipText(level, t, { includeRange, showNotEnough });
  if (!text) return null;

  return (
    <Chip
      variant="tag"
      data-level-chip=""
      className={cn(
        "h-6 border-border bg-neutral-bg px-2.5 text-neutral tabular-nums",
        className,
      )}
    >
      {text}
    </Chip>
  );
}
