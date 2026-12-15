"use client";

import { formatDateTime } from "@thi360/ui";
import { useTranslations } from "next-intl";

import type { AnnouncementDetail } from "../types";
import { formatProductOptionLabel } from "./announcement-pickers";

export function AnnouncementCancelSummary({
  detail,
  showHint = true,
}: {
  detail: AnnouncementDetail;
  showHint?: boolean;
}) {
  const t = useTranslations("announcements");

  const audienceText =
    detail.audienceType === "ALL_STUDENTS"
      ? t("audienceTypes.ALL_STUDENTS")
      : detail.audienceType === "BUYERS"
        ? detail.audienceProduct && (detail.audienceProduct.name || detail.audienceProduct.code)
          ? `${t("audienceTypes.BUYERS")} · ${formatProductOptionLabel(
              detail.audienceProduct,
              t(`productTypes.${detail.audienceProduct.type}`),
            )}`
          : t("audienceTypes.BUYERS")
        : t("detail.audienceSelectedBadge", {
            count: detail.selectedUsers?.length ?? detail.recipientCount,
          });

  const scheduleText = t("confirmDialog.timeScheduled", {
    time: formatDateTime(detail.scheduledAt),
  });

  return (
    <span className="mt-1 flex flex-col gap-3 text-left">
      {showHint && <span>{t("cancelDialog.description")}</span>}
      <span className="flex flex-col gap-2 rounded-lg border border-border bg-subtle p-3.5 text-body">
        <span className="flex flex-wrap items-baseline justify-between gap-2">
          <span className="text-text-muted">{t("confirmDialog.titleLabel")}</span>
          <span className="text-right font-semibold text-text wrap-anywhere">{detail.title}</span>
        </span>
        <span className="flex flex-wrap items-baseline justify-between gap-2">
          <span className="text-text-muted">{t("confirmDialog.time")}</span>
          <span className="text-right font-semibold text-text tabular-nums">{scheduleText}</span>
        </span>
        <span className="flex flex-wrap items-baseline justify-between gap-2">
          <span className="text-text-muted">{t("confirmDialog.audience")}</span>
          <span className="text-right font-semibold text-text wrap-anywhere">{audienceText}</span>
        </span>
      </span>
    </span>
  );
}
