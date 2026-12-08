"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, FormField, Input } from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import { useState, type FormEvent } from "react";
import { confirmRefundCredit, readRefundCredit, type CreditPath } from "../credit-api";
import { OrderApiError } from "../errors";
import { formatOrderDateTime } from "../format";

const idPattern = "[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}";
const hidden = (e: unknown) => e instanceof OrderApiError && [401,403,404].includes(e.status);

interface RefundCreditConfirmationProps {
  readonly orderId: string;
  readonly paymentId: string;
  readonly decisionId: string;
  readonly refundId: string;
}

export function RefundCreditConfirmation({ orderId, paymentId, decisionId, refundId }: RefundCreditConfirmationProps) {
  const t = useTranslations("orders.credit");
  const [open, setOpen] = useState(false);
  return <details className="rounded-xl border border-border bg-surface p-4" onToggle={e => setOpen(e.currentTarget.open)}>
    <summary className="cursor-pointer break-words font-medium text-text">{t("title", {refund:refundId})}</summary>
    {open && <CreditDetail path={{order:orderId, payment:paymentId, decision:decisionId, refund:refundId}} />}
  </details>;
}

function CreditDetail({ path }: { path: CreditPath }) {
  const t = useTranslations("orders.credit"), locale = useLocale();
  const client = useQueryClient();
  const key = ["orders", "refund-credit", path.order, path.payment, path.decision, path.refund] as const;
  const [document, setDocument] = useState("");
  const [invalid, setInvalid] = useState(false);
  const query = useQuery({ queryKey:key, queryFn:({signal}) => readRefundCredit(path, signal),
    gcTime:0, staleTime:0, retry:false, refetchOnMount:"always", refetchOnWindowFocus:"always" });
  const save = useMutation({ mutationFn:async (id:string) => {
    // Refresh immediately before confirmation as well as on opening the panel.
    const latest = await readRefundCredit(path);
    return latest.canConfirm ? confirmRefundCredit(path,id) : latest;
  }, retry:false, onSuccess: result => { client.setQueryData(key,result); setDocument(""); setInvalid(false); },
    onError: () => { void query.refetch(); } });

  if (hidden(query.error) || hidden(save.error)) return <p role="status" className="mt-3">{t("unavailable")}</p>;
  if (query.isError) return <p role="alert" className="mt-3">{t("loadError")} <Button type="button" variant="secondary" onClick={() => void query.refetch()}>{t("reload")}</Button></p>;
  if (!query.data || (query.isFetching && !save.isPending)) return <p role="status" className="mt-3">{t("loading")}</p>;
  const summary = query.data;
  const when = (v: string|null|undefined) => v ? formatOrderDateTime(v,locale) : t("unknown");
  const dates = [
    [t("approvedAt"),summary.approvedAt],[t("dueAt"),summary.dueAt],[t("recordedAt"),summary.recordedAt],
    [t("effectiveAt"),summary.verification?.effectiveAt],[t("verifiedAt"),summary.verification?.verifiedAt],
  ] as const;
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (summary.canConfirm && !save.isPending && e.currentTarget.reportValidity()) save.mutate(document);
  }
  return <div className="mt-3 grid gap-3">
    <p role="status">{summary.status ? t(`states.${summary.status}`) : t("unknown")}</p>
    <dl className="grid gap-2 sm:grid-cols-2">
      {dates.map(([label,date]) => <div key={label}><dt className="text-sm text-text-secondary">{label}</dt><dd>{when(date)}</dd></div>)}
      {summary.verification?.documentId && <div><dt className="text-sm text-text-secondary">{t("document")}</dt><dd className="break-all">{summary.verification.documentId}</dd></div>}
      {summary.verification?.verifierId && <div><dt className="text-sm text-text-secondary">{t("verifier")}</dt><dd className="break-all">{summary.verification.verifierId}</dd></div>}
    </dl>
    {!summary.canConfirm && !summary.verification && summary.status !== "RECONCILIATION_REQUIRED" &&
      <p className="text-sm text-text-secondary">{t("noEvidence")}</p>}
    {save.isError && <p role="alert">{save.error instanceof OrderApiError && save.error.code === "REFUND_CREDIT_EVIDENCE_MISMATCH" ? t("mismatch") : t("saveError")}</p>}
    {summary.canConfirm && <form onSubmit={submit} className="grid gap-3">
      <FormField label={t("document")} hint={t("hint")} required error={invalid ? t("invalid") : undefined}>
        {field => <Input {...field} value={document} required pattern={idPattern} autoComplete="off"
          className="user-invalid:border-danger" aria-invalid={invalid} onInvalid={() => setInvalid(true)}
          onBlur={e => setInvalid(!!e.target.value && !e.target.validity.valid)}
          onChange={e => {setDocument(e.target.value); if (invalid) setInvalid(!e.target.validity.valid); if (save.isError) save.reset();}} />}
      </FormField>
      <Button type="submit" loading={save.isPending} className="justify-self-start">{t("confirm")}</Button>
    </form>}
  </div>;
}
