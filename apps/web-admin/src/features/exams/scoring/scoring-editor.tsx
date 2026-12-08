"use client";

import { Button, Card, notify, StatusChip, type StatusTone } from "@thi360/ui";
import { ArrowLeft, ArrowRight, CircleAlert, Lock, PenLine, RotateCcw, Save } from "lucide-react";
import Link from "next/link";
import { useFormatter, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { useUnsavedChangesGuard } from "@/features/shell/unsaved-changes-guard";
import { getErrorStatus } from "@/lib/api/query-client";
import { EditorStepToolbar } from "../components/editor-step-toolbar";
import { ExamDraftLeaveDialog } from "../components/exam-draft-leave-dialog";
import { reviewHref } from "../components/exam-review-shared";
import { formatDisplayScore } from "../display-number";
import { examTabHref, isFromReview, reviewReturnHref } from "../editor-tabs";
import { ExamsApiError } from "../errors";
import type { ExamDetail } from "../types";
import {
  blocksPublish,
  draftOf,
  effectiveRuleOf,
  examTotalOf,
  groupRows,
  isDraftDirty,
  liveRow,
  requestRows,
  withRowReviewed,
  withRowRule,
  withScopeRule,
  type LiveRow,
} from "./model";
import { useSaveExamScoring } from "./queries";
import { RestoreDialog, type RestoreTarget } from "./restore-dialog";
import { RuleEditorDialog, type RuleEditorTarget } from "./rule-editor-dialog";
import { ruleSummary } from "./rule-summary";
import { ScoringSettingsCard } from "./scoring-settings-card";
import { ScoringTrialCard } from "./scoring-trial-card";
import type { ExamScoring, ScoringDraft, ScoringIssue, ScoringRow } from "./types";

type SubmitIntent = "continue" | "review" | "exit" | "leave" | "save";

interface ScoringEditorProps {
  exam: ExamDetail;
  scoring: ExamScoring;
  canEdit: boolean;
  onConflict: () => void;
  onSaved: () => void;
}

type EditTarget =
  | { kind: "row"; row: ScoringRow }
  | { kind: "scope"; partId: string; sectionId: string | null; title: string }
  | { kind: "exam" };

export function ScoringEditor({ exam, scoring, canEdit, onConflict, onSaved }: ScoringEditorProps) {
  const t = useTranslations("exams.scoring");
  const format = useFormatter();
  const n = (value: number) => formatDisplayScore(format, value);
  const saved = useMemo(() => draftOf(scoring), [scoring]);
  const [draft, setDraft] = useState<ScoringDraft>(saved);
  const [fromReview] = useState(() => (typeof window !== "undefined" ? isFromReview(window.location.search) : false));
  const [editing, setEditing] = useState<EditTarget | null>(null);
  const [restoring, setRestoring] = useState<RestoreTarget | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [rowErrors, setRowErrors] = useState<ReadonlySet<string>>(new Set());
  const [leaveError, setLeaveError] = useState<string | null>(null);
  const [intent, setIntent] = useState<SubmitIntent>("continue");
  const save = useSaveExamScoring(exam.id);
  const dirty = canEdit && isDraftDirty(draft, saved);
  const guard = useUnsavedChangesGuard(dirty);

  const lives = scoring.rows.map((row) => liveRow(draft, row, saved));
  const liveById = new Map(lives.map((live) => [live.row.blockId, live]));
  // Tính ngay trên màn hình theo cùng quy tắc với máy chủ; bài có phương án tự chọn lấy phương án lớn nhất.
  const examTotal = examTotalOf(lives);
  const blockingRows = lives.filter((live) => blocksPublish(live, scoring.issues, dirty));
  const reviewRows = lives.filter((live) => !live.row.omitted && live.needsReview);
  const confirmRows = lives.filter((live) => live.row.basis === "NEEDS_CONFIRMATION" || live.rule?.mode === "QUESTION_POINTS");
  const parts = groupRows(scoring.rows);
  const examIssues = scoring.issues.filter((issue) => !issue.blockId);

  const navigate = (next: SubmitIntent, didSave: boolean, leaveHref: string | null) => {
    if (next === "save") return;
    if (next === "leave") {
      if (leaveHref) guard.leaveTo(leaveHref);
      else guard.leave();
      return;
    }
    if (next === "exit") guard.leaveTo("/exams");
    else if (next === "review") guard.leaveTo(didSave ? reviewReturnHref(exam.id) : reviewHref(exam.id));
    else guard.leaveTo(examTabHref(exam.id, "listing"));
  };

  const submit = async (next: SubmitIntent) => {
    setIntent(next);
    setSubmitError(null);
    setLeaveError(null);
    const leaveHref = next === "leave" ? guard.pendingHref : null;
    if (!dirty) {
      navigate(next, false, leaveHref);
      return;
    }
    try {
      await save.mutateAsync({ draft, revision: scoring.revision });
      notify.success(t("saved"));
      onSaved();
      setRowErrors(new Set());
      navigate(next, true, leaveHref);
    } catch (error) {
      if (getErrorStatus(error) === 412) {
        onConflict();
        if (next === "leave") setLeaveError(t("conflict.title"));
        return;
      }
      const fieldErrors = error instanceof ExamsApiError && getErrorStatus(error) === 422 ? error.fieldErrors : [];
      const sentRows = requestRows(draft);
      const blocks = new Set<string>();
      for (const item of fieldErrors) {
        const match = /^rows\[(\d+)]/.exec(item.field ?? "");
        const blockId = match ? sentRows[Number(match[1])]?.blockId : undefined;
        if (blockId) blocks.add(blockId);
      }
      setRowErrors(blocks);
      const message = blocks.size
        ? t("errors.rows", {
            rows: [...blocks].map((blockId) => liveById.get(blockId)?.row.blockName ?? blockId).join(", "),
          })
        : t(getErrorStatus(error) === 422 ? "errors.invalid" : "errors.saveFailed");
      setSubmitError(message);
      if (next === "leave") setLeaveError(message);
    }
  };

  const editTarget = ((): RuleEditorTarget | null => {
    if (!editing) return null;
    if (editing.kind === "row") {
      const own = draft.rows[editing.row.blockId];
      const inherited = effectiveRuleOf({ ...draft, rows: {} }, editing.row).rule;
      return {
        title: editing.row.blockName,
        row: editing.row,
        rule: own?.rule ?? null,
        groupTotal: own?.groupTotal ?? null,
        inherited: own?.rule ? inherited : (inherited ?? null),
      };
    }
    if (editing.kind === "scope") {
      const rule = draft.scopeRules.find((scope) => scope.partId === editing.partId && scope.sectionId === editing.sectionId)?.rule ?? null;
      return { title: editing.title, row: null, rule, groupTotal: null, inherited: null };
    }
    return { title: t("examWide"), row: null, rule: draft.examRule, groupTotal: null, inherited: null };
  })();

  const applyEdit = (rule: ScoringDraft["examRule"], groupTotal: number | null) => {
    if (!editing) return;
    if (editing.kind === "row") setDraft((current) => withRowRule(current, editing.row.blockId, rule, groupTotal));
    else if (editing.kind === "scope") setDraft((current) => withScopeRule(current, editing.partId, editing.sectionId, rule));
    else setDraft((current) => ({ ...current, examRule: rule }));
    setEditing(null);
  };

  const sourceLabel = scoring.source?.templateLabel ?? scoring.source?.templateCode ?? null;

  return (
    <div className="flex flex-col gap-4" data-testid="exam-scoring">
      <EditorStepToolbar
        testId="scoring-toolbar"
        start={
          <p className="flex flex-wrap gap-x-3 gap-y-1 text-caption text-text-muted">
            <span>{t("effectNote")}</span>
          </p>
        }
      >
        <Button type="button" variant="secondary" size="sm" disabled={save.isPending} onClick={() => guard.navigate(examTabHref(exam.id, "structure"))}>
          <ArrowLeft aria-hidden />
          {t("back")}
        </Button>
        {canEdit ? (
          <>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              loading={save.isPending && intent === "exit"}
              disabled={save.isPending}
              onClick={() => void submit("exit")}
            >
              <Save aria-hidden />
              {t("saveDraftAndExit")}
            </Button>
            <Button type="button" size="sm" loading={save.isPending && intent !== "exit"} onClick={() => void submit(fromReview ? "review" : "continue")}>
              {fromReview ? t("saveAndReturnReview") : t("continue")}
              <ArrowRight aria-hidden />
            </Button>
          </>
        ) : (
          <Button asChild size="sm">
            <Link href={examTabHref(exam.id, "listing")}>
              {t("continue")}
              <ArrowRight aria-hidden />
            </Link>
          </Button>
        )}
      </EditorStepToolbar>

      {!canEdit && (
        <p role="note" className="flex items-start gap-2 rounded-lg border border-border bg-subtle px-3.5 py-2.5 text-body text-text-secondary">
          <Lock aria-hidden className="mt-0.5 size-4 shrink-0" />
          {t("readOnly")}
        </p>
      )}
      {submitError && (
        <p role="alert" className="flex items-start gap-2 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-2.5 text-body text-danger">
          <CircleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
          {submitError}
        </p>
      )}

      <Card className="flex flex-col gap-4" data-testid="scoring-summary">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="flex min-w-0 flex-col gap-1">
            <h2 className="text-h3 font-semibold text-text-primary">{t("title")}</h2>
            <p className="text-body text-text-secondary">
              {sourceLabel
                ? t("source.template", {
                    template: sourceLabel,
                    year: scoring.source?.structureYear ?? "",
                    scope: scoring.source?.scope ? t(`source.scopes.${scoring.source.scope}`) : "",
                  })
                : t("source.custom")}
            </p>
            {scoring.source?.migrated ? <p className="text-caption text-warning">{t("source.migrated")}</p> : null}
          </div>
          <div className="flex flex-wrap gap-2">
            {canEdit ? (
              <Button type="button" variant="secondary" size="sm" onClick={() => setEditing({ kind: "exam" })}>
                <PenLine aria-hidden />
                {draft.examRule ? t("examRule.edit") : t("examRule.add")}
              </Button>
            ) : null}
            {canEdit && scoring.rows.some((row) => row.hasDefault) ? (
              <Button
                type="button"
                variant="secondary"
                size="sm"
                disabled={dirty}
                title={dirty ? t("restore.saveFirst") : undefined}
                onClick={() => setRestoring({ scope: "EXAM", targetId: null, label: t("examWide") })}
              >
                <RotateCcw aria-hidden />
                {t("restore.exam")}
              </Button>
            ) : null}
          </div>
        </div>
        <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <Metric label={t("metrics.examTotal")} value={examTotal.complete ? n(examTotal.total) : t("metrics.partial", { total: n(examTotal.total) })} />
          <Metric label={t("metrics.blocking")} value={String(blockingRows.length)} tone={blockingRows.length ? "danger" : "success"} />
          <Metric label={t("metrics.review")} value={String(reviewRows.length)} tone={reviewRows.length ? "danger" : "neutral"} />
          <Metric label={t("metrics.confirm")} value={String(confirmRows.length)} tone={confirmRows.length ? "warning" : "neutral"} />
        </dl>
        {draft.examRule ? (
          <p className="text-caption text-text-muted">{t("examRule.current", { rule: ruleSummary(draft.examRule, t, n) })}</p>
        ) : null}
        {blockingRows.length > 0 ? (
          <p role="status" className="flex items-start gap-1.5 text-body text-danger">
            <CircleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
            {t("blockingNote")}
          </p>
        ) : null}
        {examIssues.length > 0 ? (
          <ul className="flex flex-col gap-1 text-caption">
            {examIssues.map((issue, index) => (
              <li key={`${issue.code}-${index}`} className={issue.blocking ? "text-danger" : "text-warning"}>
                {issueText(issue, t)}
              </li>
            ))}
          </ul>
        ) : null}
      </Card>

      {parts.length === 0 ? (
        <Card>
          <p className="text-body text-text-secondary">{t("empty")}</p>
          <Link href={examTabHref(exam.id, "structure")} className="mt-2 inline-block font-medium text-primary-text hover:underline">
            {t("emptyAction")}
          </Link>
        </Card>
      ) : null}

      {parts.map((part) => {
        const partLives = lives.filter((live) => live.row.partId === part.partId);
        const partTotal = examTotalOf(partLives);
        const partRule = draft.scopeRules.find((scope) => scope.partId === part.partId && scope.sectionId === null)?.rule ?? null;
        return (
          <Card key={part.partId} className="flex flex-col gap-4" data-testid={`scoring-part-${part.partId}`}>
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div className="flex min-w-0 flex-col gap-0.5">
                <h3 className="text-h4 font-semibold text-text-primary">{part.partName}</h3>
                <p className="text-caption text-text-muted">
                  {t("partTotal", { total: n(partTotal.total) })}
                  {partTotal.complete ? "" : ` · ${t("metrics.incomplete")}`}
                  {partRule ? ` · ${t("scopeRule", { rule: ruleSummary(partRule, t, n) })}` : ""}
                </p>
              </div>
              {canEdit ? (
                <div className="flex flex-wrap gap-2">
                  <Button type="button" variant="secondary" size="sm" onClick={() => setEditing({ kind: "scope", partId: part.partId, sectionId: null, title: part.partName })}>
                    <PenLine aria-hidden />
                    {t("partRule")}
                  </Button>
                  {part.groups.some((group) => group.rows.some((row) => row.hasDefault)) ? (
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      disabled={dirty}
                      title={dirty ? t("restore.saveFirst") : undefined}
                      onClick={() => setRestoring({ scope: "PART", targetId: part.partId, label: part.partName })}
                    >
                      <RotateCcw aria-hidden />
                      {t("restore.part")}
                    </Button>
                  ) : null}
                </div>
              ) : null}
            </div>
            {part.groups.map((group) => {
              const groupTitle = group.optionName ?? group.subjectCode ?? null;
              const sectionRule = group.sectionId
                ? (draft.scopeRules.find((scope) => scope.partId === part.partId && scope.sectionId === group.sectionId)?.rule ?? null)
                : null;
              return (
                <section key={group.key} className="flex flex-col gap-2" aria-label={groupTitle ?? part.partName}>
                  {groupTitle || group.sectionId ? (
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <h4 className="text-body font-semibold text-text-primary">
                        {groupTitle ?? t("section")}
                        {sectionRule ? <span className="ml-2 text-caption font-normal text-text-muted">{t("scopeRule", { rule: ruleSummary(sectionRule, t, n) })}</span> : null}
                      </h4>
                      {canEdit && group.sectionId ? (
                        <div className="flex flex-wrap gap-1">
                          <Button
                            type="button"
                            variant="secondary"
                            size="sm"
                            onClick={() =>
                              setEditing({ kind: "scope", partId: part.partId, sectionId: group.sectionId, title: groupTitle ?? part.partName })
                            }
                          >
                            {t("sectionRule")}
                          </Button>
                          {group.rows.some((row) => row.hasDefault) ? (
                            <Button
                              type="button"
                              variant="secondary"
                              size="sm"
                              disabled={dirty}
                              title={dirty ? t("restore.saveFirst") : undefined}
                              onClick={() => setRestoring({ scope: "SECTION", targetId: group.sectionId, label: groupTitle ?? part.partName })}
                            >
                              {t("restore.section")}
                            </Button>
                          ) : null}
                        </div>
                      ) : null}
                    </div>
                  ) : null}
                  <div className="overflow-x-auto rounded-lg border border-border">
                    <table className="w-full min-w-[760px] text-left text-body">
                      <thead className="bg-subtle text-caption text-text-muted">
                        <tr>
                          <th scope="col" className="px-3 py-2 font-medium">{t("columns.group")}</th>
                          <th scope="col" className="px-3 py-2 font-medium">{t("columns.countUnits")}</th>
                          <th scope="col" className="px-3 py-2 font-medium">{t("columns.rule")}</th>
                          <th scope="col" className="px-3 py-2 text-right font-medium">{t("columns.maxPerQuestion")}</th>
                          <th scope="col" className="px-3 py-2 text-right font-medium">{t("columns.rowMax")}</th>
                          <th scope="col" className="px-3 py-2 font-medium">{t("columns.status")}</th>
                          <th scope="col" className="px-3 py-2"><span className="sr-only">{t("columns.actions")}</span></th>
                        </tr>
                      </thead>
                      <tbody>
                        {group.rows.map((row) => {
                          const live = liveById.get(row.blockId);
                          if (!live) return null;
                          return (
                            <ScoringRowLine
                              key={row.blockId}
                              live={live}
                              issues={dirty ? [] : row.issues}
                              hasError={rowErrors.has(row.blockId)}
                              canEdit={canEdit}
                              dirty={dirty}
                              onEdit={() => setEditing({ kind: "row", row })}
                              onRestore={() => setRestoring({ scope: "ROW", targetId: row.blockId, label: row.blockName })}
                              onReviewed={() => setDraft((current) => withRowReviewed(current, row.blockId))}
                            />
                          );
                        })}
                      </tbody>
                    </table>
                  </div>
                </section>
              );
            })}
          </Card>
        );
      })}

      <ScoringSettingsCard
        settings={draft.settings}
        disabled={!canEdit}
        issues={dirty ? [] : scoring.issues.filter((issue) => issue.field?.startsWith("settings") ?? false)}
        onChange={(settings) => setDraft((current) => ({ ...current, settings }))}
      />

      <ScoringTrialCard examId={exam.id} rows={scoring.rows} lives={lives} draft={dirty ? { draft, revision: scoring.revision } : null} />

      <RuleEditorDialog target={editTarget} onClose={() => setEditing(null)} onSave={applyEdit} />
      <RestoreDialog examId={exam.id} revision={scoring.revision} target={restoring} onClose={() => setRestoring(null)} />
      {canEdit && (
        <ExamDraftLeaveDialog
          open={guard.pendingHref !== null}
          saving={save.isPending}
          error={leaveError}
          examId={exam.id}
          pendingHref={guard.pendingHref}
          onSaveAndGo={() => void submit("leave")}
          onDiscardAndGo={() => {
            setDraft(saved);
            setLeaveError(null);
            guard.leave();
          }}
          onStay={() => {
            setLeaveError(null);
            guard.stay();
          }}
        />
      )}
    </div>
  );
}

type Translate = (key: string, values?: Record<string, string | number>) => string;

function issueText(issue: ScoringIssue, t: Translate): string {
  const known = [
    "SCORING_RULE_MISSING",
    "SCORING_RULE_INCOMPLETE",
    "SCORING_NEEDS_REVIEW",
    "SCORING_NEEDS_CONFIRMATION",
    "SCORING_BASIS_INCOMPLETE",
    "SCORING_MODE_TYPE",
    "SCORING_LEVELS_SIZE",
    "SCORING_LEVELS_ORDER",
    "SCORING_UNITS_UNKNOWN",
    "SCORING_MAX_NOT_POSITIVE",
    "SCORING_TOTAL_SPLIT_INEXACT",
    "SCORING_BAND_INVALID",
    "SCORING_BAND_OVERLAP",
    "SCORING_BAND_GAP",
  ];
  return known.includes(issue.code) ? t(`issues.${issue.code}`, { a0: issue.args[0] ?? "", a1: issue.args[1] ?? "" }) : t("issues.UNKNOWN");
}

function Metric({ label, value, tone }: { label: string; value: string; tone?: StatusTone }) {
  return (
    <div className="flex flex-col gap-1 rounded-lg bg-subtle px-3 py-2">
      <dt className="text-caption text-text-muted">{label}</dt>
      <dd className={tone === "danger" ? "font-semibold text-danger tabular-nums" : tone === "warning" ? "font-semibold text-warning tabular-nums" : "font-semibold text-text-primary tabular-nums"}>
        {value}
      </dd>
    </div>
  );
}

function ScoringRowLine({
  live,
  issues,
  hasError,
  canEdit,
  dirty,
  onEdit,
  onRestore,
  onReviewed,
}: {
  live: LiveRow;
  issues: readonly ScoringIssue[];
  hasError: boolean;
  canEdit: boolean;
  dirty: boolean;
  onEdit: () => void;
  onRestore: () => void;
  onReviewed: () => void;
}) {
  const t = useTranslations("exams.scoring");
  const format = useFormatter();
  const n = (value: number) => formatDisplayScore(format, value);
  const { row } = live;
  const units = row.unitsPerQuestion;
  const chips: { tone: StatusTone; text: string }[] = [];
  if (row.omitted) chips.push({ tone: "neutral", text: t("status.omitted") });
  else if (!live.rule) chips.push({ tone: "danger", text: t("status.unset") });
  else if (live.missing.length) chips.push({ tone: "danger", text: t("status.incomplete") });
  if (!row.omitted && live.needsReview) chips.push({ tone: "danger", text: t("status.review") });
  if (row.basis === "NEEDS_CONFIRMATION" || live.rule?.mode === "QUESTION_POINTS") chips.push({ tone: "warning", text: t("status.confirm") });
  if (issues.some((issue) => issue.blocking) && !chips.some((chip) => chip.tone === "danger")) chips.push({ tone: "danger", text: t("status.invalid") });
  if (!chips.length) chips.push({ tone: "success", text: t("status.ok") });
  const previous = !row.omitted && live.needsReview && row.previous ? row.previous : null;

  return (
    <tr
      id={`scoring-row-${row.blockId}`}
      data-block-id={row.blockId}
      className={hasError ? "border-t border-border bg-danger-bg/40 align-top" : "border-t border-border align-top"}
    >
      <td className="px-3 py-2">
        <div className="flex flex-col gap-0.5">
          <span className="font-medium text-text-primary">{row.blockName || t("unnamed")}</span>
          <span className="text-caption text-text-muted">
            {t(`types.${row.questionType ?? "UNKNOWN"}`)}
            {row.questionType === "QUESTION_SET" && row.childAnswerType ? ` · ${t(`types.${row.childAnswerType}`)}` : ""}
          </span>
          {live.customized ? (
            <StatusChip tone="info" className="w-fit" data-testid="scoring-custom-badge">
              {t("custom")}
            </StatusChip>
          ) : null}
        </div>
      </td>
      <td className="px-3 py-2 tabular-nums">
        {t("countUnits", { count: row.scoredCount ?? 0, units: units ?? 1 })}
        {units === null && row.questionType !== null ? <span className="block text-caption text-warning">{t("unitsUnknown")}</span> : null}
      </td>
      <td className="px-3 py-2">
        <span className="block">{ruleSummary(live.rule, t, n)}</span>
        {live.level && live.level !== "ROW" ? <span className="text-caption text-text-muted">{t(`levels.${live.level}`)}</span> : null}
        {row.basis && row.basis !== "INCOMPLETE" ? <span className="block text-caption text-text-muted">{t(`basis.${row.basis}`)}</span> : null}
        {previous ? (
          <span className="block text-caption text-warning">
            {t("reviewDiff", {
              before: t("countUnits", { count: previous.questionCount ?? 0, units: previous.unitsPerQuestion ?? 1 }),
              after: t("countUnits", { count: row.fingerprint?.questionCount ?? row.questionCount ?? 0, units: units ?? 1 }),
            })}
          </span>
        ) : null}
        {issues.filter((issue) => issue.code !== "SCORING_RULE_MISSING" && issue.code !== "SCORING_NEEDS_REVIEW").map((issue, index) => (
          <span key={`${issue.code}-${index}`} className={issue.blocking ? "block text-caption text-danger" : "block text-caption text-warning"}>
            {issueText(issue, t)}
          </span>
        ))}
      </td>
      <td className="px-3 py-2 text-right tabular-nums">{live.maxPerQuestion === null ? t("notSet") : n(live.maxPerQuestion)}</td>
      <td className="px-3 py-2 text-right tabular-nums">
        {live.rowMax === null ? t("notSet") : n(live.rowMax)}
      </td>
      <td className="px-3 py-2">
        <div className="flex flex-wrap gap-1">
          {chips.map((chip) => (
            <StatusChip key={chip.text} tone={chip.tone}>
              {chip.text}
            </StatusChip>
          ))}
        </div>
      </td>
      <td className="px-3 py-2">
        {canEdit ? (
          <div className="flex flex-wrap justify-end gap-1">
            <Button type="button" variant="link" size="sm" onClick={onEdit} aria-label={t("editRow", { name: row.blockName })}>
              <PenLine aria-hidden />
              {t("edit")}
            </Button>
            {!row.omitted && live.needsReview ? (
              <Button type="button" variant="link" size="sm" onClick={onReviewed}>
                {t("markReviewed")}
              </Button>
            ) : null}
            {row.hasDefault && row.customized ? (
              <Button type="button" variant="link" size="sm" disabled={dirty} title={dirty ? t("restore.saveFirst") : undefined} onClick={onRestore}>
                <RotateCcw aria-hidden />
                <span className="sr-only">{t("restore.row", { name: row.blockName })}</span>
              </Button>
            ) : null}
          </div>
        ) : null}
      </td>
    </tr>
  );
}
