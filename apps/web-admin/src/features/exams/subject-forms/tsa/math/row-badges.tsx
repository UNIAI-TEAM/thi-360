"use client";

import { Badge, StatusChip } from "@thi360/ui";
import { useTranslations } from "next-intl";
import type { KindRowBadgesProps } from "../../kind-panel-types";
import { pendingMapping } from "./layout";

/** Nhãn của dòng Toán trong bảng dòng: nhãn chuyên đề của mẫu ("Tổng hợp", D-13) và "Chờ mapping (k/n mã)" (R-6). */
export function MathRowBadges({ section, block }: KindRowBadgesProps) {
  const t = useTranslations("exams.tsa.math");
  const pending = pendingMapping(section, block.id);
  return (
    <>
      {block.topicLabel && (
        <Badge className="font-medium" data-testid="row-topic-label">
          {block.topicLabel}
        </Badge>
      )}
      {pending && (
        <StatusChip tone="warning" data-testid="row-pending-mapping">
          {t("pendingMapping", { pending: pending.pending, total: pending.total })}
        </StatusChip>
      )}
    </>
  );
}
