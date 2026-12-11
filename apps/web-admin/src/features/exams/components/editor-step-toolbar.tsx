"use client";

import { cn, StickyBar } from "@thi360/ui";
import { useFormatter, useTranslations } from "next-intl";
import type { ReactNode, Ref } from "react";
import { EXAM_EDITOR_TABS, type ExamEditorTab } from "../editor-tabs";

export type EditorSaveStatus =
  | { state: "saving" }
  | { state: "unsaved" }
  | { state: "saved"; savedAt?: string | null }
  | { state: "new" };

function formatSavedClock(
  format: ReturnType<typeof useFormatter>,
  savedAt: string | null | undefined,
): string | null {
  if (!savedAt) return null;
  const date = new Date(savedAt);
  if (Number.isNaN(date.getTime())) return null;
  return format.dateTime(date, { hour: "2-digit", minute: "2-digit", hour12: false });
}

/**
 * Ngữ cảnh bước đang soạn ("Bước n/N · <tên bước>") và trạng thái lưu ("Đã lưu HH:mm" / "Đã lưu" /
 * "Có thay đổi chưa lưu" / "Đang lưu…" / "Chưa lưu" kèm chấm màu) đặt bên trái thanh dính của trình sửa bài thi
 * (UNI-3228). Màn hẹp rút gọn tên bước (`sm:not-sr-only`) để nút thao tác không bị đẩy xuống dòng xấu.
 */
export function EditorStepContext({
  step,
  saveStatus,
  note,
  className,
}: {
  step: ExamEditorTab;
  saveStatus?: EditorSaveStatus | null;
  /** Ghi chú phụ ngắn (ví dụ ghi chú hiệu lực ở bước 3/4), chỉ hiện từ màn rộng `lg:` để thanh gọn. */
  note?: ReactNode;
  className?: string;
}) {
  const t = useTranslations("exams.editor.toolbar");
  const format = useFormatter();

  const current = Math.max(1, EXAM_EDITOR_TABS.indexOf(step) + 1);
  const total = EXAM_EDITOR_TABS.length;
  const stepName = t(`stepNames.${step}`);

  let dotClass = "";
  let textClass = "";
  let statusText: string | null = null;

  if (saveStatus) {
    if (saveStatus.state === "saving") {
      dotClass = "bg-info animate-pulse motion-reduce:animate-none";
      textClass = "text-info";
      statusText = t("saveStatus.saving");
    } else if (saveStatus.state === "unsaved") {
      dotClass = "bg-warning";
      textClass = "text-warning";
      statusText = t("saveStatus.unsaved");
    } else if (saveStatus.state === "new") {
      dotClass = "bg-neutral";
      textClass = "text-text-muted";
      statusText = t("saveStatus.notSavedYet");
    } else {
      dotClass = "bg-success";
      textClass = "text-text-muted";
      const time = formatSavedClock(format, saveStatus.savedAt);
      statusText = time ? t("saveStatus.savedAt", { time }) : t("saveStatus.saved");
    }
  }

  return (
    <div
      data-testid="editor-step-context"
      className={cn("flex min-w-0 flex-wrap items-center gap-x-2.5 gap-y-0.5", className)}
    >
      <span className="inline-flex min-w-0 items-center text-label font-semibold text-text">
        <span className="shrink-0 tabular-nums">{t("stepCounter", { current, total })}</span>
        <span aria-hidden className="mx-1.5 hidden text-text-muted sm:inline">
          ·
        </span>
        <span className="sr-only sm:not-sr-only sm:inline sm:truncate">{stepName}</span>
      </span>
      {statusText && (
        <span
          data-testid="editor-save-status"
          data-save-state={saveStatus?.state}
          className={cn(
            "inline-flex shrink-0 items-center gap-1.5 text-caption font-medium tabular-nums",
            textClass,
          )}
        >
          <span aria-hidden className={cn("size-2 shrink-0 rounded-full", dotClass)} />
          <span>{statusText}</span>
        </span>
      )}
      {note && <span className="hidden text-caption text-text-muted lg:inline">{note}</span>}
    </div>
  );
}

/**
 * Hàng thao tác của các bước 1, 3, 4, 5 trong trình soạn bài thi: dùng chung `StickyBar` (UNI-3228) —
 * nền đặc, liền mép trên hết bề ngang vùng nội dung, chỉ đổ bóng khi đang dính, bên trái hiện ngữ cảnh bước
 * + trạng thái lưu, bên phải giữ các nút theo thứ tự Quay lại → phụ → chính (UNI-2876).
 */
export function EditorStepToolbar({
  step,
  saveStatus,
  note,
  start,
  children,
  footer,
  className,
  innerClassName,
  testId,
  toolbarRef,
}: {
  step?: ExamEditorTab;
  saveStatus?: EditorSaveStatus | null;
  note?: ReactNode;
  start?: ReactNode;
  children: ReactNode;
  footer?: ReactNode;
  className?: string;
  innerClassName?: string;
  testId?: string;
  toolbarRef?: Ref<HTMLElement>;
}) {
  const startContent =
    step && start ? (
      <div className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-2">
        <EditorStepContext step={step} saveStatus={saveStatus} note={note} />
        {start}
      </div>
    ) : step ? (
      <EditorStepContext step={step} saveStatus={saveStatus} note={note} />
    ) : (
      start
    );

  return (
    <StickyBar
      ref={toolbarRef}
      data-testid={testId}
      bleed
      borderedTop
      start={startContent}
      end={children}
      footer={footer}
      className={className}
      innerClassName={innerClassName}
    />
  );
}
