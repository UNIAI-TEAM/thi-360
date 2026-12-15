"use client";
import { useId, useMemo, useState, useEffect, useRef } from "react";
import { useQuery } from "@tanstack/react-query";
import { getReportDictionary, ReportHttpError } from "@thi360/api-client";
import {
  Button,
  Card,
  CollapsibleChevron,
  DateField,
  ExpandablePanel,
  FormField,
  NavTabs,
  NavTab,
  PageHeader,
  VIETNAM_TIME_ZONE,
  formatDate,
  getVietnamTodayIso,
  shiftIsoDate,
} from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import { Printer, SlidersHorizontal } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useSession } from "@/features/session/session-provider";
import { createBrowserApiClient } from "@/lib/api/client";
import {
  apply,
  failure,
  reopen,
  reportLabels,
  type Filter,
  type Group,
  type Mode,
  type T,
} from "./model";
import { ReportRows } from "./metric-table";
import "./report-sheet.css";
import { AppliedScope, ReportTime } from "./applied-scope";
import { ExportDialog } from "./export-dialog";

import { FilterSelect } from "@/components/list-filter/filter-fields";
import { FILTER_FORM, FILTER_SELECT } from "@/features/users/components/list-filters";
import {
  REPORT_ATTEMPT_STATUSES,
  fetchReportBundles,
  fetchReportExamVersions,
  fetchReportExams,
  fetchReportSubjects,
  fetchReportSupportTeams,
  fetchReportVouchers,
  withAllOption,
} from "./filter-options";

const zone = VIETNAM_TIME_ZONE;
type GroupDraft = {mode?: Mode; dimension?: string; extra?: Record<string,string>};
export function Board() {
  const session = useSession(),
    locale = useLocale(),
    t = reportLabels(useTranslations("reports"));
  const params = useSearchParams();
  if (
    session.status !== "ready" ||
    !session.session.permissions.includes("REPORT.VIEW")
  )
    return (
      <p role="status">
        {t(session.status === "loading" ? "loading" : "denied")}
      </p>
    );
  const { id, permissions, realm } = session.session;
  const owner = [realm, id, ...[...permissions].sort()].join(":");
  const mode = params.get("mode"),
    snapshot = params.get("snapshot");
  if (mode && !["cash", "received", "resolved", "totals"].includes(mode))
    return <p role="alert">{t("error")}</p>;
  const selected = (mode ?? "totals") as Mode;
  if (
    selected !== "totals" &&
    !permissions.includes(selected === "cash" ? "ORDER.VIEW" : "SUPPORT.VIEW")
  )
    return <p role="alert">{t("denied")}</p>;
  return (
    <BoardContent
      key={owner}
      {...{
        owner,
        permissions,
        t,
        locale,
        snapshot,
        selected,
        requestedGroup: params.get("group"),
        periodFrom: params.get("from"), periodTo: params.get("to"),
      }}
    />
  );
}
function BoardContent({
  owner,
  permissions,
  t,
  locale,
  snapshot,
  selected,
  requestedGroup, periodFrom, periodTo,
}: {
  owner: string;
  permissions: string[];
  t: T;
  locale: string;
  snapshot: string | null;
  selected: Mode;
  requestedGroup: string | null;
  periodFrom: string | null; periodTo: string | null;
}) {
  const [client] = useState(createBrowserApiClient);
  const dict = useQuery({
    queryKey: ["board-dictionary", owner],
    queryFn: () => getReportDictionary(client),
    retry: false,
    gcTime: 0,
  });
  const [today] = useState(() => getVietnamTodayIso());
  const defaultFrom = shiftIsoDate(today, -6);
  const [draftFrom, setFrom] = useState<string>(),
    [draftTo, setTo] = useState<string>();
  const [fromError, setFromError] = useState<string | null>(null),
    [toError, setToError] = useState<string | null>(null);
  const advancedId = useId();
  const [advancedOpen,setAdvancedOpen] = useState(false);
  const [drafts, setDrafts] = useState<Partial<Record<Group,GroupDraft>>>({});
  const [busy, setBusy] = useState(false),
    [issue, setIssue] = useState("");
  const [cursor, setCursor] = useState<string>(),
    [filterVersion, setVersion] = useState(0);
  const [prevNav, setPrevNav] = useState({
    snapshot,
    selected,
    requestedGroup,
    periodFrom,
    periodTo,
  });
  const [openedPeriod, setOpenedPeriod] = useState<{ from: string; to: string } | null>(null);
  if (
    prevNav.snapshot !== snapshot ||
    prevNav.selected !== selected ||
    prevNav.requestedGroup !== requestedGroup ||
    prevNav.periodFrom !== periodFrom ||
    prevNav.periodTo !== periodTo
  ) {
    // Completing an automatic tab open attaches snapshot to the same tab without discarding in-progress form edits.
    const isAutoOpenCompletion =
      prevNav.snapshot === null &&
      snapshot !== null &&
      prevNav.requestedGroup !== null &&
      prevNav.requestedGroup === requestedGroup &&
      selected === "totals";
    setPrevNav({ snapshot, selected, requestedGroup, periodFrom, periodTo });
    setCursor(undefined);
    setIssue("");
    if (isAutoOpenCompletion) {
      setOpenedPeriod(
        prevNav.periodFrom && prevNav.periodTo
          ? { from: prevNav.periodFrom, to: prevNav.periodTo }
          : null,
      );
    } else {
      setFrom(undefined);
      setTo(undefined);
      setDrafts({});
      setAdvancedOpen(false);
      setOpenedPeriod(null);
    }
  }
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);
  const groups = Array.from(
    new Set(dict.data?.flatMap((d) => (d.group ? [d.group] : []))),
  );
  // Entering /reports with nothing chosen opens the first tab with its default 7-day range (today - 6 through today).
  const firstGroup = groups[0];
  useEffect(() => {
    if (!snapshot && requestedGroup === null && firstGroup)
      window.history.replaceState(null, "", "/reports?" + new URLSearchParams({ group: firstGroup }));
  }, [snapshot, requestedGroup, firstGroup]);
  // A tab opens a new report, not a different filter over the previous snapshot.
  const target = groups.find(g => g === requestedGroup);
  const opening = !snapshot && requestedGroup !== null;
  const tabFrom = periodFrom ?? defaultFrom, tabTo = periodTo ?? today;
  const opened = useQuery({
    queryKey: ["report-tab", owner, requestedGroup, tabFrom, tabTo],
    queryFn: async () => {
      try {
        return {id:await apply(client, {group:target!, fromDate:tabFrom, toDate:tabTo, zone}, "totals")};
      } catch (err) {
        // A denied report scope does not invalidate the admin session or other tabs.
        if (err instanceof ReportHttpError && err.status === 403 && err.code === "FORBIDDEN")
          return {denied:true};
        throw err;
      }
    },
    enabled: opening && !!target && !dict.isError,
    staleTime: Infinity, gcTime: 0, retry: false, refetchOnWindowFocus: false,
  });
  useEffect(() => {
    if (opening && opened.data?.id && new URLSearchParams(location.search).get("group") === requestedGroup)
      window.history.replaceState(null, "", "/reports?snapshot=" + encodeURIComponent(opened.data.id) + "&mode=totals&group=" + encodeURIComponent(requestedGroup!));
  }, [opening, opened.data, requestedGroup]);
  const tabDenied = opening && opened.data?.denied;
  const saved = useQuery({
    queryKey: [
      "board-snapshot",
      owner,
      snapshot,
      selected,
      cursor,
      filterVersion,
    ],
    queryFn: () => reopen(client, snapshot!, selected, cursor),
    retry: false,
    gcTime: 0,
    enabled: !!snapshot && !busy && !issue,
  });
  const filter = saved.data?.summary.filter;
  const group = filter?.group ?? (requestedGroup === null ? groups[0] : target);
  const draft = group ? drafts[group] : undefined;
  const initial = group===filter?.group ? filter : undefined;
  function edit(change:GroupDraft) {
    if(group)setDrafts(previous=>({...previous,[group]:{...previous[group],...change}}));
  }
  const from = draftFrom ?? filter?.fromDate ?? openedPeriod?.from ?? tabFrom;
  const to = draftTo ?? filter?.toDate ?? openedPeriod?.to ?? tabTo;
  const mode = draft?.mode ?? (initial ? selected : "totals");
  const dimension = draft?.dimension ?? initial?.platform ?? initial?.feature ?? "";
  const extra: Record<string, string> = draft?.extra ?? {
    ...initial?.dimensions,
    teamId: initial?.teamId ?? "",
    voucherId: initial?.voucherId ?? "",
    productId: initial?.product?.id ?? "",
    productType: initial?.product?.type ?? "EXAM",
  };
  const tRaw = useTranslations("reports");
  const canViewExams = permissions.includes("EXAM.VIEW");
  const canViewPromotions = permissions.includes("PROMOTION.VIEW");
  const needsSubjects = advancedOpen || Boolean(extra.subjectId) || Boolean(filter?.dimensions?.subjectId);
  const needsExams =
    canViewExams &&
    (advancedOpen ||
      Boolean(extra.examId) ||
      Boolean(filter?.dimensions?.examId) ||
      (group === "COMMERCE" && extra.productType !== "BUNDLE" && Boolean(extra.productId)) ||
      (filter?.product?.type !== "BUNDLE" && Boolean(filter?.product?.id)));
  const needsBundles =
    canViewExams &&
    ((group === "COMMERCE" &&
      ((advancedOpen && extra.productType === "BUNDLE") ||
        (extra.productType === "BUNDLE" && Boolean(extra.productId)))) ||
      (filter?.product?.type === "BUNDLE" && Boolean(filter?.product?.id)));
  const needsSupportTeams = group === "SUPPORT" || Boolean(filter?.teamId);
  const needsVouchers =
    canViewPromotions &&
    ((group === "COMMERCE" && (advancedOpen || Boolean(extra.voucherId))) || Boolean(filter?.voucherId));
  const versionExamId =
    extra.examId ||
    (group === "COMMERCE" && extra.productType !== "BUNDLE" ? (extra.productId ?? "") : "");
  const needsVersions =
    canViewExams &&
    Boolean(versionExamId) &&
    (advancedOpen || Boolean(extra.productVersionId) || Boolean(filter?.dimensions?.productVersionId));

  const subjectsQuery = useQuery({
    queryKey: ["report-filter-subjects", owner, locale],
    queryFn: () => fetchReportSubjects(client, locale),
    enabled: needsSubjects,
    staleTime: 60_000,
    retry: false,
  });
  const examsQuery = useQuery({
    queryKey: ["report-filter-exams", owner],
    queryFn: () => fetchReportExams(client),
    enabled: needsExams,
    staleTime: 60_000,
    retry: false,
  });
  const bundlesQuery = useQuery({
    queryKey: ["report-filter-bundles", owner],
    queryFn: () => fetchReportBundles(client),
    enabled: needsBundles,
    staleTime: 60_000,
    retry: false,
  });
  const supportTeamsQuery = useQuery({
    queryKey: ["report-filter-support-teams", owner, locale],
    queryFn: () => fetchReportSupportTeams(client, locale),
    enabled: needsSupportTeams,
    staleTime: 60_000,
    retry: false,
  });
  const vouchersQuery = useQuery({
    queryKey: ["report-filter-vouchers", owner],
    queryFn: () => fetchReportVouchers(client),
    enabled: needsVouchers,
    staleTime: 60_000,
    retry: false,
  });
  const versionsQuery = useQuery({
    queryKey: ["report-filter-versions", owner, versionExamId, locale],
    queryFn: () =>
      fetchReportExamVersions(client, versionExamId, (version, state) => {
        const base = tRaw("versionLabel", { version });
        const suffix =
          state === "SERVING"
            ? t("versionServing")
            : state === "RETIRED"
              ? t("versionRetired")
              : "";
        return suffix ? `${base} · ${suffix}` : base;
      }),
    enabled: needsVersions,
    staleTime: 60_000,
    retry: false,
  });

  const subjectOptions = useMemo(
    () => withAllOption(subjectsQuery.data ?? [], t("all"), extra.subjectId),
    [subjectsQuery.data, t, extra.subjectId],
  );
  const examOptions = useMemo(
    () => withAllOption(examsQuery.data ?? [], t("all"), extra.examId),
    [examsQuery.data, t, extra.examId],
  );
  const productOptions = useMemo(
    () =>
      withAllOption(
        extra.productType === "BUNDLE" ? (bundlesQuery.data ?? []) : (examsQuery.data ?? []),
        t("all"),
        extra.productId,
      ),
    [extra.productType, bundlesQuery.data, examsQuery.data, t, extra.productId],
  );
  const supportTeamOptions = useMemo(
    () => withAllOption(supportTeamsQuery.data ?? [], t("all")),
    [supportTeamsQuery.data, t],
  );
  const voucherOptions = useMemo(
    () => withAllOption(vouchersQuery.data ?? [], t("all"), extra.voucherId),
    [vouchersQuery.data, t, extra.voucherId],
  );
  const versionOptions = useMemo(
    () =>
      versionExamId
        ? withAllOption(versionsQuery.data ?? [], t("all"), extra.productVersionId)
        : [{ value: "", label: t("selectExamFirst"), textValue: t("selectExamFirst") }],
    [versionExamId, versionsQuery.data, t, extra.productVersionId],
  );
  const statusOptions = useMemo(
    () => [
      { value: "", label: t("all"), textValue: t("all") },
      ...REPORT_ATTEMPT_STATUSES.map((value) => ({
        value,
        label: t(value),
        textValue: `${t(value)} ${value}`,
      })),
    ],
    [t],
  );
  const resolvedFilterLabels = useMemo(() => {
    const map: Record<string, string> = {};
    const isQueryLoading = (enabled: boolean, isPending: boolean, isFetching: boolean) =>
      (enabled && isPending) || isFetching;
    const add = (
      key: string,
      id: string | undefined,
      opts: readonly { value: string; label: string }[],
      loading: boolean,
    ) => {
      if (!id) return;
      const found = opts.find((o) => o.value === id);
      map[key] = found ? found.label : loading ? t("loading") : t("unspecified");
    };
    add(
      "subjectId",
      filter?.dimensions?.subjectId,
      subjectsQuery.data ?? [],
      isQueryLoading(needsSubjects, subjectsQuery.isPending, subjectsQuery.isFetching),
    );
    add(
      "examId",
      filter?.dimensions?.examId,
      examsQuery.data ?? [],
      isQueryLoading(needsExams, examsQuery.isPending, examsQuery.isFetching),
    );
    const isBundleProduct = filter?.product?.type === "BUNDLE";
    add(
      "productId",
      filter?.product?.id,
      isBundleProduct ? (bundlesQuery.data ?? []) : (examsQuery.data ?? []),
      isBundleProduct
        ? isQueryLoading(needsBundles, bundlesQuery.isPending, bundlesQuery.isFetching)
        : isQueryLoading(needsExams, examsQuery.isPending, examsQuery.isFetching),
    );
    add(
      "teamId",
      filter?.teamId,
      supportTeamsQuery.data ?? [],
      isQueryLoading(needsSupportTeams, supportTeamsQuery.isPending, supportTeamsQuery.isFetching),
    );
    add(
      "voucherId",
      filter?.voucherId,
      vouchersQuery.data ?? [],
      isQueryLoading(needsVouchers, vouchersQuery.isPending, vouchersQuery.isFetching),
    );
    add(
      "productVersionId",
      filter?.dimensions?.productVersionId,
      versionsQuery.data ?? [],
      isQueryLoading(needsVersions, versionsQuery.isPending, versionsQuery.isFetching),
    );
    return map;
  }, [
    filter,
    t,
    needsSubjects,
    subjectsQuery.data,
    subjectsQuery.isPending,
    subjectsQuery.isFetching,
    needsExams,
    examsQuery.data,
    examsQuery.isPending,
    examsQuery.isFetching,
    needsBundles,
    bundlesQuery.data,
    bundlesQuery.isPending,
    bundlesQuery.isFetching,
    needsSupportTeams,
    supportTeamsQuery.data,
    supportTeamsQuery.isPending,
    supportTeamsQuery.isFetching,
    needsVouchers,
    vouchersQuery.data,
    vouchersQuery.isPending,
    vouchersQuery.isFetching,
    needsVersions,
    versionsQuery.data,
    versionsQuery.isPending,
    versionsQuery.isFetching,
  ]);

  const setMode=(mode:Mode)=>edit({mode});
  const setDimension=(dimension:string)=>edit({dimension});
  const setExtra=(extra:Record<string,string>)=>edit({extra});
  const denied = (e: unknown) => setIssue(failure(e));
  const go = (id: string, m: Mode) =>
    "/reports?snapshot=" + encodeURIComponent(id) + "&mode=" + m;
  const applyDraft = async () => {
    if (!group || busy) return;
    setBusy(true);
    setIssue("");
    try {
      const filter: Filter = { group, fromDate: from, toDate: to, zone };
      if (group === "COMMERCE" && dimension)
        filter.platform = dimension as Filter["platform"];
      if (group === "AI" && dimension)
        filter.feature = dimension as Filter["feature"];
      if (group === "SUPPORT" && extra.teamId)
        filter.teamId = extra.teamId;
      if (group === "COMMERCE" && extra.voucherId)
        filter.voucherId = extra.voucherId;
      if (group === "COMMERCE" && extra.productId)
        filter.product = {
          id: extra.productId,
          type: extra.productType === "BUNDLE" ? "BUNDLE" : "EXAM",
        };
      if (group === "EXAM_LEARNING" || group === "COMMERCE") {
        const dims = Object.fromEntries(
          Object.entries(extra).filter(
            ([k, v]) =>
              [
                "examId",
                "productVersionId",
                "form",
                "subjectId",
                "status",
              ].includes(k) && v,
          ),
        );
        if (Object.keys(dims).length) filter.dimensions = dims;
      }
      const id = await apply(client, filter, mode);
      if (alive.current) {
        setCursor(undefined);
        window.history.pushState(null, "", go(id, mode));
        setVersion((v) => v + 1);
      }
    } catch (e) {
      if (alive.current) denied(e);
    } finally {
      if (alive.current) setBusy(false);
    }
  };
  const result = saved.data;
  const showingRows = !!result && !busy && !issue && !saved.isFetching &&
    !saved.isError && !dict.isLoading && !dict.isError;
  return (
    <section className="flex w-full min-w-0 flex-col gap-5 text-text">
      <PageHeader title={t("title")} description={t("intro")}/>
      <Card padding="md" className="@container">
          <form aria-label={t("filters")} className="flex flex-col gap-3" onSubmit={event=>{event.preventDefault();if (fromError || toError || !from || !to || from > to) { event.currentTarget.reportValidity(); return; } void applyDraft();}}>
            {groups.length > 0 && <NavTabs aria-label={t("group")} className="w-fit max-w-full rounded-lg bg-subtle p-1 [&_ul]:m-0 [&_ul]:flex-wrap [&_ul]:overflow-visible [&_ul]:p-0">
              {groups.map(g => <NavTab key={g} asChild current={g===group} className="px-3.5 aria-[current=page]:bg-surface aria-[current=page]:shadow-sm">
                <Link scroll={false} prefetch={false} href={"/reports?" + new URLSearchParams({group:g, from, to})}
                  onClick={event => {
                    const form = event.currentTarget.closest("form");
                    if (fromError || toError || !from || !to || from > to) { event.preventDefault(); form?.reportValidity(); }
                  }}>{t(g)}</Link>
              </NavTab>)}
            </NavTabs>}
            {requestedGroup!==null && dict.isSuccess && !group && <p role="alert">{t("denied")}</p>}
            <div className={FILTER_FORM}>
              <FormField label={t("from")} className={FILTER_SELECT + " @3xl:min-w-40"}>
                {(field) => <DateField {...field} required value={from} max={to} onChange={setFrom} onValidityChange={setFromError} />}
              </FormField>
              <FormField label={t("to")} className={FILTER_SELECT + " @3xl:min-w-40"}>
                {(field) => <DateField {...field} required value={to} min={from} onChange={setTo} onValidityChange={setToError} />}
              </FormField>
              {(group==="COMMERCE"||group==="AI")&&<FilterSelect label={t(group==="AI"?"feature":"platform")}
                value={dimension} onChange={setDimension} options={[{value:"",label:t("all")},
                  ...(group==="AI"?["EXPLANATION","STRENGTH_WEAKNESS"]:["WEB","APP","UNKNOWN"]).map(value=>({value,label:t(value)}))]}/>}
              {group==="SUPPORT"&&<FilterSelect label={t("teamId")} value={extra.teamId??""}
                onChange={v=>setExtra({...extra,teamId:v})} options={supportTeamOptions} searchable
                placeholder={extra.teamId ? ((needsSupportTeams && supportTeamsQuery.isPending) || supportTeamsQuery.isFetching ? t("loading") : t("unspecified")) : undefined}/>}
              <FilterSelect label={t("level")} value={mode} onChange={v=>setMode(v as Mode)}
                options={["totals",...(group==="COMMERCE"&&permissions.includes("ORDER.VIEW")?["cash"]:[]),
                  ...(group==="SUPPORT"&&permissions.includes("SUPPORT.VIEW")?["received","resolved"]:[])].map(value=>({value,label:t(value)}))}/>
              <Button disabled={busy||(opening && !opened.isError && !tabDenied)||!group||dict.isError} type="submit">{t("apply")}</Button>
              {(group==="EXAM_LEARNING" || group==="COMMERCE") && (
                <Button type="button" variant="secondary" aria-expanded={advancedOpen} aria-controls={advancedId}
                  onClick={() => setAdvancedOpen(open => !open)}>
                  <SlidersHorizontal aria-hidden="true" />{t("dimensions")}
                  <CollapsibleChevron open={advancedOpen} />
                </Button>
              )}
            </div>
            {(group==="EXAM_LEARNING"||group==="COMMERCE")&&
              <ExpandablePanel id={advancedId} open={advancedOpen} className="border-t border-border">
                <div className={FILTER_FORM+" mt-3"}>
                  {group==="COMMERCE"&&<>
                    <FilterSelect label={t("voucherId")} value={extra.voucherId??""}
                      onChange={v=>setExtra({...extra,voucherId:v})} options={voucherOptions} searchable/>
                    <FilterSelect label={t("productType")} value={extra.productType??"EXAM"}
                      onChange={v=>setExtra({...extra,productType:v,productId:"",productVersionId:extra.examId?(extra.productVersionId??""):""})}
                      options={["EXAM","BUNDLE"].map(value=>({value,label:t(value)}))}/>
                    <FilterSelect label={t("productId")} value={extra.productId??""}
                      onChange={v=>setExtra({...extra,productId:v,productVersionId:extra.examId?(extra.productVersionId??""):""})}
                      options={productOptions} searchable/>
                  </>}
                  <FilterSelect label={t("examId")} value={extra.examId??""}
                    onChange={v=>setExtra({...extra,examId:v,productVersionId:""})} options={examOptions} searchable/>
                  <FilterSelect label={t("productVersionId")} value={extra.productVersionId??""}
                    onChange={v=>setExtra({...extra,productVersionId:v})} options={versionOptions}
                    searchable disabled={!versionExamId}/>
                  <FilterSelect label={t("subjectId")} value={extra.subjectId??""}
                    onChange={v=>setExtra({...extra,subjectId:v})} options={subjectOptions} searchable/>
                  <FilterSelect label={t("form")} value={extra.form??""} onChange={v=>setExtra({...extra,form:v})}
                    options={[{value:"",label:t("all")},...["FULL","SECTION","SUBJECT","TOPIC"].map(value=>({value,label:t(value)}))]}/>
                  <FilterSelect label={t("status")} value={extra.status??""} onChange={v=>setExtra({...extra,status:v})}
                    options={statusOptions}/>
                </div>
              </ExpandablePanel>}
          </form>
        </Card>
      <section id="report-result" tabIndex={-1} aria-label={t("applied")} className="@container min-w-0 rounded-xl border border-border bg-surface">
        <header className="flex flex-wrap items-start justify-between gap-4 border-b border-border px-5 py-5 @2xl:px-7">
          <div className="space-y-2">
            <p className="text-label font-semibold text-text-muted">{t("title")}</p>
            <h2 className="text-h1 font-semibold">{t(showingRows ? result.group : "applied")}</h2>
            {showingRows && result.summary.filter && <div className="space-y-1 text-label text-text-muted">
              <p><b>{t("period")}: </b><ReportPeriod from={result.summary.filter.fromDate} to={result.summary.filter.toDate} /> · {t(selected)}</p>
              {result.summary.asOf && <p>{t("cut")}: <ReportTime iso={result.summary.asOf} t={t} /></p>}
            </div>}
          </div>
          {snapshot && permissions.includes("REPORT.EXPORT") && !saved.isError && !dict.isError && !issue &&
            <div className="flex flex-wrap gap-2 print:hidden">
              {showingRows && selected === "totals" &&
                <Button type="button" variant="secondary" onClick={() => window.print()}><Printer aria-hidden="true" />{t("print")}</Button>}
              <ExportDialog key={snapshot + ":" + selected} client={client}
                saved={saved.isFetching || busy ? undefined : result} mode={selected} t={t}
                onFailure={denied} resolvedLabels={resolvedFilterLabels} />
            </div>}
        </header>
        <div className="space-y-5 p-5 @2xl:p-7">
        {tabDenied || issue || saved.isError || dict.isError || (opening && opened.isError) ? (
          <p role="alert">{t(tabDenied ? "denied" : issue || failure(saved.error ?? dict.error ?? opened.error))}</p>
        ) : busy || (opening && !!target) || (snapshot && saved.isFetching) || dict.isLoading ? (
          <p role="status">{t("loading")}</p>
        ) : !result || !snapshot ? (
          <div role="status" className="space-y-1 py-3">
            <h3 className="text-h3 font-semibold">{t(group ? "notPrepared" : "empty")}</h3>
            {group && <p className="text-text-muted">{t("waiting")}</p>}
          </div>
        ) : (
          <>
            <ReportRows
              saved={result}
              t={t}
              locale={locale}
            />
            {selected === "totals" && permissions.includes("REPORT.EXPORT") &&
              <PrintNote key={snapshot} t={t} />}
            {result.kind !== "totals" && result.next && (
              <Button onClick={() => setCursor(result.next!)}>
                {t("next")}
              </Button>
            )}
            <div className="flex flex-wrap items-start justify-between gap-4 border-t border-border pt-4">
              <details className="min-w-0">
                <summary className="cursor-pointer font-medium text-primary-text">{t("filters")}</summary>
                <AppliedScope saved={result} mode={selected} t={t} resolvedLabels={resolvedFilterLabels} />
              </details>
            </div>
          </>
        )}
        </div>
      </section>
    </section>
  );
}

function ReportPeriod({from,to}: {from?:string;to?:string}) {
  const date = (value?:string) => {
    if (!value) return null;
    return <time dateTime={value}>{formatDate(value) || value}</time>;
  };
  return <span>{date(from)}{to && from !== to && <> – {date(to)}</>}</span>;
}

function PrintNote({t}: {t:T}) {
  const [note,setNote] = useState("");
  const id = useId();
  return <div className="space-y-2">
    <label htmlFor={id} className="block font-semibold print:hidden">{t("comment")}</label>
    <textarea id={id} rows={2} value={note} onChange={event=>setNote(event.target.value)}
      className="block w-full resize-y rounded-md border border-border bg-surface p-3 text-text print:hidden" placeholder={t("commentHint")} />
    {note.trim() && <div className="hidden space-y-1 print:block"><h3 className="font-semibold">{t("comment")}</h3><p className="whitespace-pre-wrap wrap-anywhere">{note}</p></div>}
  </div>;
}
