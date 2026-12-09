"use client";
import { Button, MOTION_DURATION_FAST_MS, prefersReducedMotion, readCssDurationMs } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { type SupportApi, supportError, validFile } from "./submission";

type Upload = Awaited<ReturnType<SupportApi["putMySupportUpload"]>>;
export type Attachment = { key: string; name: string; state: Upload["state"] | "UNKNOWN"; fileId?: string };
export function Attachments({ api, intentKey, files, update, authorize, disabled, onBusy, denied }: {
  api: SupportApi; intentKey: string; files: Attachment[]; update: (files: Attachment[]) => void;
  authorize: () => Promise<void>; disabled: boolean; onBusy: (value: boolean) => void; denied: (error: unknown) => void;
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
  return <section className="grid min-w-0 gap-2">
    <label className="font-semibold" htmlFor="support-file">{t("files")}</label>
    <p id="support-file-hint" className="text-label text-text-secondary">{t("fileHint")}</p>
    <input id="support-file" type="file" className="min-w-0 max-w-full" aria-describedby="support-file-hint"
      accept="application/pdf,image/jpeg,image/png" disabled={disabled || files.length >= 3}
      onChange={event => {
        const file = event.target.files?.[0]; event.target.value = "";
        if (!file || busy.current || disabled) return;
        if (!validFile(file) || files.length >= 3) { setError("badFile"); return; }
        const row: Attachment = { key: crypto.randomUUID(), name: file.name, state: "UNKNOWN" };
        const current = [...files, row]; selected.current.set(row.key, file); update(current);
        void act(row, "put", current);
      }} />
    {error && <p role="alert">{t(error)}</p>}
    <ul className="grid gap-2">{files.map(row => <li key={row.key} data-removing={removingKey === row.key ? "true" : undefined} className="student-list-item">
      <div>
        <div className="flex flex-wrap items-center gap-2 rounded-lg border border-border p-3">
          <span className="min-w-0 wrap-anywhere">{row.name}</span><span role="status">{t(row.state)}</span>
          {row.state !== "READY" && <Button disabled={disabled} variant="secondary" type="button" onClick={() => void act(row, "check")}>{t("check")}</Button>}
          <Button disabled={disabled} variant="link" type="button" onClick={() => void act(row, "remove")}>{t("remove")}</Button>
        </div>
      </div>
    </li>)}</ul>
  </section>;
}
