"use client";

import { cn, formatTime, StickyBar } from "@thi360/ui";
import { useTranslations } from "next-intl";
import type { ReactNode, Ref } from "react";
import { EXAM_EDITOR_TABS, type ExamEditorTab } from "../editor-tabs";

export type EditorSaveStatus =
  | { state: "saving" }
  | { state: "unsaved" }
  | { state: "saved"; savedAt?: string | null }
  | { state: "new" };

/**
 * Ngữ cảnh bước đang soạn ("Bước n/N · <tên bước>") và trạng thái lưu ("Đã lưu HH:mm" / "Đã lưu" /
 * "Có thay đổi chưa lưu" / "Đang lưu…" / "Chưa lưu" kèm chấm màu) đặt bên trái thanh dính của trình sửa bài thi
 * (UNI-3228). Màn hẹp rút gọn tên bước (`sm:not-sr-only`) để nút thao tác không bị đẩy xuống dòng xấu.
 */
export function EditorStepContext({
  step,
  saveStatus,
  className,
}: {
  step: ExamEditorTab;
  saveStatus?: EditorSaveStatus | null;
  className?: string;
}) {
  const t = useTranslations("exams.editor.toolbar");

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
      const time = formatTime(saveStatus.savedAt) || null;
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
    </div>
  );
}

/**
 * Hàng thao tác của các bước 1, 3, 4, 5 trong trình soạn bài thi: dùng chung `StickyBar` (UNI-3228) —
 * thẻ nổi nền đặc viền 4 cạnh bo góc trong đúng cột nội dung (thẳng mép với các Card bên dưới), chỉ đổ bóng
 * khi đang dính, bên trái hiện ngữ cảnh bước + trạng thái lưu (cùng tab nội dung ở bước 5), bên phải giữ các
 * nút theo thứ tự Quay lại → phụ → chính (UNI-2876).
 */
export function EditorStepToolbar({
  step,
  saveStatus,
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
      <>
        <EditorStepContext step={step} saveStatus={saveStatus} />
        <div className="max-w-full shrink-0">{start}</div>
      </>
    ) : step ? (
      <EditorStepContext step={step} saveStatus={saveStatus} />
    ) : (
      start
    );

  return (
    <StickyBar
      ref={toolbarRef}
      data-testid={testId}
      start={startContent}
      end={children}
      footer={footer}
      className={className}
      innerClassName={innerClassName}
    />
  );
}
