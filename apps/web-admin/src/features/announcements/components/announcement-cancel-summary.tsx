"use client";

import { formatDateTime } from "@thi360/ui";
import { useTranslations } from "next-intl";

import type { AnnouncementDetail } from "../types";
import { formatProductOptionLabel } from "./announcement-pickers";

export function AnnouncementCancelSummary({ detail }: { detail: AnnouncementDetail }) {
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
    <dl className="m-0 flex flex-col gap-2 rounded-lg border border-border bg-subtle p-3.5 text-body">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <dt className="text-text-muted">{t("confirmDialog.titleLabel")}</dt>
        <dd className="m-0 text-right font-semibold text-text wrap-anywhere">{detail.title}</dd>
      </div>
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <dt className="text-text-muted">{t("confirmDialog.time")}</dt>
        <dd className="m-0 text-right font-semibold text-text tabular-nums">{scheduleText}</dd>
      </div>
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <dt className="text-text-muted">{t("confirmDialog.audience")}</dt>
        <dd className="m-0 text-right font-semibold text-text wrap-anywhere">{audienceText}</dd>
      </div>
    </dl>
  );
}
