"use client";

import { StatusChip, type StatusTone } from "@thi360/ui";
import { useTranslations } from "next-intl";

import type { AnnouncementStatus } from "../types";

const STATUS_TONE: Record<AnnouncementStatus, StatusTone> = {
  SCHEDULED: "info",
  SENDING: "warning",
  SENT: "success",
  CANCELLED: "neutral",
  FAILED: "danger",
};

export function AnnouncementStatusChip({ status }: { status: AnnouncementStatus }) {
  const t = useTranslations("announcements.statuses");
  return <StatusChip tone={STATUS_TONE[status]}>{t(status)}</StatusChip>;
}
