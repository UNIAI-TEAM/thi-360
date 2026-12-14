import { z } from "zod";
import type { CatalogOption, CombinationOption, ExamKindOption } from "@/features/content/types";
import { questionHtmlText } from "@thi360/ui/rich-text";
import { sectionCompetency } from "./create-exam-overview";
import type {
  CreateExamRequest,
  ExamBuildMode,
  ExamKind,
  ExamNavigationMode,
  ExamOverviewRow,
  ExamScope as ApiExamScope,
  ExamTemplate,
  ExamTemplatePart,
  ExamTiming,
} from "./types";

export const EXAM_SCOPES: readonly ApiExamScope[] = ["FULL", "PART", "SUBJECT"];

export function scopesForKind(kinds: readonly ExamKindOption[], kind: ExamKind): ApiExamScope[] {
  const option = kindOptionFor(kinds, kind);
  if (!option) return ["FULL", "PART"];
  return EXAM_SCOPES.filter((scope) => option.scopes.includes(scope));
}

export const EXAM_NAME_MAX = 200;
export const EXAM_CODE_MAX = 50;
export const EXAM_DESCRIPTION_MAX = 1000;
export const COVER_IMAGE_MAX_BYTES = 2 * 1024 * 1024;
const CODE_PATTERN = /^[A-Z0-9][A-Z0-9-]*$/;

const PART_CODES = ["MATH", "LITERATURE", "SCIENCE", "ENGLISH"] as const;
type PartCode = (typeof PART_CODES)[number];

export function isPartCode(value: string): value is PartCode {
  return (PART_CODES as readonly string[]).includes(value);
}

const positiveInteger = (value: number) => Number.isInteger(value) && value > 0;


export function kindOptionFor(kinds: readonly ExamKindOption[], kind: ExamKind): ExamKindOption | undefined {
  return kinds.find((option) => option.code === kind);
}

/** Đầu vào chọn phạm vi của bước 1 và của tab Thông tin chung: kỳ thi, phạm vi, phần (Theo phần) hoặc môn (Theo môn). */
export interface ScopeSelection {
  kind: ExamKind;
  scope: ApiExamScope;
  /** Các phần của bài Theo phần (một hoặc nhiều `partCode` của mẫu, UNI-3060) theo thứ tự cấu trúc; phạm vi khác để trống. */
  partCodes: string[];
  /** Môn của bài Theo môn hoặc môn chọn trước phần (SP2E, SPT Theo phần); phạm vi khác để trống. */
  subjectCode: string;
  buildMode?: ExamBuildMode;
}

/** Tra một mẫu: kỳ thi, phạm vi, một phần (mẫu Theo phần mang đúng một phần) hoặc môn. */
export interface TemplateQuery {
  kind: ExamKind;
  scope: ApiExamScope;
  partCode: string;
  subjectCode: string;
  buildMode?: ExamBuildMode;
}

function samePartCodes(a: readonly string[], b: readonly string[]): boolean {
  return a.length === b.length && a.every((code, index) => code === b[index]);
}

export function sameSelection(a: ScopeSelection, b: ScopeSelection): boolean {
  return (
    a.kind === b.kind &&
    a.scope === b.scope &&
    samePartCodes(a.partCodes, b.partCodes) &&
    a.subjectCode === b.subjectCode &&
    (a.buildMode ?? "STANDARD") === (b.buildMode ?? "STANDARD")
  );
}

export function matchingTemplates(templates: readonly ExamTemplate[], selection: TemplateQuery): ExamTemplate[] {
  const buildMode = selection.scope === "SUBJECT" ? (selection.buildMode ?? "STANDARD") : null;
  return templates
    .filter(
      (template) =>
        template.active !== false &&
        template.kind === selection.kind &&
        template.scope === selection.scope &&
        (selection.scope !== "PART" || template.partCode === selection.partCode) &&
        (selection.scope !== "SUBJECT" || buildMode === "REVIEW" || template.subjectCode === selection.subjectCode) &&
        (selection.scope !== "PART" || !selection.subjectCode || template.subjectCode === selection.subjectCode) &&
        (buildMode === null || (template.buildMode ?? "STANDARD") === buildMode),
    )
    .sort((a, b) => (b.structureYear ?? 0) - (a.structureYear ?? 0));
}

export function latestTemplate(templates: readonly ExamTemplate[], selection: TemplateQuery): ExamTemplate | undefined {
  const matches = matchingTemplates(templates, selection);
  return matches.find((template) => template.isDefault) ?? matches[0];
}

export function hasReviewTemplate(templates: readonly ExamTemplate[], kind: ExamKind): boolean {
  return templates.some(
    (template) => template.active !== false && template.kind === kind && template.buildMode === "REVIEW",
  );
}

const subjectPartCode = (order: number): string => `P${order}`;

/** Cộng các số; `null` khi một số vắng. */
function total(values: ReadonlyArray<number | null | undefined>): number | null {
  let sum = 0;
  for (const value of values) {
    if (value === null || value === undefined) return null;
    sum += value;
  }
  return values.length === 0 ? null : sum;
}

/**
 * Mẫu của phạm vi đang chọn. Bài Theo phần nhiều phần (UNI-3060) ghép phần của từng mẫu Theo phần theo thứ tự đã chọn,
 * hoặc cắt các phần từ mẫu Theo môn; thời lượng và thang điểm là tổng các phần, như máy chủ dựng.
 */
export function scopeTemplate(
  templates: readonly ExamTemplate[],
  kinds: readonly ExamKindOption[],
  selection: ScopeSelection,
): ExamTemplate | undefined {
  const query = (partCode: string): TemplateQuery => ({
    kind: selection.kind,
    scope: selection.scope,
    partCode,
    subjectCode: selection.subjectCode,
    buildMode: selection.buildMode,
  });
  if (selection.scope !== "PART") return latestTemplate(templates, query(""));
  const codes = selection.partCodes;
  const dedicated = codes.flatMap((code) => latestTemplate(templates, query(code)) ?? []);
  if (codes.length > 0 && dedicated.length === codes.length) {
    if (dedicated.length === 1) return dedicated[0];
    const first = dedicated[0] as ExamTemplate;
    return {
      ...first,
      parts: dedicated.flatMap((template) => template.parts).map((part, index) => ({ ...part, order: index + 1 })),
      durationMinutes: total(dedicated.map((template) => template.durationMinutes)),
      maxScore: total(dedicated.map((template) => template.maxScore)),
    };
  }
  if (kindOptionFor(kinds, selection.kind)?.templateBy !== "SUBJECT" || dedicated.length > 0) return undefined;
  const base = latestTemplate(templates, { ...query(""), scope: "SUBJECT", buildMode: "STANDARD" });
  if (!base) return undefined;
  // Phần cắt từ mẫu Theo môn không mang phân đoạn hiển thị (H40: chỉ bài Toàn bài/Theo môn giữ displaySegments).
  const parts = base.parts
    .filter((part, index) => codes.includes(subjectPartCode(part.order ?? index + 1)))
    .map((part) => {
      const cut = { ...part };
      delete cut.displaySegments;
      return cut;
    });
  if (parts.length === 0) return undefined;
  const shape = { parts, maxScore: total(parts.map((part) => part.maxPoints ?? part.points)) ?? base.maxScore };
  if (base.timing === "SHARED") return { ...base, ...shape, durationMinutes: total(parts.map((part) => part.durationMinutes)) };
  return { ...base, ...shape };
}

/** Số mẫu Theo môn của từng môn trong kỳ thi (để ô chọn môn nêu môn nào có mẫu). */
export function templateCountBySubject(templates: readonly ExamTemplate[], kind: ExamKind): Map<string, number> {
  const counts = new Map<string, number>();
  for (const template of templates) {
    if (template.kind !== kind || template.scope !== "SUBJECT" || !template.subjectCode) continue;
    counts.set(template.subjectCode, (counts.get(template.subjectCode) ?? 0) + 1);
  }
  return counts;
}

function defaultSubjectFor(
  templates: readonly ExamTemplate[],
  subjects: readonly CatalogOption[],
  kind: ExamKind,
  needsParts = false,
): string {
  const counts = templateCountBySubject(templates, kind);
  if (counts.size === 0) return "";
  return (
    subjects.find(
      (subject) =>
        counts.has(subject.code) && (!needsParts || subjectPartOptions(templates, kind, subject.code).length > 0),
    )?.code ?? ""
  );
}

export function findTemplate(templates: readonly ExamTemplate[], code: string | null | undefined): ExamTemplate | undefined {
  return code ? templates.find((template) => template.code === code) : undefined;
}

/** Năm cấu trúc khác năm ma trận của mẫu (SP2E Toán 2026 dùng ma trận 2025): cần chuyên gia xác nhận chỉ tiêu. */
export function yearsDiffer(template: Pick<ExamTemplate, "structureYear" | "matrixYear"> | null | undefined): boolean {
  const structureYear = template?.structureYear ?? null;
  const matrixYear = template?.matrixYear ?? null;
  return structureYear !== null && matrixYear !== null && structureYear !== matrixYear;
}

interface SubjectPartOption {
  code: string;
  name: string;
  questionCount: number;
  audio?: "REQUIRED" | "FORBIDDEN";
}

/** Điều kiện audio chung của một phần mẫu (xem `SubjectPartOption.audio`). */
export function templatePartAudio(part: ExamTemplatePart | undefined): SubjectPartOption["audio"] {
  const sections = part?.sections ?? [];
  const first = sections[0]?.audioRequirement;
  if ((first !== "REQUIRED" && first !== "FORBIDDEN") || !sections.every((section) => section.audioRequirement === first)) {
    return undefined;
  }
  return first;
}

function dedicatedPartTemplates(templates: readonly ExamTemplate[], kind: ExamKind, subjectCode: string): ExamTemplate[] {
  const codes = new Set<string>();
  for (const template of templates) {
    if (template.kind === kind && template.scope === "PART" && template.subjectCode === subjectCode && template.partCode) {
      codes.add(template.partCode);
    }
  }
  return [...codes]
    .sort((a, b) => a.localeCompare(b, undefined, { numeric: true }))
    .flatMap((partCode) => latestTemplate(templates, { kind, scope: "PART", partCode, subjectCode }) ?? []);
}

export function subjectPartOptions(templates: readonly ExamTemplate[], kind: ExamKind, subjectCode: string): SubjectPartOption[] {
  const dedicated = dedicatedPartTemplates(templates, kind, subjectCode);
  if (dedicated.length > 0) {
    return dedicated.map((template) => ({
      code: template.partCode ?? "",
      name: template.parts[0]?.name ?? template.name,
      questionCount: template.parts[0]?.questionCount ?? 0,
    }));
  }
  const template = latestTemplate(templates, { kind, scope: "SUBJECT", partCode: "", subjectCode, buildMode: "STANDARD" });
  return (template?.parts ?? []).flatMap((part, index) => {
    const audio = templatePartAudio(part);
    return [
      {
        code: subjectPartCode(part.order ?? index + 1),
        name: part.name,
        questionCount: part.questionCount,
        ...(audio ? { audio } : {}),
      },
    ];
  });
}

export function subjectAudioParts(templates: readonly ExamTemplate[], kind: ExamKind, subjectCode: string): SubjectPartOption[] {
  const options = subjectPartOptions(templates, kind, subjectCode);
  const split =
    options.length >= 2 &&
    options.every((option) => option.audio) &&
    options.some((option) => option.audio === "REQUIRED") &&
    options.some((option) => option.audio === "FORBIDDEN");
  return split ? options : [];
}

export function hasDedicatedParts(templates: readonly ExamTemplate[], kind: ExamKind, subjectCode: string): boolean {
  return dedicatedPartTemplates(templates, kind, subjectCode).length > 0;
}

export function partCodesForKind(
  templates: readonly ExamTemplate[],
  kinds: readonly ExamKindOption[],
  kind: ExamKind,
  subjectCode = "",
): string[] {
  if (kindOptionFor(kinds, kind)?.templateBy === "SUBJECT") {
    return subjectPartOptions(templates, kind, subjectCode).map((option) => option.code);
  }
  const codes: string[] = [];
  for (const template of templates) {
    if (template.kind !== kind || template.scope !== "PART" || !template.partCode || template.active === false) continue;
    if (!codes.includes(template.partCode)) codes.push(template.partCode);
  }
  // Thứ tự của bài đầy đủ (V-ACT: Sử dụng ngôn ngữ, Toán học, Logic và phân tích số liệu, Suy luận khoa học), không theo mã.
  return codes.length === 0 ? [...PART_CODES] : structureOrder(templates, kind, codes);
}

/** Tên phần khai báo trong mẫu Theo phần của kỳ thi (dự phòng khi mã phần chưa có khóa dịch hay tên môn). */
export function templatePartName(
  templates: readonly ExamTemplate[],
  kind: ExamKind,
  partCode: string,
): string | undefined {
  const match =
    latestTemplate(templates, { kind, scope: "PART", partCode, subjectCode: "" }) ??
    templates.find((template) => template.kind === kind && template.scope === "PART" && template.partCode === partCode);
  const name = match?.parts[0]?.name?.trim();
  return name || undefined;
}

/**
 * Xếp các phần đã chọn theo thứ tự cấu trúc (UNI-3060). Phần của mẫu Theo môn là `P<thứ tự>`. Mẫu Theo phần của kỳ thi
 * không ghi vị trí trong bài đầy đủ, nên lấy vị trí của phần cùng tên trong mẫu Toàn bài (HSA: Toán, Văn, rồi Khoa học
 * hoặc Tiếng Anh); phần không khớp tên đứng sau, giữ thứ tự đã có.
 */
export function structureOrder(templates: readonly ExamTemplate[], kind: ExamKind, codes: readonly string[]): string[] {
  const numbered = (code: string) => (/^P\d+$/.test(code) ? Number(code.slice(1)) : null);
  if (codes.every((code) => numbered(code) !== null)) {
    return [...codes].sort((a, b) => (numbered(a) ?? 0) - (numbered(b) ?? 0));
  }
  const full = latestTemplate(templates, { kind, scope: "FULL", partCode: "", subjectCode: "" });
  const fullNames = (full?.parts ?? []).map((part) => part.name.toLocaleLowerCase("vi"));
  // Mục của bài đầy đủ theo thứ tự (môn, năng lực): phần con như Logic và Suy luận của Tư duy khoa học V-ACT không có
  // phần cùng tên trong bài đầy đủ, nhưng mục đầu của chúng nằm đúng chỗ trong phần cha.
  const fullSections = (full?.parts ?? []).flatMap((part, partIndex) =>
    (part.sections ?? []).map((section, sectionIndex) => ({
      key: `${section.subjectCode ?? ""}|${sectionCompetency(section) ?? ""}`,
      rank: partIndex + sectionIndex / 100,
    })),
  );
  const rank = (code: string) => {
    const part = latestTemplate(templates, { kind, scope: "PART", partCode: code, subjectCode: "" })?.parts[0];
    const name = part?.name;
    const index = name ? fullNames.findIndex((fullName) => fullName.includes(name.toLocaleLowerCase("vi"))) : -1;
    if (index >= 0) return index;
    const first = part?.sections?.[0];
    const key = first ? `${first.subjectCode ?? ""}|${sectionCompetency(first) ?? ""}` : null;
    return fullSections.find((section) => section.key === key)?.rank ?? Number.MAX_SAFE_INTEGER;
  };
  return [...codes].sort((a, b) => rank(a) - rank(b));
}

/** Kỳ thi `templateBy = SUBJECT` chọn môn trước phần (SP2E, SPT Theo phần); `subjectCode` bắt buộc khi `scope = PART`. */
export function partNeedsSubject(kinds: readonly ExamKindOption[], kind: ExamKind): boolean {
  return kindOptionFor(kinds, kind)?.templateBy === "SUBJECT";
}

export function resolveScope(
  templates: readonly ExamTemplate[],
  kinds: readonly ExamKindOption[],
  subjects: readonly CatalogOption[],
  current: ScopeSelection,
  change: Partial<ScopeSelection>,
): ScopeSelection {
  const kind = change.kind ?? current.kind;
  const scopes = scopesForKind(kinds, kind);
  const requested = change.scope ?? current.scope;
  const fallback = scopes.includes("FULL") ? "FULL" : scopes.includes("SUBJECT") ? "SUBJECT" : (scopes[0] ?? "FULL");
  const scope = scopes.includes(requested) ? requested : fallback;
  const needsSubject = scope !== "FULL" && partNeedsSubject(kinds, kind);
  let subjectCode = "";
  if (scope === "SUBJECT" || needsSubject) {
    subjectCode = change.subjectCode ?? current.subjectCode;
    const keep =
      subjectCode &&
      (change.subjectCode !== undefined ||
        (needsSubject && scope === "PART"
          ? subjectPartOptions(templates, kind, subjectCode).length > 0
          : templateCountBySubject(templates, kind).has(subjectCode)));
    if (!keep) subjectCode = defaultSubjectFor(templates, subjects, kind, needsSubject && scope === "PART");
  }
  let partCodes: string[] = [];
  if (scope === "PART") {
    const codes = partCodesForKind(templates, kinds, kind, subjectCode);
    const wanted = change.partCodes ?? current.partCodes;
    // Giữ các phần còn có trong danh sách, theo thứ tự cấu trúc; không còn phần nào thì lấy phần đầu.
    partCodes = structureOrder(templates, kind, codes.filter((code) => wanted.includes(code)));
    if (partCodes.length === 0) {
      const first = codes[0] ?? wanted[0];
      partCodes = first ? [first] : [];
    }
  }
  const requestedMode = change.buildMode ?? current.buildMode ?? "STANDARD";
  const hasKindTemplates = templates.some((template) => template.active !== false && template.kind === kind);
  const effectiveMode =
    requestedMode === "REVIEW" && hasKindTemplates && !hasReviewTemplate(templates, kind) ? "STANDARD" : requestedMode;
  const buildMode = scope === "SUBJECT" ? effectiveMode : undefined;
  return { kind, scope, partCodes, subjectCode, buildMode };
}

const DEFAULT_FREE_NON_ENGLISH_KINDS: ReadonlySet<string> = new Set(["SPT", "SP2E", "HSCA"]);
const ENGLISH_SUBJECT_CODE = "ANH";

interface PartChoiceLike {
  mode?: string;
  participation?: { mode?: string } | null;
  options?: readonly unknown[] | null;
  codeSource?: unknown;
}

interface PartSubjectLike extends PartChoiceLike {
  subjectCode?: string | null;
  sections?: readonly { subjectCode?: string | null }[] | null;
}

export interface DefaultNavigationOptions {
  subjectCode?: string | null;
  parts?: readonly PartSubjectLike[];
}

function isEnglishSubject(subjectCode: string | null | undefined, parts?: readonly PartSubjectLike[]): boolean {
  const normalized = subjectCode?.trim().toUpperCase();
  if (normalized) return normalized === ENGLISH_SUBJECT_CODE;
  if (!parts || parts.length === 0) return false;
  let sawSubject = false;
  for (const part of parts) {
    const partSubject = part.subjectCode?.trim().toUpperCase();
    if (partSubject) {
      sawSubject = true;
      if (partSubject !== ENGLISH_SUBJECT_CODE) return false;
    }
    for (const section of part.sections ?? []) {
      const sectionSubject = section.subjectCode?.trim().toUpperCase();
      if (sectionSubject) {
        sawSubject = true;
        if (sectionSubject !== ENGLISH_SUBJECT_CODE) return false;
      }
    }
  }
  return sawSubject;
}

/** Bất kỳ phần nào có lựa chọn đều chọn nhánh sau khi vào làm bài. */
export function hasAfterStartChoiceParts(parts: readonly PartChoiceLike[]): boolean {
  return parts.some(
    (part) =>
      part.mode === "CHOICE" ||
      part.participation?.mode === "CHOICE" ||
      (part.options?.length ?? 0) > 0 ||
      Boolean(part.codeSource),
  );
}

/**
 * Khớp ExamNavigationRules.blocksMerge: khóa không gộp khi bài có nhiều hơn 1 phần, có phần tự chọn sau khi vào bài,
 * và không thuộc THPTQG (THPTQG vẫn mở FREE).
 */
export function isMergeLockedByAfterStartChoice(kind: ExamKind, parts: readonly PartChoiceLike[]): boolean {
  if (parts.length <= 1 || kind.trim().toUpperCase() === "THPTQG") {
    return false;
  }
  return hasAfterStartChoiceParts(parts);
}

/**
 * Mặc định theo hành vi cũ trước UNI-3246 (chỉ THPTQG dùng FREE khi SHARED hoặc ≤ 1 phần; kỳ khác SEQUENTIAL).
 * Chỉ dùng làm fallback khi đọc bài đã tồn tại hoặc fixture cũ thiếu trường `navigationMode`.
 */
export function legacyDefaultNavigationMode(kind: ExamKind, timing: ExamTiming, partCount: number): ExamNavigationMode {
  return kind.trim().toUpperCase() === "THPTQG" && (timing === "SHARED" || partCount <= 1) ? "FREE" : "SEQUENTIAL";
}

/**
 * Mặc định chế độ điều hướng khi tạo bài mới (UNI-3146, UNI-3246):
 * - SPT, SP2E, HSCA: mặc định FREE (tắt chia phần), trừ môn Tiếng Anh (`ANH`) hoặc bài nhiều phần có phần tự chọn
 *   sau khi bắt đầu (`isMergeLockedByAfterStartChoice`) thì giữ SEQUENTIAL.
 * - THPTQG: giữ như cũ (FREE khi SHARED hoặc ≤ 1 phần; SEQUENTIAL khi PER_PART nhiều phần).
 * - Các kỳ thi khác: SEQUENTIAL.
 */
export function defaultNavigationMode(
  kind: ExamKind,
  timing: ExamTiming,
  partCount: number,
  options?: DefaultNavigationOptions,
): ExamNavigationMode {
  const normalizedKind = kind.trim().toUpperCase();
  if (normalizedKind === "THPTQG") {
    return timing === "SHARED" || partCount <= 1 ? "FREE" : "SEQUENTIAL";
  }
  if (DEFAULT_FREE_NON_ENGLISH_KINDS.has(normalizedKind)) {
    const parts = options?.parts;
    if (parts && isMergeLockedByAfterStartChoice(kind, parts)) {
      return "SEQUENTIAL";
    }
    if (isEnglishSubject(options?.subjectCode, parts)) {
      return "SEQUENTIAL";
    }
    return "FREE";
  }
  return "SEQUENTIAL";
}

interface ScopeDefaults {
  timing: ExamTiming;
  navigationMode: ExamNavigationMode;
  sharedDuration: number;
  maxScore: number | null;
  pointsByPart: boolean;
}

export function scopeDefaults(
  template: ExamTemplate | undefined,
  kind: ExamKindOption | undefined,
  scope: ApiExamScope,
  buildMode?: ExamBuildMode,
  subjectCode?: string | null,
  preservedNavigationMode: ExamNavigationMode | null = null,
): ScopeDefaults {
  const baseTiming = template?.timing ?? kind?.timing ?? "PER_PART";
  const review = scope === "SUBJECT" && buildMode === "REVIEW";
  const kindCode = kind?.code ?? template?.kind ?? "";
  const parts = template?.parts ?? [];
  const partCount = parts.length;
  const effectiveSubject = subjectCode?.trim() || template?.subjectCode || null;
  const mergeLocked = isMergeLockedByAfterStartChoice(kindCode, parts);
  const navigationMode: ExamNavigationMode =
    preservedNavigationMode !== null
      ? preservedNavigationMode === "FREE" && mergeLocked
        ? "SEQUENTIAL"
        : preservedNavigationMode
      : defaultNavigationMode(kindCode, baseTiming, partCount, {
          subjectCode: effectiveSubject,
          parts,
        });
  // Khớp ExamNavigationRules.resolve: tắt chia phần (FREE) trên bài nhiều phần đi kèm đồng hồ chung (SHARED).
  const timing: ExamTiming = navigationMode === "FREE" && partCount > 1 ? "SHARED" : baseTiming;
  const partDurationSum = parts.reduce(
    (sum, part) => sum + (part.durationMinutes && part.durationMinutes > 0 ? part.durationMinutes : 0),
    0,
  );
  const sharedDuration =
    timing === "SHARED"
      ? baseTiming === "SHARED"
        ? (template?.durationMinutes ?? 0)
        : (partDurationSum > 0 ? partDurationSum : (template?.durationMinutes ?? 0))
      : 0;
  return {
    timing,
    navigationMode,
    sharedDuration,
    maxScore: review
      ? (template?.maxScore ?? null)
      : template
        ? (template.maxScore ?? kind?.maxScore ?? null)
        : scope === "PART"
          ? null
          : (kind?.maxScore ?? null),
    pointsByPart: parts.some((part) => part.points !== undefined && part.points !== null),
  };
}

export function combinationsForKind(combinations: readonly CombinationOption[], kind: ExamKind): CombinationOption[] {
  return combinations.filter((combination) => combination.examKindCode === kind);
}


export interface ExamInfoFormValues {
  name: string;
  code: string;
  kind: ExamKind;
  scope: ApiExamScope;
  partCodes: string[];
  subjectCode: string;
  timing: ExamTiming;
  navigationMode: ExamNavigationMode;
  sharedDuration: number;
  maxScore: number | null;
  buildMode?: ExamBuildMode;
  yearsConfirmed: boolean;
  description: string;
  instructions: string;
}

export interface ExamInfoSchemaMessages {
  kindRequired: string;
  nameRequired: string;
  nameMax: string;
  codeRequired: string;
  codeInvalid: string;
  codeMax: string;
  codeTaken: string;
  subjectRequired: string;
  kindSubjectRequired: string;
  sharedDurationPositive: string;
  maxScoreRequired: string;
  maxScorePositive: string;
  descriptionMax: string;
}

export type TakenCodes = ReadonlySet<string>;

const infoShape = (messages: ExamInfoSchemaMessages, takenCodes: TakenCodes) => ({
  name: z.string().trim().min(1, messages.nameRequired).max(EXAM_NAME_MAX, messages.nameMax),
  code: z
    .string()
    .trim()
    .min(1, messages.codeRequired)
    .max(EXAM_CODE_MAX, messages.codeMax)
    .transform((value) => value.toUpperCase())
    .refine((value) => CODE_PATTERN.test(value), messages.codeInvalid)
    .refine((value) => !takenCodes.has(value), messages.codeTaken),
  kind: z.string().min(1, messages.kindRequired),
  scope: z.enum(["FULL", "PART", "SUBJECT"]),
  partCodes: z.array(z.string()),
  subjectCode: z.string(),
  timing: z.enum(["PER_PART", "SHARED"]),
  navigationMode: z.enum(["SEQUENTIAL", "FREE"]),
  sharedDuration: z.number(),
  maxScore: z.number().nullable(),
  buildMode: z.enum(["STANDARD", "REVIEW"]).optional(),
  yearsConfirmed: z.boolean(),
  description: z.string().max(EXAM_DESCRIPTION_MAX, messages.descriptionMax),
  instructions: z.string(),
});

type InfoValues = Pick<ExamInfoFormValues, "kind" | "scope" | "partCodes" | "subjectCode" | "timing" | "sharedDuration" | "maxScore" | "buildMode">;

function refineInfo(
  values: InfoValues,
  context: z.RefinementCtx,
  messages: ExamInfoSchemaMessages,
  kinds: readonly ExamKindOption[],
) {
  const kind = kindOptionFor(kinds, values.kind);
  if (values.scope === "PART" && values.partCodes.length === 0) {
    context.addIssue({ code: "custom", path: ["partCodes"], message: messages.subjectRequired });
  }
  if (values.scope === "SUBJECT" && !values.subjectCode) {
    context.addIssue({ code: "custom", path: ["subjectCode"], message: messages.kindSubjectRequired });
  }
  const review = values.scope === "SUBJECT" && values.buildMode === "REVIEW";
  // Bài ôn theo môn đặt thời lượng và thang điểm ở bước 2 (uniworkos 1771).
  if (values.timing === "SHARED" && !review && !positiveInteger(values.sharedDuration)) {
    context.addIssue({ code: "custom", path: ["sharedDuration"], message: messages.sharedDurationPositive });
  }
  if (values.maxScore === null) {
    if (!review && kind && kind.maxScore !== null) {
      context.addIssue({ code: "custom", path: ["maxScore"], message: messages.maxScoreRequired });
    }
  } else if (!(values.maxScore > 0)) {
    context.addIssue({ code: "custom", path: ["maxScore"], message: messages.maxScorePositive });
  }
}

export function createExamInfoSchema(
  messages: ExamInfoSchemaMessages,
  takenCodes: TakenCodes = new Set(),
  kinds: readonly ExamKindOption[] = [],
) {
  return z
    .object(infoShape(messages, takenCodes))
    .superRefine((values, context) => refineInfo(values, context, messages, kinds));
}


interface Step1RequestInput {
  name: string;
  code: string;
  selection: ScopeSelection;
  description: string;
  instructions: string;
  timing: ExamTiming;
  navigationMode?: ExamNavigationMode;
  sharedDuration: number | null;
  maxScore: number | null;
  overview: ExamOverviewRow[];
}

export function toCreateExamRequest(input: Step1RequestInput): CreateExamRequest {
  const { selection } = input;
  // Bài ôn theo môn không gửi cấu trúc, thời lượng, thang điểm: đặt ở bước 2 (uniworkos 1771).
  const review = selection.scope === "SUBJECT" && selection.buildMode === "REVIEW";
  return {
    name: input.name.trim(),
    code: input.code.trim().toUpperCase(),
    kind: selection.kind,
    scope: selection.scope,
    partCodes: selection.scope === "PART" ? selection.partCodes : null,
    subjectCode: selection.subjectCode || null,
    buildMode: selection.scope === "SUBJECT" ? (selection.buildMode ?? "STANDARD") : null,
    timing: review ? null : input.timing,
    navigationMode: review ? null : (input.navigationMode ?? null),
    durationMinutes: input.timing === "SHARED" && !review ? input.sharedDuration : null,
    maxScore: review ? null : input.maxScore,
    description: input.description.trim() || null,
    instructions: questionHtmlText(input.instructions).trim() ? input.instructions.trim() : null,
    overview: review ? [] : input.overview,
  };
}
