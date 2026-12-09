"use client";

import { Button, Card, cn, ConfirmDialog, EmptyState, LiveStatus, notify, Skeleton } from "@thi360/ui";
import { ArrowLeft, ArrowRight, ClipboardCheck, Info, LayoutList, Save, TriangleAlert } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { useCallback, useEffect, useEffectEvent, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { focusExamQuotaWhenReady } from "../exam-overview";
import { focusMapidRuleWhenReady, isReferenceStrand, mapidViewMode, recomputeChangedRules } from "../mapid-rules";
import { useContentReference, useReferenceLookup } from "@/features/content/queries";
import type { ContentReference } from "@/features/content/types";
import { getErrorStatus } from "@/lib/api/query-client";
import { examQuotaBlockers, fillReviewCounts, type SaveBlocker, saveBlockers } from "../allocation";
import {
  HsaExamContext,
  isHsaExam,
  normalizeHsaParts,
  supportsMapidRules,
  useHsaNormalizedDraft,
} from "../hsa-enforcement";
import { strandTable } from "../reference-distribution";
import { yearsNeedConfirmation } from "../check";
import { matchingTemplates } from "../create-exam-schema";
import { formatDisplayScore, roundForDisplay } from "../display-number";
import { examTabFromPathname, examTabHref, isFromReview, REVIEW_ROW_PARAM, reviewReturnHref } from "../editor-tabs";
import { readReviewRow, revealReviewRow } from "../review-row-location";
import { addPoolSection } from "../coded-part";
import type { MatrixAxes } from "../matrix";
import { useExam, useExamKindRules, useExamStructure, useExamStructureSummary, useExamTemplates, useUpdateExamInfo, useUpdateExamStructure } from "../queries";
import { setSubjectChoiceChoose, setSubjectChoicePickCount, withSectionTarget } from "../structure-rules";
import { ExamsApiError } from "../errors";
import type { ExamDetail, ExamKindStructureRules, ExamPart, ExamQuota, ExamSection, ExamStructure, ExamTemplate } from "../types";
import { requestBlockFieldFocus } from "./block-field-focus";
import { BlockEditor } from "./block-editor";
import type { TopicQuotaServerError } from "./topic-quota-table";
import {
  addBlock,
  addBranch,
  confirmOption,
  defaultSelection,
  ENGLISH_CODE,
  findBlock,
  type DraftLocation,
  draftTotals,
  findSection,
  moveBlock,
  newBlock,
  removeBlock,
  removeOption,
  selectionExists,
  setEnglishOption,
  setPartChoose,
  setPartPoints,
  type StructureSelection,
  updateBlock,
  updatePart,
  updateSection,
  validateDraft,
} from "./exam-structure-draft";
import { useMapidRuleText } from "./mapid-rules-table";
import { ExamOverviewPanel } from "./exam-overview-panel";
import { optionLabel, type StructureNames, useStructureIssueText } from "./exam-structure-issues";
import { describeStructureChanges } from "./exam-structure-changes";
import { ExamStructureLeaveDialog, type LeaveDestination } from "./exam-structure-leave-dialog";
import { ExamStructureList } from "./exam-structure-list";
import { ExamStructurePartPanel } from "./exam-structure-part-panel";
import { buildQuickCheckItems, type QuickCheckItem } from "./exam-structure-quick-check";
import { ExamStructureSubjectPanel } from "./exam-structure-subject-panel";
import { SectionCheckStatusContext, SectionCheckStatusHint } from "./section-check-status";
import { ExamStructureAlertsBanner, ExamStructureStatusStrip } from "./exam-structure-summary";
import { ExamName, reviewHref, richNodes } from "./exam-review-shared";
import { showsStructureVersion, StructureVersionPicker } from "./structure-version-picker";
import { SubjectChoiceNav } from "./subject-choice-nav";
import { ReviewSettingsFields, reviewDurationValid, reviewScaleValid } from "./review-settings-fields";
import { usePartNames } from "./create-exam-fields";
import { vactSectionPartCode } from "../create-exam-row-label";
import { ReferenceStrands } from "./reference-strands";
import { ScoringExamples, StrandReference } from "./scoring-examples";
import { useUnsavedChangesGuard } from "@/features/shell/unsaved-changes-guard";
import { DIFFICULTY_FIELD, OVER_BUDGET } from "../difficulty-budget";
import { formBlockingIssues, type BlockingIssue } from "../subject-forms/blocking";
import { SubjectFormScreen } from "../subject-forms/form-renderers";
import { FullFormNotice } from "../subject-forms/full-form-notice";
import { MATRIX_ISSUE_CODES } from "../subject-forms/matrix-blocking";
import { focusFormTarget, formTarget, isTsaTargetField, type FormTarget } from "../subject-forms/navigation";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { formKindCode, rowsWithoutDefaultConditions } from "../subject-forms/registry";
import { SubjectTargetField } from "../subject-forms/subject-target-field";
import { isLiteratureSection, newLiteratureRow, omittedWhenSaved, removableRow, removeLiteratureRow, rowAddState, scaleChange, syncLiterature } from "../literature-rows";
import { sectionCaseCounts } from "../subject-matrix";
import { KIND_PANELS } from "../subject-forms/kind-panels";
import { pinnedForm, selectAllSubjectForms, type SubjectFormPins } from "../subject-forms/selection";

const SELECTION_PARAMS = { exam: "exam", part: "part", option: "option", section: "section", block: "block", rule: "rule", quota: "quota", field: "field" } as const;

function readSelectionFromUrl(parts: readonly ExamPart[]): StructureSelection | null {
  if (typeof window === "undefined") return null;
  const params = new URLSearchParams(window.location.search);
  const blockId = params.get(SELECTION_PARAMS.block);
  const row = readReviewRow(params)?.row;
  if (row) {
    const sectionId = params.get("section");
    if (sectionId && findSection(parts, sectionId)) return { kind: "section", sectionId };
    const found = findBlock(parts, row);
    if (found) return { kind: "section", sectionId: found.section.id };
    const partId = params.get("part");
    const optionId = params.get("option");
    if (partId && optionId) return { kind: "option", partId, optionId };
  }
  if (params.get(SELECTION_PARAMS.exam) === "1" || params.get(SELECTION_PARAMS.quota)) return { kind: "exam" };
  if (blockId) return { kind: "block", blockId };
  const sectionId = params.get(SELECTION_PARAMS.section);
  if (sectionId) return { kind: "section", sectionId };
  const partId = params.get(SELECTION_PARAMS.part);
  const optionId = params.get(SELECTION_PARAMS.option);
  if (partId && optionId) return { kind: "option", partId, optionId };
  return partId ? { kind: "part", partId } : null;
}

/** Ghi mục đang mở vào `?block=` / `?section=` / `?option=&part=` / `?part=` (giữ tham số xem trạng thái của màn) để tải lại hoặc gửi đường dẫn vẫn mở đúng chỗ. */
function writeSelectionToUrl(selection: StructureSelection): void {
  const url = new URL(window.location.href);
  const leavingRow = readReviewRow(url.searchParams) !== null;
  url.searchParams.delete(REVIEW_ROW_PARAM);
  url.searchParams.delete(SELECTION_PARAMS.exam);
  url.searchParams.delete(SELECTION_PARAMS.block);
  url.searchParams.delete(SELECTION_PARAMS.section);
  url.searchParams.delete(SELECTION_PARAMS.option);
  url.searchParams.delete(SELECTION_PARAMS.part);
  url.searchParams.delete(SELECTION_PARAMS.rule);
  url.searchParams.delete(SELECTION_PARAMS.quota);
  url.searchParams.delete(SELECTION_PARAMS.field);
  if (selection.kind === "exam") url.searchParams.set(SELECTION_PARAMS.exam, "1");
  else if (selection.kind === "block") url.searchParams.set(SELECTION_PARAMS.block, selection.blockId);
  else if (selection.kind === "section") url.searchParams.set(SELECTION_PARAMS.section, selection.sectionId);
  else {
    url.searchParams.set(SELECTION_PARAMS.part, selection.partId);
    if (selection.kind === "option") url.searchParams.set(SELECTION_PARAMS.option, selection.optionId);
  }
  if (leavingRow) window.history.pushState(window.history.state, "", url);
  else window.history.replaceState(window.history.state, "", url);
}

export function ExamStructureView({ examId }: { examId: string }) {
  const t = useTranslations("exams.structure");
  const common = useTranslations("common");
  const structureQuery = useExamStructure(examId);
  // Bước 4 cũng dùng /structure. Nếu bản đệm đang được làm mới lúc mở liên kết, đợi bản mới
  // trước khi ghim biểu mẫu và định vị. Các lần làm mới sau đó không được gỡ bản nháp đang sửa.
  const [waitForRowStructure, setWaitForRowStructure] = useState(() => structureQuery.isFetching &&
    typeof window !== "undefined" && readReviewRow(new URLSearchParams(window.location.search)) !== null);
  if (waitForRowStructure && !structureQuery.isFetching) setWaitForRowStructure(false);
  const examQuery = useExam(examId);
  const kindRulesQuery = useExamKindRules(examQuery.data?.kind ?? "");
  const referenceQuery = useContentReference();
  // Mẫu cấu trúc dùng cho phiên bản cấu trúc, nút đặt lại mặc định môn và bài ôn (màn rút gọn).
  const templatesQuery = useExamTemplates();

  if (waitForRowStructure || structureQuery.isPending || referenceQuery.isPending || examQuery.isPending || templatesQuery.isPending || kindRulesQuery.isLoading) {
    return (
      <div role="status" aria-label={common("loading")} className="grid grid-cols-1 gap-4 lg:grid-cols-[18.75rem_minmax(0,1fr)]">
        <Skeleton className="h-96" />
        <div className="flex flex-col gap-4">
          <Skeleton className="h-24" />
          <Skeleton className="h-96" />
        </div>
      </div>
    );
  }

  // Lần làm mới nền lỗi khi dữ liệu đã có trong bộ nhớ đệm không được gỡ trình sửa (mất bản nháp chưa lưu, R2-02).
  if (structureQuery.isError || referenceQuery.isError || examQuery.isError || (templatesQuery.isError && templatesQuery.data === undefined)) {
    return (
      <Card>
        <EmptyState
          icon={<TriangleAlert />}
          headingLevel={2}
          title={t("errorTitle")}
          description={t("errorDescription")}
          action={
            <Button
              variant="secondary"
              onClick={() => {
                void structureQuery.refetch();
                void referenceQuery.refetch();
                void examQuery.refetch();
                void templatesQuery.refetch();
              }}
            >
              {common("retry")}
            </Button>
          }
        />
      </Card>
    );
  }

  if (structureQuery.data.parts.length === 0) {
    return (
      <Card>
        <EmptyState
          icon={<LayoutList />}
          headingLevel={2}
          title={t("emptyTitle")}
          description={t("emptyDescription")}
          action={
            <Button asChild variant="secondary">
              <Link href={examTabHref(examId, "general")}>{t("emptyAction")}</Link>
            </Button>
          }
        />
      </Card>
    );
  }

  return (
    <HsaExamContext.Provider value={isHsaExam(examQuery.data.kind)}>
      <StructureEditor
        exam={examQuery.data}
        structure={structureQuery.data}
        syncKey={structureQuery.dataUpdatedAt}
        reference={referenceQuery.data}
        templates={templatesQuery.data ?? []}
        template={templatesQuery.data?.find((item) => item.code === examQuery.data.templateCode) ?? null}
        kindRules={kindRulesQuery.data ?? null}
        kindRulesError={kindRulesQuery.isError && kindRulesQuery.data === undefined}
        onRetryKindRules={() => {
          void kindRulesQuery.refetch();
        }}
      />
    </HsaExamContext.Provider>
  );
}

function StructureEditor({
  exam,
  structure: loadedStructure,
  syncKey,
  reference,
  templates,
  template,
  kindRules,
  kindRulesError,
  onRetryKindRules,
}: {
  exam: ExamDetail;
  structure: ExamStructure;
  syncKey: number;
  reference: ContentReference;
  templates: readonly ExamTemplate[];
  template: ExamTemplate | null;
  kindRules: ExamKindStructureRules | null;
  kindRulesError: boolean;
  onRetryKindRules: () => void;
}) {
  const reviewMode = exam.buildMode === "REVIEW";
  // Bài ôn mới tạo có nhóm duy nhất chưa khai số câu: điền số câu bước 1 để màn, tổng và nội dung lưu cùng một số (V-01b).
  const structure = useMemo(
    () => (reviewMode ? { ...loadedStructure, parts: fillReviewCounts(loadedStructure.parts) } : loadedStructure),
    [loadedStructure, reviewMode],
  );
  const t = useTranslations("exams.structure");
  const common = useTranslations("common");
  const commonT = useTranslations("exams.subjectForm.common");
  const rowsT = useTranslations("exams.subjectForm.rows");
  const matrixErrorsT = useTranslations("exams.subjectForm.matrix.errors");
  const tsaT = useTranslations("exams.tsa");
  const examsT = useTranslations("exams");
  const format = useFormatter();
  const lookup = useReferenceLookup(reference);
  const partNames = usePartNames();
  const mapidText = useMapidRuleText(reference);
  const save = useUpdateExamStructure(exam.id);
  const saveInfo = useUpdateExamInfo(exam.id);
  const savingRef = useRef(false);
  const [saveFailure, setSaveFailure] = useState<{ message: string; retryable: boolean; retryOptions: { onSaved?: () => void; onFailed?: (message: string) => void } } | null>(null);
  const summaryQuery = useExamStructureSummary(exam.id);
  const [quickCheckOpen, setQuickCheckOpen] = useState(false);
  const [fromReview, setFromReview] = useState(() => typeof window !== "undefined" && isFromReview(window.location.search));

  const hsa = isHsaExam(exam.kind);
  const [draft, setDraft] = useState<ExamPart[]>(structure.parts);
  const [quotas, setQuotas] = useState<ExamQuota[]>(structure.examQuotas ?? []);
  useHsaNormalizedDraft(hsa, draft, setDraft);
  const [baseline, setBaseline] = useState(() => JSON.stringify(structure.parts));
  const baselineParts = useMemo(() => JSON.parse(baseline) as ExamPart[], [baseline]);
  const [quotaBaseline, setQuotaBaseline] = useState(() => JSON.stringify(structure.examQuotas ?? []));
  const [syncedKey, setSyncedKey] = useState(syncKey);
  const draftJson = JSON.stringify(draft);
  /** Mọi lần sửa của người dùng: Ngữ văn thêm, xóa, đổi dòng thì số câu, điểm của phần và thứ tự câu đổi theo (R-17). */
  const editDraft = (update: (parts: ExamPart[]) => ExamPart[]) =>
    setDraft((parts) => (reviewMode ? update(parts) : recomputeChangedRules(parts, syncLiterature(exam.kind, parts, update(parts), baselineParts))));
  const literature = (section: ExamSection) => !reviewMode && isLiteratureSection(exam.kind, section.subjectCode);
  const draftDirty = draftJson !== baseline || JSON.stringify(quotas) !== quotaBaseline;
  // Nhập thô của biểu mẫu theo môn (FTM R-15): giá trị đã gõ mà chưa ghi được vào bản nháp. Sống theo phiên của view, không vào `PUT`.
  const [rawInputs] = useState(createRawInputStore);
  const rawEntries = useSyncExternalStore(rawInputs.subscribe, rawInputs.getSnapshot, rawInputs.getSnapshot);
  /** Có thay đổi chưa lưu khi bản nháp khác bản đã nạp hoặc còn nhập thô; dùng cho mọi chỗ hỏi trước khi mất dữ liệu. `dirty` giữ nghĩa cũ (chỉ bản nháp) cho danh sách thay đổi. */
  // Bài ôn theo môn (uniworkos 1771): thời lượng chung và thang điểm đặt ở bước 2, thuộc thông tin bài (PATCH) và lưu cùng nút Lưu.
  // Chỉ giữ giá trị người dùng đã sửa; chưa sửa thì đọc từ bài.
  const [reviewEdits, setReviewEdits] = useState<{ durationMinutes?: number | null; maxScore?: number | null }>({});
  // Bài SHARED chưa có thời lượng đọc về 0 (tổng các phần); 0 không phải thời lượng hợp lệ nên coi như chưa đặt.
  const reviewSavedDuration = exam.durationMinutes > 0 ? exam.durationMinutes : null;
  const reviewInfoPatch: { durationMinutes?: number; maxScore?: number } = {};
  if (reviewMode && exam.timing === "SHARED" && reviewEdits.durationMinutes != null && reviewEdits.durationMinutes !== reviewSavedDuration) {
    reviewInfoPatch.durationMinutes = reviewEdits.durationMinutes;
  }
  if (reviewMode && reviewEdits.maxScore != null && reviewEdits.maxScore !== exam.maxScore) reviewInfoPatch.maxScore = reviewEdits.maxScore;
  // Bài ôn theo phần (PER_PART): thời lượng nằm ở phần của bản nháp.
  const reviewInfoInvalid =
    !reviewDurationValid(reviewEdits.durationMinutes ?? null) ||
    !reviewScaleValid(reviewEdits.maxScore ?? null) ||
    (reviewMode && exam.timing !== "SHARED" && draft.some((part) => part.durationMinutes != null && !Number.isInteger(part.durationMinutes)));
  const hasUnsavedChanges = draftDirty || rawEntries.length > 0 || Object.keys(reviewInfoPatch).length > 0;
  const dirty = draftDirty;
  // Dữ liệu mới từ máy chủ (sau khi lưu, hoặc lane khác làm mới) chỉ thay bản nháp khi không còn gì chưa lưu, kể cả nhập thô.
  if (syncKey !== syncedKey) {
    setSyncedKey(syncKey);
    if (!hasUnsavedChanges) {
      setDraft(structure.parts);
      setBaseline(JSON.stringify(structure.parts));
      setQuotas(structure.examQuotas ?? []);
      setQuotaBaseline(JSON.stringify(structure.examQuotas ?? []));
    }
  }
  const draftSnapshot = `${draftJson}\n${JSON.stringify(quotas)}`;
  const [topicFailure, setTopicFailure] = useState<{ code: TopicQuotaServerError; snapshot: string } | null>(null);
  const topicError = topicFailure && topicFailure.snapshot === draftSnapshot ? topicFailure.code : null;
  // Lỗi 422 `EXAM_QUOTA_SCOPE_INVALID` của chỉ tiêu cấp bài: hiện ở khối chỉ tiêu cấp bài khi danh sách còn như lúc lưu lỗi.
  const [quotaScopeFailure, setQuotaScopeFailure] = useState<string | null>(null);
  const quotaScopeError = quotaScopeFailure !== null && quotaScopeFailure === JSON.stringify(quotas);

  // Biểu mẫu theo môn (FTM R-1, R-2): tính một lần khi mở và khi nạp mẫu, ghim trong phiên; sửa bản nháp không đổi.
  const selectionExam = useMemo(() => ({ kind: exam.kind, buildMode: exam.buildMode }), [exam.kind, exam.buildMode]);
  const pinForms = (parts: readonly ExamPart[]): SubjectFormPins => selectAllSubjectForms(selectionExam, hsa ? normalizeHsaParts(parts) : parts);
  const [pinnedForms, setPinnedForms] = useState<SubjectFormPins>(() => pinForms(structure.parts));
  const [focusRequest, setFocusRequest] = useState<{ target: FormTarget; nonce: number } | null>(() => {
    // `?section=…&field=DIFFICULTY:<mức>` (liên kết của trang Kiểm tra): mở đúng ô. Lỗi TSA: `?block=…&field=childConditions:<n>`
    // mở hàng vị trí n của dòng chùm.
    const params = new URLSearchParams(window.location.search);
    if (readReviewRow(params)) return null;
    const sectionId = params.get(SELECTION_PARAMS.section);
    const blockId = params.get(SELECTION_PARAMS.block);
    const field = params.get(SELECTION_PARAMS.field);
    if (blockId && isTsaTargetField(field)) {
      const found = findBlock(structure.parts, blockId);
      const target = found && formTarget(pinnedForm(pinnedForms, found.section.id), { sectionId: found.section.id, blockId, field });
      return target ? { target, nonce: 0 } : null;
    }
    if (!sectionId || !field?.startsWith(DIFFICULTY_FIELD) || !findSection(structure.parts, sectionId)) return null;
    const target = formTarget(pinnedForm(pinnedForms, sectionId), { sectionId, field });
    return target && { target, nonce: 0 };
  });
  const formRegionRef = useRef<HTMLDivElement>(null);
  const toolbarRef = useRef<HTMLDivElement>(null);
  const [reviewRow, setReviewRow] = useState(() => readReviewRow(new URLSearchParams(window.location.search)));
  const [rowMissing, setRowMissing] = useState(false);
  const missingRef = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    if (rowMissing) {
      missingRef.current?.focus({ preventScroll: true });
      missingRef.current?.scrollIntoView({ block: "center", behavior: "instant" });
    }
  }, [rowMissing]);
  const focusNonce = useRef(0);
  /** Đổi mỗi lần bỏ thay đổi hoặc nạp mẫu để màn MT/DS dựng lại, không giữ chữ đang gõ của bản nháp đã bỏ. */
  const [formEpoch, setFormEpoch] = useState(0);

  const [selection, setSelection] = useState<StructureSelection | null>(() => {
    const fromUrl = readSelectionFromUrl(structure.parts);
    return fromUrl && selectionExists(structure.parts, fromUrl) ? fromUrl : defaultSelection(structure.parts);
  });
  const restoreLocation = useEffectEvent(() => {
    const params = new URLSearchParams(window.location.search);
    const next = readSelectionFromUrl(draft);
    setSelection(next && selectionExists(draft, next) ? next : defaultSelection(draft));
    setFocusRequest(null);
    setRowMissing(false);
    setFromReview(isFromReview(params));
    setReviewRow(readReviewRow(params));
  });
  useEffect(() => {
    const restore = () => restoreLocation();
    const onPageShow = (event: PageTransitionEvent) => { if (event.persisted) restore(); };
    window.addEventListener("popstate", restore);
    window.addEventListener("pageshow", onPageShow);
    return () => {
      window.removeEventListener("popstate", restore);
      window.removeEventListener("pageshow", onPageShow);
    };
  }, []);
  useEffect(() => {
    if (reviewRow && formRegionRef.current) return revealReviewRow(formRegionRef.current, toolbarRef.current, reviewRow, () => setRowMissing(true));
  }, [reviewRow]);
  // `?rule=` / `?quota=` (liên kết từ trang Kiểm tra và xem thử): cuộn tới quy tắc MAPID hoặc chỉ tiêu cấp bài khi mở trang.
  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    const ruleId = params.get(SELECTION_PARAMS.rule);
    if (ruleId) void focusMapidRuleWhenReady(ruleId);
    const quotaId = params.get(SELECTION_PARAMS.quota);
    if (quotaId) void focusExamQuotaWhenReady(quotaId);
  }, []);
  const requested = selection && selectionExists(draft, selection) ? selection : defaultSelection(draft);
  const requestedBlock = requested?.kind === "block" ? findBlock(draft, requested.blockId) : null;
  const routedTarget = requestedBlock ? formTarget(pinnedForm(pinnedForms, requestedBlock.section.id), { sectionId: requestedBlock.section.id, blockId: requestedBlock.block.id }) : null;
  const compactTarget = routedTarget !== null && routedTarget.kind !== "LEGACY_BLOCK" ? routedTarget : null;
  const current = useMemo<StructureSelection | null>(
    () =>
      requestedBlock && compactTarget !== null ? { kind: "section", sectionId: requestedBlock.section.id } : requested,
    [requestedBlock, compactTarget, requested],
  );
  // Đặt focus vào ô (MT) hay dòng (DS) của đích sau khi môn vẽ xong (R-15): đích của `?block=`, bấm lỗi, bấm tóm tắt, hoặc của lỗi chặn lưu.
  const activeTarget = focusRequest?.target ?? compactTarget;
  const focusKey = activeTarget ? JSON.stringify({ target: activeTarget, nonce: focusRequest?.nonce ?? 0, current }) : "";
  useEffect(() => {
    if (!focusKey || !formRegionRef.current) return;
    const { target } = JSON.parse(focusKey) as { target: FormTarget };
    focusFormTarget(formRegionRef.current, target);
  }, [focusKey]);
  const [liveMessage, setLiveMessage] = useState("");
  const [confirmDiscard, setConfirmDiscard] = useState(false);
  const guard = useUnsavedChangesGuard(hasUnsavedChanges);
  const [leaveError, setLeaveError] = useState<string | null>(null);
  // Dòng nhập theo tỷ lệ không ra chùm nguyên (R-142): lỗi báo tại dòng, bản nháp không đổi, nhưng không cho lưu cho đến khi sửa.
  const [rateInvalid, setRateInvalid] = useState(false);

  /** Mở mục trong bước 2: đổi môn/phần/nhóm luôn giữ toàn bộ dữ liệu đang chỉnh (UNI-1720). */
  const selectNow = useCallback((next: StructureSelection) => {
    setSelection(next);
    setReviewRow(null);
    setRowMissing(false);
    setFocusRequest(null);
    writeSelectionToUrl(next);
  }, []);
  const select = (next: StructureSelection) => {
    selectNow(next);
  };

  const axes = useMemo<MatrixAxes>(
    () => ({
      grades: reference.grades.map((grade) => grade.code),
      difficulties: reference.difficulties.map((difficulty) => difficulty.code),
    }),
    [reference],
  );
  const sectionName = useCallback(
    (section: ExamSection) => {
      const partCode = vactSectionPartCode(exam.kind, section);
      return partCode ? partNames.partName(partCode) : lookup.subject(section.subjectCode);
    },
    [exam.kind, partNames, lookup],
  );
  const names = useMemo<StructureNames>(
    () => ({
      subject: lookup.subject,
      section: sectionName,
      difficulty: lookup.difficulty,
      combination: (code) =>
        reference.combinations.find((combination) => combination.code === code)?.subjectCodes.map(lookup.subject).join(" – ") ??
        code,
    }),
    [lookup, reference, sectionName],
  );
  const shared = exam.timing === "SHARED";
  const issues = useMemo(() => validateDraft(draft, axes, { timing: exam.timing }), [draft, axes, exam.timing]);
  const totals = useMemo(
    () => draftTotals(draft, { sharedDuration: shared ? exam.durationMinutes : null, combinations: structure.combinations ?? [] }),
    [draft, shared, exam.durationMinutes, structure.combinations],
  );
  const scale = useMemo(() => scaleChange(exam, baselineParts, draft, structure.combinations ?? []), [exam, baselineParts, draft, structure.combinations]);
  const issueText = useStructureIssueText(draft, names);

  // Danh mục theo kỳ thi: quy tắc chấm mặc định, năng lực (V-ACT), tổ hợp và các môn ghép được khi sinh tổ hợp.
  const kind = reference.examKinds.find((item) => item.code === exam.kind);
  const kindCompetencies = useMemo(
    () => reference.competencies.filter((competency) => competency.examKindCodes.includes(exam.kind)),
    [reference, exam.kind],
  );
  const branchSubjects = reference.subjects;
  const yearsPending = yearsNeedConfirmation(exam);

  const announce = (message: string) => setLiveMessage(message);

  const handleAddBlock = (location: DraftLocation, section: ExamSection) => {
    const name = t("newBlockName", { subject: lookup.subject(section.subjectCode) });
    const block = literature(section) ? newLiteratureRow(section, name, rowsWithoutDefaultConditions(exam.kind)) : newBlock(name);
    editDraft((parts) => addBlock(parts, location, block));
    selectNow({ kind: "block", blockId: block.id });
    announce(t("blockAdded", { name: block.name }));
  };

  const saveErrorText = (error: unknown) => {
    // 412: bài đã được người khác sửa (không tự nạp lại để không mất bản nháp); 422: dữ liệu sai kiểu.
    const status = getErrorStatus(error);
    return status === 412 ? t("saveConflict") : status === 422 ? t("saveInvalid") : t("saveError");
  };

  const goToIssue = (issue: BlockingIssue) => {
    const target = formTarget(pinnedForm(pinnedForms, issue.sectionId), { sectionId: issue.sectionId, blockId: issue.blockId, field: issue.field });
    selectNow(target?.kind === "LEGACY_BLOCK" ? { kind: "block", blockId: target.blockId } : { kind: "section", sectionId: issue.sectionId });
    if (target && (target.kind !== "LEGACY_BLOCK" || target.field)) {
      focusNonce.current += 1;
      setFocusRequest({ target, nonce: focusNonce.current });
    }
  };
  const [pendingBlockedIssue, setPendingBlockedIssue] = useState<BlockingIssue | null>(null);
  const blockingMessage = useCallback(
    (issue: BlockingIssue) => {
      if (issue.message && tsaT.has(issue.message.key)) return tsaT(issue.message.key, issue.message.values);
      if (issue.code === "targetInvalid") return tsaT("rows.targetMin");
      return commonT("blocked");
    },
    [commonT, tsaT],
  );
  const blockedByForm = (onFailed?: (message: string) => void): boolean => {
    const issue = formBlockingIssues({ exam: selectionExam, draft, pinnedForms, rawInputs: rawEntries, scope: exam.scope, rules: kindRules, panels: KIND_PANELS })[0];
    if (!issue) return false;
    const message = blockingMessage(issue);
    if (onFailed) setPendingBlockedIssue(issue);
    else goToIssue(issue);
    if (!onFailed) notify.error(message);
    announce(message);
    onFailed?.(message);
    return true;
  };
  const discardAll = () => {
    setDraft(JSON.parse(baseline) as ExamPart[]);
    setQuotas(JSON.parse(quotaBaseline) as ExamQuota[]);
    setTopicFailure(null);
    setSaveFailure(null);
    // Bỏ thay đổi bỏ cả nhập thô và ghim lại biểu mẫu theo bản đã lưu (R-2, R-15): không còn lỗi chặn nào từ `id` cũ.
    rawInputs.clearAll();
    setFormEpoch((epoch) => epoch + 1);
    setPinnedForms(pinForms(JSON.parse(baseline) as ExamPart[]));
    setFocusRequest(null);
  };

  /** Lỗi của quy tắc MAPID nêu câu của quy tắc và lý do, không đẩy người dùng sang bảng phân bổ (R1-F4). */
  const ruleBlockedText = useCallback(
    (blocker: SaveBlocker): string | null => {
      const section = blocker.ruleId ? findSection(draft, blocker.sectionId)?.section : undefined;
      const rule = section?.mapidRules?.find((item) => item.id === blocker.ruleId);
      if (!section || !rule) return null;
      const sentence = mapidText.sentence(section, rule);
      return blocker.kind === "MAPID_COUNT"
        ? t("mapidCountBlocked", { rule: sentence, count: rule.count ?? 0, units: blocker.units ?? 0 })
        : t("mapidGroupBlocked", { rule: sentence, hasGroup: rule.deletedGroupName ? "yes" : "no", group: rule.deletedGroupName ?? "" });
    },
    [draft, mapidText, t],
  );

  const runSave = (options: { onSaved?: () => void; onFailed?: (message: string) => void } = {}) => {
    if (savingRef.current || save.isPending || saveInfo.isPending) return;
    if (kindRulesError) {
      const message = tsaT("rows.rulesLoadError");
      if (!options.onFailed) notify.error(message);
      announce(message);
      options.onFailed?.(message);
      return;
    }
    if (blockedByForm(options.onFailed)) return;
    if (rateInvalid) {
      const message = t("rateBlocked");
      if (!options.onFailed) notify.error(message);
      announce(message);
      options.onFailed?.(message);
      return;
    }
    // Bảng phân bổ còn lỗi người dùng phải sửa (tổng tỷ lệ khác 100%, quá 8 chỉ tiêu): mở đúng chỗ, không gửi lên máy chủ.
    const blocker = saveBlockers(draft, axes)[0];
    const quotaBlocked = blocker ? false : examQuotaBlockers(quotas).length > 0;
    if (blocker || quotaBlocked) {
      const message = (blocker && ruleBlockedText(blocker)) ?? t("allocationBlocked");
      if (!blocker) selectNow({ kind: "exam" });
      else selectNow(blocker.blockId ? { kind: "block", blockId: blocker.blockId } : { kind: "section", sectionId: blocker.sectionId });
      if (blocker?.ruleId) void focusMapidRuleWhenReady(blocker.ruleId);
      if (!options.onFailed) notify.error(message);
      announce(message);
      options.onFailed?.(message);
      return;
    }
    if (reviewInfoInvalid) {
      const message = t("reviewInfoBlocked");
      if (!options.onFailed) notify.error(message);
      announce(message);
      options.onFailed?.(message);
      return;
    }
    savingRef.current = true;
    setSaveFailure(null);
    const putStructure = (revision: number) => save.mutate(
      { parts: draft, examQuotas: quotas, expectedRevision: revision },
      {
        onSuccess: () => {
          savingRef.current = false;
          setSaveFailure(null);
          setBaseline(draftJson);
          setQuotaBaseline(JSON.stringify(quotas));
          setTopicFailure(null);
          const message =
            issues.length > 0
              ? t("savedNeedsCompletion")
              : exam.check.status === "UNCHECKED"
                ? t("saved")
                : t("savedRecheck");
          notify.success(message);
          announce(message);
          options.onSaved?.();
        },
        onError: (error) => failSave(error),
      },
    );
    const failSave = (error: unknown) => {
      savingRef.current = false;
      const status = getErrorStatus(error);
      const message = saveErrorText(error);
      // 422 của khối chỉ tiêu chủ đề hiện ngay ở khối đó (H20), không chỉ ở thông báo nổi: mở nhóm, môn đang quá hạn mức.
      const topic = (error instanceof ExamsApiError ? error.fieldErrors : []).find((item) => /topicQuotas/.test(item.field));
      if (topic) {
        setTopicFailure({ code: topic.code === "PERCENT_OUT_OF_RANGE" ? "PERCENT_OUT_OF_RANGE" : "MAX_TOPIC_QUOTAS", snapshot: draftSnapshot });
        const over = saveBlockers(draft, axes).find((item) => item.kind === "TOPIC_MAX");
        if (over) selectNow(over.blockId ? { kind: "block", blockId: over.blockId } : { kind: "section", sectionId: over.sectionId });
      }
      if (error instanceof ExamsApiError && error.code === "EXAM_QUOTA_SCOPE_INVALID") {
        setQuotaScopeFailure(JSON.stringify(quotas));
        selectNow({ kind: "exam" });
      }
      // Có `onFailed` thì nơi gọi tự hiện lỗi (ví dụ `role="alert"` trong hộp thoại chuyển mục); không toast kẻo trùng.
      if (!options.onFailed) {
        if (exam.kind === "TSA" || exam.kind in KIND_PANELS) setSaveFailure({ message, retryable: status !== 422, retryOptions: options });
        notify.error(message);
      }
      announce(message);
      options.onFailed?.(message);
    };
    // Bài ôn: lưu thời lượng, thang điểm (PATCH) trước, rồi cấu trúc với revision mới.
    if (Object.keys(reviewInfoPatch).length > 0) {
      saveInfo.mutate(
        { ...reviewInfoPatch, expectedRevision: exam.revision },
        {
          onSuccess: (detail) => {
            setReviewEdits({});
            putStructure(detail.revision);
          },
          onError: failSave,
        },
      );
    } else {
      putStructure(exam.revision);
    }
  };

  const blockingIssues = useMemo(
    () => formBlockingIssues({ exam: selectionExam, draft, pinnedForms, rawInputs: rawEntries, scope: exam.scope, rules: kindRules, panels: KIND_PANELS }),
    [selectionExam, draft, pinnedForms, rawEntries, exam.scope, kindRules],
  );

  const computeQuickCheckItems = useCallback(
    () =>
      buildQuickCheckItems({
        parts: draft,
        quotas,
        axes,
        issues,
        blockingIssues,
        rateInvalid,
        activeSelection: current,
        subjectName: lookup.subject,
        issueText,
        blockingText: (issue, subjectLabel) => {
          if (issue.message && tsaT.has(issue.message.key)) {
            return `${subjectLabel}: ${tsaT(issue.message.key, issue.message.values)}`;
          }
          const storedRaw = rawEntries.find(
            (entry) => entry.sectionId === issue.sectionId && entry.blockId === issue.blockId && entry.field === issue.field,
          );
          if (issue.code === OVER_BUDGET) {
            return t("issues.overBudget", { section: subjectLabel, difficulty: lookup.difficulty(issue.field?.split(":")[1] ?? "") });
          }
          switch (issue.code) {
            case MATRIX_ISSUE_CODES.setMin:
              return `${subjectLabel}: ${matrixErrorsT("setMin")}`;
            case MATRIX_ISSUE_CODES.setSizeMin:
              return `${subjectLabel}: ${matrixErrorsT("setSizeMin")}`;
            case MATRIX_ISSUE_CODES.structurePercentTotal:
              return `${subjectLabel}: ${matrixErrorsT("percentTotal", { total: storedRaw?.text ?? "" })}`;
            case "ROW_COUNT_NOT_POSITIVE":
              return `${subjectLabel}: ${t("issues.block.countNotPositive")}`;
            case "targetInvalid":
              return `${subjectLabel}: ${tsaT("rows.targetMin")}`;
            default:
              return `${subjectLabel}: ${commonT("blocked")}`;
          }
        },
        allocationText: (blocker, subjectLabel) => ruleBlockedText(blocker) ?? `${subjectLabel}: ${t("allocationBlocked")}`,
        examQuotaText: () => `${t("list.overview")}: ${t("allocationBlocked")}`,
        rateBlockedText: t("rateBlocked"),
        overviewLabel: t("list.overview"),
      }),
    [draft, quotas, axes, issues, blockingIssues, rateInvalid, current, lookup, issueText, rawEntries, matrixErrorsT, t, commonT, tsaT, ruleBlockedText],
  );

  // Chỉ tính danh sách kiểm tra nhanh khi panel đang mở để tránh quét toàn bài ở mỗi phím gõ.
  const quickCheckItems = useMemo(
    () => (quickCheckOpen ? computeQuickCheckItems() : []),
    [quickCheckOpen, computeQuickCheckItems],
  );

  /** Kiểm tra nhanh tại bước 2: kiểm trên toàn bộ dữ liệu đang nhập (gồm chưa lưu ở tất cả các môn), không lưu và không chuyển bước. */
  const handleQuickCheck = () => {
    const items = computeQuickCheckItems();
    setQuickCheckOpen(true);
    announce(
      items.length === 0
        ? t("quickCheck.valid")
        : t("quickCheck.invalidTitle", { count: items.length }),
    );
  };

  const handleQuickCheckGoTo = (item: QuickCheckItem) => {
    if (item.target.kind === "blocking") {
      goToIssue(item.target.issue);
      return;
    }
    if (item.target.blockField && item.target.selection.kind === "block") {
      requestBlockFieldFocus(item.target.selection.blockId, item.target.blockField);
    }
    selectNow(item.target.selection);
    if (item.target.ruleId) void focusMapidRuleWhenReady(item.target.ruleId);
    if (item.target.quotaId) void focusExamQuotaWhenReady(item.target.quotaId);
  };

  /** "Tiếp tục: Thiết lập điểm" (hoặc "Lưu và quay lại kiểm tra" khi đến từ bước 4): lưu toàn bộ thay đổi một lần rồi chuyển bước sau khi máy chủ xác nhận. */
  const handleContinue = () => {
    if (savingRef.current || save.isPending) return;
    const nextHref = fromReview
      ? hasUnsavedChanges
        ? reviewReturnHref(exam.id)
        : reviewHref(exam.id)
      : examTabHref(exam.id, "scoring");
    if (hasUnsavedChanges) {
      runSave({ onSaved: () => guard.leaveTo(nextHref) });
      return;
    }
    guard.leaveTo(nextHref);
  };

  const handleSaveDraftAndExit = () => {
    if (savingRef.current || save.isPending) return;
    if (hasUnsavedChanges) {
      runSave({ onSaved: () => guard.leaveTo("/exams") });
      return;
    }
    guard.leaveTo("/exams");
  };

  const handleBack = () => {
    guard.navigate(examTabHref(exam.id, "general"));
  };

  const leaveOpen = guard.pendingHref !== null;
  const stayHere = () => {
    setLeaveError(null);
    guard.stay();
    const issue = pendingBlockedIssue;
    setPendingBlockedIssue(null);
    if (issue) goToIssue(issue);
  };
  const proceedLeave = () => {
    setLeaveError(null);
    setPendingBlockedIssue(null);
    guard.leave();
  };
  const leaveAfterSave = () => runSave({ onSaved: proceedLeave, onFailed: setLeaveError });
  const leaveAfterDiscard = () => {
    discardAll();
    proceedLeave();
  };

  /** Tên môn hoặc phần của một mục để gọi trong hộp thoại chuyển mục; nhóm gọi theo tên nhóm. */
  const selectionName = (parts: readonly ExamPart[], target: StructureSelection, scope: boolean): string | null => {
    if (target.kind === "exam") return t("list.overview");
    if (target.kind === "part") return parts.find((part) => part.id === target.partId)?.name ?? null;
    if (target.kind === "option") {
      const option = parts.find((part) => part.id === target.partId)?.options.find((item) => item.id === target.optionId);
      return option ? optionLabel(option, names) : null;
    }
    if (target.kind === "section") {
      const found = findSection(parts, target.sectionId);
      return found ? sectionName(found.section) : null;
    }
    const found = findBlock(parts, target.blockId);
    if (!found) return null;
    return scope ? sectionName(found.section) : found.block.name || t("block.untitled");
  };
  const leaveItemName = leaveOpen && current ? selectionName(draft, current, true) : null;
  const leaveDestination: LeaveDestination = (() => {
    const href = guard.pendingHref;
    const base = `/exams/${encodeURIComponent(exam.id)}`;
    const path = href?.split(/[?#]/)[0] ?? "";
    if (path !== base && !path.startsWith(`${base}/`)) return { kind: "page" };
    const tab = examTabFromPathname(path);
    return tab === "general" ? { kind: "general" } : { kind: "tab", tab: examsT(`editor.tabs.${tab}`) };
  })();
  const leaveChanges = useMemo(
    () => (leaveOpen ? describeStructureChanges(JSON.parse(baseline) as ExamPart[], draft, lookup.subject) : []),
    [leaveOpen, baseline, draft, lookup],
  );

  const blockContext = current?.kind === "block" ? findBlock(draft, current.blockId) : null;
  const sectionContext = current?.kind === "section" ? findSection(draft, current.sectionId) : null;
  // Biểu mẫu ghim của môn đang mở (R-2): MT, DS vẽ bằng màn đã đăng ký; chưa có màn thì giữ MD, không để môn trống.
  const sectionForm = sectionContext ? pinnedForm(pinnedForms, sectionContext.section.id) : null;
  const formKind = sectionForm?.form === "MATRIX" || sectionForm?.form === "ROWS" ? sectionForm.form : null;
  const selectedPart =
    current?.kind === "part" || current?.kind === "option" ? draft.find((part) => part.id === current.partId) : null;
  const sectionStates = structure.sectionStates ?? null;
  const directOption = current?.kind === "option" ? selectedPart?.options.find((option) => option.id === current.optionId) : null;
  const savedSection = (sectionId: string): ExamSection | null => findSection(baselineParts, sectionId)?.section ?? null;
  const sourceVerified = (section: ExamSection): boolean => {
    if (sectionStates?.find((item) => item.sectionId === section.id)?.state !== "CHECKED") return false;
    const saved = findSection(baselineParts, section.id)?.section;
    return saved !== undefined && JSON.stringify(saved) === JSON.stringify(section);
  };
  const summaryLoad = summaryQuery.isPending ? "loading" : summaryQuery.data ? "ready" : "unavailable";

  // SPT, SP2E (UNI-2876), H-SCA (uniworkos 1762) bỏ khối Phiên bản cấu trúc và ghi chú của mẫu; dải trên chỉ còn khi có ghi chú khác cần hiện.
  const versionBlock = showsStructureVersion(exam.kind);
  const hasVersionPicker =
    versionBlock &&
    matchingTemplates(templates, {
      kind: exam.kind,
      scope: exam.scope,
      partCode: exam.partCode ?? "",
      subjectCode: exam.subjectCode ?? "",
    }).length >= 2;
  const templateNote = versionBlock ? (template?.expertNote ?? null) : null;
  const showTopStrip = hasVersionPicker || yearsPending || Boolean(templateNote);
  const statusNote = exam.servingVersion !== null ? t("workingNote", { version: exam.servingVersion }) : t("draftNote");
  const effectiveSummary =
    reviewMode && JSON.stringify(loadedStructure.parts) !== JSON.stringify(structure.parts)
      ? null
      : (summaryQuery.data ?? null);
  const sectionStrandTable =
    sectionContext && !reviewMode
      ? strandTable(sectionContext.section, quotas, exam.scope)
      : null;

  const section = sectionContext?.section;
  const strandMode = section && supportsMapidRules(exam.kind, section.subjectCode) && !reviewMode ? mapidViewMode(section) : null;
  // Bảng "Mạch đối chiếu theo lệnh" đã liệt kê mạch theo lệnh; trình cũ đã liệt kê mạch theo câu.
  const referenceStrands =
    strandMode === null ? [] : (section?.topicQuotas ?? []).filter((quota) => isReferenceStrand(quota) && !(quota.basis === "PROMPT" && sectionStrandTable));

  return (
    <div className="@container flex flex-col gap-4">
      <div data-testid="structure-workspace" className="overflow-clip rounded-lg border border-border bg-surface shadow-xs">
        <div
          data-testid="structure-toolbar"
          ref={toolbarRef}
          className="sticky top-0 z-20 flex flex-wrap items-center justify-between gap-3 border-b border-border bg-surface/95 px-4 py-3 backdrop-blur-xs sm:px-5"
        >
          <ExamStructureStatusStrip
            summary={effectiveSummary}
            load={summaryLoad}
            local={{ allocated: totals.allocated, total: totals.totalQuestions, missing: totals.missing }}
            statusNote={statusNote}
            hasUnsavedChanges={hasUnsavedChanges}
            unsavedLabel={t("unsavedChip")}
            issueCount={issues.length}
            canOpenOverview={!reviewMode && current?.kind !== "exam" && Boolean(effectiveSummary && effectiveSummary.rows.length > 0)}
            onOpenOverview={() => select({ kind: "exam" })}
          />
          <div className="flex flex-wrap items-center gap-2">
            <Button type="button" variant="secondary" size="sm" disabled={save.isPending} onClick={handleBack}>
              <ArrowLeft />
              <span>{t("back")}</span>
            </Button>
            {hasUnsavedChanges && (
              <Button type="button" variant="secondary" size="sm" disabled={save.isPending} onClick={() => setConfirmDiscard(true)}>
                {t("discard")}
              </Button>
            )}
            <Button type="button" variant="secondary" size="sm" disabled={save.isPending} onClick={handleSaveDraftAndExit}>
              <Save />
              <span>{t("saveDraftAndExit")}</span>
            </Button>
            <Button type="button" variant="secondary" size="sm" disabled={save.isPending} onClick={handleQuickCheck}>
              <ClipboardCheck />
              <span>{t("quickCheck.button")}</span>
            </Button>
            <Button type="button" size="sm" loading={save.isPending} onClick={handleContinue}>
              <span>{fromReview ? t("saveAndReturnReview") : t("continueToScoring")}</span>
              <ArrowRight />
            </Button>
          </div>
          <LiveStatus message={liveMessage} />
        </div>

        <ExamStructureAlertsBanner
          issues={issues}
          issueText={issueText}
          checkResult={null}
          quickCheck={{ open: quickCheckOpen, items: quickCheckItems, onGoTo: handleQuickCheckGoTo }}
          names={names}
          parts={draft}
          quotas={quotas}
          combinations={structure.combinations}
          onSelect={select}
          onOpenCell={goToIssue}
        />

        {kindRulesError && (
          <div
            role="alert"
            data-testid="kind-rules-error"
            className="flex flex-wrap items-center justify-between gap-3 border-b border-danger/30 bg-danger-bg px-4 py-3 text-body text-text sm:px-5"
          >
            <span className="inline-flex min-w-0 flex-1 items-center gap-2">
              <TriangleAlert aria-hidden className="size-4 shrink-0 text-danger" />
              <span>{tsaT("rows.rulesLoadError")}</span>
            </span>
            <Button type="button" variant="secondary" size="sm" onClick={onRetryKindRules}>
              {common("retry")}
            </Button>
          </div>
        )}

        {saveFailure && (
          <div
            role="alert"
            data-testid="structure-save-error"
            className="flex flex-wrap items-center justify-between gap-3 border-b border-danger/30 bg-danger-bg px-4 py-3 text-body text-text sm:px-5"
          >
            <span className="inline-flex min-w-0 flex-1 items-center gap-2">
              <TriangleAlert aria-hidden className="size-4 shrink-0 text-danger" />
              <span>{saveFailure.message}</span>
            </span>
            {saveFailure.retryable && (
              <Button type="button" variant="secondary" size="sm" loading={save.isPending} onClick={() => runSave(saveFailure.retryOptions)}>
                {common("retry")}
              </Button>
            )}
          </div>
        )}

        {/* Vùng `aria-live` luôn có mặt để trình đọc màn hình đọc được chữ vừa hiện. */}
        <p
          aria-live="polite"
          data-scale-change
          className={cn(scale && "border-b border-border bg-info-bg px-4 py-2.5 text-body text-info sm:px-5")}
        >
          {scale && t("scaleChange", { from: formatDisplayScore(format, scale.from), to: formatDisplayScore(format, scale.to) })}
        </p>

        {showTopStrip && (
          <div data-testid="structure-top-strip" className="flex flex-col gap-2.5 border-b border-border bg-subtle/25 px-4 py-3 sm:px-5">
            {hasVersionPicker && (
              <StructureVersionPicker
                exam={exam}
                templates={templates}
                dirty={hasUnsavedChanges}
                currentParts={draft}
                onAnnounce={announce}
                onApplied={(parts) => {
                  const nextPartsJson = JSON.stringify(parts);
                  setDraft(parts);
                  setBaseline(nextPartsJson);
                  setQuotas(JSON.parse(quotaBaseline) as ExamQuota[]);
                  setTopicFailure(null);
                  setSaveFailure(null);
                  rawInputs.clearAll();
                  setFormEpoch((epoch) => epoch + 1);
                  setPinnedForms(pinForms(parts));
                  setFocusRequest(null);
                  setQuickCheckOpen(false);
                }}
              />
            )}
            {yearsPending && (
              <p className="flex flex-wrap items-start gap-x-2 gap-y-1 rounded-md border border-warning/40 bg-warning-bg px-3 py-2 text-body text-text">
                <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0 text-warning" />
                <span className="min-w-0 flex-1">
                  {t("yearsPending", { structure: exam.structureYear ?? 0, matrix: exam.matrixYear ?? 0 })}
                </span>
                <Button asChild variant="link" size="sm">
                  <Link href={examTabHref(exam.id, "general")}>{t("yearsLink")}</Link>
                </Button>
              </p>
            )}
            {templateNote && (
              <p className="flex items-start gap-2 text-body text-text-secondary">
                <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
                <span>{richNodes(t, "expertNote", { note: <span data-exam-content>{templateNote}</span> })}</span>
              </p>
            )}
          </div>
        )}

        <div className="grid grid-cols-1 lg:grid-cols-[17.5rem_minmax(0,1fr)]">
          <ExamStructureList
            examId={exam.id}
            parts={draft}
            combinations={structure.combinations ?? []}
            sectionStates={sectionStates}
            selection={current}
            issues={issues}
            names={names}
            onSelect={select}
            showOverview={!reviewMode}
          />
          <div ref={formRegionRef} className="flex min-w-0 flex-col bg-surface [&_[data-review-highlight]]:bg-warning-bg [&_[data-review-highlight]]:outline-2 [&_[data-review-highlight]]:-outline-offset-2 [&_[data-review-highlight]]:outline-warning">
          {/* Nhãn kiểm nguồn của môn đang mở, hiện ở đầu panel môn qua SectionCheckStatusSlot (UNI-3062). */}
          <SectionCheckStatusContext value={sectionContext && (
            <SectionCheckStatusHint examId={exam.id} parts={draft} sectionStates={sectionStates} issues={issues}
              sectionId={sectionContext.section.id} subject={lookup.subject(sectionContext.section.subjectCode)} />
          )}>
            {rowMissing && <p ref={missingRef} tabIndex={-1} role="status" className="m-4 rounded-md border border-warning/40 bg-warning-bg px-3 py-2 text-body text-text">{t("reviewRowMissing")}</p>}
            {directOption?.blocks?.length ? (
              <section className="m-4 flex flex-col gap-2">
                <h3 className="text-title font-semibold text-text"><ExamName>{optionLabel(directOption, names)}</ExamName></h3>
                <ol className="divide-y divide-border rounded-md border border-border">
                  {directOption.blocks.map((block) => (
                    <li key={block.id} data-form-row={block.id} className="px-3 py-2 text-body text-text">
                      <ExamName>{block.name || t("subject.groups.untitled")}</ExamName>
                    </li>
                  ))}
                </ol>
              </section>
            ) : null}
            {sectionContext?.option?.kind === "SUBJECT_CHOICE" && (
              <SubjectChoiceNav
                option={sectionContext.option}
                sectionId={sectionContext.section.id}
                names={names}
                onOpenOption={() =>
                  select({ kind: "option", partId: sectionContext.part.id, optionId: sectionContext.option!.id })
                }
                onOpenSection={(sectionId) => select({ kind: "section", sectionId })}
              />
            )}
            {current?.kind === "exam" ? (
              <ExamOverviewPanel
                examName={exam.name}
                summary={t("overviewSummary", {
                  count: roundForDisplay(totals.totalQuestions),
                  minutes: roundForDisplay(totals.totalMinutes),
                  shared: shared ? "yes" : "no",
                  points: formatDisplayScore(format, totals.totalPoints),
                })}
                parts={draft}
                quotas={quotas}
                onQuotas={setQuotas}
                names={names}
                labels={{ grade: lookup.grade, difficulty: lookup.difficulty }}
                scopeError={quotaScopeError}
                topicError={topicError}
                combinations={structure.combinations ?? []}
                structureSummary={effectiveSummary}
                summaryLoad={summaryLoad}
                dirty={dirty}
                onSelect={select}
              />
            ) : sectionContext && formKind ? (
              <SubjectFormScreen
                kind={formKind}
                key={`${sectionContext.section.id}:${formEpoch}`}
                context={sectionContext}
                subjectName={sectionName(sectionContext.section)}
                axes={axes}
                labels={{ grade: lookup.grade, difficulty: lookup.difficulty }}
                reference={reference}
                onChange={(update) => editDraft((parts) => updateSection(parts, sectionContext.location, update))}
                onTarget={(target) =>
                  editDraft((parts) =>
                    updatePart(parts, sectionContext.part.id, (part) => withSectionTarget(part, sectionContext.section.id, target)),
                  )
                }
                rules={kindRules}
                scope={exam.scope}
                headerAction={undefined}
                examId={exam.id}
                sourceVerified={sourceVerified(sectionContext.section)}
                topicError={topicError}
                examQuotas={quotas}
                onExamQuotas={setQuotas}
                examKind={formKindCode(exam)}
                rawInputs={rawInputs}
                template={template}
                targetControl={
                  reviewMode ? (
                    <ReviewSettingsFields
                      count={
                        <SubjectTargetField
                          sectionId={sectionContext.section.id}
                          value={sectionContext.section.questionCount}
                          rawInputs={rawInputs}
                          onChange={(target) =>
                            editDraft((parts) => updatePart(parts, sectionContext.part.id, (part) => withSectionTarget(part, sectionContext.section.id, target)))
                          }
                        />
                      }
                      durationMinutes={
                        exam.timing === "SHARED"
                          ? reviewEdits.durationMinutes !== undefined
                            ? reviewEdits.durationMinutes
                            : reviewSavedDuration
                          : (sectionContext.part.durationMinutes ?? null)
                      }
                      maxScore={reviewEdits.maxScore !== undefined ? reviewEdits.maxScore : exam.maxScore}
                      onDuration={(durationMinutes) =>
                        exam.timing === "SHARED"
                          ? setReviewEdits((edits) => ({ ...edits, durationMinutes }))
                          : editDraft((parts) => updatePart(parts, sectionContext.part.id, (part) => ({ ...part, durationMinutes })))
                      }
                      onScale={(maxScore) => setReviewEdits((edits) => ({ ...edits, maxScore }))}
                    />
                  ) : undefined
                }
                templates={templates}
                baselineParts={baselineParts}
              />
            ) : sectionContext ? (
              <>
                {sectionForm?.notice && (
                  <div className="border-b border-border bg-subtle/25 px-4 py-2.5 sm:px-6">
                    <FullFormNotice reason={sectionForm.reason} />
                  </div>
                )}
                <ExamStructureSubjectPanel
                  key={`${sectionContext.section.id}:${formEpoch}`}
                  rawInputs={rawInputs}
                  context={sectionContext}
                  subjectName={sectionName(sectionContext.section)}
                  axes={axes}
                  labels={{ grade: lookup.grade, difficulty: lookup.difficulty }}
                  reference={reference}
                  onChange={(update) => editDraft((parts) => updateSection(parts, sectionContext.location, update))}
                  onSelectBlock={(blockId) => select({ kind: "block", blockId })}
                  onAddBlock={() => handleAddBlock(sectionContext.location, sectionContext.section)}
                  headerAction={undefined}
                  examId={exam.id}
                  sourceVerified={sourceVerified(sectionContext.section)}
                  topicError={topicError}
                  examQuotas={quotas}
                  onExamQuotas={setQuotas}
                  examKind={exam.kind}
                  reviewMode={reviewMode}
                  addState={literature(sectionContext.section) ? rowAddState(sectionContext.part, sectionContext.section) : undefined}
                />
              </>
            ) : blockContext ? (
              <BlockEditor
                topicError={topicError}
                partTotal={blockContext.part.questionCount}
                template={template}
                literature={literature(blockContext.section)}
                removeLocked={
                  !literature(blockContext.section) || removableRow(blockContext.section, blockContext.block.id, savedSection(blockContext.section.id))
                    ? null
                    : rowsT(
                        blockContext.block.omitted === true
                          ? "deleteOmitted"
                          : omittedWhenSaved(savedSection(blockContext.section.id), blockContext.block.id)
                            ? "deleteSavedOmitted"
                            : "deleteLast",
                      )
                }
                commandCount={dirty ? null : (summaryQuery.data?.rows.find((row) => row.blockId === blockContext.block.id)?.commandCount ?? null)}
                onRateInvalid={setRateInvalid}
                key={`${blockContext.block.id}:${formEpoch}`}
                rawInputs={rawInputs}
                budgetCount={sectionCaseCounts(blockContext.section, blockContext.option).at(-1) ?? null}
                block={blockContext.block}
                section={blockContext.section}
                onOpenSection={() => select({ kind: "section", sectionId: blockContext.section.id })}
                subjectCode={blockContext.section.subjectCode}
                locationText={t("blockLocation", {
                  part: blockContext.part.name,
                  option: blockContext.option ? optionLabel(blockContext.option, names) : "",
                  subject: lookup.subject(blockContext.section.subjectCode),
                  position: blockContext.position,
                  total: blockContext.section.blocks.length,
                  hasOption: blockContext.option ? "yes" : "no",
                })}
                position={blockContext.position}
                siblingCount={blockContext.section.blocks.length}
                axes={axes}
                labels={{ grade: lookup.grade, difficulty: lookup.difficulty }}
                reference={reference}
                examKind={exam.kind}
                templateCode={exam.templateCode}
                scoringDefaults={kind?.scoringDefaults ?? null}
                competencies={kindCompetencies}
                onChange={(block) => editDraft((parts) => updateBlock(parts, block.id, () => block))}
                onMove={(offset) => editDraft((parts) => moveBlock(parts, blockContext.block.id, offset))}
                onRemove={() => {
                  const name = blockContext.block.name;
                  for (const entry of rawInputs.list()) {
                    if (entry.blockId === blockContext.block.id) rawInputs.clear(entry.sectionId, entry.blockId, entry.field);
                  }
                  editDraft((parts) =>
                    literature(blockContext.section)
                      ? updateSection(parts, blockContext.location, (section) => removeLiteratureRow(section, blockContext.block.id, savedSection(section.id)))
                      : removeBlock(parts, blockContext.block.id),
                  );
                  selectNow({ kind: "part", partId: blockContext.part.id });
                  announce(t("blockRemoved", { name }));
                }}
                headerAction={undefined}
              />
            ) : selectedPart ? (
              <ExamStructurePartPanel
                part={selectedPart}
                timing={exam.timing}
                sharedMinutes={exam.durationMinutes}
                names={names}
                structureCombinations={structure.combinations ?? []}
                axes={axes}
                labels={{ grade: lookup.grade, difficulty: lookup.difficulty }}
                examId={exam.id}
                unlockedSection={literature}
                reviewMode={reviewMode}
                sectionForm={(sectionId) => pinnedForm(pinnedForms, sectionId).form}
                onAddSubject={(subjectCode) => {
                  editDraft((parts) => addPoolSection(parts, selectedPart.id, subjectCode));
                  announce(t("subjectAdded", { subject: lookup.subject(subjectCode) }));
                }}
                showEnglish={
                  selectedPart.options.some((option) => option.kind === "SUBJECT" && option.code === ENGLISH_CODE) ||
                  (selectedPart.sections.length === 0 &&
                    !selectedPart.options.some((option) => option.kind === "BRANCH") &&
                    !template?.parts[selectedPart.order - 1]?.options?.length)
                }
                branchSubjects={branchSubjects}
                onPoints={(points) => editDraft((parts) => setPartPoints(parts, selectedPart.id, points))}
                onChoose={(choose) =>
                  editDraft((parts) => updatePart(parts, selectedPart.id, (part) => setPartChoose(part, choose)))
                }
                onChooseSubjects={(optionId, choose) =>
                  editDraft((parts) => updatePart(parts, selectedPart.id, (part) => setSubjectChoiceChoose(part, optionId, choose)))
                }
                onPickCount={(optionId, pickIndex, count) =>
                  editDraft((parts) => updatePart(parts, selectedPart.id, (part) => setSubjectChoicePickCount(part, optionId, pickIndex, count)))
                }
                onSectionCount={(sectionId, count) =>
                  editDraft((parts) => updatePart(parts, selectedPart.id, (part) => withSectionTarget(part, sectionId, count)))
                }
                onAddBranch={(branch) => {
                  editDraft((parts) => addBranch(parts, selectedPart.id, branch));
                  announce(t("branchAdded", { name: branch.name.trim() }));
                }}
                onConfirm={(optionId) => {
                  const option = selectedPart.options.find((item) => item.id === optionId);
                  editDraft((parts) => confirmOption(parts, selectedPart.id, optionId));
                  if (option) announce(t("optionConfirmed", { code: option.kind === "BRANCH" ? (option.name ?? option.code) : option.code }));
                }}
                issues={issues.filter((issue) =>
                  ("partId" in issue ? issue.partId : issue.location.partId) === selectedPart.id,
                )}
                issueText={issueText}
                onChange={(update) => editDraft((parts) => updatePart(parts, selectedPart.id, update))}
                onAddBlock={(optionId, section) => handleAddBlock({ partId: selectedPart.id, optionId, sectionId: section.id }, section)}
                onToggleEnglish={(enabled) => editDraft((parts) => setEnglishOption(parts, selectedPart.id, enabled))}
                onRemoveOption={(optionId) => {
                  const option = selectedPart.options.find((item) => item.id === optionId);
                  editDraft((parts) => removeOption(parts, selectedPart.id, optionId));
                  if (option) announce(t("combinationRemoved", { code: option.kind === "BRANCH" ? (option.name ?? option.code) : option.code }));
                }}
                onSelectBlock={(blockId) => select({ kind: "block", blockId })}
                onSelectSection={(sectionId) => select({ kind: "section", sectionId })}
                sectionStates={sectionStates}
                headerAction={undefined}
                topicError={topicError}
              />
            ) : null}

            {referenceStrands.length > 0 && (
              <div className="border-t border-border px-4 py-5 sm:px-6">
                <ReferenceStrands quotas={referenceStrands} />
              </div>
            )}
            {sectionStrandTable && sectionContext && (
              <div className="border-t border-border px-4 py-5 sm:px-6">
                <StrandReference
                  table={sectionStrandTable}
                  subjectName={sectionName(sectionContext.section)}
                  difficultyName={lookup.difficulty}
                />
              </div>
            )}
            {current?.kind !== "exam" && !reviewMode && (
              <ScoringExamples kind={exam.kind} part={(sectionContext ?? blockContext)?.part ?? selectedPart ?? null} />
            )}
          </SectionCheckStatusContext>
          </div>
        </div>
      </div>

      <ConfirmDialog
        open={confirmDiscard}
        onOpenChange={setConfirmDiscard}
        title={t("discardTitle")}
        description={t("discardDescription")}
        confirmLabel={t("discardConfirm")}
        onConfirm={() => {
          discardAll();
          setConfirmDiscard(false);
          announce(t("discarded"));
        }}
      />
      <ExamStructureLeaveDialog
        open={leaveOpen}
        saving={save.isPending}
        error={leaveError}
        itemName={leaveItemName}
        destination={leaveDestination}
        changes={leaveChanges}
        onSaveAndGo={leaveAfterSave}
        onDiscard={leaveAfterDiscard}
        onStay={stayHere}
      />
    </div>
  );
}
