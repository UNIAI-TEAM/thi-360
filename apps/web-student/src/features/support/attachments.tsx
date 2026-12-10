"use client";
import { cn, focusRing, MOTION_DURATION_FAST_MS, prefersReducedMotion, readCssDurationMs, StatusChip, type StatusTone } from "@thi360/ui";
import { FileImage, FileText, Paperclip, RefreshCw, X } from "lucide-react";
import { useTranslations } from "next-intl";
import { type DragEvent, type ReactNode, useRef, useState } from "react";
import { type SupportApi, supportError, validFile } from "./submission";

type Upload = Awaited<ReturnType<SupportApi["putMySupportUpload"]>>;
const MAX_FILES = 3;
const STATE_TONE: Record<Attachment["state"], StatusTone> = { READY: "success", PENDING: "info", UNKNOWN: "neutral", REJECTED: "danger", QUARANTINED: "danger", REVOKED: "danger" };

export type Attachment = { key: string; name: string; state: Upload["state"] | "UNKNOWN"; fileId?: string };
/** `children` bật dạng khung chat: một hàng [kẹp giấy][children], tệp đã chọn nằm trên hàng (UNI-3185). */
export function Attachments({ api, intentKey, files, update, authorize, disabled, onBusy, denied, children }: {
  api: SupportApi; intentKey: string; files: Attachment[]; update: (files: Attachment[]) => void;
  authorize: () => Promise<void>; disabled: boolean; onBusy: (value: boolean) => void; denied: (error: unknown) => void;
  children?: ReactNode;
}) {
  const t = useTranslations("supportFlow");
  const selected = useRef(new Map<string, File>());
  const busy = useRef(false);
  const [error, setError] = useState<ReturnType<typeof supportError> | "badFile" | null>(null);
  const [removingKey, setRemovingKey] = useState<string | null>(null);
  async function act(row: Attachment, action: "put" | "check" | "remove", current = files) {
    if (busy.current || disabled) return;
    busy.current = true; onBusy(true); setError(null);
    try {
      await authorize();
      if (action === "remove") {
        try { await api.removeMySupportUpload(intentKey, row.key); }
        catch (err) { if (supportError(err) !== "unavailable") throw err; }
        selected.current.delete(row.key);
        if (!prefersReducedMotion()) {
          setRemovingKey(row.key);
          await new Promise((resolve) =>
            window.setTimeout(resolve, readCssDurationMs("--duration-fast", MOTION_DURATION_FAST_MS)),
          );
          setRemovingKey((k) => (k === row.key ? null : k));
        }
        update(current.filter(f => f.key !== row.key));
      } else {
        let result: Upload;
        if (action === "put") {
          const file = selected.current.get(row.key);
          if (!file) return;
          result = await api.putMySupportUpload(intentKey, row.key, file);
        } else {
          try { result = await api.getMySupportUpload(intentKey, row.key); }
          catch (err) {
            const file = selected.current.get(row.key);
            if (supportError(err) !== "unavailable" || !file) throw err;
            await authorize();
            result = await api.putMySupportUpload(intentKey, row.key, file);
          }
        }
        update(current.map(f => f.key === row.key ? { ...f, ...result } : f));
      }
    } catch (err) { setError(supportError(err)); denied(err); }
    finally { busy.current = false; onBusy(false); }
  }
  function add(file: File | undefined) {
    if (!file || busy.current || disabled) return;
    if (!validFile(file) || files.length >= MAX_FILES) { setError("badFile"); return; }
    const row: Attachment = { key: crypto.randomUUID(), name: file.name, state: "UNKNOWN" };
    const current = [...files, row]; selected.current.set(row.key, file); update(current);
    void act(row, "put", current);
  }
  const full = files.length >= MAX_FILES;
  const locked = disabled || full;
  const drop = {
    onDragOver: (event: DragEvent) => { if (!locked) event.preventDefault(); },
    onDrop: (event: DragEvent) => { if (locked) return; event.preventDefault(); add(event.dataTransfer.files[0]); },
  };
  const input = <input id="support-file" type="file" className="sr-only" aria-labelledby="support-files-title" aria-describedby="support-file-hint"
    accept="application/pdf,image/jpeg,image/png" disabled={locked}
    onChange={event => { const file = event.target.files?.[0]; event.target.value = ""; add(file); }} />;
  const chips = files.length > 0 && <ul className="flex flex-wrap gap-2">{files.map(row => {
      const Icon = /\.pdf$/i.test(row.name) ? FileText : FileImage;
      return <li key={row.key} data-removing={removingKey === row.key ? "true" : undefined} className="student-list-item min-w-0 max-w-full">
        <div>
        <div className="flex min-w-0 max-w-full items-center gap-1.5 rounded-lg border border-border bg-surface py-1 ps-2 pe-1">
          <Icon aria-hidden className="size-4 shrink-0 text-text-muted" />
          <span className="min-w-0 max-w-48 truncate text-caption font-medium text-text" title={row.name}>{row.name}</span>
          <StatusChip tone={STATE_TONE[row.state]} role="status" className="shrink-0">{t(row.state)}</StatusChip>
          {row.state !== "READY" && <button type="button" disabled={disabled} aria-label={t("check")} title={t("check")} onClick={() => void act(row, "check")}
            className={cn("inline-flex size-7 shrink-0 items-center justify-center rounded-md text-text-muted hover:bg-subtle hover:text-text disabled:pointer-events-none disabled:opacity-50", focusRing)}>
            <RefreshCw aria-hidden className="size-3.5" />
          </button>}
          <button type="button" disabled={disabled} aria-label={t("remove")} title={t("remove")} onClick={() => void act(row, "remove")}
            className={cn("inline-flex size-7 shrink-0 items-center justify-center rounded-md text-text-muted hover:bg-subtle hover:text-text disabled:pointer-events-none disabled:opacity-50", focusRing)}>
            <X aria-hidden className="size-3.5" />
          </button>
        </div>
        </div>
      </li>;
    })}</ul>;
  const errorNote = error && <p role="alert" className="text-caption text-danger">{t(error)}</p>;
  if (children) return <section className="grid min-w-0 gap-2" {...drop}>
    <span id="support-files-title" className="sr-only">{t("files")}</span>
    <span id="support-file-hint" className="sr-only">{t("fileHint")}</span>
    {chips}
    {errorNote}
    <div className="flex min-w-0 items-end gap-1 rounded-xl border border-border bg-surface p-1 transition-colors duration-(--duration-fast) focus-within:border-primary-600 motion-reduce:transition-none">
      <label htmlFor="support-file" title={t(full ? "filesFull" : "fileHint")}
        className={cn("inline-flex size-10 shrink-0 items-center justify-center rounded-lg text-text-muted transition-colors duration-(--duration-fast) motion-reduce:transition-none",
          "has-focus-visible:ring-2 has-focus-visible:ring-primary-text",
          locked ? "cursor-not-allowed opacity-50" : "cursor-pointer hover:bg-subtle hover:text-text")}>
        <Paperclip aria-hidden className="size-5" />
        {input}
      </label>
      {children}
    </div>
  </section>;
  return <section className="grid min-w-0 gap-2">
    {/* Hàng chọn tệp gọn: nút đính kèm (bấm hoặc kéo thả tệp vào), gợi ý định dạng và bộ đếm (UNI-3173, UNI-3185). */}
    <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
      <span id="support-files-title" className="sr-only">{t("files")}</span>
      <label htmlFor="support-file"
        {...drop}
        className={cn("inline-flex min-h-9 items-center gap-1.5 rounded-lg border border-dashed border-border-strong px-3 py-1.5 text-label font-semibold text-primary-text transition-colors duration-(--duration-fast) motion-reduce:transition-none",
          "has-focus-visible:ring-2 has-focus-visible:ring-primary-text has-focus-visible:ring-offset-2 has-focus-visible:ring-offset-surface",
          locked ? "cursor-not-allowed opacity-60" : "cursor-pointer hover:border-border-primary hover:bg-primary-50")}>
        <Paperclip aria-hidden className="size-4" />
        <span>{t(full ? "filesFull" : "pickFile")}</span>
        {input}
      </label>
      <span id="support-file-hint" className="min-w-0 flex-1 text-caption text-text-muted">{t("fileHint")}</span>
      <span className="text-caption text-text-muted tabular-nums">{files.length}/{MAX_FILES}</span>
    </div>
    {errorNote}
    {chips}
  </section>;
}
