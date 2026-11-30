"use client";

import { StatusChip } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useId } from "react";
import type { TopicQuota } from "../types";
import { ExamName } from "./exam-review-shared";

/** Mạch chưa gắn MAPID của mẫu: chỉ đối chiếu, chỉ đọc. */
export function ReferenceStrands({ quotas }: { quotas: readonly TopicQuota[] }) {
  const t = useTranslations("exams.mapidRules.strands");
  const headingId = useId();
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-2 rounded-md border border-border p-4">
      <h3 id={headingId} className="text-label font-semibold text-text">{t("title")}</h3>
      <p className="text-caption text-text-muted">{t("hint")}</p>
      <ul className="flex flex-col gap-1 text-body text-text">
        {quotas.map((quota) => (
          <li key={quota.id} className="flex flex-wrap items-center gap-2">
            <ExamName>{quota.name}</ExamName>
            <span className="text-text-muted tabular-nums">{t(quota.basis === "PROMPT" ? "commands" : "questions", { count: quota.count })}</span>
            <StatusChip tone="neutral">{t("pending")}</StatusChip>
          </li>
        ))}
      </ul>
    </section>
  );
}
