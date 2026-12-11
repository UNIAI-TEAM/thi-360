"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Badge,
  Button,
  Card,
  cn,
  CollapsibleChevron,
  EmptyState,
  ExpandablePanel,
  focusRing,
  IconButton,
  ListCard,
  LiveStatus,
  Skeleton,
  StatusChip,
  StickyBar,
  Table,
  Tabs,
  TabsContent,
  TabsList,
  TabsTrigger,
  type TableCards,
} from "@thi360/ui";
import {
  ArrowDown,
  ArrowRight,
  CircleCheck,
  CircleHelp,
  CircleX,
  ClipboardCheck,
  Eye,
  Info,
  LoaderCircle,
  RefreshCw,
  SearchCheck,
  TriangleAlert,
} from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import {
  createContext,
  type CSSProperties,
  Fragment,
  type ReactNode,
  type RefObject,
  useCallback,
  useContext,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
} from "react";
import { flushSync } from "react-dom";
import {
  collectCheckIssues,
  EXTENDED_CHECK_TIME_LIMIT_SECONDS,
  groupIssues,
  type IssueGrouping,
  splitBySeverity,
} from "../check";
import { formatDisplayScore } from "../display-number";
import { withFromReview } from "../editor-tabs";
import { useExamStructure } from "../queries";
import { type DeepCheck, examSetupFingerprint, useDeepCheck, useExamCheck, useRunExamCheck } from "../review-queries";
import type {
  BlockCheck,
  CheckGroupResult,
  ExamCheckResult,
  PathCheck,
  PathCheckResult,
  PathSelectionCheck,
} from "../review-types";
import type { ExamDetail } from "../types";
import { ExamEditorActions } from "./exam-editor-actions";
import {
  CHECK_HIGHLIGHT_CLASSES,
  CHECK_SCROLL_MARGIN_CLASS,
  CollapsibleCheckSection,
  scrollToCheckTarget,
  useCheckHighlight,
} from "./exam-review-collapsible";
import { computeFindingsAttention, ExamReviewFindings } from "./exam-review-findings";
import { listingErrorCount, listingWarningCount } from "./exam-review-listing";
import {
  BLOCK_RESULT_TONE,
  domId,
  ExamName,
  IconLink,
  PathResultChip,
  PathResultIcon,
  labelBeforeName,
  richNodes,
  structureHref,
  useIssueNode,
  useIssueWithPath,
  useLookup,
  usePathNode,
} from "./exam-review-shared";

export type CheckJumpTarget = "first-error" | "unconfirmed" | "listing" | "paths" | "stale" | "empty";

export interface CheckJumpRequest {
  target: CheckJumpTarget;
  nonce: number;
}

interface ExamReviewCheckProps {
  exam: ExamDetail;
  /** Chuyển sang tab Đề xem trước và sinh đề cho đường này (`null`: giữ đường đang chọn). */
  onPreview: (pathId: string | null) => void;
  /** `false` khi tab bị che: kiểm tra kỹ ngừng hỏi kết quả, hỏi tiếp khi quay lại. */
  active?: boolean;
  /** Tự chạy kiểm tra lại một lần sau khi quay về từ thao tác "Lưu và quay lại kiểm tra" (`?recheck=1`). */
  autoRecheck?: boolean;
  onAutoRecheckStarted?: () => void;
  onBusyChange?: (busy: boolean) => void;
  /** Yêu cầu nhảy tới vị trí lỗi từ thanh công cụ (ví dụ bấm lý do khoá nút Công bố). */
  jumpRequest?: CheckJumpRequest | null;
  /** Chiều cao thanh công cụ phía trên để đồng bộ ngưỡng dính của thanh tóm tắt. */
  stickyTop?: number;
}

function countBlockingErrors(result: ExamCheckResult): number {
  const { errors } = splitBySeverity(collectCheckIssues(result));
  return errors.length + listingErrorCount(result.listingCheck);
}

export function ExamReviewCheck({
  exam,
  onPreview,
  active = true,
  autoRecheck = false,
  onAutoRecheckStarted,
  onBusyChange,
  jumpRequest = null,
  stickyTop = 0,
}: ExamReviewCheckProps) {
  const t = useTranslations("exams.review");
  // Tránh `GET /check` chạy song song và ghi đè kết quả mới của `POST /check` khi vào từ `?recheck=1`.
  const [pendingAutoRecheck, setPendingAutoRecheck] = useState(autoRecheck);
  const checkQuery = useExamCheck(exam.id, !pendingAutoRecheck);
  const runCheck = useRunExamCheck(exam.id);
  const [liveMessage, setLiveMessage] = useState("");
  const blocksRef = useRef<HTMLHeadingElement>(null);
  const emptyRunRef = useRef<HTMLButtonElement>(null);
  const [blockTab, setBlockTab] = useState<string | null>(null);
  const [blocksOpen, setBlocksOpen] = useState(false);
  const [focusFirstErrorNonce, setFocusFirstErrorNonce] = useState(0);
  const autoRecheckStartedRef = useRef(false);

  const announceDone = (result: ExamCheckResult) => {
    const count = (value: PathCheckResult) => result.paths.filter((path) => path.result === value).length;
    setLiveMessage(
      t("live.done", { valid: count("VALID"), invalid: count("INVALID"), unconfirmed: count("UNCONFIRMED") }),
    );
  };

  const handleCheckSuccess = (result: ExamCheckResult) => {
    announceDone(result);
    if (countBlockingErrors(result) > 0) {
      setFocusFirstErrorNonce((value) => value + 1);
    }
  };

  const deep = useDeepCheck(exam.id, examSetupFingerprint(exam), { active, onDone: announceDone });
  // Kiểm tra kỹ đang chạy hay vừa lỗi thì thông báo theo trạng thái; còn lại là câu của lần chạy gần nhất.
  const announcement =
    deep.phase === "running" ? t("deep.live.running") : deep.phase === "failed" ? t("deep.live.failed") : liveMessage;

  function run() {
    setLiveMessage(t("live.running"));
    runCheck.mutate(
      {},
      { onSuccess: handleCheckSuccess, onError: () => setLiveMessage(t("runError")) },
    );
  }

  useEffect(() => {
    onBusyChange?.(runCheck.isPending || deep.phase === "running");
  }, [runCheck.isPending, deep.phase, onBusyChange]);

  useEffect(() => {
    if (!autoRecheck || autoRecheckStartedRef.current) return;
    autoRecheckStartedRef.current = true;
    onAutoRecheckStarted?.();
    setLiveMessage(t("live.running"));
    runCheck.mutate(
      {},
      {
        onSuccess: handleCheckSuccess,
        onError: () => setLiveMessage(t("runError")),
        onSettled: () => setPendingAutoRecheck(false),
      },
    );
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [autoRecheck]);

  useEffect(() => {
    if (!active || !jumpRequest || jumpRequest.target !== "empty" || checkQuery.data) return;
    const button = emptyRunRef.current;
    if (!button) return;
    scrollToCheckTarget(button, "center");
    button.focus({ preventScroll: true });
  }, [active, jumpRequest, checkQuery.data]);

  function showOverlap(pathId: string) {
    flushSync(() => {
      setBlocksOpen(true);
      setBlockTab(pathId);
    });
    if (blocksRef.current) {
      scrollToCheckTarget(blocksRef.current, "start");
      blocksRef.current.focus({ preventScroll: true });
    }
  }

  let body;
  if (checkQuery.isPending || (pendingAutoRecheck && runCheck.isPending)) {
    body = (
      <div className="flex flex-col gap-4" aria-busy="true">
        <Skeleton className="h-14" />
        <Skeleton className="h-16" />
        <Skeleton className="h-64" />
      </div>
    );
  } else if (checkQuery.isError) {
    body = (
      <Card>
        <EmptyState
          headingLevel={2}
          icon={<TriangleAlert />}
          title={t("errorTitle")}
          description={t("errorDescription")}
          action={
            <Button variant="secondary" onClick={() => void checkQuery.refetch()}>
              {t("retry")}
            </Button>
          }
        />
      </Card>
    );
  } else if (!checkQuery.data) {
    body = (
      <Card id="review-check-empty">
        <EmptyState
          headingLevel={2}
          icon={<ClipboardCheck />}
          title={t("emptyTitle")}
          description={t("emptyDescription")}
          action={
            <Button ref={emptyRunRef} onClick={() => run()} loading={runCheck.isPending}>
              <ClipboardCheck />
              {t("run")}
            </Button>
          }
        />
        {runCheck.isError && <p className="text-center text-body text-danger">{t("runError")}</p>}
      </Card>
    );
  } else {
    body = (
      <CheckResultView
        exam={exam}
        result={checkQuery.data}
        running={runCheck.isPending}
        runFailed={runCheck.isError}
        deep={deep}
        onRun={run}
        onPreview={onPreview}
        onShowOverlap={showOverlap}
        onReloadCheck={() => void checkQuery.refetch()}
        reloadingCheck={checkQuery.isFetching}
        blocksRef={blocksRef}
        blockTab={blockTab}
        onBlockTabChange={setBlockTab}
        blocksOpen={blocksOpen}
        onBlocksOpenChange={setBlocksOpen}
        showActions={active}
        focusFirstErrorNonce={focusFirstErrorNonce}
        jumpRequest={active ? jumpRequest : null}
        stickyTop={stickyTop}
        onAnnounce={setLiveMessage}
      />
    );
  }

  return (
    <div className="flex flex-col gap-5">
      <LiveStatus message={announcement} />
      {body}
    </div>
  );
}

interface CheckResultViewProps {
  exam: ExamDetail;
  result: ExamCheckResult;
  running: boolean;
  runFailed: boolean;
  deep: DeepCheck;
  onRun: () => void;
  onPreview: (pathId: string | null) => void;
  onShowOverlap: (pathId: string) => void;
  /** Tải lại kết quả kiểm tra (nhóm Thông tin bán chưa tính được thì thử lại ở đây). */
  onReloadCheck: () => void;
  reloadingCheck: boolean;
  blocksRef: RefObject<HTMLHeadingElement | null>;
  blockTab: string | null;
  onBlockTabChange: (pathId: string) => void;
  blocksOpen: boolean;
  onBlocksOpenChange: (open: boolean) => void;
  /** Nút Kiểm tra lại nằm ở hàng tiêu đề của bài, chỉ khi tab Kiểm tra đang mở. */
  showActions: boolean;
  focusFirstErrorNonce: number;
  jumpRequest: CheckJumpRequest | null;
  stickyTop: number;
  onAnnounce: (message: string) => void;
}

type SectionKey = "warnings" | "listing" | "sectionStates" | "unitTable" | "paths" | "groups" | `selection:${string}`;

function CheckResultView({
  exam,
  result,
  running,
  runFailed,
  deep,
  onRun,
  onPreview,
  onShowOverlap,
  onReloadCheck,
  reloadingCheck,
  blocksRef,
  blockTab,
  onBlockTabChange,
  blocksOpen,
  onBlocksOpenChange,
  showActions,
  focusFirstErrorNonce,
  jumpRequest,
  stickyTop,
  onAnnounce,
}: CheckResultViewProps) {
  const t = useTranslations("exams.review");
  const structure = useExamStructure(exam.id);
  const combinations = useMemo(() => structure.data?.combinations ?? [], [structure.data?.combinations]);
  const highlight = useCheckHighlight();

  const rootRef = useRef<HTMLDivElement>(null);
  const summaryBarRef = useRef<HTMLElement>(null);
  const staleNoticeRef = useRef<HTMLDivElement>(null);
  const errorsSectionRef = useRef<HTMLElement>(null);
  const errorsHeadingRef = useRef<HTMLHeadingElement>(null);
  const unconfirmedSectionRef = useRef<HTMLElement>(null);
  const unconfirmedHeadingRef = useRef<HTMLHeadingElement>(null);
  const warningsSectionRef = useRef<HTMLElement>(null);
  const warningsHeadingRef = useRef<HTMLHeadingElement>(null);
  const listingSectionRef = useRef<HTMLElement>(null);
  const listingHeadingRef = useRef<HTMLHeadingElement>(null);
  const sectionStatesSectionRef = useRef<HTMLElement>(null);
  const sectionStatesHeadingRef = useRef<HTMLHeadingElement>(null);
  const unitTableSectionRef = useRef<HTMLElement>(null);
  const unitTableHeadingRef = useRef<HTMLHeadingElement>(null);
  const pathsSectionRef = useRef<HTMLElement>(null);
  const pathsHeadingRef = useRef<HTMLHeadingElement>(null);

  const [prevResult, setPrevResult] = useState(result);
  const [manualOpen, setManualOpen] = useState<Partial<Record<SectionKey, boolean>>>({});
  const [grouping, setGrouping] = useState<IssueGrouping>("subject");
  const [summaryHeight, setSummaryHeight] = useState(0);
  const [activeErrorKey, setActiveErrorKey] = useState<string | null>(null);
  const activeErrorKeyRef = useRef<string | null>(null);

  if (prevResult !== result) {
    setPrevResult(result);
    setManualOpen({});
    setActiveErrorKey(null);
  }

  useEffect(() => {
    activeErrorKeyRef.current = activeErrorKey;
  }, [activeErrorKey]);

  useEffect(() => {
    const el = summaryBarRef.current;
    if (!el || typeof ResizeObserver === "undefined") return;
    const updateHeight = () => setSummaryHeight(Math.ceil(el.getBoundingClientRect().height));
    updateHeight();
    const observer = new ResizeObserver(updateHeight);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const {
    errors,
    unconfirmed,
    warnings,
    states,
    sectionStatesAllPassed,
    unitTableAllPassed,
  } = useMemo(() => computeFindingsAttention(exam, result, combinations), [exam, result, combinations]);

  const orderedBlockingErrorKeys = useMemo(() => {
    const keys: string[] = [];
    const seen = new Set<string>();
    const push = (key: string) => {
      if (seen.has(key)) return;
      seen.add(key);
      keys.push(key);
    };
    for (const group of groupIssues(errors, grouping)) {
      for (const issue of group.issues) {
        push(`structure:${issue.key}`);
      }
    }
    for (const issue of result.listingCheck?.issues ?? []) {
      if (issue.severity === "ERROR") {
        push(`listing:${issue.key}`);
      }
    }
    return keys;
  }, [errors, grouping, result.listingCheck]);

  const listingErrors = listingErrorCount(result.listingCheck);
  const listingWarnings = listingWarningCount(result.listingCheck);
  const listingUnchecked = result.listingCheck == null;
  const totalErrors = orderedBlockingErrorKeys.length;
  const activeErrorIndex = activeErrorKey ? orderedBlockingErrorKeys.indexOf(activeErrorKey) : -1;
  const totalWarnings = warnings.length + listingWarnings;

  const scrollMarginStyle = {
    "--review-summary-height": `${summaryHeight}px`,
    "--review-scroll-margin": `calc(var(--main-pad-top, 0px) + var(--review-sticky-top, 0px) + ${summaryHeight}px + 32px)`,
  } as CSSProperties;

  const stale = result.stale || exam.check.status === "NEEDS_RECHECK";
  const deepRunning = deep.phase === "running";
  // Chưa xác nhận được ở cả đường lẫn từng cách chọn môn (đường Không hợp lệ vẫn có thể còn cách chọn chưa xác nhận).
  const hasUnconfirmed = result.paths.some(
    (path) => path.result === "UNCONFIRMED" || path.selections.some((selection) => selection.result === "UNCONFIRMED"),
  );
  const hasNotice = stale || runFailed || (hasUnconfirmed && !deepRunning);

  const validPaths = result.paths.filter((path) => path.result === "VALID").length;
  const pathsAllPassed =
    result.paths.length > 0 && result.paths.every((path) => path.result === "VALID" && path.issues.length === 0);
  const groupsAllPassed = result.groups.length > 0 && result.groups.every((group) => group.status === "PASS");
  const checkedSubjects = states?.filter((item) => item.state === "CHECKED").length ?? 0;

  const warningsOpen = manualOpen.warnings ?? false;
  const listingOpen = manualOpen.listing ?? false;
  const sectionStatesOpen = manualOpen.sectionStates ?? !sectionStatesAllPassed;
  const unitTableOpen = manualOpen.unitTable ?? !unitTableAllPassed;
  const pathsOpen = manualOpen.paths ?? !pathsAllPassed;
  const groupsOpen = manualOpen.groups ?? !groupsAllPassed;

  const setOpenFor = (key: SectionKey, open: boolean) => {
    setManualOpen((current) => ({ ...current, [key]: open }));
  };

  const focusSection = (
    sectionEl: HTMLElement | null,
    focusEl: HTMLElement | null,
  ) => {
    const scrollTarget = sectionEl ?? focusEl;
    if (!scrollTarget) return;
    scrollToCheckTarget(scrollTarget, "start");
    (focusEl ?? scrollTarget).focus({ preventScroll: true });
    highlight(scrollTarget);
  };

  const focusBlockingErrorAt = useCallback(
    (index: number) => {
      if (orderedBlockingErrorKeys.length === 0) return;
      const safeIndex =
        ((index % orderedBlockingErrorKeys.length) + orderedBlockingErrorKeys.length) %
        orderedBlockingErrorKeys.length;
      const targetKey = orderedBlockingErrorKeys[safeIndex]!;
      const items = rootRef.current?.querySelectorAll<HTMLElement>("[data-blocking-error-item]") ?? [];
      let target: HTMLElement | null = null;
      for (const item of items) {
        if (item.dataset.blockingErrorItem === targetKey) {
          target = item;
          break;
        }
      }
      if (!target) return;
      activeErrorKeyRef.current = targetKey;
      setActiveErrorKey(targetKey);
      scrollToCheckTarget(target, "center");
      target.focus({ preventScroll: true });
      highlight(target);
      onAnnounce(t("stickySummary.errorPositionLive", { current: safeIndex + 1, total: orderedBlockingErrorKeys.length }));
    },
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [orderedBlockingErrorKeys, t, onAnnounce],
  );

  const handleNextError = () => {
    const currentKey = activeErrorKeyRef.current;
    const currentIndex = currentKey ? orderedBlockingErrorKeys.indexOf(currentKey) : -1;
    focusBlockingErrorAt(currentIndex + 1);
  };

  const jumpTo = (target: "errors" | "unconfirmed" | "warnings" | "sectionStates" | "paths" | "listing" | "stale") => {
    if (target === "errors") {
      focusSection(errorsSectionRef.current, errorsHeadingRef.current);
      return;
    }
    if (target === "unconfirmed") {
      focusSection(unconfirmedSectionRef.current, unconfirmedHeadingRef.current);
      return;
    }
    if (target === "warnings") {
      flushSync(() => setOpenFor("warnings", true));
      focusSection(warningsSectionRef.current, warningsHeadingRef.current);
      return;
    }
    if (target === "sectionStates") {
      flushSync(() => setOpenFor("sectionStates", true));
      focusSection(sectionStatesSectionRef.current, sectionStatesHeadingRef.current);
      return;
    }
    if (target === "paths") {
      flushSync(() => setOpenFor("paths", true));
      focusSection(pathsSectionRef.current, pathsHeadingRef.current);
      return;
    }
    if (target === "listing") {
      if (listingErrors > 0) {
        focusSection(errorsSectionRef.current, errorsHeadingRef.current);
      } else {
        flushSync(() => setOpenFor("listing", true));
        focusSection(listingSectionRef.current, listingHeadingRef.current ?? listingSectionRef.current);
      }
      return;
    }
    if (target === "stale") {
      focusSection(staleNoticeRef.current, staleNoticeRef.current);
    }
  };

  // Sau khi bấm Kiểm tra và có lỗi chặn → tự cuộn tới lỗi đầu tiên và đặt focus; không lỗi → không cuộn.
  useEffect(() => {
    if (focusFirstErrorNonce <= 0 || totalErrors === 0) return;
    focusBlockingErrorAt(0);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [focusFirstErrorNonce]);

  // Xử lý yêu cầu nhảy từ lý do khoá nút Công bố.
  const handledJumpNonceRef = useRef(0);
  useEffect(() => {
    if (!jumpRequest || jumpRequest.nonce <= handledJumpNonceRef.current) return;
    handledJumpNonceRef.current = jumpRequest.nonce;
    if (jumpRequest.target === "first-error" && totalErrors > 0) {
      focusBlockingErrorAt(0);
    } else if (jumpRequest.target === "unconfirmed") {
      jumpTo("unconfirmed");
    } else if (jumpRequest.target === "listing") {
      jumpTo("listing");
    } else if (jumpRequest.target === "paths") {
      jumpTo("paths");
    } else if (jumpRequest.target === "stale") {
      if (totalErrors > 0) focusBlockingErrorAt(0);
      else jumpTo("stale");
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [jumpRequest]);

  return (
    <div ref={rootRef} data-testid="review-check-root" style={scrollMarginStyle} className="flex flex-col gap-5">
      {showActions && (
        <ExamEditorActions>
          {hasUnconfirmed && (
            <Button
              variant="outline"
              onClick={deep.start}
              loading={deepRunning}
              disabled={running}
              aria-label={deepRunning ? t("deep.runningLabel") : undefined}
            >
              <SearchCheck />
              {deepRunning ? t("deep.runningLabel") : t("deep.start")}
            </Button>
          )}
          <Button variant="secondary" onClick={onRun} loading={running} disabled={deepRunning}>
            <RefreshCw />
            {t("rerun")}
          </Button>
        </ExamEditorActions>
      )}

      {/* Thanh tóm tắt dính ở đầu vùng kết quả — dùng StickyBar dạng thẻ nổi, cách thanh bước phía trên 8px */}
      <StickyBar
        ref={summaryBarRef}
        role="region"
        data-testid="review-sticky-summary"
        aria-label={t("stickySummary.label")}
        padding="compact"
        topOffset={
          stickyTop > 0
            ? `calc(var(--review-sticky-top, ${stickyTop}px) + 16px)`
            : "calc(var(--review-sticky-top, 0px) + 16px)"
        }
        className="z-10"
        start={
          <div className="flex flex-wrap items-center gap-2">
            {totalErrors > 0 ? (
              <SummaryChip tone="danger" onClick={() => jumpTo("errors")}>
                <CircleX aria-hidden className="size-3.5 shrink-0" />
                <span>{t("stickySummary.blockingErrors", { count: totalErrors })}</span>
              </SummaryChip>
            ) : stale ? (
              <SummaryChip tone="warning" onClick={() => jumpTo("stale")}>
                <TriangleAlert aria-hidden className="size-3.5 shrink-0" />
                <span>{t("needsRecheckChip")}</span>
              </SummaryChip>
            ) : listingUnchecked ? (
              <SummaryChip tone="warning" onClick={() => jumpTo("listing")}>
                <TriangleAlert aria-hidden className="size-3.5 shrink-0" />
                <span>{t("stickySummary.listingUnchecked")}</span>
              </SummaryChip>
            ) : unconfirmed.length === 0 ? (
              <StatusChip tone="success">{t("stickySummary.passed")}</StatusChip>
            ) : null}

            {unconfirmed.length > 0 && (
              <SummaryChip tone="warning" onClick={() => jumpTo("unconfirmed")}>
                <CircleHelp aria-hidden className="size-3.5 shrink-0" />
                <span>{t("stickySummary.unconfirmed", { count: unconfirmed.length })}</span>
              </SummaryChip>
            )}

            {totalWarnings > 0 && (
              <SummaryChip tone="warning" onClick={() => jumpTo("warnings")}>
                <TriangleAlert aria-hidden className="size-3.5 shrink-0" />
                <span>{t("stickySummary.warnings", { count: totalWarnings })}</span>
              </SummaryChip>
            )}

            {states && states.length > 0 && (
              <SummaryChip
                tone={checkedSubjects === states.length ? "success" : "neutral"}
                onClick={() => jumpTo("sectionStates")}
              >
                {checkedSubjects === states.length && <CircleCheck aria-hidden className="size-3.5 shrink-0" />}
                <span>{t("stickySummary.subjects", { checked: checkedSubjects, total: states.length })}</span>
              </SummaryChip>
            )}

            {result.paths.length > 0 && (
              <SummaryChip
                tone={validPaths === result.paths.length ? "success" : "neutral"}
                onClick={() => jumpTo("paths")}
              >
                {validPaths === result.paths.length && <CircleCheck aria-hidden className="size-3.5 shrink-0" />}
                <span>{t("stickySummary.paths", { valid: validPaths, total: result.paths.length })}</span>
              </SummaryChip>
            )}
          </div>
        }
        end={
          totalErrors > 0 ? (
            <>
              {activeErrorIndex >= 0 && (
                <span className="text-caption font-medium text-text-muted tabular-nums" aria-hidden="true">
                  {activeErrorIndex + 1}/{totalErrors}
                </span>
              )}
              <Button type="button" variant="secondary" size="sm" onClick={handleNextError}>
                {t("stickySummary.nextError")}
                <ArrowDown aria-hidden />
              </Button>
            </>
          ) : undefined
        }
      />

      {hasNotice && (
        <div
          id="review-stale-notice"
          ref={staleNoticeRef}
          tabIndex={-1}
          className={cn(CHECK_SCROLL_MARGIN_CLASS, "rounded-lg outline-hidden", CHECK_HIGHLIGHT_CLASSES)}
        >
          <Card padding="md" className="flex flex-col gap-1.5">
            {stale && (
              <div className="flex flex-wrap items-start gap-2 text-body text-warning">
                <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
                <StatusChip tone="warning">{t("needsRecheckChip")}</StatusChip>
                <span>{result.invalidReason ? t(`staleReason.${result.invalidReason}`) : t("stale")}</span>
              </div>
            )}
            {runFailed && <p className="m-0 text-body text-danger">{t("runError")}</p>}
            {hasUnconfirmed && !deepRunning && (
              <p className="m-0 flex items-start gap-2 text-body text-text-secondary">
                <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
                <span>{t("deep.hint", { seconds: EXTENDED_CHECK_TIME_LIMIT_SECONDS })}</span>
              </p>
            )}
          </Card>
        </div>
      )}
      <DeepCheckStatus deep={deep} />

      <ExamReviewFindings
        exam={exam}
        result={result}
        grouping={grouping}
        onGroupingChange={setGrouping}
        onReloadListing={onReloadCheck}
        reloadingListing={reloadingCheck}
        warningsOpen={warningsOpen}
        onWarningsOpenChange={(open) => setOpenFor("warnings", open)}
        listingOpen={listingOpen}
        onListingOpenChange={(open) => setOpenFor("listing", open)}
        sectionStatesOpen={sectionStatesOpen}
        onSectionStatesOpenChange={(open) => setOpenFor("sectionStates", open)}
        unitTableOpen={unitTableOpen}
        onUnitTableOpenChange={(open) => setOpenFor("unitTable", open)}
        errorsSectionRef={errorsSectionRef}
        errorsHeadingRef={errorsHeadingRef}
        unconfirmedSectionRef={unconfirmedSectionRef}
        unconfirmedHeadingRef={unconfirmedHeadingRef}
        warningsSectionRef={warningsSectionRef}
        warningsHeadingRef={warningsHeadingRef}
        listingSectionRef={listingSectionRef}
        listingHeadingRef={listingHeadingRef}
        sectionStatesSectionRef={sectionStatesSectionRef}
        sectionStatesHeadingRef={sectionStatesHeadingRef}
        unitTableSectionRef={unitTableSectionRef}
        unitTableHeadingRef={unitTableHeadingRef}
      />

      <PathsSection
        exam={exam}
        result={result}
        checking={running}
        deep={deep}
        onPreview={onPreview}
        onShowOverlap={onShowOverlap}
        allPassed={pathsAllPassed}
        open={pathsOpen}
        onOpenChange={(open) => setOpenFor("paths", open)}
        headingRef={pathsHeadingRef}
        sectionRef={pathsSectionRef}
      />
      {result.paths
        .filter((path) => path.selections.length > 0)
        .map((path) => {
          const selectionKey: SectionKey = `selection:${path.pathId}`;
          const selectionAllPassed = path.selections.every(
            (selection) => selection.result === "VALID" && selection.issues.length === 0,
          );
          const selectionOpen = manualOpen[selectionKey] ?? !selectionAllPassed;
          return (
            <SelectionsSection
              key={path.pathId}
              exam={exam}
              path={path}
              allPassed={selectionAllPassed}
              open={selectionOpen}
              onOpenChange={(open) => setOpenFor(selectionKey, open)}
            />
          );
        })}
      <GroupsSection
        exam={exam}
        result={result}
        allPassed={groupsAllPassed}
        open={groupsOpen}
        onOpenChange={(open) => setOpenFor("groups", open)}
      />
      <BlocksSection
        exam={exam}
        result={result}
        headingRef={blocksRef}
        value={blockTab}
        onValueChange={onBlockTabChange}
        open={blocksOpen}
        onOpenChange={onBlocksOpenChange}
      />

      {/* "Quay lại" nằm ở hàng thao tác dính đầu bước 4 (UNI-2876). */}
      <div className="flex flex-wrap items-center justify-end gap-2">
        <Button variant="outline" onClick={() => onPreview(null)}>
          <Eye />
          {t("toPreview")}
        </Button>
      </div>
    </div>
  );
}

const SUMMARY_CHIP_TONES = {
  danger: "border-danger/40 bg-danger-bg text-danger hover:border-danger/70",
  warning: "border-warning/40 bg-warning-bg text-warning hover:border-warning/70",
  success: "border-success/35 bg-success-bg text-success hover:border-success/65",
  neutral: "border-border bg-subtle text-text-secondary hover:border-border-strong hover:text-text",
} as const;

function SummaryChip({
  tone,
  onClick,
  children,
}: {
  tone: keyof typeof SUMMARY_CHIP_TONES;
  onClick: () => void;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className={cn(
        "inline-flex h-8 items-center gap-1.5 rounded-full border px-3 text-caption font-semibold whitespace-nowrap tabular-nums press-scale",
        SUMMARY_CHIP_TONES[tone],
        focusRing,
      )}
    >
      {children}
    </button>
  );
}

/** Kiểm tra kỹ chạy nền: đang chạy (kết quả cũ còn hiện bên dưới tới khi xong) hoặc lỗi kèm thử lại. */
function DeepCheckStatus({ deep }: { deep: DeepCheck }) {
  const t = useTranslations("exams.review.deep");
  if (deep.phase === "idle") return null;
  if (deep.phase === "running") {
    return (
      <Card padding="md" className="flex items-start gap-3" aria-busy="true">
        <LoaderCircle
          aria-hidden
          className="mt-0.5 size-5 shrink-0 animate-spin text-text-secondary motion-reduce:animate-[spin_6s_linear_infinite]"
        />
        <div className="flex min-w-0 flex-col gap-0.5">
          <p className="m-0 font-semibold text-text">{t("running.title")}</p>
          <p className="m-0 text-body text-text-secondary">
            {t("running.description", { seconds: EXTENDED_CHECK_TIME_LIMIT_SECONDS })}
          </p>
        </div>
      </Card>
    );
  }
  return (
    <div className="flex flex-wrap items-start justify-between gap-3 rounded-lg border border-danger/30 bg-danger-bg p-4">
      <div className="flex min-w-0 items-start gap-3">
        <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-danger" />
        <div className="flex min-w-0 flex-col gap-0.5">
          <p className="m-0 font-semibold text-text">{t("failed.title")}</p>
          <p className="m-0 text-body text-text-secondary">
            {t(deep.errorCode === "CHECK_RUN_ABANDONED" ? "failed.abandoned" : "failed.generic")}
          </p>
        </div>
      </div>
      <Button variant="secondary" onClick={deep.start}>
        <RefreshCw />
        {t("failed.retry")}
      </Button>
    </div>
  );
}

function SelectionsSection({
  exam,
  path,
  allPassed,
  open,
  onOpenChange,
}: {
  exam: ExamDetail;
  path: PathCheck;
  allPassed: boolean;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const t = useTranslations("exams.review.selections");
  const tReview = useTranslations("exams.review");
  const tFindings = useTranslations("exams.review.findings");
  const lookup = useLookup();
  const issueNode = useIssueNode(exam, true);
  const pathNode = usePathNode(exam.id);
  const choice = path.choices.find((item) => item.kind === "SUBJECT_CHOICE");
  const option = exam.parts
    .find((part) => part.id === choice?.partId)
    ?.options.find((item) => item.id === choice?.optionId);
  const counts = option?.countsByPick ?? [];
  const tally = (value: PathCheckResult) => path.selections.filter((selection) => selection.result === value).length;
  const titleId = `review-selections-${path.pathId}`;

  const { columns, cards } = useMemo(() => {
    const picked = (selection: PathSelectionCheck) =>
      selection.subjectCodes.map((code, index) => `${lookup.subject(code)} ${selection.counts[index] ?? ""}`).join(" · ");
    const issueCell = (selection: PathSelectionCheck) => {
      const unique = [...new Map(selection.issues.map((issue) => [issue.key, issue])).values()];
      if (unique.length === 0) return <span className="text-text-muted">{tReview("noIssue")}</span>;
      return (
        <span className={selection.result === "INVALID" ? "text-danger" : "text-text-secondary"}>
          {issueNode(unique[0]!)}
          {unique.length > 1 && <> {tReview("moreIssues", { count: unique.length - 1 })}</>}
        </span>
      );
    };
    const columns: ColumnDef<PathSelectionCheck>[] = [
      {
        id: "subjects",
        header: t("columns.subjects"),
        cell: ({ row }) => <span className="block min-w-56 font-semibold text-text tabular-nums">{picked(row.original)}</span>,
      },
      {
        id: "result",
        header: t("columns.result"),
        cell: ({ row }) => <PathResultChip result={row.original.result} />,
      },
      {
        id: "issue",
        header: t("columns.issue"),
        cell: ({ row }) => <div className="min-w-56">{issueCell(row.original)}</div>,
      },
    ];
    const cards: TableCards<PathSelectionCheck> = {
      render: (selection) => (
        <ListCard title={picked(selection)} status={<PathResultChip result={selection.result} />}>
          <p className="text-body">{issueCell(selection)}</p>
        </ListCard>
      ),
    };
    return { columns, cards };
  }, [t, tReview, lookup, issueNode]);

  return (
    <CollapsibleCheckSection
      id={`review-selections-section-${path.pathId}`}
      titleId={titleId}
      tone={allPassed ? "success" : "neutral"}
      title={richNodes(t, "title", { path: pathNode(path) })}
      summary={allPassed ? t("allValidSummary", { count: path.selections.length }) : undefined}
      open={open}
      onOpenChange={onOpenChange}
      expandLabel={tFindings("viewDetails")}
      collapseLabel={tFindings("collapseDetails")}
    >
      <div className="flex flex-col gap-3">
        <div>
          <p className="m-0 text-body text-text-muted">
            {t("summary", {
              total: path.selections.length,
              valid: tally("VALID"),
              invalid: tally("INVALID"),
              unconfirmed: tally("UNCONFIRMED"),
            })}
          </p>
          {option?.chooseSubjects && counts.length > 0 && (
            <p className="mt-1 mb-0 flex items-start gap-2 text-body text-text-muted">
              <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
              {t("rule", { choose: option.chooseSubjects, high: Math.max(...counts), low: Math.min(...counts) })}
            </p>
          )}
        </div>
        <Card padding="none" className="overflow-hidden border-0 shadow-none">
          <Table
            aria-label={t("tableLabel")}
            aria-labelledby={titleId}
            columns={columns}
            data={path.selections}
            getRowId={(selection) => `${selection.subjectCodes.join("+")}:${selection.counts.join("/")}`}
            empty={<EmptyState headingLevel={3} title={t("empty")} />}
            cards={cards}
          />
        </Card>
      </div>
    </CollapsibleCheckSection>
  );
}

/** Dòng phụ của một đường: số câu, thời gian; đường Khoa học nêu số bộ môn và số trường hợp; tổ hợp nêu số câu từng môn. */
function usePathSub() {
  const t = useTranslations("exams.review");
  return useCallback(
    (path: PathCheck) => {
      const base = t("paths.sub", {
        questions: path.totalQuestions,
        minutes: path.totalMinutes,
      });
      if (path.selections.length > 0) {
        const picks = new Set(path.selections.map((selection) => selection.subjectCodes.join())).size;
        return `${base} · ${t("paths.subSelections", { picks, cases: path.selections.length })}`;
      }
      const optionIds = new Set(path.choices.map((choice) => choice.optionId));
      const perSection = new Map<string, number>();
      for (const block of path.blocks) {
        if (block.optionId && optionIds.has(block.optionId)) {
          perSection.set(block.sectionId, (perSection.get(block.sectionId) ?? 0) + block.required);
        }
      }
      const split = perSection.size > 1 ? [...perSection.values()].join("–") : "";
      return split ? `${base} · ${split}` : base;
    },
    [t],
  );
}

interface PathActionsValue {
  examId: string;
  deep: DeepCheck;
  /** `true` khi lần kiểm tra thường đang chạy: Kiểm tra kỹ tắt để hai lần chạy không ghi đè cùng khóa kết quả. */
  checking: boolean;
  onPreview: (pathId: string | null) => void;
  onShowOverlap: (pathId: string) => void;
}

const PathActionsContext = createContext<PathActionsValue | null>(null);

/** Thao tác theo kết quả của một đường: xem trước (hợp lệ), đến dòng ma trận (không hợp lệ), kiểm tra kỹ (chưa xác nhận). */
function PathActions({ path }: { path: PathCheck }) {
  const t = useTranslations("exams.review");
  const context = useContext(PathActionsContext);
  const selfId = useId();
  if (!context) return null;
  const { examId, deep, checking, onPreview, onShowOverlap } = context;
  // Nhãn giao diện lấy `aria-label`, tên đường lấy từ ô tên đang hiện (trong `ExamName`): ghép bằng `aria-labelledby`.
  const labelled = { id: selfId, "aria-labelledby": `${selfId} ${pathNameId(path.pathId)}` };
  if (path.result === "VALID") {
    return (
      <IconButton
        {...labelled}
        icon={<Eye />}
        aria-label={labelBeforeName(t, "paths.previewAria", "path")}
        tooltip={t("paths.previewTooltip")}
        onClick={() => onPreview(path.pathId)}
      />
    );
  }
  if (path.result === "INVALID") {
    const blockId = path.issues.find((issue) => issue.blockId)?.blockId ?? null;
    return (
      <Button asChild variant="link" size="sm">
        <Link {...labelled} href={withFromReview(structureHref(examId, blockId))} aria-label={labelBeforeName(t, "paths.fixAria", "path")}>
          {t("paths.fix")}
          <ArrowRight />
        </Link>
      </Button>
    );
  }
  const running = deep.phase === "running";
  return (
    <div className="flex flex-col items-start gap-1">
      <Button
        variant="secondary"
        size="sm"
        onClick={deep.start}
        loading={running}
        disabled={checking}
        {...(running
          ? { "aria-label": t("deep.runningLabel") }
          : { ...labelled, "aria-label": labelBeforeName(t, "paths.deepAria", "path") })}
      >
        {running ? t("deep.runningLabel") : t("deep.start")}
      </Button>
      <Button variant="link" size="sm" onClick={() => onShowOverlap(path.pathId)}>
        {t("paths.viewOverlap")}
      </Button>
    </div>
  );
}

/** id của ô tên đường trong bảng Kết quả theo đường: các nút thao tác của dòng lấy tên từ đây. */
function pathNameId(pathId: string): string {
  return domId("review-path-name", pathId);
}

function PathsSection({
  exam,
  result,
  checking,
  deep,
  onPreview,
  onShowOverlap,
  allPassed,
  open,
  onOpenChange,
  headingRef,
  sectionRef,
}: {
  exam: ExamDetail;
  result: ExamCheckResult;
  checking: boolean;
  deep: DeepCheck;
  onPreview: (pathId: string | null) => void;
  onShowOverlap: (pathId: string) => void;
  allPassed: boolean;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  headingRef?: RefObject<HTMLHeadingElement | null>;
  sectionRef?: RefObject<HTMLElement | null>;
}) {
  const t = useTranslations("exams.review");
  const tFindings = useTranslations("exams.review.findings");
  const pathNode = usePathNode(exam.id);
  const pathSub = usePathSub();
  const issueNode = useIssueNode(exam, true);
  const partsList = [...exam.parts]
    .sort((a, b) => a.order - b.order)
    .map((part) => part.order)
    .join(", ");
  // Thao tác đọc trạng thái chạy và các hàm gọi lại qua context, để cột của bảng giữ nguyên giữa các lần render:
  // bảng dựng lại ô mỗi khi định nghĩa cột đổi, nút đang được focus sẽ mất focus.
  const actionsValue = useMemo(
    () => ({ examId: exam.id, deep, checking, onPreview, onShowOverlap }),
    [exam.id, deep, checking, onPreview, onShowOverlap],
  );

  const { columns, cards } = useMemo(() => {
    const issueCell = (path: PathCheck) => {
      const unique = [...new Map(path.issues.map((issue) => [issue.key, issue])).values()];
      if (unique.length === 0) return <span className="text-text-muted">{t("noIssue")}</span>;
      return (
        <span className={path.result === "INVALID" ? "text-danger" : "text-text-secondary"}>
          {issueNode(unique[0]!)}
          {unique.length > 1 && <> {t("moreIssues", { count: unique.length - 1 })}</>}
        </span>
      );
    };

    const columns: ColumnDef<PathCheck>[] = [
      {
        id: "path",
        header: t("paths.columns.path"),
        cell: ({ row }) => (
          <div className="flex min-w-48 flex-col">
            <span id={pathNameId(row.original.pathId)} className="font-semibold text-text">
              {pathNode(row.original)}
            </span>
            <span className="text-caption text-text-muted">{pathSub(row.original)}</span>
          </div>
        ),
      },
      {
        id: "parts",
        header: t("paths.columns.parts"),
        cell: () => <span className="whitespace-nowrap">{t("paths.partsValue", { list: partsList })}</span>,
      },
      {
        id: "result",
        header: t("paths.columns.result"),
        cell: ({ row }) => <PathResultChip result={row.original.result} />,
      },
      {
        id: "issue",
        header: t("paths.columns.issue"),
        cell: ({ row }) => <div className="min-w-56">{issueCell(row.original)}</div>,
      },
      {
        id: "actions",
        header: t("paths.columns.actions"),
        cell: ({ row }) => <PathActions path={row.original} />,
      },
    ];

    const cards: TableCards<PathCheck> = {
      render: (path) => (
        <ListCard
          title={
            <span id={pathNameId(path.pathId)} className="line-clamp-2">
              {pathNode(path)}
            </span>
          }
          caption={pathSub(path)}
          status={<PathResultChip result={path.result} />}
          actions={path.result === "VALID" ? <PathActions path={path} /> : undefined}
        >
          <p className="text-body">{issueCell(path)}</p>
          {path.result !== "VALID" && (
            <div className="relative z-1">
              <PathActions path={path} />
            </div>
          )}
        </ListCard>
      ),
    };
    return { columns, cards };
  }, [t, pathNode, pathSub, issueNode, partsList]);

  return (
    <CollapsibleCheckSection
      id="review-paths"
      titleId="review-paths-title"
      tone={allPassed ? "success" : "neutral"}
      title={t("paths.title")}
      summary={allPassed ? t("paths.allValidSummary", { count: result.paths.length }) : undefined}
      open={open}
      onOpenChange={onOpenChange}
      expandLabel={tFindings("viewDetails")}
      collapseLabel={tFindings("collapseDetails")}
      headingRef={headingRef}
      sectionRef={sectionRef}
    >
      <div className="flex flex-col gap-3">
        <p className="m-0 text-body text-text-muted">{t("paths.description")}</p>
        <Card padding="none" className="overflow-hidden border-0 shadow-none">
          <PathActionsContext value={actionsValue}>
            <Table
              aria-label={t("paths.tableLabel", { count: result.paths.length })}
              columns={columns}
              data={result.paths}
              getRowId={(path) => path.pathId}
              empty={<EmptyState headingLevel={3} title={t("paths.empty")} />}
              cards={cards}
            />
          </PathActionsContext>
        </Card>
      </div>
    </CollapsibleCheckSection>
  );
}

function GroupsSection({
  exam,
  result,
  allPassed,
  open,
  onOpenChange,
}: {
  exam: ExamDetail;
  result: ExamCheckResult;
  allPassed: boolean;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const t = useTranslations("exams.review");
  const tFindings = useTranslations("exams.review.findings");
  const format = useFormatter();
  const issueWithPath = useIssueWithPath(result.paths, exam, true);
  const first = result.paths[0];

  const passText = (group: CheckGroupResult) =>
    t(`groups.pass.${group.group}`, {
      parts: result.partCount,
      paths: result.paths.length,
      questions: first?.totalQuestions ?? exam.totalQuestions,
      minutes: first?.totalMinutes ?? exam.durationMinutes,
      points: formatDisplayScore(format, result.totalPoints),
      scale: formatDisplayScore(format, exam.maxScore ?? 0),
      hasScale: exam.maxScore === null ? "no" : "yes",
    });

  return (
    <CollapsibleCheckSection
      id="review-groups"
      titleId="review-groups-title"
      tone={allPassed ? "success" : "neutral"}
      title={t("groups.title")}
      summary={allPassed ? t("groups.allValidSummary", { count: result.groups.length }) : undefined}
      open={open}
      onOpenChange={onOpenChange}
      expandLabel={tFindings("viewDetails")}
      collapseLabel={tFindings("collapseDetails")}
    >
      <ul className="@container m-0 grid list-none grid-cols-[repeat(auto-fill,minmax(min(22rem,100%),1fr))] gap-3 p-0">
        {result.groups.map((group) => {
          const tone: PathCheckResult =
            group.status === "PASS" ? "VALID" : group.status === "FAIL" ? "INVALID" : "UNCONFIRMED";
          return (
            <li key={group.group} className="flex items-start gap-3 rounded-lg border border-border bg-surface p-4">
              <PathResultIcon result={tone} className="mt-0.5 size-[18px] shrink-0" />
              <div className="flex min-w-0 flex-col gap-1">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-semibold text-text">{t(`groups.name.${group.group}`)}</span>
                  <StatusChip
                    tone={group.status === "PASS" ? "success" : group.status === "FAIL" ? "danger" : "warning"}
                  >
                    {group.status === "PASS" ? t("groups.passed") : t("groups.issues", { count: group.issues.length })}
                  </StatusChip>
                </div>
                <p className="m-0 text-body text-text-secondary">
                  {group.issues.length ? issueWithPath(group.issues[0]!) : passText(group)}
                </p>
                {group.issues.length > 1 && (
                  <p className="m-0 text-caption text-text-muted">{t("moreIssues", { count: group.issues.length - 1 })}</p>
                )}
              </div>
            </li>
          );
        })}
      </ul>
    </CollapsibleCheckSection>
  );
}

function BlocksSection({
  exam,
  result,
  headingRef,
  value,
  onValueChange,
  open,
  onOpenChange,
}: {
  exam: ExamDetail;
  result: ExamCheckResult;
  headingRef: RefObject<HTMLHeadingElement | null>;
  value: string | null;
  onValueChange: (pathId: string) => void;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const t = useTranslations("exams.review");
  const pathNode = usePathNode(exam.id);
  const defaultTab = (result.paths.find((path) => path.result !== "VALID") ?? result.paths[0])?.pathId ?? "";
  const active = value && result.paths.some((path) => path.pathId === value) ? value : defaultTab;

  return (
    <section aria-labelledby="review-blocks-title" className="flex flex-col gap-3">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2
            id="review-blocks-title"
            ref={headingRef}
            tabIndex={-1}
            className={cn(CHECK_SCROLL_MARGIN_CLASS, "text-h3 font-bold text-text outline-hidden")}
          >
            {t("blocks.title")}
          </h2>
          <p className="text-body text-text-muted">{t("blocks.description")}</p>
        </div>
        <Button
          type="button"
          variant="secondary"
          size="sm"
          aria-expanded={open}
          aria-controls="review-blocks-panel"
          onClick={() => onOpenChange(!open)}
        >
          {t(open ? "blocks.collapse" : "blocks.expand")}
          <CollapsibleChevron open={open} />
        </Button>
      </div>
      <ExpandablePanel id="review-blocks-panel" open={open}>
        <Tabs value={active} onValueChange={onValueChange}>
          <TabsList aria-label={t("blocks.tabsLabel")}>
            {result.paths.map((path) => (
              <TabsTrigger key={path.pathId} value={path.pathId} className="gap-1.5">
                {path.result !== "VALID" && <PathResultIcon result={path.result} className="size-3.5 shrink-0" />}
                {pathNode(path)}
                {path.result !== "VALID" && <span className="sr-only">{`: ${t(`result.${path.result}`)}`}</span>}
              </TabsTrigger>
            ))}
          </TabsList>
          {result.paths.map((path) => (
            <TabsContent key={path.pathId} value={path.pathId}>
              <BlockTable exam={exam} path={path} />
            </TabsContent>
          ))}
        </Tabs>
      </ExpandablePanel>
    </section>
  );
}

/** Tên khối: tên môn theo danh mục ở ngoài, tên khối của mẫu là nội dung đề. `id`: để nút thao tác của dòng lấy làm tên. */
function BlockName({ block, id }: { block: BlockCheck; id?: string }) {
  const lookup = useLookup();
  return (
    <span id={id}>
      {lookup.subject(block.subjectCode)} · <ExamName>{block.blockName}</ExamName>
    </span>
  );
}

function BlockLocation({ examId, block, nameId }: { examId: string; block: BlockCheck; nameId: string }) {
  const t = useTranslations("exams.review");
  const selfId = useId();
  const href = structureHref(examId, block.blockId);
  if (block.result === "NOT_FOUND") {
    return (
      <Button asChild variant="link" size="sm">
        <Link
          id={selfId}
          href={href}
          aria-label={labelBeforeName(t, "blocks.fixAria", "block")}
          aria-labelledby={`${selfId} ${nameId}`}
        >
          {t("paths.fix")}
          <ArrowRight />
        </Link>
      </Button>
    );
  }
  return (
    <IconLink
      href={href}
      label={labelBeforeName(t, "blocks.openAria", "block")}
      nameId={nameId}
      tooltip={t("blocks.openTooltip")}
      icon={<ArrowRight />}
    />
  );
}

function BlockTable({ exam, path }: { exam: ExamDetail; path: PathCheck }) {
  const t = useTranslations("exams.review");
  const format = useFormatter();
  const issueNode = useIssueNode(exam, true);

  const { columns, cards } = useMemo(() => {
    const required = (block: BlockCheck) =>
      block.setCount !== null && block.setSize !== null
        ? t("blocks.requiredSets", {
            questions: block.required,
            sets: block.setCount,
            size: block.setSize,
          })
        : format.number(block.required);
    const source = (block: BlockCheck) =>
      block.availableSets !== null
        ? t("blocks.sourceSets", { count: block.availableSets })
        : format.number(block.available);
    const issue = (block: BlockCheck) =>
      block.issues.length ? (
        <span className={block.result === "NOT_FOUND" ? "text-danger" : "text-text-secondary"}>
          {block.issues.map((item, index) => (
            <Fragment key={item.key}>
              {index > 0 && " "}
              {issueNode(item)}
            </Fragment>
          ))}
        </span>
      ) : (
        <span className="text-text-muted">{t("noIssue")}</span>
      );
    const nameId = (block: BlockCheck) => domId("review-block-name", path.pathId, block.blockId);
    const location = (block: BlockCheck) => <BlockLocation examId={exam.id} block={block} nameId={nameId(block)} />;
    const chip = (block: BlockCheck) => (
      <StatusChip tone={BLOCK_RESULT_TONE[block.result]}>{t(`blocks.result.${block.result}`)}</StatusChip>
    );

    const columns: ColumnDef<BlockCheck>[] = [
      {
        id: "block",
        header: t("blocks.columns.block"),
        cell: ({ row }) => (
          <span className="flex min-w-44 flex-col">
            <span className="text-caption text-text-muted">{t("blocks.part", { order: row.original.partOrder })}</span>
            <span className="font-semibold text-text">
              <BlockName block={row.original} id={nameId(row.original)} />
            </span>
            {row.original.questionType === "ESSAY" && (
              <Badge className="mt-1 w-fit">{t("blocks.manualGrading")}</Badge>
            )}
          </span>
        ),
      },
      {
        id: "required",
        header: () => <span className="block text-right">{t("blocks.columns.required")}</span>,
        cell: ({ row }) => <span className="block text-right whitespace-nowrap">{required(row.original)}</span>,
      },
      {
        id: "source",
        header: () => <span className="block text-right">{t("blocks.columns.source")}</span>,
        cell: ({ row }) => <span className="block text-right whitespace-nowrap">{source(row.original)}</span>,
      },
      {
        id: "result",
        header: t("blocks.columns.result"),
        cell: ({ row }) => chip(row.original),
      },
      {
        id: "issue",
        header: t("blocks.columns.issue"),
        cell: ({ row }) => <div className="min-w-56">{issue(row.original)}</div>,
      },
      {
        id: "location",
        header: t("blocks.columns.location"),
        cell: ({ row }) => location(row.original),
      },
    ];

    const cards: TableCards<BlockCheck> = {
      render: (block) => (
        <ListCard
          title={
            <span className="line-clamp-2">
              <BlockName block={block} id={nameId(block)} />
            </span>
          }
          caption={t("blocks.part", { order: block.partOrder })}
          status={chip(block)}
          actions={block.result === "NOT_FOUND" ? undefined : location(block)}
          meta={[
            { label: t("blocks.columns.required"), value: required(block) },
            { label: t("blocks.columns.source"), value: source(block) },
          ]}
        >
          {block.issues.length > 0 && <p className="text-body">{issue(block)}</p>}
          {block.result === "NOT_FOUND" && <div className="relative z-1">{location(block)}</div>}
        </ListCard>
      ),
    };
    return { columns, cards };
  }, [t, format, issueNode, exam.id, path.pathId]);

  return (
    <Card padding="none" className="overflow-hidden">
      <Table
        aria-label={t("blocks.tableLabel")}
        columns={columns}
        data={path.blocks}
        getRowId={(block) => block.blockId}
        empty={<EmptyState headingLevel={3} title={t("blocks.empty")} />}
        cards={cards}
      />
    </Card>
  );
}
