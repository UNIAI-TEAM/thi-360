"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery } from "@tanstack/react-query";
import { Button, ConfirmDialog, FormField, cn, focusRing } from "@thi360/ui";
import { Send } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState } from "react";
import { useForm, useWatch } from "react-hook-form";
import { z } from "zod";
import { Attachments, type Attachment } from "./attachments";
import { useAppNavigate } from "@/lib/use-app-navigate";
import { readEntrySource } from "./entry-source";
import { confirmDraftDeparture } from "./draft-departure";
import { IntakeDenied, deliver, supportError, type Category, type Intent, type Journal, type SupportApi } from "./submission";

const fields = z.object({ category: z.enum(["ORDER", "ATTEMPT", "RESULT", "AI", "OTHER"]), text: z.string().trim().min(1).max(8000) });
type Fields = z.infer<typeof fields>;
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const control = "min-h-11 w-full rounded-md border border-border bg-surface px-3 py-2 text-text";
export function SupportForm({ api, owner, journal, authorize, denied, onSent, ticketId, related, initialKind, initialSource, from, cancel, embedded = false }: {
  api: SupportApi; owner: string; journal: Journal; authorize: () => Promise<void>; denied: (err: unknown) => void;
  onSent: (ticket: string) => void; cancel: () => void; ticketId?: string; related?: string;
  initialKind?: Category; initialSource?: string; from?: string; embedded?: boolean;
}) {
  const t = useTranslations("supportFlow");
  const form = useForm<Fields>({ resolver: zodResolver(fields), defaultValues: { category: ticketId ? "OTHER" : initialKind, text: "" } });
  const [category, text] = useWatch({ control: form.control, name: ["category", "text"] });
  const [source, setSource] = useState(initialSource ?? "");
  const [files, setFiles] = useState<Attachment[]>([]);
  const [key, setKey] = useState<string>(() => crypto.randomUUID());
  const [pending, setPending] = useState<Intent | null>(null);
  const [ready, setReady] = useState(false);
  const [busy, setBusy] = useState(false);
  const gate = useRef(false);
  const [fileBusy, setFileBusy] = useState(false);
  const [error, setError] = useState<ReturnType<typeof supportError> | "unknown" | "notReady" | "sourceError" | null>(null);
  const ai = useQuery({ queryKey: ["support", owner, "sources", "AI"], queryFn: () => api.listMySupportSources("AI"), enabled: !ticketId, gcTime: 0, retry: false });
  const sources = useQuery({ queryKey: ["support", owner, "sources", category], queryFn: () => api.listMySupportSources(category),
    enabled: !!category && !ticketId && category !== "AI" && category !== "OTHER", gcTime: 0, retry: false });
  const options = (category === "AI" ? ai.data : sources.data)?.filter(s => s.kind === category) ?? [];
  const suggested = options.find(row => row.id === source);
  const entry = useQuery({ queryKey: ["support", owner, "entry", category, source, from],
    enabled: !!source && !!from && !!category && !suggested && category === initialKind && source === initialSource,
    queryFn: () => readEntrySource(owner, category, source, from!), retry: false, gcTime: 0 });
  useEffect(() => {
    let active = true;
    Promise.all([journal.read(), journal.draft.read()]).then(([intent, draft]) => {
      if (!active) return;
      if (intent && ((intent.kind === "message" && intent.ticketId !== ticketId) || (intent.kind === "ticket" && ticketId))) {
        setError("conflict"); return;
      }
      if (draft) {
        form.reset({ category: draft.category, text: draft.text });
        setSource(draft.source); setFiles(draft.files); setKey(draft.key);
      }
      setPending(intent); setReady(true);
    }).catch(err => { if (active) setError(supportError(err)); });
    return () => { active = false; };
  }, [journal, ticketId, form]);
  const dirty = !pending && (form.formState.isDirty || !!text || files.length > 0);
  useEffect(() => {
    if (ready && !pending && dirty) void journal.draft.save({ category: category || undefined, text, source, key, files })
      .catch(err => setError(supportError(err)));
  }, [ready, pending, dirty, journal, category, text, source, key, files]);
  const leaving = useRef(false);
  // Hỏi bỏ nội dung bằng hộp thoại của app (không dùng window.confirm): rời bằng link hoặc bấm "Bỏ nháp".
  const [leave, setLeave] = useState<{ kind: "link"; url: URL } | { kind: "discard" } | null>(null);
  const navigate = useAppNavigate();
  const departure = useRef<ReturnType<typeof confirmDraftDeparture> | null>(null);
  useEffect(() => () => { departure.current?.editorUnmounted(); }, [journal]);
  useEffect(() => {
    // Không hỏi khi đóng tab/tải lại: nháp đã lưu mã hóa trong tab (tải lại còn nguyên), đóng tab thì bỏ nháp có chủ ý.
    if (!dirty) return;
    function link(event: MouseEvent) {
      const link = event.target instanceof Element ? event.target.closest<HTMLAnchorElement>("a[href]") : null;
      if (!link || event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey ||
          event.altKey || leaving.current || link.hasAttribute("download") || (link.target && link.target !== "_self")) return;
      const next = new URL(link.href);
      if (!["http:", "https:"].includes(next.protocol) ||
          (next.origin === location.origin && next.pathname === location.pathname && next.search === location.search)) return;
      event.preventDefault(); event.stopPropagation();
      setLeave({ kind: "link", url: next });
    }
    document.addEventListener("click", link, true);
    return () => document.removeEventListener("click", link, true);
  }, [dirty]);
  function discard() { journal.draft.clear(); leaving.current = true; cancel(); }
  async function send(intent: Intent, mode: "submit" | "resume") {
    if (!ready || gate.current || fileBusy) return;
    gate.current = true; setBusy(true); setError(null);
    let dispatched = false;
    try {
      await authorize();
      if (mode === "submit") {
        await journal.draft.save({ key, source, category, text, files });
        await journal.save(intent);
      }
      setPending(intent);
      dispatched = true;
      const result = await deliver(api, intent, mode);
      if (result.result !== "RECORDED" || !result.ticketId) throw new Error();
      journal.clear(); journal.draft.clear(); leaving.current = true; onSent(result.ticketId);
    } catch (err) {
      const reason = supportError(err);
      if (err instanceof IntakeDenied) {
        if (mode === "submit") { journal.clear(); setPending(null); }
        setError(reason); return;
      }
      if (dispatched && ["invalid", "badFile", "unavailable", "closed"].includes(reason)) {
        // A resume error can come from either the receipt GET or the following POST.
        // Only a fresh owner receipt can unlock a replayed command for correction.
        try {
          if (mode === "resume") {
            const receipt = intent.kind === "ticket" ? await api.getMySupportReceipt(intent.command.requestKey) :
              await api.getMySupportMessageReceipt(intent.ticketId, intent.command.messageKey);
            if (receipt.result === "RECORDED" && receipt.ticketId) {
              journal.clear(); journal.draft.clear(); leaving.current = true; onSent(receipt.ticketId); return;
            }
            if (receipt.result !== "NOT_RECORDED") throw new Error();
          }
          journal.clear(); setPending(null);
        } catch (lookupError) { setError("unknown"); denied(lookupError); return; }
      }
      setError(dispatched && reason === "failed" ? "unknown" : reason); denied(err);
    } finally { gate.current = false; setBusy(false); }
  }
  async function submit(values: Fields) {
    if (pending) return;
    if (files.some(f => f.state !== "READY" || !f.fileId)) { setError("notReady"); return; }
    const ref = suggested
      ? { kind: suggested.kind, id: suggested.id }
      : (source && entry.isSuccess && entry.data ? { kind: values.category, id: source } : undefined);
    if (!ticketId && (source || values.category === "AI") && !ref) { setError("sourceError"); return; }
    const fileIds = files.flatMap(f => f.fileId ? [f.fileId] : []);
    await send(ticketId ? { kind: "message", ticketId, command: { messageKey: key, text: values.text, fileIds } }
      : { kind: "ticket", command: { requestKey: key, category: values.category, description: values.text, fileIds,
        ...(ref ? { source: ref } : {}), ...(related ? { relatedTicketId: related } : {}) } }, "submit");
  }
  const frozen = !ready || busy || fileBusy;
  const textField = form.register("text");
  function formatSourceLabel(kind: Category, label: string | null | undefined, index: number) {
    const trimmed = label?.trim();
    if (trimmed && !UUID_RE.test(trimmed)) return trimmed;
    return t(`sourceFallback.${kind}`, { index: index + 1 });
  }
  const entryLabel =
    entry.data && entry.data.trim() && entry.data.trim() !== source && !UUID_RE.test(entry.data.trim())
      ? entry.data.trim()
      : entry.data && category
        ? t(`sourceFallbackSingle.${category}`)
        : t(entry.isFetching ? "loading" : "sourceError");
  return <section className={cn("grid min-w-0", embedded ? "gap-3" : "gap-4 rounded-xl border border-border bg-surface p-4 sm:p-6")}>
    {error && <p role="alert" className="text-danger">{t(error)}</p>}
    {pending ? <>
      <p role="status">{t("locked")}</p>
      <p className="whitespace-pre-wrap wrap-anywhere">{pending.kind === "ticket" ? pending.command.description : pending.command.text}</p>
      <Button type="button" disabled={frozen} onClick={() => void send(pending, "resume")}>{t("recover")}</Button>
    </> : <form noValidate method="post" className={cn("grid min-w-0", embedded ? "gap-2" : "gap-4")} onSubmit={event => void form.handleSubmit(submit)(event)}>
      {!ticketId && <>
        <FormField label={t("category")} required error={form.formState.errors.category && t("invalid")}>
        {props => <select {...props} {...form.register("category", { onChange: () => setSource("") })} defaultValue={initialKind ?? ""} required disabled={frozen}
            aria-invalid={!!form.formState.errors.category} className={control}>
            <option value="">{t("choose")}</option>
            {(["ORDER", "ATTEMPT", "RESULT", ...(initialKind === "AI" || ai.data?.some(s => s.kind === "AI") ? ["AI" as const] : []), "OTHER"] as const).map(k => <option key={k} value={k}>{t(k)}</option>)}
          </select>}
        </FormField>
        {category && category !== "OTHER" && <FormField label={t("source")}>
          {props => <select {...props} value={source} onChange={e => setSource(e.target.value)} disabled={frozen} className={control}>
            <option value="">{t("none")}</option>
            {source && !suggested && <option value={source}>{entryLabel}</option>}
            {options.map((s, index) => <option key={s.id} value={s.id}>{formatSourceLabel(s.kind, s.label, index)}</option>)}
          </select>}
        </FormField>}
        {sources.isError && <p role="alert">{t("sourceError")} <button type="button" onClick={() => void sources.refetch()}>{t("retry")}</button></p>}
      </>}
      {ticketId ? <>
        {/* Khung chat một hàng như ứng dụng nhắn tin: kẹp giấy, ô nhập tự giãn, nút gửi; Enter gửi, Shift+Enter xuống dòng (UNI-3185). */}
        <Attachments api={api} intentKey={key} files={files} update={setFiles} disabled={frozen} authorize={authorize} onBusy={setFileBusy} denied={denied}>
          <textarea
            {...textField}
            required
            rows={1}
            maxLength={8000}
            disabled={frozen}
            aria-label={t("text")}
            placeholder={t("replyPlaceholder")}
            aria-invalid={!!form.formState.errors.text}
            onKeyDown={(event) => {
              if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing && event.keyCode !== 229) {
                event.preventDefault();
                if (!frozen) void form.handleSubmit(submit)();
              }
            }}
            className="min-h-10 max-h-[40vh] min-w-0 flex-1 resize-none overflow-y-auto bg-transparent px-1 py-2 text-body text-text [field-sizing:content] placeholder:text-text-placeholder focus:outline-hidden"
          />
          <button type="submit" disabled={frozen} aria-label={t("send")} title={t("send")}
            className={cn("inline-flex size-10 shrink-0 items-center justify-center rounded-lg text-primary-text transition-colors duration-(--duration-fast) hover:bg-primary-50 disabled:pointer-events-none disabled:text-text-muted disabled:opacity-50 motion-reduce:transition-none", focusRing)}>
            <Send aria-hidden className="size-5" />
          </button>
        </Attachments>
        <p role="status" className="sr-only">{frozen ? t("busy") : null}</p>
      </> : <>
      <FormField label={t("description")} required error={form.formState.errors.text && t("invalid")}>
        {props => <textarea
          {...props}
          {...textField}
          required
          rows={5}
          maxLength={8000}
          disabled={frozen}
          aria-invalid={!!form.formState.errors.text}
          className={control}
        />}
      </FormField>
      <Attachments api={api} intentKey={key} files={files} update={setFiles} disabled={frozen} authorize={authorize} onBusy={setFileBusy} denied={denied}/>
      <div className={cn("flex flex-wrap items-center gap-2", !embedded && "border-t border-border pt-4")}>
        <Button type="submit" disabled={frozen}>{t("submit")}</Button>
        <Button type="button" variant="secondary" disabled={frozen} onClick={() => { if (dirty) setLeave({ kind: "discard" }); else discard(); }}>{t("cancel")}</Button>
        <p role="status" className="text-caption text-text-secondary">{frozen ? t("busy") : null}</p>
      </div>
      </>}
    </form>}
    <ConfirmDialog open={leave !== null} onOpenChange={open => { if (!open) setLeave(null); }} tone="danger"
      title={t("confirm")} description={t("discardDescription")} confirmLabel={t("discardConfirm")} cancelLabel={t("keepEditing")}
      onConfirm={() => {
        const target = leave; setLeave(null);
        if (target?.kind === "link") {
          departure.current?.cancel();
          departure.current = confirmDraftDeparture(target.url, () => journal.draft.clear());
          navigate(target.url.href);
        } else if (target) discard();
      }}/>
  </section>;
}
