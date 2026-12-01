"use client";

import { Badge, StatusChip } from "@thi360/ui";
import { useTranslations } from "next-intl";
import type { ReactNode } from "react";
import { LockReason } from "./lock-reason";

export interface SubjectFormHeaderProps {
  subjectName: string;
  /** Nhóm của môn trong phương án chọn môn (Tự nhiên, Xã hội); `null` ngoài phương án đó. */
  choiceGroupLabel?: string | null;
  /** Số câu của mục (sửa ở Thông tin tổng quan); `null` khi chưa biết. */
  count: number | null;
  /** Số câu đã phân bổ vào các nhóm. */
  allocated: number;
  /** Có dòng tỷ lệ chưa quy được số câu (tổng tỷ lệ khác 100 %): thay số đã phân bổ bằng "—". */
  allocatedUnresolved?: boolean;
  /** Ô nhập mục tiêu riêng ở đầu môn (cặp `FULL`); thay cho dòng số câu cố định / sửa ở Thông tin tổng quan. */
  targetControl?: ReactNode;
  /** Hàng chỉ tiêu dạng trả lời của môn ở đầu môn (cặp `FULL`). */
  answerQuotaRows?: ReactNode;
  examId?: string;
  templateLocked?: boolean;
  /** Nút bên phải đầu môn (Kiểm tra môn). */
  action?: ReactNode;
  children?: ReactNode;
}

export function SubjectFormHeader({
  subjectName,
  choiceGroupLabel = null,
  count,
  allocated,
  allocatedUnresolved = false,
  targetControl,
  answerQuotaRows,
  templateLocked = false,
  action,
  children,
}: SubjectFormHeaderProps) {
  const t = useTranslations("exams.structure.subject");
  const tGap = useTranslations("exams.structure.gap");
  const tTsa = useTranslations("exams.tsa.rows");
  const missing = count === null ? null : count - allocated;

  return (
    <div className="flex flex-col gap-6 p-4 sm:p-6" data-testid="subject-form-header">
      <div className="flex flex-col gap-3 border-b border-border pb-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="flex min-w-0 flex-col gap-0.5">
            <h2 className="flex flex-wrap items-center gap-2 text-h3 font-bold wrap-break-word text-text">
              <span aria-hidden className="h-5 w-1 shrink-0 rounded-full bg-primary-600" />
              {t("title", { subject: subjectName })}
              {choiceGroupLabel && <Badge className="font-medium">{choiceGroupLabel}</Badge>}
            </h2>
            {targetControl ? (
              <div className="pl-3 pt-1">{targetControl}</div>
            ) : (
              <p className="flex flex-wrap items-center gap-x-3 gap-y-1 pl-3 text-caption text-text-muted">
                {count === null ? t("countUnknown") : t("countFixed", { count })}
                {templateLocked && count !== null && <LockReason code="templateTotal" />}
              </p>
            )}
          </div>
          <div className="flex flex-wrap items-center justify-end gap-3">
            <p role="status" className="flex flex-wrap items-center gap-2 text-body">
              <span className="text-text-muted">{t("allocated")}</span>
              <span className="font-semibold text-text tabular-nums" data-testid="subject-allocated-value">
                {allocatedUnresolved
                  ? count === null
                    ? "—"
                    : tTsa("allocatedUnresolved", { count })
                  : count === null
                    ? t("allocatedUnknown", { allocated })
                    : t("allocatedValue", { allocated, count })}
              </span>
              {!allocatedUnresolved && missing !== null && (
                <StatusChip tone={missing === 0 ? "success" : missing < 0 ? "danger" : "warning"}>
                  {missing === 0 ? t("matches") : missing > 0 ? tGap("under", { count: missing }) : tGap("over", { count: -missing })}
                </StatusChip>
              )}
            </p>
            {action}
          </div>
        </div>
        {answerQuotaRows}
      </div>
      {children}
    </div>
  );
}
