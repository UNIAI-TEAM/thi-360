import { useEffect, useRef, useState } from "react";
import {
  Button,
  Dialog,
  DialogContent,
  DialogHeader,
  DialogFooter,
  DialogDescription,
  DialogTitle,
  DialogTrigger,
  LiveStatus,
} from "@thi360/ui";
import { Download } from "lucide-react";
import * as api from "@thi360/api-client";
import {
  columns,
  exportBody,
  failure,
  type Mode,
  type Saved,
  type T,
} from "./model";

import { AppliedScope, ReportTime } from "./applied-scope";

export function ExportDialog({
  client,
  saved,
  mode,
  t,
  onFailure,
  resolvedLabels,
}: {
  client: api.ApiClient;
  saved: Saved | undefined;
  mode: Mode;
  t: T;
  onFailure: (e: unknown) => void;
  resolvedLabels?: Readonly<Record<string, string>>;
}) {
  const [open, setOpen] = useState(false),
    [busy, setBusy] = useState(false);
  const [job, setJob] =
    useState<api.components["schemas"]["ReportExportJobStatus"]>();
  const key = useRef<string>(undefined),
    live = useRef(true),
    lock = useRef(false);
  useEffect(() => {
    live.current = true;
    return () => {
      live.current = false;
    };
  }, []);
  const [clock, setClock] = useState(() => Date.now()),
    [error, setError] = useState(false);
  useEffect(() => {
    if (!job?.expiresAt) return;
    const due = Date.parse(job.expiresAt);
    const timer = setTimeout(
      () => setClock(Date.now()),
      Math.max(0, due - Date.now()),
    );
    return () => clearTimeout(timer);
  }, [job?.expiresAt]);
  const createButton = useRef<HTMLButtonElement>(null);
  const id = saved?.summary.snapshotId;
  const expired = job?.expiresAt && Date.parse(job.expiresAt) <= clock;
  async function run(action: "create" | "check" | "csv" | "description") {
    if (lock.current || !id) return;
    lock.current = true;
    setBusy(true);
    setError(false);
    try {
      if (action === "create" || action === "check") {
        const result =
          action === "create"
            ? await api.createReportExportJob(
                client,
                (key.current ??= crypto.randomUUID()),
                exportBody(id, mode),
              )
            : await api.getReportExportStatus(client, job!.jobId!);
        if (
          !result.jobId ||
          !result.state ||
          (action === "check" && result.jobId !== job?.jobId)
        )
          throw new Error();
        if (live.current) {
          if (result.state === "REVOKED") {
            onFailure(new api.ReportHttpError(403));
            return;
          }
          setClock(Date.now());
          setJob(result);
        }
      } else {
        const file = await api.downloadReportExportFile(
          client,
          job!.jobId!,
          action,
        );
        if (!live.current) return;
        const url = URL.createObjectURL(file.blob);
        try {
          const a = document.createElement("a");
          a.href = url;
          a.download = file.filename;
          a.click();
        } finally {
          setTimeout(() => URL.revokeObjectURL(url), 0);
        }
      }
    } catch (e) {
      if (live.current) {
        if (action === "create" && failure(e) === "error") setError(true);
        else onFailure(e);
      }
    } finally {
      lock.current = false;
      if (live.current) setBusy(false);
    }
  }
  if (!saved) return null;
  const fields = columns(saved.group, mode);
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild>
        <Button variant="outline"><Download aria-hidden="true" />{t("save")}</Button>
      </DialogTrigger>
      <DialogContent onOpenAutoFocus={event => {
        if (createButton.current) { event.preventDefault(); createButton.current.focus(); }
      }}>
        <DialogHeader>
          <DialogTitle>{t("save")}</DialogTitle>
          <DialogDescription>{t("scope")}</DialogDescription>
        </DialogHeader>
        <AppliedScope saved={saved} mode={mode} t={t} resolvedLabels={resolvedLabels} />
        <p>
          {t("columns")}: {fields.map(t).join(", ")}
        </p>
        {(saved.kind !== "totals"
          ? !saved.rows.length
          : fields.every(
              (k) => saved.summary.totals?.[k]?.availability === "NO_MATCH",
            )) && <p>{t(saved.kind === "cash" ? "cashEmpty" : "empty")}</p>}
        {error && <p role="alert">{t("error")}</p>}
        <LiveStatus className="not-sr-only" message={job?.state ? t(expired ? "EXPIRED" : job.state) : ""} />
        {job?.expiresAt && <p>{t("until")}: <ReportTime iso={job.expiresAt} t={t} /></p>}
        <DialogFooter>
          {!job ? (
            <Button ref={createButton} disabled={busy} onClick={() => void run("create")}>
              {t("confirm")}
            </Button>
          ) : (
            <>
              <Button variant="secondary" disabled={busy} onClick={() => void run("check")}>
                {t("refresh")}
              </Button>
              {!expired && job.state === "READY" && (
                <>
                  <Button disabled={busy} onClick={() => void run("csv")}>
                    {t("file")}
                  </Button>
                  <Button variant="secondary" disabled={busy} onClick={() => void run("description")}>
                    {t("description")}
                  </Button>
                </>
              )}
            </>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
