"use client";

import { useMutation } from "@tanstack/react-query";
import { Button, Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, FormField, Input } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useState, type FormEvent } from "react";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { actOnCorrection, createCorrection, getCorrection, type Correction, type CorrectionAction } from "../correction-api";
import { resolveGradingErrorMessage } from "../errors";

export function ScoreCorrectionPanel() {
  const session = useSession();
  const { can } = usePermissions();
  const canModify = can("GRADING.MODIFY");
  const canManage = can("GRADING.MANAGE");
  if (session.status !== "ready" || (!canModify && !canManage)) return null;
  return <Workspace key={session.session.id} operator={session.session.id} canModify={canModify} canManage={canManage} />;
}

type Command = { kind: "open"; id: string } | { kind: "create"; form: FormData } |
  { kind: "act"; action: CorrectionAction; entry: Correction };

function Workspace({ operator, canModify, canManage }: { operator: string; canModify: boolean; canManage: boolean }) {
  const t = useTranslations("grading.correction");
  const tErrors = useTranslations("grading.errors");
  const [entry, setEntry] = useState<Correction | null>(null);
  const [confirm, setConfirm] = useState<CorrectionAction | null>(null);
  const [caseId, setCaseId] = useState("");
  const [needsReload, setNeedsReload] = useState(false);
  const mutation = useMutation({
    mutationFn: (cmd: Command) => {
      switch (cmd.kind) {
        case "open": return getCorrection(cmd.id);
        case "act": return actOnCorrection(cmd.entry, cmd.action);
        case "create": return createCorrection({
          questionId: String(cmd.form.get("questionId")).trim(), evidenceId: String(cmd.form.get("evidenceId")).trim(),
          issuedVersion: Number(cmd.form.get("issuedVersion")), ruleVersion: Number(cmd.form.get("ruleVersion")),
        });
      }
    },
    onSuccess: value => { setEntry(value); setCaseId(value.id ?? ""); setNeedsReload(false); },
    onError: (_, cmd) => {
      if (cmd.kind === "act") setNeedsReload(true);
      else setEntry(null);
    },
    onSettled: () => setConfirm(null),
  });
  const busy = mutation.isPending;
  const submit = (event: FormEvent<HTMLFormElement>, command: Command) => {
    event.preventDefault();
    if (!busy) mutation.mutate(command);
  };
  const targets = entry?.targets ?? [];
  const actions: CorrectionAction[] = [];
  if (canModify && entry?.state === "DRAFT" && entry.makerId === operator) actions.push("preview");
  if (canManage && entry?.state === "IN_REVIEW" && entry.makerId && entry.makerId !== operator) actions.push("approve", "reject");
  if (canModify && entry?.state === "APPROVED" && targets.some(row => !row.publicationId)) actions.push("publish");
  return (
    <details className="rounded-xl border border-border bg-surface p-4">
      <summary className="cursor-pointer font-semibold">{t("title")}</summary>
      <div className="mt-4 grid gap-4">
        <p>{t("intro")}</p>
        <form className="grid gap-3" onSubmit={e => submit(e, { kind: "open", id: caseId.trim() })}>
          <FormField label={t("caseId")}>{field => <Input {...field} value={caseId} required
            onChange={e => { setCaseId(e.target.value); setEntry(null); }} />}</FormField>
          <Button type="submit" disabled={busy}>{t("open")}</Button>
        </form>
        {canModify && <details>
          <summary className="cursor-pointer">{t("create")}</summary>
          <form className="mt-3 grid gap-3" onSubmit={e => submit(e, { kind: "create", form: new FormData(e.currentTarget) })}>
            {(["questionId","evidenceId","issuedVersion","ruleVersion"] as const).map(key =>
              <FormField key={key} label={t(key)}>{field => <Input {...field} name={key} required
                type={key.endsWith("Version") ? "number" : "text"} min={key.endsWith("Version") ? 1 : undefined} />}</FormField>)}
            <Button type="submit" disabled={busy}>{t("create")}</Button>
          </form>
        </details>}
        {mutation.isError && <p role="alert">{resolveGradingErrorMessage(mutation.error, tErrors)} {needsReload && t("reload")}</p>}
        {entry && <section aria-label={t("scope")} className="grid gap-3">
          <p aria-live="polite">{t("caseVersion", { id: entry.id ?? "", version: entry.version ?? "—" })}</p>
          <dl className="grid gap-2">
            {(["questionId","evidenceId","issuedVersion","ruleVersion","makerId"] as const).map(key =>
              <div key={key}><dt className="text-caption text-text-secondary">{t(key)}</dt><dd>{entry[key] ?? "—"}</dd></div>)}
          </dl>
          <p>{entry.state === "DRAFT" || entry.state === "IN_REVIEW" || entry.state === "APPROVED" || entry.state === "REJECTED"
            ? t(entry.state) : "—"}</p>
          {targets.length > 0 && <div className="overflow-x-auto"><table className="w-full text-left">
            <caption>{t("scope")}</caption><thead><tr>{(["attemptId","before","previewScore","publication"] as const).map(k =>
              <th scope="col" key={k}>{t(k)}</th>)}</tr></thead>
            <tbody>{targets.map(row => <tr key={row.attemptId}><th scope="row">{row.attemptId}</th><td>{row.beforeScore ?? "—"}</td>
              <td>{row.previewScore ?? "—"}</td><td>{row.publicationId && row.resultVersion != null
                ? t("published", { version: row.resultVersion }) : t("unpublished")}</td></tr>)}</tbody>
          </table></div>}
          <div className="flex flex-wrap gap-2">{actions.map(action =>
            <Button key={action} type="button" disabled={busy || needsReload} onClick={() => setConfirm(action)}>{t(action)}</Button>)}</div>
        </section>}
      </div>
      <Dialog open={confirm !== null} onOpenChange={open => { if (!open && !busy) setConfirm(null); }}>
        {confirm && entry && <DialogContent><DialogHeader><DialogTitle>{t(confirm)}</DialogTitle>
          <DialogDescription>{t("confirm", { id: entry.id ?? "", version: entry.version ?? "—", count: targets.length })}</DialogDescription>
        </DialogHeader><DialogFooter>
          <Button type="button" variant="secondary" disabled={busy} onClick={() => setConfirm(null)}>{t("cancel")}</Button>
          <Button type="button" loading={busy} onClick={() => mutation.mutate({ kind: "act", action: confirm, entry })}>{t(confirm)}</Button>
        </DialogFooter></DialogContent>}
      </Dialog>
    </details>
  );
}
