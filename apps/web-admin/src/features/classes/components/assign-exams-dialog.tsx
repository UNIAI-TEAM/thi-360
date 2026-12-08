"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import {
  Button,
  Checkbox,
  Chip,
  cn,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  EmptyState,
  focusRing,
  FormField,
  Input,
  Label,
  notify,
  Select,
  Skeleton,
  StatusChip,
  Textarea,
} from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { ClipboardList, Search } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useRef, useState } from "react";
import {
  type AssignableBundleItem,
  type AssignableExamItem,
  type AssignClassExamsRequest,
  type AssignClassExamsResponse,
  assignClassExams as defaultAssignClassExams,
  CLASSES_QUERY_KEYS,
  type ClassExamResultView,
  listAssignableClassBundles as defaultListAssignableClassBundles,
  listAssignableClassExams as defaultListAssignableClassExams,
} from "../api";
import { resolveClassesErrorMessage } from "../utils";

const VALID_RESULT_VIEWS: readonly ClassExamResultView[] = [
  "SCORE",
  "SCORE_AND_ANSWERS",
  "FULL_SOLUTION",
];

function isResultView(value: string): value is ClassExamResultView {
  return (VALID_RESULT_VIEWS as readonly string[]).includes(value);
}

type AssignableTypeFilter = "ALL" | "BUNDLE" | "EXAM";

export interface AssignExamsDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  classId: string;
  classCode: string;
  onAssigned: (result: AssignClassExamsResponse) => void;
  listAssignableClassExams?: typeof defaultListAssignableClassExams;
  listAssignableClassBundles?: typeof defaultListAssignableClassBundles;
  assignClassExams?: typeof defaultAssignClassExams;
}

export function AssignExamsDialog({
  open,
  onOpenChange,
  classId,
  classCode,
  onAssigned,
  listAssignableClassExams = defaultListAssignableClassExams,
  listAssignableClassBundles = defaultListAssignableClassBundles,
  assignClassExams = defaultAssignClassExams,
}: AssignExamsDialogProps) {
  const t = useTranslations("classes");
  const [submitting, setSubmitting] = useState(false);

  return (
    <Dialog
      open={open}
      onOpenChange={(nextOpen) => {
        if (!submitting) onOpenChange(nextOpen);
      }}
    >
      <DialogContent
        size="lg"
        closeLabel={t("assignExamsDialog.close")}
        className="flex max-h-[88vh] flex-col overflow-hidden"
      >
        <DialogHeader className="shrink-0">
          <DialogTitle>{t("assignExamsDialog.title", { code: classCode })}</DialogTitle>
          <DialogDescription>{t("assignExamsDialog.description")}</DialogDescription>
        </DialogHeader>

        {open && (
          <AssignExamsBody
            classId={classId}
            onCancel={() => onOpenChange(false)}
            onSubmittingChange={setSubmitting}
            onAssigned={(res) => {
              onOpenChange(false);
              onAssigned(res);
            }}
            listAssignableClassExams={listAssignableClassExams}
            listAssignableClassBundles={listAssignableClassBundles}
            assignClassExams={assignClassExams}
          />
        )}
      </DialogContent>
    </Dialog>
  );
}

function AssignExamsBody({
  classId,
  onCancel,
  onSubmittingChange,
  onAssigned,
  listAssignableClassExams,
  listAssignableClassBundles,
  assignClassExams,
}: {
  classId: string;
  onCancel: () => void;
  onSubmittingChange: (submitting: boolean) => void;
  onAssigned: (result: AssignClassExamsResponse) => void;
  listAssignableClassExams: typeof defaultListAssignableClassExams;
  listAssignableClassBundles: typeof defaultListAssignableClassBundles;
  assignClassExams: typeof defaultAssignClassExams;
}) {
  const t = useTranslations("classes");
  const common = useTranslations("common");
  const locale = useLocale();

  const [searchInput, setSearchInput] = useState("");
  const [typeFilter, setTypeFilter] = useState<AssignableTypeFilter>("ALL");
  const [selectedExamIds, setSelectedExamIds] = useState<string[]>([]);
  const [selectedBundleIds, setSelectedBundleIds] = useState<string[]>([]);
  const [attemptsInput, setAttemptsInput] = useState("1");
  const [resultView, setResultView] = useState<ClassExamResultView>("SCORE_AND_ANSWERS");
  const [resultViewTouched, setResultViewTouched] = useState(false);
  const [autoGrantNewMembers, setAutoGrantNewMembers] = useState(true);
  const [note, setNote] = useState("");
  const [examError, setExamError] = useState<string | null>(null);
  const [attemptsError, setAttemptsError] = useState<string | null>(null);
  const [noteError, setNoteError] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const idempotencyKeyRef = useRef<string>(crypto.randomUUID());
  const rotateIdempotencyKey = () => {
    idempotencyKeyRef.current = crypto.randomUUID();
  };

  const examsQuery = useQuery({
    queryKey: CLASSES_QUERY_KEYS.assignableExams(classId),
    queryFn: () => listAssignableClassExams(classId),
  });

  const bundlesQuery = useQuery({
    queryKey: CLASSES_QUERY_KEYS.assignableBundles(classId),
    queryFn: () => listAssignableClassBundles(classId),
  });

  const allExams = useMemo(() => examsQuery.data ?? [], [examsQuery.data]);
  const allBundles = useMemo(() => bundlesQuery.data ?? [], [bundlesQuery.data]);
  const totalAvailableCount = allExams.length + allBundles.length;
  const isLoading = examsQuery.isPending || bundlesQuery.isPending;
  const isError = examsQuery.isError || bundlesQuery.isError;

  const filteredBundles = useMemo(() => {
    if (typeFilter === "EXAM") return [];
    const q = searchInput.trim().toLowerCase();
    if (!q) return allBundles;
    return allBundles.filter(
      (bundle) =>
        bundle.code.toLowerCase().includes(q) ||
        bundle.name.toLowerCase().includes(q) ||
        bundle.exams.some(
          (exam) =>
            exam.code.toLowerCase().includes(q) || exam.name.toLowerCase().includes(q),
        ),
    );
  }, [allBundles, searchInput, typeFilter]);

  const filteredExams = useMemo(() => {
    if (typeFilter === "BUNDLE") return [];
    const q = searchInput.trim().toLowerCase();
    if (!q) return allExams;
    return allExams.filter(
      (exam) =>
        exam.code.toLowerCase().includes(q) || exam.name.toLowerCase().includes(q),
    );
  }, [allExams, searchInput, typeFilter]);

  const selectedExamSet = useMemo(() => new Set(selectedExamIds), [selectedExamIds]);
  const selectedBundleSet = useMemo(() => new Set(selectedBundleIds), [selectedBundleIds]);

  const effectiveExamCount = useMemo(() => {
    const uniqueExamIds = new Set(selectedExamIds);
    for (const bundle of allBundles) {
      if (selectedBundleSet.has(bundle.bundleId)) {
        for (const exam of bundle.exams) {
          uniqueExamIds.add(exam.examId);
        }
      }
    }
    return uniqueExamIds.size;
  }, [allBundles, selectedBundleSet, selectedExamIds]);

  const hasSelection = selectedExamIds.length > 0 || selectedBundleIds.length > 0;

  const resultViewOptions = useMemo(
    () =>
      VALID_RESULT_VIEWS.map((view) => ({
        value: view,
        label: t(`examAssignments.resultViews.${view}`),
      })),
    [t],
  );

  function toggleExam(exam: AssignableExamItem, checked: boolean) {
    setExamError(null);
    setSubmitError(null);
    rotateIdempotencyKey();
    const hadNoSelection = selectedExamIds.length === 0 && selectedBundleIds.length === 0;
    if (
      checked &&
      !selectedExamIds.includes(exam.examId) &&
      hadNoSelection &&
      !resultViewTouched &&
      isResultView(exam.defaultResultView)
    ) {
      setResultView(exam.defaultResultView);
    }
    setSelectedExamIds((prev) => {
      if (checked) {
        return prev.includes(exam.examId) ? prev : [...prev, exam.examId];
      }
      return prev.filter((id) => id !== exam.examId);
    });
  }

  function toggleBundle(bundle: AssignableBundleItem, checked: boolean) {
    setExamError(null);
    setSubmitError(null);
    rotateIdempotencyKey();
    const hadNoSelection = selectedExamIds.length === 0 && selectedBundleIds.length === 0;
    if (
      checked &&
      !selectedBundleIds.includes(bundle.bundleId) &&
      hadNoSelection &&
      !resultViewTouched &&
      isResultView(bundle.defaultResultView)
    ) {
      setResultView(bundle.defaultResultView);
    }
    setSelectedBundleIds((prev) => {
      if (checked) {
        return prev.includes(bundle.bundleId) ? prev : [...prev, bundle.bundleId];
      }
      return prev.filter((id) => id !== bundle.bundleId);
    });
  }

  const mutation = useMutation({
    mutationFn: (payload: AssignClassExamsRequest) => {
      onSubmittingChange(true);
      return assignClassExams(classId, payload, idempotencyKeyRef.current);
    },
    onSettled: () => {
      onSubmittingChange(false);
    },
    onSuccess: (res, payload) => {
      const bundleCount = payload.bundleIds?.length ?? 0;
      const singleCount = payload.examIds?.length ?? 0;
      if (bundleCount > 0 && singleCount > 0) {
        notify.success(
          t("assignExamsDialog.successMixed", {
            bundleCount,
            singleCount,
            examCount: res.assignments.length,
            grants: res.totalGrantsCreated,
          }),
        );
      } else if (bundleCount > 0) {
        notify.success(
          t("assignExamsDialog.successBundle", {
            bundleCount,
            examCount: res.assignments.length,
            grants: res.totalGrantsCreated,
          }),
        );
      } else {
        notify.success(
          t("assignExamsDialog.success", {
            examCount: res.assignments.length,
            grants: res.totalGrantsCreated,
          }),
        );
      }
      onAssigned(res);
    },
    onError: (error) => {
      const msg = resolveClassesErrorMessage(
        error,
        (code) => t(`errorCodes.${code}`),
        t("errorCodes.INTERNAL_ERROR"),
      );
      setSubmitError(msg);
      notify.error(msg);
    },
  });

  function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setExamError(null);
    setAttemptsError(null);
    setNoteError(null);
    setSubmitError(null);

    let hasValidationError = false;
    if (!hasSelection) {
      setExamError(t("assignExamsDialog.examRequired"));
      hasValidationError = true;
    }

    const parsedAttempts = Number(attemptsInput.trim());
    if (
      !Number.isInteger(parsedAttempts) ||
      parsedAttempts < 1 ||
      parsedAttempts > 100
    ) {
      setAttemptsError(t("assignExamsDialog.attemptsInvalid"));
      hasValidationError = true;
    }

    const trimmedNote = note.trim();
    if (trimmedNote.length > 500) {
      setNoteError(t("assignExamsDialog.noteMax"));
      hasValidationError = true;
    }

    if (hasValidationError) return;

    mutation.mutate({
      ...(selectedExamIds.length > 0 ? { examIds: selectedExamIds } : {}),
      ...(selectedBundleIds.length > 0 ? { bundleIds: selectedBundleIds } : {}),
      attemptsGranted: parsedAttempts,
      resultView,
      autoGrantNewMembers,
      ...(trimmedNote ? { note: trimmedNote } : {}),
    });
  }

  const selectionSummary =
    selectedBundleIds.length > 0 && selectedExamIds.length > 0
      ? t("assignExamsDialog.selectedMixed", {
          bundleCount: selectedBundleIds.length,
          singleCount: selectedExamIds.length,
          examCount: effectiveExamCount,
        })
      : selectedBundleIds.length > 0
        ? t("assignExamsDialog.selectedBundlesOnly", {
            bundleCount: selectedBundleIds.length,
            examCount: effectiveExamCount,
          })
        : t("assignExamsDialog.selectedCount", { count: selectedExamIds.length });

  return (
    <form onSubmit={handleSubmit} className="flex min-h-0 flex-1 flex-col gap-3.5" noValidate>
      <div className="flex min-h-0 flex-1 flex-col gap-3.5 overflow-y-auto pr-1">
        {submitError && (
          <div
            role="alert"
            className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
          >
            {submitError}
          </div>
        )}

        <Input
          type="search"
          leadingIcon={<Search />}
          aria-label={t("assignExamsDialog.searchLabel")}
          placeholder={t("assignExamsDialog.searchPlaceholder")}
          value={searchInput}
          onChange={(event) => setSearchInput(event.target.value)}
          disabled={mutation.isPending}
        />

        {!isLoading && !isError && allBundles.length > 0 && (
          <div
            role="group"
            aria-label={t("assignExamsDialog.filterAriaLabel")}
            className="flex flex-wrap items-center gap-1.5"
          >
            <Chip
              size="sm"
              selected={typeFilter === "ALL"}
              onClick={() => setTypeFilter("ALL")}
              disabled={mutation.isPending}
            >
              {t("assignExamsDialog.filterAll", { count: totalAvailableCount })}
            </Chip>
            <Chip
              size="sm"
              selected={typeFilter === "BUNDLE"}
              onClick={() => setTypeFilter("BUNDLE")}
              disabled={mutation.isPending}
            >
              {t("assignExamsDialog.filterBundles", { count: allBundles.length })}
            </Chip>
            <Chip
              size="sm"
              selected={typeFilter === "EXAM"}
              onClick={() => setTypeFilter("EXAM")}
              disabled={mutation.isPending}
            >
              {t("assignExamsDialog.filterExams", { count: allExams.length })}
            </Chip>
          </div>
        )}

        <div className="flex items-center justify-between gap-2 text-caption text-text-muted">
          <span>{selectionSummary}</span>
          {hasSelection && (
            <button
              type="button"
              className={cn("shrink-0 rounded-sm font-medium text-primary-text hover:underline", focusRing)}
              onClick={() => {
                setSelectedExamIds([]);
                setSelectedBundleIds([]);
                setExamError(null);
                setSubmitError(null);
                rotateIdempotencyKey();
              }}
              disabled={mutation.isPending}
            >
              {t("assignExamsDialog.clearSelection")}
            </button>
          )}
        </div>

        <div className="scroll-shadows-y max-h-60 min-h-40 overflow-y-auto rounded-lg border border-border">
          {isLoading ? (
            <div role="status" aria-label={common("loading")} className="flex flex-col gap-2 p-3">
              <Skeleton className="h-10 w-full" />
              <Skeleton className="h-10 w-full" />
              <Skeleton className="h-10 w-full" />
            </div>
          ) : isError ? (
            <EmptyState
              icon={<ClipboardList />}
              title={t("assignExamsDialog.errorTitle")}
              description={t("assignExamsDialog.errorDescription")}
              action={
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => {
                    if (examsQuery.isError) void examsQuery.refetch();
                    if (bundlesQuery.isError) void bundlesQuery.refetch();
                  }}
                >
                  {common("retry")}
                </Button>
              }
            />
          ) : totalAvailableCount === 0 ? (
            <EmptyState
              icon={<ClipboardList />}
              title={t("assignExamsDialog.emptyTitle")}
              description={t("assignExamsDialog.emptyDescription")}
            />
          ) : filteredBundles.length + filteredExams.length === 0 ? (
            <EmptyState
              icon={<ClipboardList />}
              title={t("assignExamsDialog.emptyFilteredTitle")}
              description={t("assignExamsDialog.emptyFilteredDescription")}
            />
          ) : (
            <ul className="divide-y divide-border" aria-label={t("assignExamsDialog.listAriaLabel")}>
              {filteredBundles.map((bundle) => {
                const checkboxId = `assign-bundle-${bundle.bundleId}`;
                const checked = selectedBundleSet.has(bundle.bundleId);
                const kindLabel = pickName(bundle.examKind, locale) || bundle.examKind.code;
                const memberSummary = bundle.exams.map((exam) => exam.name).join(", ");
                return (
                  <li
                    key={`bundle-${bundle.bundleId}`}
                    className="flex flex-wrap items-center gap-x-3 gap-y-1.5 px-3 py-2.5 transition-colors hover:bg-subtle sm:flex-nowrap"
                  >
                    <Checkbox
                      id={checkboxId}
                      checked={checked}
                      onCheckedChange={(next) => toggleBundle(bundle, next === true)}
                      disabled={mutation.isPending}
                    />
                    <Label
                      htmlFor={checkboxId}
                      className="flex min-w-0 flex-1 cursor-pointer flex-col gap-0.5 font-normal"
                    >
                      <span className="flex min-w-0 flex-wrap items-center gap-1.5">
                        <span data-exam-content className="truncate font-semibold text-text">
                          {bundle.name}
                        </span>
                        <Chip variant="tag" className="h-auto min-h-6 px-2.5 py-0.5 text-caption">
                          {t("assignExamsDialog.bundleTag")}
                        </Chip>
                      </span>
                      <span className="truncate text-caption text-text-muted">
                        {[
                          bundle.code,
                          kindLabel,
                          t("assignExamsDialog.bundleExamCount", { count: bundle.examCount }),
                          t("assignExamsDialog.versionBadge", { version: bundle.versionNo }),
                        ]
                          .filter(Boolean)
                          .join(" · ")}
                      </span>
                      {memberSummary && (
                        <span
                          title={memberSummary}
                          className="line-clamp-1 text-caption text-text-secondary"
                        >
                          {t("assignExamsDialog.bundleIncludes", { items: memberSummary })}
                        </span>
                      )}
                    </Label>
                    {bundle.activeInClass && (
                      <StatusChip tone="info" className="shrink-0">
                        {t("assignExamsDialog.alreadyActive")}
                      </StatusChip>
                    )}
                  </li>
                );
              })}

              {filteredExams.map((exam) => {
                const checkboxId = `assign-exam-${exam.examId}`;
                const checked = selectedExamSet.has(exam.examId);
                const kindLabel = pickName(exam.examKind, locale) || exam.examKind.code;
                return (
                  <li
                    key={exam.examId}
                    className="flex flex-wrap items-center gap-x-3 gap-y-1.5 px-3 py-2.5 transition-colors hover:bg-subtle sm:flex-nowrap"
                  >
                    <Checkbox
                      id={checkboxId}
                      checked={checked}
                      onCheckedChange={(next) => toggleExam(exam, next === true)}
                      disabled={mutation.isPending}
                    />
                    <Label
                      htmlFor={checkboxId}
                      className="flex min-w-0 flex-1 cursor-pointer flex-col gap-0.5 font-normal"
                    >
                      <span data-exam-content className="truncate font-semibold text-text">
                        {exam.name}
                      </span>
                      <span className="truncate text-caption text-text-muted">
                        {[
                          exam.code,
                          kindLabel,
                          t("assignExamsDialog.versionBadge", { version: exam.versionNo }),
                        ]
                          .filter(Boolean)
                          .join(" · ")}
                      </span>
                    </Label>
                    {exam.activeInClass && (
                      <StatusChip tone="info" className="shrink-0">
                        {t("assignExamsDialog.alreadyActive")}
                      </StatusChip>
                    )}
                  </li>
                );
              })}
            </ul>
          )}
        </div>
        {examError && (
          <p role="alert" className="text-caption text-danger">
            {examError}
          </p>
        )}

        <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
          <FormField
            label={t("assignExamsDialog.attemptsLabel")}
            required
            hint={t("assignExamsDialog.attemptsHint")}
            error={attemptsError ?? undefined}
          >
            {(controlProps) => (
              <Input
                {...controlProps}
                type="number"
                min={1}
                max={100}
                step={1}
                value={attemptsInput}
                onChange={(event) => {
                  setAttemptsError(null);
                  setSubmitError(null);
                  rotateIdempotencyKey();
                  setAttemptsInput(event.target.value);
                }}
                disabled={mutation.isPending}
              />
            )}
          </FormField>

          <FormField label={t("assignExamsDialog.resultViewLabel")} required>
            {(controlProps) => (
              <Select
                {...controlProps}
                value={resultView}
                onValueChange={(val) => {
                  if (isResultView(val)) {
                    setResultViewTouched(true);
                    setSubmitError(null);
                    rotateIdempotencyKey();
                    setResultView(val);
                  }
                }}
                options={resultViewOptions}
                disabled={mutation.isPending}
              />
            )}
          </FormField>
        </div>

        <div className={cn("flex items-start gap-2.5 rounded-lg border border-border bg-subtle px-3 py-2.5")}>
          <Checkbox
            id="assign-auto-grant-checkbox"
            checked={autoGrantNewMembers}
            onCheckedChange={(next) => {
              setSubmitError(null);
              rotateIdempotencyKey();
              setAutoGrantNewMembers(next === true);
            }}
            disabled={mutation.isPending}
          />
          <Label
            htmlFor="assign-auto-grant-checkbox"
            className="flex cursor-pointer flex-col gap-0.5 font-normal"
          >
            <span className="font-medium text-text">{t("assignExamsDialog.autoGrantLabel")}</span>
            <span className="text-caption text-text-muted">
              {t("assignExamsDialog.autoGrantDescription")}
            </span>
          </Label>
        </div>

        <FormField label={t("assignExamsDialog.noteLabel")} error={noteError ?? undefined}>
          {(controlProps) => (
            <Textarea
              {...controlProps}
              rows={2}
              maxLength={500}
              placeholder={t("assignExamsDialog.notePlaceholder")}
              value={note}
              onChange={(event) => {
                setNoteError(null);
                setSubmitError(null);
                rotateIdempotencyKey();
                setNote(event.target.value);
              }}
              disabled={mutation.isPending}
            />
          )}
        </FormField>
      </div>

      <DialogFooter className="shrink-0 pt-2">
        <Button
          type="button"
          variant="secondary"
          disabled={mutation.isPending}
          onClick={onCancel}
        >
          {t("assignExamsDialog.cancel")}
        </Button>
        <Button
          type="submit"
          loading={mutation.isPending}
          disabled={isLoading || isError || totalAvailableCount === 0}
        >
          {selectedBundleIds.length > 0 && selectedExamIds.length > 0
            ? t("assignExamsDialog.submitMixed", {
                bundleCount: selectedBundleIds.length,
                examCount: selectedExamIds.length,
              })
            : selectedBundleIds.length > 0
              ? t("assignExamsDialog.submitBundles", { count: selectedBundleIds.length })
              : effectiveExamCount > 0
                ? t("assignExamsDialog.submit", { count: effectiveExamCount })
                : t("assignExamsDialog.submitEmpty")}
        </Button>
      </DialogFooter>
    </form>
  );
}
