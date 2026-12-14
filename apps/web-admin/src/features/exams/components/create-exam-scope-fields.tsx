"use client";

import { FormField, Select } from "@thi360/ui";
import { Info } from "lucide-react";
import { useTranslations } from "next-intl";
import type { CatalogOption, ExamKindOption } from "@/features/content/types";
import {
  hasDedicatedParts,
  hasReviewTemplate,
  kindOptionFor,
  latestTemplate,
  partCodesForKind,
  partNeedsSubject,
  type ScopeSelection,
  scopesForKind,
  subjectAudioParts,
  subjectPartOptions,
  templateCountBySubject,
} from "../create-exam-schema";
import type { ExamBuildMode, ExamScope, ExamTemplate } from "../types";
import { ChoiceCardGroup, ChoiceCardMultiGroup, type ChoiceCardOption, ScopeField, useKindLabel, usePartNames } from "./create-exam-fields";

export function CreateExamScopeFields({
  kinds,
  subjects,
  templates,
  selection,
  errors,
  disabled,
  templatesLoading = false,
  showBuildMode = true,
  buildModeLocked = false,
  buildModeHint,
  onChange,
}: {
  kinds: readonly ExamKindOption[];
  subjects: readonly CatalogOption[];
  templates: readonly ExamTemplate[];
  selection: ScopeSelection;
  errors: { partCodes?: string; subjectCode?: string };
  disabled?: boolean;
  /** Mẫu chưa về: chưa biết môn nào có mẫu, ô Môn chờ thay vì chào mọi môn của danh mục. */
  templatesLoading?: boolean;
  showBuildMode?: boolean;
  /** Bài đã có phiên bản công bố: cách dựng bài chỉ đọc; `buildModeHint` nêu lý do ngay dưới nhóm. */
  buildModeLocked?: boolean;
  buildModeHint?: string;
  onChange: (change: Partial<ScopeSelection>) => void;
}) {
  const t = useTranslations("exams.create.step1");
  const tCreate = useTranslations("exams.create");
  const kindLabel = useKindLabel();
  const partNames = usePartNames();
  const kindOption = kindOptionFor(kinds, selection.kind);
  const scopes = scopesForKind(kinds, selection.kind);
  // Một đồng hồ chung cho cả môn (H-SCA, V-SAT): bài cả môn và bài theo phần của cùng một môn.
  const sharedSubjectClock =
    kindOption?.templateBy === "SUBJECT" && kindOption.timing === "SHARED" && scopes.includes("SUBJECT") && scopes.includes("PART");
  // V-SAT chọn môn trước phạm vi. H-SCA đặt phạm vi trước môn như các kỳ thi còn lại (uniworkos 1763): Tiếng Anh chọn
  // Theo môn (cả bài) hoặc Theo phần với một hoặc nhiều phần, không còn thẻ Nghe / Đọc riêng.
  const subjectLeads = sharedSubjectClock && selection.kind !== "HSCA";
  const subjectFirst = selection.scope === "PART" && partNeedsSubject(kinds, selection.kind);
  const showSubject = selection.scope === "SUBJECT" || subjectFirst;
  const splitParts = selection.subjectCode ? subjectAudioParts(templates, selection.kind, selection.subjectCode) : [];
  /** Phần tách theo audio (H-SCA Tiếng Anh) mang tên kỹ năng đã dịch: Nghe, Đọc. */
  const skillOption = (code: string): ChoiceCardOption<string> | undefined => {
    const split = splitParts.find((option) => option.code === code);
    if (!split) return undefined;
    const listening = split.audio === "REQUIRED";
    return {
      value: code,
      label: t(listening ? "skillListening" : "skillReading"),
      description: t(listening ? "skillListeningHint" : "skillReadingHint", { count: split.questionCount }),
    };
  };
  const partOptions: ChoiceCardOption<string>[] = subjectFirst
    ? subjectPartOptions(templates, selection.kind, selection.subjectCode).map(
        (option) => skillOption(option.code) ?? { value: option.code, label: option.name },
      )
    : selection.scope === "PART"
      ? partCodesForKind(templates, kinds, selection.kind).map((code) => ({
          value: code,
          label: partNames.partNameFor(selection.kind, templates)(code),
        }))
      : [];
  const counts = templateCountBySubject(templates, selection.kind);
  /*
   * Chỉ chào môn mà API có mẫu cho phạm vi đang chọn (F-06): Theo môn = có mẫu Theo môn; môn trước phần (SP2E, SPT
   * Theo phần, R2-02) = mẫu Theo môn mặc định STANDARD có phần. Kỳ thi chưa có mẫu nào cho phạm vi thì chào hết để
   * người tạo dựng bảng trống.
   */
  const offers = new Set(
    subjects
      .filter((subject) =>
        subjectFirst
          ? subjectPartOptions(templates, selection.kind, subject.code).length > 0
          : counts.has(subject.code),
      )
      .map((subject) => subject.code),
  );
  // Một môn một lần theo mã: danh mục dev có dòng trùng mã, hai mục cùng giá trị làm ô chọn lỗi khóa và chọn nhầm.
  const subjectOptions = [...new Map(subjects.filter((subject) => offers.size === 0 || offers.has(subject.code)).map((subject) => [subject.code, subject])).values()].map(
    (subject) => ({ value: subject.code, label: subject.name }),
  );
  const noTemplate =
    offers.size === 0 ||
    !latestTemplate(templates, { kind: selection.kind, scope: "SUBJECT", partCode: "", subjectCode: selection.subjectCode, buildMode: selection.buildMode ?? "STANDARD" });
  const subjectName = subjects.find((subject) => subject.code === selection.subjectCode)?.name ?? selection.subjectCode;
  const reviewAvailable = hasReviewTemplate(templates, selection.kind);
  const showReviewOption = reviewAvailable || selection.buildMode === "REVIEW";
  const buildModes: Array<{ value: ExamBuildMode; label: string; description: string }> = [
    {
      value: "STANDARD",
      label: t("buildModeStandard", { kind: kindLabel(selection.kind) }),
      description: t("buildModeStandardHint"),
    },
    ...(showReviewOption
      ? [{ value: "REVIEW" as const, label: t("buildModeReview"), description: t("buildModeReviewHint") }]
      : []),
  ];

  /** Phạm vi của kỳ thi chọn môn trước (V-SAT): Cả môn, Theo phần. */
  const subjectScopes: Array<ChoiceCardOption<ExamScope>> = [
    { value: "SUBJECT" as const, label: t("scopeWhole"), description: t("scopeWholeHint") },
    { value: "PART" as const, label: t("scopeByPart"), description: t("scopeByPartHint") },
  ].filter((option) => scopes.includes(option.value));

  const subjectField = showSubject && (
    <div data-field="subjectCode" className="flex flex-col gap-3">
      <FormField
        label={t("subject")}
        required
        hint={subjectFirst && !subjectLeads ? t("subjectBeforePartHint") : templatesLoading ? undefined : t("subjectHint", { count: counts.size })}
        error={errors.subjectCode}
      >
        {(controlProps) => (
          <Select
            {...controlProps}
            name="subjectCode"
            value={selection.subjectCode || undefined}
            disabled={disabled || templatesLoading}
            placeholder={t("subjectPlaceholder")}
            onValueChange={(subjectCode) => onChange({ subjectCode })}
            options={subjectOptions}
          />
        )}
      </FormField>
      {!templatesLoading && Boolean(selection.subjectCode) && noTemplate && !subjectFirst && (
        <p className="flex items-start gap-2 rounded-md border border-dashed border-border px-3 py-2.5 text-body text-text-secondary">
          <Info aria-hidden className="mt-0.5 size-4 shrink-0 text-text-muted" />
          {t("noTemplate", { subject: subjectName })}
        </p>
      )}
    </div>
  );

  const scopeField = (() => {
    if (!subjectLeads) {
      return (
        <ScopeField
          kinds={kinds}
          kind={selection.kind}
          value={selection.scope}
          disabled={disabled}
          onChange={(scope) => onChange({ scope })}
        />
      );
    }
    return (
      <ChoiceCardGroup
        legend={tCreate("scope")}
        name="scope"
        value={selection.scope}
        required
        disabled={disabled}
        options={subjectScopes}
        onChange={(scope) => onChange({ scope })}
      />
    );
  })();

  // Phần thi đọc từ mẫu: lúc mẫu còn tải thì chưa vẽ, để không chào mã phần dự phòng rồi nhảy về phần đầu khi mẫu về.
  const showPartGroup = selection.scope === "PART" && !templatesLoading;
  const notices = [
    sharedSubjectClock &&
    selection.scope === "PART" &&
    Boolean(selection.subjectCode) &&
    hasDedicatedParts(templates, selection.kind, selection.subjectCode)
      ? t("dedicatedPartsNotice", { subject: subjectName })
      : null,
  ].filter((text): text is string => text !== null);

  return (
    <div className="flex flex-col gap-4">
      {subjectLeads ? (
        <>
          {subjectField}
          {scopeField}
        </>
      ) : (
        <>
          {scopeField}
          {subjectField}
        </>
      )}
      {showPartGroup && (
        <div data-field="partCodes" className="flex flex-col gap-1">
          {partOptions.length > 0 ? (
            <ChoiceCardMultiGroup
              legend={t("part")}
              name="partCodes"
              values={selection.partCodes}
              required
              disabled={disabled}
              // V-ACT và THPTQG theo bản vẽ 2B dùng thẻ; các kỳ thi cũ giữ nút viên thuốc của ma trận.
              variant={selection.kind === "VACT" || selection.kind === "THPTQG" || sharedSubjectClock ? "card" : "pill"}
              hint={t("partHint")}
              options={partOptions}
              // Ít nhất một phần: bỏ chọn phần cuối cùng thì giữ nguyên lựa chọn.
              onChange={(partCodes) => {
                if (partCodes.length > 0) onChange({ partCodes });
              }}
            />
          ) : (
            <p className="flex items-start gap-2 rounded-md border border-dashed border-border px-3 py-2.5 text-body text-text-secondary">
              <Info aria-hidden className="mt-0.5 size-4 shrink-0 text-text-muted" />
              {t("noPart")}
            </p>
          )}
          {errors.partCodes && (
            <p role="alert" className="text-caption text-danger">
              {errors.partCodes}
            </p>
          )}
        </div>
      )}
      {notices.map((text) => (
        <p key={text} role="note" className="flex items-start gap-2 rounded-md border border-border bg-subtle px-3 py-2.5 text-body text-text-secondary">
          <Info aria-hidden className="mt-0.5 size-4 shrink-0 text-text-muted" />
          {text}
        </p>
      ))}
      {selection.scope === "SUBJECT" && showBuildMode && !templatesLoading && buildModes.length > 1 && (
        <ChoiceCardGroup
          legend={t("buildModeLegend")}
          name="buildMode"
          value={selection.buildMode ?? "STANDARD"}
          required
          disabled={disabled || buildModeLocked}
          hint={buildModeHint}
          options={buildModes}
          onChange={(buildMode) => onChange({ buildMode })}
        />
      )}
    </div>
  );
}
