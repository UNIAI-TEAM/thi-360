"use client";

import { Button, Card, Chip, notify, StatusChip, type StatusTone } from "@thi360/ui";
import {
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  CircleAlert,
  Copy,
  Lock,
  PenLine,
  RotateCcw,
  Save,
  XCircle,
} from "lucide-react";
import Link from "next/link";
import { useFormatter, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { useUnsavedChangesGuard } from "@/features/shell/unsaved-changes-guard";
import { getErrorStatus } from "@/lib/api/query-client";
import { EditorStepToolbar } from "../components/editor-step-toolbar";
import { ExamDraftLeaveDialog } from "../components/exam-draft-leave-dialog";
import { reviewHref, useLookup } from "../components/exam-review-shared";
import { formatDisplayScore } from "../display-number";
import { examTabHref, isFromReview, reviewReturnHref } from "../editor-tabs";
import type { ExamDetail } from "../types";
import { CopyUnitDialog } from "./copy-unit-dialog";
import { DecimalInput } from "./decimal-input";
import {
  draftOf,
  evaluateLiveCells,
  evaluateLiveUnits,
  unitDisplayName,
  hasInvalidRuleShape,
  isDraftDirty,
  markCellReviewed,
  removeOverrideForCell,
  roundPoints,
  supportsPartTotal,
  upsertOverride,
  type LiveCell,
} from "./model";
import { useSaveExamScoring, useUpdateKindScoringDefault } from "./queries";
import { RestoreDialog, type RestoreTarget } from "./restore-dialog";
import { RuleEditorDrawer, type RuleEditorTarget } from "./rule-editor-drawer";
import { formatDistinctBlockPoints, ruleSummary } from "./rule-summary";
import { ScoringSettingsCard } from "./scoring-settings-card";
import { ScoringTrialCard } from "./scoring-trial-card";
import type { ExamScoring, InputMode, KindDefault, ScoringDraft, ScoringStatus, ScoringUnit } from "./types";

type SubmitIntent = "continue" | "review" | "exit" | "leave" | "save";

interface ScoringEditorProps {
  exam: ExamDetail;
  scoring: ExamScoring;
  canEdit: boolean;
  onConflict: () => void;
  onSaved: () => void;
}

function statusTone(status: ScoringStatus | null): StatusTone {
  if (status === "OFFICIAL") return "success";
  if (status === "CONVENTION") return "warning";
  return "danger";
}

/**
 * Màn hình 3 cột bước 3 "Thiết lập điểm" (UNI-1744 v2 mục 5):
 * - Cột trái: thẻ tổng hợp + danh sách môn (hoặc phần với HSA, VACT, TSA, BCA, QDA).
 * - Cột giữa trên: bộ quy tắc mặc định của loại đề.
 * - Cột giữa dưới: bảng điểm của môn/phần đang chọn + công tắc Điểm mỗi câu / Tổng điểm phần.
 * - Cột phải: kiểm tra tự động + thao tác nhanh (sao chép nhiều môn/phần, khôi phục toàn bộ, Hoàn tất bước 3).
 * - Ngăn trượt bên phải: Ngăn sửa quy tắc + ô xem thử.
 */
export function ScoringEditor({ exam, scoring, canEdit, onConflict, onSaved }: ScoringEditorProps) {
  const t = useTranslations("exams.scoring");
  const format = useFormatter();
  const n = (value: number) => formatDisplayScore(format, value);
  const saved = useMemo(() => draftOf(scoring), [scoring]);
  const [draft, setDraft] = useState<ScoringDraft>(saved);
  const [selectedUnitId, setSelectedUnitId] = useState<string>(() => scoring.units[0]?.unitId ?? "");
  const [tableInputMode, setTableInputMode] = useState<InputMode>("PER_QUESTION");
  const [fromReview] = useState(() => (typeof window !== "undefined" ? isFromReview(window.location.search) : false));
  const [drawerTarget, setDrawerTarget] = useState<RuleEditorTarget | null>(null);
  const [restoring, setRestoring] = useState<RestoreTarget | null>(null);
  const [copyOpen, setCopyOpen] = useState(false);
  const [showAdvanced, setShowAdvanced] = useState(() => scoring.settings.bands.length > 0);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [leaveError, setLeaveError] = useState<string | null>(null);
  const [intent, setIntent] = useState<SubmitIntent>("continue");

  const save = useSaveExamScoring(exam.id);
  const saveDefault = useUpdateKindScoringDefault(exam.id);
  const dirty = canEdit && isDraftDirty(draft, saved);
  const guard = useUnsavedChangesGuard(dirty);

  const liveCells = useMemo(() => evaluateLiveCells(scoring, draft), [scoring, draft]);
  const subjectName = useLookup().subject;
  const liveUnits = useMemo(
    () => evaluateLiveUnits(scoring, liveCells).map((u) => ({ ...u, name: unitDisplayName(u, subjectName) })),
    [scoring, liveCells, subjectName],
  );

  const activeUnitId = liveUnits.some((u) => u.unitId === selectedUnitId)
    ? selectedUnitId
    : (liveUnits[0]?.unitId ?? "");
  const activeUnit: ScoringUnit | null = liveUnits.find((u) => u.unitId === activeUnitId) ?? null;
  const activeCells = liveCells.filter((lc) => lc.cell.unitId === activeUnitId);

  // Kiểm tra tự động tức thì trên bản đang soạn
  const mismatchedUnits = liveUnits.filter((u) => !u.scaleMatch);
  const scaleMatched = mismatchedUnits.length === 0;
  const allTypesHaveRules = liveCells.filter((lc) => !lc.cell.omitted).every((lc) => lc.missing.length === 0);
  const conventionCount = liveCells.filter((lc) => !lc.cell.omitted && lc.status === "CONVENTION").length;
  const undefinedCount = liveCells.filter((lc) => !lc.cell.omitted && lc.status === "UNDEFINED").length;
  const needsReviewCount = liveCells.filter((lc) => !lc.cell.omitted && lc.needsReview).length;
  const hasInvalidShape = liveCells
    .filter((lc) => !lc.cell.omitted)
    .some((lc) => hasInvalidRuleShape(lc.rule, lc.cell.unitsPerQuestion));
  const hasBlockingBand = draft.settings.bands.some(
    (b) => b.from === null || b.to === null || b.from > b.to || !b.label.trim(),
  );
  const hasPoolTypePointsMismatch =
    !dirty &&
    liveCells.some(
      (lc) => !lc.cell.omitted && lc.cell.issues.some((i) => i.code === "SCORING_POOL_TYPE_POINTS_MISMATCH"),
    );
  const canCompleteStep3 =
    scaleMatched && allTypesHaveRules && !hasInvalidShape && !hasBlockingBand && (dirty || scoring.checks.canCompleteStep3);

  const distinctQuestionTypeCount = useMemo(
    () => new Set(scoring.cells.filter((c) => !c.omitted).map((c) => c.questionType)).size,
    [scoring.cells],
  );

  // Đếm số đơn vị đang dùng / đang ghi đè trực tiếp trên draft cho bảng mặc định loại đề
  const kindDefaultStats = useMemo(() => {
    const used = new Map<string, Set<string>>();
    const overridden = new Map<string, Set<string>>();
    for (const lc of liveCells) {
      if (lc.cell.omitted) continue;
      const qt = lc.cell.questionType;
      if (!used.has(qt)) used.set(qt, new Set());
      used.get(qt)!.add(lc.cell.unitId);
      if (lc.overridden) {
        if (!overridden.has(qt)) overridden.set(qt, new Set());
        overridden.get(qt)!.add(lc.cell.unitId);
      }
    }
    return { used, overridden };
  }, [liveCells]);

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
      navigate(next, true, leaveHref);
    } catch (error) {
      if (getErrorStatus(error) === 412) {
        onConflict();
        if (next === "leave") setLeaveError(t("conflict.title"));
        return;
      }
      const message = t(getErrorStatus(error) === 422 ? "errors.invalid" : "errors.saveFailed");
      setSubmitError(message);
      if (next === "leave") setLeaveError(message);
    }
  };

  const openDefaultEditor = (kd: KindDefault) => {
    setDrawerTarget({
      initialScope: "KIND_DEFAULT",
      questionType: kd.questionType,
      kindCode: scoring.source?.kindCode ?? null,
      setupMode: scoring.setupMode,
      unitName: null,
      cell: null,
      kindDefault: kd,
      initialRule: kd.rule,
      initialTemplateCode: kd.ruleTemplateCode,
      initialInputMode: "PER_QUESTION",
      initialPartTotal: null,
      initialStatus: kd.status,
      initialSource: kd.source,
    });
  };

  const openCellEditor = (lc: LiveCell) => {
    const kd = scoring.kindDefaults.find((d) => d.questionType === lc.cell.questionType) ?? null;
    const initialScope = lc.level === "SUBJECT_OVERRIDE" ? "SUBJECT" : "PART";
    const initialInputMode = tableInputMode === "PART_TOTAL" && supportsPartTotal(lc.rule?.mode) ? "PART_TOTAL" : lc.inputMode;
    const initialPartTotal =
      initialInputMode === "PART_TOTAL"
        ? (lc.partTotal ?? (lc.cellMax !== null ? lc.cellMax : null))
        : lc.partTotal;

    setDrawerTarget({
      initialScope,
      questionType: lc.cell.questionType,
      kindCode: scoring.source?.kindCode ?? null,
      setupMode: scoring.setupMode,
      unitName:
        activeUnit?.unitKind === "SUBJECT"
          ? activeUnit.name
          : lc.cell.subjectCode
            ? subjectName(lc.cell.subjectCode)
            : null,
      cell: lc.cell,
      kindDefault: kd,
      initialRule: lc.rule,
      initialTemplateCode: lc.ruleTemplateCode,
      initialInputMode,
      initialPartTotal,
      initialStatus: lc.status ?? "CONVENTION",
      initialSource: lc.source,
    });
  };

  const handleInlinePartTotalChange = (lc: LiveCell, totalValue: number | null) => {
    if (!lc.rule || !supportsPartTotal(lc.rule.mode) || totalValue === null || totalValue < 0) return;
    setDraft((cur) =>
      upsertOverride(cur, {
        scope: "PART",
        partId: lc.cell.partId,
        subjectCode: lc.cell.subjectCode,
        questionType: lc.cell.questionType,
        rule: { ...lc.rule!, points: null, unitPoints: lc.rule!.mode === "PER_UNIT" ? null : lc.rule!.unitPoints },
        ruleTemplateCode: null,
        inputMode: "PART_TOTAL",
        partTotal: totalValue,
        status: lc.status ?? "CONVENTION",
        source: lc.source ?? t("inlinePartTotalSource"),
      }),
    );
  };

  const kindLabel = scoring.source?.kindName ?? scoring.source?.kindCode ?? t("customKind");
  const isByPart = scoring.setupMode === "BY_PART";

  return (
    <div className="flex flex-col gap-4" data-testid="exam-scoring">
      {/* Thanh công cụ bước 3 */}
      <EditorStepToolbar
        testId="scoring-toolbar"
        start={
          <p className="text-caption text-text-muted">
            {t("effectNote")}
          </p>
        }
      >
        <Button
          type="button"
          variant="secondary"
          size="sm"
          disabled={save.isPending}
          onClick={() => guard.navigate(examTabHref(exam.id, "structure"))}
        >
          <ArrowLeft aria-hidden />
          {t("back")}
        </Button>
        {canEdit ? (
          <>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              loading={save.isPending && intent === "save"}
              disabled={!dirty || save.isPending}
              onClick={() => void submit("save")}
            >
              <Save aria-hidden />
              {t("saveDraft")}
            </Button>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              loading={save.isPending && intent === "exit"}
              disabled={save.isPending}
              onClick={() => void submit("exit")}
            >
              {t("saveDraftAndExit")}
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

      {!canEdit ? (
        <p role="note" className="flex items-start gap-2 rounded-lg border border-border bg-subtle px-3.5 py-2.5 text-body text-text-secondary">
          <Lock aria-hidden className="mt-0.5 size-4 shrink-0" />
          {t("readOnly")}
        </p>
      ) : null}

      {submitError ? (
        <p role="alert" className="flex items-start gap-2 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-2.5 text-body text-danger">
          <CircleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
          {submitError}
        </p>
      ) : null}

      {liveUnits.length === 0 ? (
        <Card>
          <p className="text-body text-text-secondary">{t("empty")}</p>
          <Link href={examTabHref(exam.id, "structure")} className="mt-2 inline-block font-medium text-primary-text hover:underline">
            {t("emptyAction")}
          </Link>
        </Card>
      ) : (
        /* Bố cục 3 cột chuẩn mục 5 (stack dọc trên mobile/tablet, 3 cột trên desktop) */
        <div className="grid grid-cols-1 items-start gap-4 xl:grid-cols-[272px_minmax(0,1fr)_288px]">
          {/* ==================== CỘT TRÁI (5.1): Thẻ tổng hợp + Danh sách môn/phần ==================== */}
          <aside className="flex flex-col gap-4" aria-label={t("left.ariaLabel")} data-testid="scoring-left-column">
            <Card className="flex flex-col gap-3" data-testid="scoring-overview-card">
              <h2 className="text-title font-semibold text-text-primary">{t("left.summaryTitle")}</h2>
              <dl className="grid grid-cols-2 gap-x-3 gap-y-2.5 text-body">
                <div className="col-span-2 flex flex-col gap-0.5">
                  <dt className="text-caption text-text-muted">{t("left.examKind")}</dt>
                  <dd className="font-semibold text-text-primary">{kindLabel}</dd>
                </div>
                <div className="col-span-2 flex flex-col gap-0.5">
                  <dt className="text-caption text-text-muted">{t("left.setupMode")}</dt>
                  <dd className="text-text-primary">{t(`setupModes.${scoring.setupMode}`)}</dd>
                </div>
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-text-muted">
                    {isByPart ? t("left.partCount") : t("left.subjectCount")}
                  </dt>
                  <dd className="font-semibold tabular-nums text-text-primary">{liveUnits.length}</dd>
                </div>
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-text-muted">{t("left.typeCount")}</dt>
                  <dd className="font-semibold tabular-nums text-text-primary">{distinctQuestionTypeCount}</dd>
                </div>
              </dl>
              <p className="text-caption text-text-muted">{t("left.step12ReadonlyNote")}</p>
            </Card>

            <Card className="flex flex-col gap-2.5 p-3" data-testid="scoring-unit-list">
              <h3 className="px-1 text-label font-semibold text-text-primary">
                {isByPart ? t("left.partsListTitle") : t("left.subjectsListTitle")}
              </h3>
              <ul className="flex flex-col gap-1.5" role="listbox" aria-label={isByPart ? t("left.partsListTitle") : t("left.subjectsListTitle")}>
                {liveUnits.map((unit, unitIndex) => {
                  const selected = unit.unitId === activeUnitId;
                  const scoreBadgeText = unit.irt
                    ? t("left.irtBadge", { max: unit.targetScale !== null ? n(unit.targetScale) : "—" })
                    : unit.targetScale !== null
                      ? `${unit.actualTotal === null ? "—" : n(unit.actualTotal)}/${n(unit.targetScale)}`
                      : unit.actualTotal === null
                        ? "—"
                        : n(unit.actualTotal);
                  const badgeTone: StatusTone = unit.irt
                    ? "info"
                    : !unit.scaleMatch || unit.missingRuleCount > 0
                      ? "danger"
                      : "success";

                  return (
                    <li key={unit.unitId} role="presentation">
                      <button
                        type="button"
                        role="option"
                        aria-selected={selected}
                        data-testid={`scoring-unit-${unit.unitId}`}
                        onClick={() => setSelectedUnitId(unit.unitId)}
                        onKeyDown={(e) => {
                          let nextIdx = -1;
                          if (e.key === "ArrowDown") nextIdx = (unitIndex + 1) % liveUnits.length;
                          else if (e.key === "ArrowUp") nextIdx = (unitIndex - 1 + liveUnits.length) % liveUnits.length;
                          else if (e.key === "Home") nextIdx = 0;
                          else if (e.key === "End") nextIdx = liveUnits.length - 1;
                          if (nextIdx >= 0) {
                            e.preventDefault();
                            const nextUnit = liveUnits[nextIdx];
                            if (nextUnit) setSelectedUnitId(nextUnit.unitId);
                            const options = e.currentTarget
                              .closest('[role="listbox"]')
                              ?.querySelectorAll<HTMLElement>('[role="option"]');
                            options?.[nextIdx]?.focus();
                          }
                        }}
                        className={
                          selected
                            ? "flex w-full flex-col gap-1.5 rounded-lg border border-primary-600 bg-primary-50 px-3 py-2.5 text-left transition-colors"
                            : "flex w-full flex-col gap-1.5 rounded-lg border border-transparent bg-subtle/40 px-3 py-2.5 text-left transition-colors hover:border-border hover:bg-subtle"
                        }
                      >
                        <div className="flex items-start justify-between gap-2">
                          <span className="min-w-0 font-medium text-text-primary">{unit.name}</span>
                          <StatusChip tone={badgeTone} className="shrink-0 tabular-nums">
                            {scoreBadgeText}
                          </StatusChip>
                        </div>
                        {isByPart && unit.subjectCodes.length > 1 ? (
                          <span className="text-caption text-text-muted">{unit.subjectCodes.map(subjectName).join(" · ")}</span>
                        ) : null}
                        <div className="flex flex-wrap items-center gap-1">
                          <span className="text-caption text-text-muted tabular-nums">
                            {t("left.questions", { count: unit.questionCount })}
                          </span>
                          {unit.hasOverride ? (
                            <Chip variant="tag" className="h-5 px-1.5 text-caption">
                              {t("left.hasOverride")}
                            </Chip>
                          ) : null}
                          {!unit.scaleMatch ? (
                            <StatusChip tone="danger">{t("left.mismatch")}</StatusChip>
                          ) : null}
                          {unit.needsReview ? (
                            <StatusChip tone="danger">{t("left.needsReview")}</StatusChip>
                          ) : null}
                        </div>
                      </button>
                    </li>
                  );
                })}
              </ul>
            </Card>
          </aside>

          {/* ==================== CỘT GIỮA (5.2 + 5.3): Mặc định loại đề + Bảng điểm môn đang chọn ==================== */}
          <div className="flex min-w-0 flex-col gap-4">
            {/* 5.2 Cột giữa, trên: Bộ quy tắc mặc định của loại đề */}
            <Card className="flex flex-col gap-3" data-testid="scoring-kind-defaults">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex flex-wrap items-center gap-2">
                  <h2 className="text-title font-semibold text-text-primary">
                    {t("defaults.title", { kind: scoring.source?.kindCode ?? t("customKind") })}
                  </h2>
                  <StatusChip tone={statusTone(scoring.kindDefaultsStatus)}>
                    {t(`dataStatus.${scoring.kindDefaultsStatus}`)}
                  </StatusChip>
                </div>
                <span className="text-caption text-text-muted">{t("defaults.subtitle")}</span>
              </div>

              {scoring.kindDefaults.length === 0 ? (
                <p className="text-body text-text-secondary">{t("defaults.empty")}</p>
              ) : (
                <div className="overflow-x-auto rounded-lg border border-border">
                  <table className="w-full min-w-[540px] text-left text-body">
                    <thead className="bg-subtle text-caption text-text-muted">
                      <tr>
                        <th scope="col" className="px-3 py-2 font-medium">{t("defaults.colType")}</th>
                        <th scope="col" className="px-3 py-2 font-medium">{t("defaults.colRule")}</th>
                        <th scope="col" className="px-3 py-2 font-medium">{t("defaults.colUsage")}</th>
                        <th scope="col" className="px-3 py-2 text-right font-medium">
                          <span className="sr-only">{t("columns.actions")}</span>
                        </th>
                      </tr>
                    </thead>
                    <tbody>
                      {scoring.kindDefaults.map((kd) => {
                        const usedCount = kindDefaultStats.used.get(kd.questionType)?.size ?? kd.usedByUnitCount;
                        const ovCount = kindDefaultStats.overridden.get(kd.questionType)?.size ?? kd.overriddenUnitCount;
                        return (
                          <tr key={kd.questionType} className="border-t border-border align-top">
                            <td className="px-3 py-2.5 font-medium text-text-primary">
                              <div>{t(`types.${kd.questionType}`)}</div>
                              {kd.status !== "OFFICIAL" ? (
                                <StatusChip tone={statusTone(kd.status)} className="mt-1">
                                  {t(`dataStatus.${kd.status}`)}
                                </StatusChip>
                              ) : null}
                            </td>
                            <td className="px-3 py-2.5">
                              <div className="text-text-primary">{ruleSummary(kd.rule, t, n)}</div>
                              {kd.ruleTemplateName ? (
                                <div className="mt-0.5 text-caption text-primary-text">
                                  {t("defaults.sharedTemplate", { name: kd.ruleTemplateName })}
                                </div>
                              ) : null}
                              {kd.source ? (
                                <div className="text-caption text-text-muted">{kd.source}</div>
                              ) : null}
                            </td>
                            <td className="px-3 py-2.5 text-caption text-text-secondary tabular-nums">
                              <div>
                                {isByPart
                                  ? t("defaults.usedParts", { count: usedCount })
                                  : t("defaults.usedSubjects", { count: usedCount })}
                              </div>
                              {ovCount > 0 ? (
                                <div className="text-primary-text">
                                  {t("defaults.overriddenCount", { count: ovCount })}
                                </div>
                              ) : null}
                            </td>
                            <td className="px-3 py-2.5 text-right">
                              {canEdit && scoring.source?.kindCode ? (
                                <Button
                                  type="button"
                                  variant="link"
                                  size="sm"
                                  onClick={() => openDefaultEditor(kd)}
                                  data-testid={`edit-default-${kd.questionType}`}
                                >
                                  <PenLine aria-hidden />
                                  {t("edit")}
                                </Button>
                              ) : null}
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              )}
            </Card>

            {/* 5.3 Cột giữa, dưới: Bảng điểm của môn / phần đang chọn */}
            {activeUnit ? (
              <Card className="flex flex-col gap-3" data-testid="scoring-unit-table-card">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div className="flex flex-col gap-0.5">
                    <h2 className="text-title font-semibold text-text-primary">
                      {t("unitTable.title", { name: activeUnit.name })}
                    </h2>
                    <p className="text-caption text-text-muted">
                      {t("unitTable.clusterNote")}
                    </p>
                  </div>
                  {/* Công tắc chọn cách nhập: Điểm mỗi câu hoặc Tổng điểm phần */}
                  {canEdit && !activeUnit.irt ? (
                    <div
                      className="inline-flex rounded-lg border border-border bg-subtle p-0.5"
                      role="group"
                      aria-label={t("unitTable.inputModeLabel")}
                      data-testid="scoring-input-mode-toggle"
                    >
                      <button
                        type="button"
                        aria-pressed={tableInputMode === "PER_QUESTION"}
                        onClick={() => setTableInputMode("PER_QUESTION")}
                        className={
                          tableInputMode === "PER_QUESTION"
                            ? "rounded-md bg-surface px-2.5 py-1 text-caption font-medium text-primary-text shadow-sm"
                            : "rounded-md px-2.5 py-1 text-caption font-medium text-text-secondary hover:text-text-primary"
                        }
                      >
                        {t("unitTable.modePerQuestion")}
                      </button>
                      <button
                        type="button"
                        aria-pressed={tableInputMode === "PART_TOTAL"}
                        onClick={() => setTableInputMode("PART_TOTAL")}
                        className={
                          tableInputMode === "PART_TOTAL"
                            ? "rounded-md bg-surface px-2.5 py-1 text-caption font-medium text-primary-text shadow-sm"
                            : "rounded-md px-2.5 py-1 text-caption font-medium text-text-secondary hover:text-text-primary"
                        }
                      >
                        {t("unitTable.modePartTotal")}
                      </button>
                    </div>
                  ) : null}
                </div>

                <div className="overflow-x-auto rounded-lg border border-border">
                  <table className="w-full min-w-[640px] text-left text-body">
                    <thead className="bg-subtle text-caption text-text-muted">
                      <tr>
                        <th scope="col" className="px-3 py-2 font-medium">{t("columns.part")}</th>
                        <th scope="col" className="px-3 py-2 font-medium">{t("columns.questionType")}</th>
                        <th scope="col" className="px-3 py-2 text-right font-medium">{t("columns.questionCount")}</th>
                        <th scope="col" className="px-3 py-2 font-medium">{t("columns.appliedRule")}</th>
                        <th scope="col" className="px-3 py-2 text-right font-medium">{t("columns.partPoints")}</th>
                        <th scope="col" className="px-3 py-2 text-right font-medium">
                          <span className="sr-only">{t("columns.actions")}</span>
                        </th>
                      </tr>
                    </thead>
                    <tbody>
                      {activeCells.map((lc) => {
                        const { cell } = lc;
                        const defaultSummary = cell.defaultRule ? ruleSummary(cell.defaultRule, t, n) : null;
                        const canInlineTotal =
                          canEdit &&
                          tableInputMode === "PART_TOTAL" &&
                          !cell.omitted &&
                          !activeUnit.irt &&
                          supportsPartTotal(lc.rule?.mode);

                        return (
                          <tr
                            key={`${cell.cellKey}|${cell.optionId ?? ""}`}
                            data-testid={`scoring-cell-${cell.questionType}`}
                            className="border-t border-border align-top"
                          >
                            <td className="px-3 py-2.5 font-medium text-text-primary">
                              <div>{cell.partName}</div>
                              {isByPart && cell.subjectCode ? (
                                <div className="text-caption font-normal text-text-muted">{subjectName(cell.subjectCode)}</div>
                              ) : null}
                              {cell.optionName ? (
                                <div className="text-caption font-normal text-text-muted">
                                  {t("unitTable.option", { name: cell.optionName })}
                                </div>
                              ) : null}
                            </td>
                            <td className="px-3 py-2.5">
                              <div>{t(`types.${cell.questionType}`)}</div>
                              {cell.fromCluster ? (
                                <span className="text-caption text-text-muted">{t("unitTable.fromCluster")}</span>
                              ) : null}
                            </td>
                            <td className="px-3 py-2.5 text-right tabular-nums">
                              <div>{cell.requiredCount}</div>
                              {cell.onPaperCount > cell.requiredCount ? (
                                <div className="text-caption text-text-muted">
                                  {t("unitTable.onPaperNote", { total: cell.onPaperCount })}
                                </div>
                              ) : null}
                            </td>
                            <td className="px-3 py-2.5">
                              <div className="flex flex-wrap items-center gap-1.5">
                                {cell.omitted ? (
                                  <StatusChip tone="neutral">{t("status.omitted")}</StatusChip>
                                ) : lc.overridden ? (
                                  <StatusChip tone="info" data-testid="scoring-override-badge">
                                    {t("inheritance.override")}
                                  </StatusChip>
                                ) : (
                                  <StatusChip tone="neutral" data-testid="scoring-inherit-badge">
                                    {t("inheritance.inherit")}
                                  </StatusChip>
                                )}
                                {lc.status && lc.status !== "OFFICIAL" && !cell.omitted ? (
                                  <StatusChip tone={statusTone(lc.status)}>{t(`dataStatus.${lc.status}`)}</StatusChip>
                                ) : null}
                                {lc.needsReview ? (
                                  <StatusChip tone="danger">{t("status.review")}</StatusChip>
                                ) : null}
                              </div>
                              <div className="mt-1 text-text-primary">{ruleSummary(lc.rule, t, n, lc.blockPoints)}</div>
                              {lc.overridden && defaultSummary ? (
                                <div className="text-caption text-text-muted">
                                  {t("inheritance.defaultWas", { rule: defaultSummary })}
                                </div>
                              ) : null}
                              {lc.needsReview && cell.previous ? (
                                <div className="mt-0.5 text-caption text-warning">
                                  {t("reviewDiff", {
                                    before: cell.previous.questionCount ?? 0,
                                    after: cell.requiredCount,
                                  })}
                                </div>
                              ) : null}
                              {lc.missing.length > 0 && !cell.omitted ? (
                                <div className="mt-0.5 text-caption text-danger">
                                  {t("drawer.missing", {
                                    fields: lc.missing
                                      .map((f) => t(`missingFields.${f.replaceAll(".", "_")}`))
                                      .join(", "),
                                  })}
                                </div>
                              ) : null}
                              {!dirty &&
                              !cell.omitted &&
                              cell.issues.some((i) => i.code === "SCORING_POOL_TYPE_POINTS_MISMATCH") ? (
                                <div className="mt-0.5 text-caption text-danger" role="alert">
                                  {t("issues.SCORING_POOL_TYPE_POINTS_MISMATCH")}
                                </div>
                              ) : null}
                            </td>
                            <td className="px-3 py-2.5 text-right tabular-nums">
                              {cell.omitted ? (
                                <span className="text-text-muted">—</span>
                              ) : lc.rule?.mode === "IRT" ? (
                                <span className="font-medium text-text-primary">
                                  {lc.cellMax !== null ? `${n(lc.cellMax)} (IRT)` : "IRT"}
                                </span>
                              ) : canInlineTotal ? (
                                <div className="ml-auto w-24">
                                  <DecimalInput
                                    aria-label={t("unitTable.inlinePartTotalAria", {
                                      part: cell.partName,
                                      type: t(`types.${cell.questionType}`),
                                    })}
                                    value={lc.partTotal ?? lc.cellMax}
                                    onValueChange={(v) => handleInlinePartTotalChange(lc, v)}
                                  />
                                  {lc.blockPoints.length > 0 ? (
                                    <span className="mt-0.5 block text-caption text-text-muted">
                                      {t("unitTable.blockPointsShort", {
                                        points: formatDistinctBlockPoints(lc.blockPoints, n),
                                      })}
                                    </span>
                                  ) : lc.maxPerQuestion !== null ? (
                                    <span className="mt-0.5 block text-caption text-text-muted">
                                      {t("unitTable.eachShort", { each: n(lc.maxPerQuestion) })}
                                    </span>
                                  ) : null}
                                </div>
                              ) : (
                                <span className="font-semibold text-text-primary">
                                  {lc.cellMax === null ? t("notSet") : n(lc.cellMax)}
                                </span>
                              )}
                            </td>
                            <td className="px-3 py-2.5 text-right">
                              {canEdit && !cell.omitted ? (
                                <div className="flex flex-wrap justify-end gap-1">
                                  <Button
                                    type="button"
                                    variant="link"
                                    size="sm"
                                    onClick={() => openCellEditor(lc)}
                                    data-testid={`edit-cell-${cell.questionType}`}
                                  >
                                    <PenLine aria-hidden />
                                    {t("edit")}
                                  </Button>
                                  {lc.needsReview ? (
                                    <Button
                                      type="button"
                                      variant="link"
                                      size="sm"
                                      onClick={() => setDraft((cur) => markCellReviewed(cur, cell.cellKey))}
                                    >
                                      {t("markReviewed")}
                                    </Button>
                                  ) : null}
                                  {lc.overridden ? (
                                    <Button
                                      type="button"
                                      variant="link"
                                      size="sm"
                                      title={t("restore.cellTitle")}
                                      onClick={() => setDraft((cur) => removeOverrideForCell(cur, cell, lc.level))}
                                      data-testid={`restore-cell-${cell.questionType}`}
                                    >
                                      <RotateCcw aria-hidden />
                                      <span className="sr-only">{t("restore.cellTitle")}</span>
                                    </Button>
                                  ) : null}
                                </div>
                              ) : null}
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                    <tfoot className="border-t-2 border-border bg-subtle/60 font-semibold">
                      <tr>
                        <td colSpan={4} className="px-3 py-2.5 text-text-primary">
                          {t("unitTable.totalRow", { name: activeUnit.name })}
                          {activeUnit.targetScale !== null && !activeUnit.irt ? (
                            <span className="ml-2 text-caption font-normal text-text-muted">
                              {t("unitTable.scaleLabel", { scale: n(activeUnit.targetScale) })}
                            </span>
                          ) : null}
                        </td>
                        <td className="px-3 py-2.5 text-right tabular-nums">
                          {activeUnit.irt ? (
                            <span className="text-primary-text">
                              {activeUnit.targetScale !== null ? `${n(activeUnit.targetScale)} (IRT)` : "IRT"}
                            </span>
                          ) : (
                            <span className={activeUnit.scaleMatch ? "text-success" : "text-danger"} data-testid="scoring-unit-total">
                              {activeUnit.actualTotal === null ? t("notSet") : n(activeUnit.actualTotal)}
                              {activeUnit.targetScale !== null ? ` / ${n(activeUnit.targetScale)}` : ""}
                            </span>
                          )}
                          {!activeUnit.irt && !activeUnit.scaleMatch && activeUnit.actualTotal !== null && activeUnit.targetScale !== null ? (
                            <div className="text-caption font-normal text-danger">
                              {t("unitTable.diff", {
                                diff: n(roundPoints(activeUnit.actualTotal - activeUnit.targetScale)),
                              })}
                            </div>
                          ) : null}
                        </td>
                        <td />
                      </tr>
                    </tfoot>
                  </table>
                </div>
              </Card>
            ) : null}

            {/* Khối phụ: Band & Chấm thử cả bài (thu gọn mặc định để giữ màn hình 3 cột gọn gàng) */}
            <div className="flex flex-col gap-3">
              <Button
                type="button"
                variant="secondary"
                size="sm"
                className="w-fit"
                onClick={() => setShowAdvanced((v) => !v)}
              >
                {showAdvanced ? t("advanced.hide") : t("advanced.show")}
              </Button>
              {showAdvanced ? (
                <>
                  <ScoringSettingsCard
                    settings={draft.settings}
                    disabled={!canEdit}
                    issues={dirty ? [] : scoring.issues.filter((i) => i.field?.startsWith("settings") ?? false)}
                    onChange={(settings) => setDraft((cur) => ({ ...cur, settings }))}
                  />
                  <ScoringTrialCard
                    examId={exam.id}
                    lives={liveCells}
                    draft={dirty ? { draft, revision: scoring.revision } : null}
                  />
                </>
              ) : null}
            </div>
          </div>

          {/* ==================== CỘT PHẢI (5.4): Kiểm tra tự động + Thao tác nhanh ==================== */}
          <aside className="flex flex-col gap-4" aria-label={t("right.ariaLabel")} data-testid="scoring-right-column">
            <Card className="flex flex-col gap-3" data-testid="scoring-auto-checks">
              <h2 className="text-title font-semibold text-text-primary">{t("right.checksTitle")}</h2>
              <ul className="flex flex-col gap-2.5 text-body">
                <CheckRow ok={scaleMatched} label={t("right.checkScale")} />
                <CheckRow ok={scoring.checks.questionCountMatched} label={t("right.checkQuestionCount")} />
                <CheckRow ok={allTypesHaveRules} label={t("right.checkAllTypes")} />
                <li className="flex items-start gap-2">
                  <CircleAlert
                    aria-hidden
                    className={
                      conventionCount + undefinedCount > 0
                        ? "mt-0.5 size-4 shrink-0 text-warning"
                        : "mt-0.5 size-4 shrink-0 text-success"
                    }
                  />
                  <span className="text-text-secondary">
                    {t("right.checkUnverified", { convention: conventionCount, undefined: undefinedCount })}
                  </span>
                </li>
                {needsReviewCount > 0 ? (
                  <li className="flex items-start gap-2 text-danger">
                    <XCircle aria-hidden className="mt-0.5 size-4 shrink-0" />
                    <span>{t("right.checkNeedsReview", { count: needsReviewCount })}</span>
                  </li>
                ) : null}
              </ul>

              {mismatchedUnits.length > 0 ? (
                <div className="flex flex-col gap-1.5 rounded-lg border border-danger/30 bg-danger-bg/60 p-2.5">
                  <span className="text-caption font-semibold text-danger">{t("right.mismatchedTitle")}</span>
                  <ul className="flex flex-col gap-1">
                    {mismatchedUnits.map((u) => (
                      <li key={u.unitId}>
                        <button
                          type="button"
                          onClick={() => setSelectedUnitId(u.unitId)}
                          className="text-caption text-danger underline-offset-2 hover:underline tabular-nums"
                        >
                          {u.name}: {u.actualTotal === null ? "—" : n(u.actualTotal)} / {u.targetScale === null ? "—" : n(u.targetScale)}
                        </button>
                      </li>
                    ))}
                  </ul>
                </div>
              ) : null}
            </Card>

            <Card className="flex flex-col gap-2.5" data-testid="scoring-quick-actions">
              <h2 className="text-title font-semibold text-text-primary">{t("right.actionsTitle")}</h2>
              {canEdit ? (
                <>
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    disabled={dirty || liveUnits.length < 2}
                    title={
                      dirty
                        ? t("restore.saveFirst")
                        : liveUnits.length < 2
                          ? t("copyUnit.needTwoUnits")
                          : undefined
                    }
                    onClick={() => setCopyOpen(true)}
                    className="h-auto min-h-9 w-full justify-start py-2 text-left whitespace-normal"
                    data-testid="scoring-copy-unit-btn"
                  >
                    <Copy aria-hidden />
                    {t("right.copyToOtherUnits")}
                  </Button>
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    disabled={dirty || (!scoring.hasOverrides && liveUnits.every((u) => !u.hasOverride))}
                    title={dirty ? t("restore.saveFirst") : undefined}
                    onClick={() => setRestoring({ scope: "EXAM", targetId: null, label: t("examWide") })}
                    className="h-auto min-h-9 w-full justify-start py-2 text-left whitespace-normal"
                    data-testid="scoring-restore-all-btn"
                  >
                    <RotateCcw aria-hidden />
                    {t("right.restoreAll")}
                  </Button>
                  <div className="mt-1 border-t border-border pt-3">
                    <Button
                      type="button"
                      size="md"
                      className="w-full"
                      loading={save.isPending && (intent === "continue" || intent === "review")}
                      disabled={!canCompleteStep3 || save.isPending}
                      onClick={() => void submit(fromReview ? "review" : "continue")}
                      data-testid="scoring-complete-step3-btn"
                    >
                      {fromReview ? t("saveAndReturnReview") : t("right.completeStep3")}
                      <ArrowRight aria-hidden />
                    </Button>
                    {!canCompleteStep3 ? (
                      <p className="mt-1.5 text-caption text-danger" role="status">
                        {!scaleMatched
                          ? t("right.lockedByScale")
                          : hasPoolTypePointsMismatch
                            ? t("issues.SCORING_POOL_TYPE_POINTS_MISMATCH")
                            : t("right.lockedByMissing")}
                      </p>
                    ) : null}
                  </div>
                </>
              ) : (
                <p className="text-caption text-text-muted">{t("readOnly")}</p>
              )}
            </Card>
          </aside>
        </div>
      )}

      {/* Ngăn trượt sửa quy tắc (mục 5.5) */}
      <RuleEditorDrawer
        target={drawerTarget}
        templates={scoring.templates}
        savingDefault={saveDefault.isPending}
        onClose={() => setDrawerTarget(null)}
        onSaveOverride={(override) => {
          setDraft((cur) => upsertOverride(cur, override));
          notify.success(t("drawer.appliedToDraft"));
        }}
        onSaveKindDefault={async (payload) => {
          await saveDefault.mutateAsync(payload);
          notify.success(t("drawer.defaultSaved"));
        }}
      />

      <CopyUnitDialog
        examId={exam.id}
        revision={scoring.revision}
        open={copyOpen}
        sourceUnit={activeUnit}
        units={liveUnits}
        onClose={() => setCopyOpen(false)}
      />

      <RestoreDialog
        examId={exam.id}
        revision={scoring.revision}
        target={restoring}
        onClose={() => setRestoring(null)}
      />

      {canEdit ? (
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
      ) : null}
    </div>
  );
}

function CheckRow({ ok, label }: { ok: boolean; label: string }) {
  return (
    <li className="flex items-start gap-2">
      {ok ? (
        <CheckCircle2 aria-hidden className="mt-0.5 size-4 shrink-0 text-success" />
      ) : (
        <XCircle aria-hidden className="mt-0.5 size-4 shrink-0 text-danger" />
      )}
      <span className={ok ? "text-text-primary" : "font-medium text-danger"}>{label}</span>
    </li>
  );
}
