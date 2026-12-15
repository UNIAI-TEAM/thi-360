import type { components } from "@thi360/api-client";
import { pickName } from "@thi360/web-kit/i18n";
import type { ExamScope, ExamTiming, PracticeScoring } from "@/features/content/types";
import type {
  AnswerQuotas,
  CountRange,
  AvailableQuestionCounts,
  BlockExpectedScoring,
  BlockMatrix,
  ExamCheckStatus,
  ExamChoiceOption,
  ExamChoicePart,
  ExamDeleteBlockReason,
  ExamDetail,
  ExamNavigationMode,
  ExamPart,
  ExamQuota,
  ExamPartOption,
  ExamSection,
  ExamSectionState,
  ExamStatus,
  ExamSummary,
  ExamTemplate,
  ExamTemplateBlock,
  ExamTemplatePart,
  ExamTemplateSection,
  DisplaySegment,
  ItemShape,
  ExamStructureSummary,
  ExamStructureSummaryRow,
  ExamVersion,
  KnowledgeScope,
  MapidRule,
  MatrixDimensionValue,
  QuestionBlock,
  StructureCombination,
  TopicMatrixRow,
  TopicQuota,
  TypeCount,
  UnresolvedNode,
} from "./types";

type Schemas = components["schemas"];
type ApiPart = Schemas["ExamPart"];
type ApiSection = Schemas["ExamSection"];
type ApiOption = Schemas["ExamPartOption"];
type ApiBlock = Schemas["QuestionBlock"];
type ApiMatrix = Schemas["BlockMatrix"];
type ApiScope = Schemas["KnowledgeScope"];

const nullable = <T>(value: T | null | undefined): T | null => value ?? null;

export function mapSectionStates(
  states: readonly Schemas["ExamSectionState"][] | null | undefined,
): ExamSectionState[] | null {
  if (!states) return null;
  return states.map((item) => ({
    partId: item.partId ?? null,
    sectionId: item.sectionId ?? null,
    subjectCode: item.subjectCode ?? null,
    state: item.state === "CHECKED" || item.state === "NEEDS_CHECK" ? item.state : "INCOMPLETE",
  }));
}

/** Hàng của `structure/summary`: cây phần → môn → nhóm qua `children` (kiểu sinh từ OpenAPI có đủ trường tự tham chiếu). */
function flattenSummary(rows: readonly Schemas["ExamStructureSummaryRow"][] | null | undefined, into: ExamStructureSummaryRow[]) {
  for (const row of rows ?? []) {
    into.push({
      name: row.name ?? null,
      partId: row.partId ?? null,
      sectionId: row.sectionId ?? null,
      blockId: row.blockId ?? null,
      target: row.target ?? null,
      allocated: row.allocated ?? null,
      difference: row.difference ?? null,
      essayCount: row.essayCount ?? null,
      objectiveCount: row.objectiveCount ?? null,
      setCount: row.setCount ?? null,
      commandCount: row.commandCount ?? null,
      childCount: row.childCount ?? null,
      maxPoints: row.maxPoints ?? null,
    });
    flattenSummary(row.children, into);
  }
}

/** Dàn cây tổng hợp thành các dòng phẳng theo thứ tự phần → môn → nhóm (bảng ở vùng (d) đọc theo thứ tự này). */
export function mapStructureSummary(response: { parts?: readonly Schemas["ExamStructureSummaryRow"][] | null }): ExamStructureSummary {
  const rows: ExamStructureSummaryRow[] = [];
  flattenSummary(response.parts, rows);
  return { rows };
}

function mapScope(scope: ApiScope | null | undefined): KnowledgeScope | null {
  if (!scope) return null;
  return {
    nodeIds: scope.nodeIds ?? [],
    ...(scope.competencyCodes?.length ? { competencyCodes: scope.competencyCodes } : {}),
    ...(scope.everyChildInScope !== undefined && scope.everyChildInScope !== null ? { everyChildInScope: scope.everyChildInScope } : {}),
  };
}

function mapDimension(values: Schemas["MatrixDimensionValue"][] | undefined): MatrixDimensionValue[] {
  return (values ?? []).map((item) => ({ code: item.code ?? "", value: item.value ?? 0 }));
}

function mapMatrix(matrix: ApiMatrix | null | undefined): BlockMatrix | null {
  if (!matrix) return null;
  return {
    mode: matrix.mode ?? "COMBINED",
    unit: matrix.unit ?? "COUNT",
    cells: (matrix.cells ?? []).map((cell) => ({
      gradeCode: cell.gradeCode ?? "",
      difficultyCode: cell.difficultyCode ?? "",
      value: cell.value ?? 0,
    })),
    byGrade: mapDimension(matrix.byGrade),
    byDifficulty: mapDimension(matrix.byDifficulty),
    ...(matrix.byCompetency?.length ? { byCompetency: mapDimension(matrix.byCompetency) } : {}),
    ...(matrix.gradeEnforcement ? { gradeEnforcement: matrix.gradeEnforcement } : {}),
    ...(matrix.difficultyEnforcement ? { difficultyEnforcement: matrix.difficultyEnforcement } : {}),
    ...(matrix.basis ? { basis: matrix.basis } : {}),
  };
}

function mapTopicQuotas(quotas: readonly Schemas["TopicQuota"][] | undefined): TopicQuota[] {
  return (quotas ?? []).map((quota) => ({
    id: quota.id ?? "",
    name: quota.name ?? "",
    nodeIds: quota.nodeIds ?? [],
    count: quota.count ?? 0,
    ...(quota.percent !== undefined && quota.percent !== null ? { percent: quota.percent } : {}),
    ...(quota.gradeCodes?.length ? { gradeCodes: quota.gradeCodes } : {}),
    ...(quota.difficultyCodes?.length ? { difficultyCodes: quota.difficultyCodes } : {}),
    enforcement: quota.enforcement ?? "REQUIRED",
    ...(quota.basis ? { basis: quota.basis } : {}),
    ...(quota.groupIds?.length ? { groupIds: quota.groupIds } : {}),
  }));
}

export function mapExamQuotas(quotas: readonly Schemas["ExamQuota"][] | undefined): ExamQuota[] {
  return (quotas ?? []).map((quota) => ({
    id: quota.id ?? "",
    name: quota.name ?? "",
    dimension: quota.dimension ?? "GRADE",
    buckets: (quota.buckets ?? []).map((bucket) => ({
      codes: bucket.codes ?? [],
      ...(bucket.count !== undefined && bucket.count !== null ? { count: bucket.count } : {}),
      ...(bucket.percent !== undefined && bucket.percent !== null ? { percent: bucket.percent } : {}),
    })),
    basis: quota.basis ?? "QUESTION",
    enforcement: quota.enforcement ?? "REFERENCE",
    ...(quota.subjectCodes?.length ? { subjectCodes: quota.subjectCodes } : {}),
    ...(quota.excludeSubjectCodes?.length ? { excludeSubjectCodes: quota.excludeSubjectCodes } : {}),
  }));
}

/** Chỉ tiêu cấp bài gửi lên: bỏ số trống để máy chủ coi là không khai. */
export function toApiExamQuotas(quotas: readonly ExamQuota[]): Schemas["ExamQuota"][] {
  return quotas.map((quota) => ({
    ...quota,
    buckets: quota.buckets.map((bucket) => ({
      codes: bucket.codes,
      ...(bucket.count !== undefined && bucket.count !== null ? { count: bucket.count } : {}),
      ...(bucket.percent !== undefined && bucket.percent !== null ? { percent: bucket.percent } : {}),
    })),
  }));
}

function mapQuotas(quotas: Schemas["AnswerQuotas"] | null | undefined): AnswerQuotas | null {
  if (!quotas) return null;
  return {
    unit: quotas.unit ?? "COUNT",
    items: (quotas.items ?? []).flatMap((item) =>
      item.answerType
        ? [
            {
              answerType: item.answerType,
              value: item.value ?? 0,
              ...(item.operator ? { operator: item.operator } : {}),
              ...(item.answerFormats?.length ? { answerFormats: item.answerFormats } : {}),
            },
          ]
        : [],
    ),
  };
}

function mapRange(range: Schemas["CountRange"]): CountRange {
  return { min: range.min ?? 0, max: range.max ?? 0 };
}

function mapUnresolved(nodes: readonly Schemas["UnresolvedNode"][]): UnresolvedNode[] {
  return nodes.map((node) => ({ code: node.code ?? "", name: node.name ?? "" }));
}

function mapTopicMatrix(rows: readonly Schemas["TopicMatrixRow"][]): TopicMatrixRow[] {
  return rows.map((row) => ({
    id: row.id ?? "",
    name: row.name ?? "",
    ...(row.gradeCode ? { gradeCode: row.gradeCode } : {}),
    nodeIds: row.nodeIds ?? [],
    ...(row.unresolved?.length ? { unresolved: mapUnresolved(row.unresolved) } : {}),
    cells: (row.cells ?? []).map((cell) => ({ difficultyCode: cell.difficultyCode ?? "", count: cell.count ?? 0 })),
    ...(row.enforcement ? { enforcement: row.enforcement } : {}),
  }));
}

function mapExpectedScoring(scoring: Schemas["BlockExpectedScoring"] | null | undefined): BlockExpectedScoring | undefined {
  if (!scoring) return undefined;
  return {
    ...(scoring.trueFalseMethod ? { trueFalseMethod: scoring.trueFalseMethod as BlockExpectedScoring["trueFalseMethod"] } : {}),
    ...(scoring.trueFalseTable ? { trueFalseTable: scoring.trueFalseTable } : {}),
    ...(scoring.multipleChoiceRule ? { multipleChoiceRule: scoring.multipleChoiceRule as BlockExpectedScoring["multipleChoiceRule"] } : {}),
  };
}

function mapItemShape(shape: Schemas["ItemShape"]): ItemShape {
  return {
    ...(shape.statements !== undefined ? { statements: shape.statements } : {}),
    ...(shape.leftItems !== undefined ? { leftItems: shape.leftItems } : {}),
    ...(shape.rightItems !== undefined ? { rightItems: shape.rightItems } : {}),
    ...(shape.options !== undefined ? { options: shape.options } : {}),
    ...(shape.statementsIn?.length ? { statementsIn: shape.statementsIn } : {}),
    ...(shape.optionsIn?.length ? { optionsIn: shape.optionsIn } : {}),
  };
}

export function mapDisplaySegments(segments: readonly Partial<Schemas["DisplaySegment"]>[] | undefined): DisplaySegment[] {
  return (segments ?? []).map((segment) => ({
    code: segment.code ?? "",
    name: segment.name ?? "",
    fromPosition: segment.fromPosition ?? 0,
    toPosition: segment.toPosition ?? 0,
    commandCount: segment.commandCount ?? 0,
    maxPoints: segment.maxPoints ?? 0,
  }));
}

export function mapBlock(block: ApiBlock): QuestionBlock {
  const expectedScoring = mapExpectedScoring(block.expectedScoring);
  return {
    id: block.id ?? "",
    name: block.name ?? "",
    questionType: nullable(block.questionType),
    questionCount: nullable(block.questionCount),
    setCount: nullable(block.setCount),
    setSize: nullable(block.setSize),
    requiredPointsPerQuestion: nullable(block.requiredPointsPerQuestion),
    knowledgeScope: mapScope(block.knowledgeScope),
    tagCodes: block.tagCodes ?? [],
    matrix: mapMatrix(block.matrix),
    childAnswerType: nullable(block.childAnswerType),
    templateGroupCode: nullable(block.templateGroupCode),
    answerTypeLocked: block.answerTypeLocked ?? false,
    ...(expectedScoring ? { expectedScoring } : {}),
    ...(block.shuffleUnits !== undefined ? { shuffleUnits: block.shuffleUnits } : {}),
    ...(block.shuffleEditable !== undefined ? { shuffleEditable: block.shuffleEditable } : {}),
    ...(block.slots?.length
      ? {
          slots: block.slots.map((slot) => {
            const knowledgeScope = mapScope(slot.knowledgeScope);
            return {
              index: slot.index ?? 0,
              ...(knowledgeScope ? { knowledgeScope } : {}),
              ...(slot.tagCodes?.length ? { tagCodes: slot.tagCodes } : {}),
            };
          }),
        }
      : {}),
    ...(block.childConditions?.length
      ? {
          childConditions: block.childConditions.map((condition) => ({
            from: condition.from ?? 0,
            to: condition.to ?? 0,
            nodeIds: condition.nodeIds ?? [],
            ...(condition.answerType ? { answerType: condition.answerType } : {}),
            ...(condition.itemShape ? { itemShape: mapItemShape(condition.itemShape) } : {}),
            ...(condition.difficultyCode ? { difficultyCode: condition.difficultyCode } : {}),
            ...(condition.label ? { label: condition.label } : {}),
          })),
        }
      : {}),
    ...(block.itemShape ? { itemShape: mapItemShape(block.itemShape) } : {}),
    ...(block.answerFormats?.length ? { answerFormats: block.answerFormats } : {}),
    ...(block.topicQuotas?.length ? { topicQuotas: mapTopicQuotas(block.topicQuotas) } : {}),
    ...(block.positionRange
      ? { positionRange: { from: block.positionRange.from ?? 0, to: block.positionRange.to ?? 0 } }
      : {}),
    ...(block.questionPercent !== undefined && block.questionPercent !== null ? { questionPercent: block.questionPercent } : {}),
    ...(block.setCountRange ? { setCountRange: mapRange(block.setCountRange) } : {}),
    ...(block.setSizeRange ? { setSizeRange: mapRange(block.setSizeRange) } : {}),
    ...(block.positionRow === true ? { positionRow: true } : {}),
    ...(block.topicLabel ? { topicLabel: block.topicLabel } : {}),
  };
}

function mapMapidRules(rules: readonly Schemas["MapidRule"][]): MapidRule[] {
  return rules.map((rule) => ({
    id: rule.id ?? "",
    type: rule.type ?? "PRESENT",
    groupId: rule.groupId ?? null,
    ...(rule.questionKind ? { questionKind: rule.questionKind } : {}),
    nodeIds: rule.nodeIds ?? [],
    ...(rule.comparator ? { comparator: rule.comparator } : {}),
    ...(rule.count !== undefined && rule.count !== null ? { count: rule.count } : {}),
    ...(rule.percent !== undefined && rule.percent !== null ? { percent: rule.percent } : {}),
    ...(rule.unresolved?.length ? { unresolved: mapUnresolved(rule.unresolved) } : {}),
  }));
}

export function mapSection(section: ApiSection): ExamSection {
  return {
    id: section.id ?? "",
    subjectCode: section.subjectCode ?? "",
    questionCount: nullable(section.questionCount),
    knowledgeScope: mapScope(section.knowledgeScope),
    answerQuotas: mapQuotas(section.answerQuotas),
    matrix: mapMatrix(section.matrix),
    choiceGroup: nullable(section.choiceGroup),
    blocks: (section.blocks ?? []).map(mapBlock),
    ...(section.topicQuotas?.length ? { topicQuotas: mapTopicQuotas(section.topicQuotas) } : {}),
    ...(section.audioRequirement ? { audioRequirement: section.audioRequirement } : {}),
    ...(section.mapidMode ? { mapidMode: section.mapidMode } : {}),
    ...(section.mapidRules?.length ? { mapidRules: mapMapidRules(section.mapidRules) } : {}),
    ...(section.mixBlocks === true ? { mixBlocks: true } : {}),
    ...(section.layoutMode ? { layoutMode: section.layoutMode } : {}),
    ...(section.topicMatrix?.length ? { topicMatrix: mapTopicMatrix(section.topicMatrix) } : {}),
  };
}

function mapOption(option: ApiOption): ExamPartOption {
  return {
    id: option.id ?? "",
    kind: option.kind ?? "SUBJECT",
    code: option.code ?? "",
    name: nullable(option.name),
    sections: (option.sections ?? []).map(mapSection),
    chooseSubjects: nullable(option.chooseSubjects),
    countsByPick: option.countsByPick ?? null,
    // `null` = chưa cần xác nhận; chỉ `false` làm kiểm tra cấu hình báo lỗi.
    ...(option.expertConfirmed === undefined || option.expertConfirmed === null ? {} : { expertConfirmed: option.expertConfirmed }),
    ...(option.blocks?.length ? { blocks: option.blocks.map(mapBlock) } : {}),
  };
}

export function mapPart(part: ApiPart, index: number): ExamPart {
  const choice = part.participation?.mode === "CHOICE";
  const questionCount = part.questionCount ?? 0;
  return {
    id: part.id ?? "",
    order: part.order ?? index + 1,
    name: part.name ?? "",
    durationMinutes: nullable(part.durationMinutes),
    questionCount,
    questionCountOnPaper: part.questionCountOnPaper ?? questionCount,
    questionCountRequired: part.questionCountRequired ?? questionCount,
    participation: { mode: choice ? "CHOICE" : "ALL", choose: part.participation?.choose ?? null },
    maxPoints: nullable(part.maxPoints),
    mode: choice ? "CHOICE" : "FIXED",
    sections: (part.sections ?? []).map(mapSection),
    options: (part.options ?? []).map(mapOption),
    ...(part.codeSource
      ? {
          codeSource: { source: part.codeSource.source ?? "GLOBAL_LIST", branch: part.codeSource.branch ?? null },
          subjectPool: (part.subjectPool ?? []).map(mapSection),
        }
      : {}),
    ...(part.displaySegments?.length ? { displaySegments: mapDisplaySegments(part.displaySegments) } : {}),
  };
}

export function mapParts(parts: readonly ApiPart[] | undefined): ExamPart[] {
  return (parts ?? []).map(mapPart);
}

/** Mục chỉ tiêu dạng không ghi giá trị mặc định của B1 (`EXACT`, tập định dạng rỗng). */
function stripQuotaDefaults(quotas: unknown): unknown {
  const items = (quotas as { items?: Array<Record<string, unknown>> }).items;
  if (!Array.isArray(items)) return quotas;
  return {
    ...(quotas as object),
    items: items.map((item) =>
      Object.fromEntries(
        Object.entries(item).filter(([key, value]) => !(key === "operator" && value === "EXACT") && !(key === "answerFormats" && Array.isArray(value) && value.length === 0)),
      ),
    ),
  };
}

export function toApiParts(parts: readonly ExamPart[]): ApiPart[] {
  const strip = (value: unknown): unknown => {
    if (Array.isArray(value)) return value.map(strip);
    if (value && typeof value === "object") {
      return Object.fromEntries(
        Object.entries(value as Record<string, unknown>)
          // `positionRange` do máy chủ tính (2B 3.3), không gửi lại; `deletedGroupName` chỉ của bản nháp (quy tắc MAPID).
          .filter(([key, item]) => item !== null && item !== undefined && key !== "positionRange" && key !== "deletedGroupName")
          .map(([key, item]) => [key, key === "answerQuotas" ? stripQuotaDefaults(strip(item)) : strip(item)]),
      );
    }
    return value;
  };
  return parts.map((part) => {
    const rest: Partial<ExamPart> = { ...part };
    delete rest.mode;
    return strip(rest) as ApiPart;
  });
}


function sumDurations(parts: readonly ExamPart[]): number {
  return parts.reduce((total, part) => total + (part.durationMinutes ?? 0), 0);
}

const DEFAULT_OPTION_NAMES: Readonly<Record<string, readonly string[]>> = {
  "SUBJECT:ANH": ["tieng anh", "english"],
  "SUBJECT:ENGLISH": ["tieng anh", "english"],
  "SUBJECT:TA": ["tieng anh", "english"],
  "SUBJECT_CHOICE:SCIENCE": ["khoa hoc", "science"],
  "SUBJECT_CHOICE:KH": ["khoa hoc", "science"],
  "BRANCH:CS": ["khoa hoc may tinh", "computer science"],
  "BRANCH:ICT": ["tin hoc ung dung", "applied informatics"],
};

function nonBlank(value: string | null | undefined): string | null {
  const trimmed = value?.trim();
  return trimmed ? trimmed : null;
}

function foldChoiceName(value: string): string {
  return value
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .replace(/\u0111/gi, "d")
    .toLowerCase();
}

function isDefaultChoiceOptionName(kind: ExamPartOption["kind"], upperCode: string, rawName: string): boolean {
  const defaults = DEFAULT_OPTION_NAMES[`${kind}:${upperCode}`];
  if (!defaults) return false;
  return defaults.includes(foldChoiceName(rawName));
}

function choiceOptionFromPartOption(option: ExamPartOption): ExamChoiceOption | null {
  const code = nonBlank(option.code);
  const upper = code?.toUpperCase() ?? "";
  const raw = nonBlank(option.name);
  const nameVi = raw && upper && isDefaultChoiceOptionName(option.kind, upper, raw) ? null : raw;
  if (option.kind === "SUBJECT") {
    return { kind: "SUBJECT", code, nameVi, nameEn: null, chooseSubjects: null, combinationCount: null };
  }
  if (option.kind === "SUBJECT_CHOICE") {
    return {
      kind: "SUBJECT_CHOICE",
      code,
      nameVi,
      nameEn: null,
      chooseSubjects: option.chooseSubjects ?? null,
      combinationCount: null,
    };
  }
  if (option.kind === "BRANCH") {
    return { kind: "BRANCH", code, nameVi, nameEn: null, chooseSubjects: null, combinationCount: null };
  }
  return null;
}

export function countCombinationsByPart(combinations: readonly StructureCombination[]): ReadonlyMap<string, number> {
  const codesByPart = new Map<string, Set<string>>();
  for (const item of combinations) {
    const partId = nonBlank(item.partId);
    const code = nonBlank(item.code);
    if (!partId || !code) continue;
    let codes = codesByPart.get(partId);
    if (!codes) {
      codes = new Set();
      codesByPart.set(partId, codes);
    }
    codes.add(code);
  }
  const counts = new Map<string, number>();
  for (const [partId, codes] of codesByPart) {
    counts.set(partId, codes.size);
  }
  return counts;
}

export function deriveChoicePartsFromParts(
  parts: readonly ExamPart[],
  combinationCount: number,
  partCombinationCounts?: ReadonlyMap<string, number>,
): ExamChoicePart[] {
  const ordered = parts
    .map((part, index) => ({ part, order: part.order > 0 ? part.order : index + 1, index }))
    .sort((a, b) => a.order - b.order || a.index - b.index);
  const result: ExamChoicePart[] = [];
  for (const { part, order } of ordered) {
    const options: ExamChoiceOption[] = [];
    if (part.codeSource) {
      const partId = nonBlank(part.id);
      const count =
        partCombinationCounts !== undefined
          ? (partId ? (partCombinationCounts.get(partId) ?? 0) : 0)
          : combinationCount;
      if (count > 0) {
        const branch = nonBlank(part.codeSource.branch);
        options.push({ kind: "COMBINATION", code: branch, nameVi: null, nameEn: null, chooseSubjects: null, combinationCount: count });
      }
    }
    if (part.mode === "CHOICE") {
      let comboOptionCount = 0;
      for (const opt of part.options) {
        if (opt.kind === "COMBINATION") {
          comboOptionCount += 1;
          continue;
        }
        const mapped = choiceOptionFromPartOption(opt);
        if (mapped) options.push(mapped);
      }
      if (comboOptionCount > 0) {
        options.push({ kind: "COMBINATION", code: null, nameVi: null, nameEn: null, chooseSubjects: null, combinationCount: comboOptionCount });
      }
    }
    if (options.length > 0) {
      result.push({ partId: nonBlank(part.id), partOrder: order, options });
    }
  }
  return result;
}

export interface ExamChoiceFormatters {
  locale: string;
  subjectName: (code: string) => string;
  partName: (code: string) => string;
  knownOptionName?: (code: string) => string | null;
  elective: (options: string) => string;
  partElective: (order: number, options: string) => string;
  combinations: (count: number) => string;
  namedCombinations: (name: string, combinations: string) => string;
  branches: (count: number) => string;
  subjectChoiceFallback: (count: number) => string;
}

function lookupSubjectName(code: string, subjectName: (code: string) => string): string | null {
  const exact = subjectName(code);
  if (exact && exact !== code) return exact;
  const upper = code.toUpperCase();
  if (upper !== code) {
    const normalized = subjectName(upper);
    if (normalized && normalized !== upper) return normalized;
  }
  return null;
}

function resolveOptionLabel(
  option: ExamChoiceOption,
  locale: string,
  knownOptionName?: (code: string) => string | null,
): string {
  const picked = pickName({ nameVi: option.nameVi, nameEn: option.nameEn }, locale);
  if (picked) return picked;
  if (option.code && knownOptionName) {
    const known = knownOptionName(option.code.toUpperCase());
    if (known) return known;
  }
  return "";
}

export function formatExamChoiceLines(
  exam: Pick<ExamSummary, "scope" | "partCodes" | "subjectCode" | "choiceParts">,
  fmt: ExamChoiceFormatters,
): string[] {
  if (exam.scope === "PART") {
    return exam.partCodes.length > 0 ? [exam.partCodes.map(fmt.partName).join(", ")] : [];
  }
  const listFormatter = new Intl.ListFormat(fmt.locale, { style: "long", type: "disjunction" });
  const formattedParts: Array<{ order: number; text: string }> = [];
  for (const part of exam.choiceParts) {
    const labels: string[] = [];
    let unnamedBranches = 0;
    for (const option of part.options) {
      if (option.kind === "COMBINATION") {
        if ((option.combinationCount ?? 0) <= 0) continue;
        const combo = fmt.combinations(option.combinationCount!);
        const name = resolveOptionLabel(option, fmt.locale, fmt.knownOptionName);
        labels.push(name ? fmt.namedCombinations(name, combo) : combo);
      } else if (option.kind === "SUBJECT") {
        const hasBilingual = Boolean(option.nameVi && option.nameEn);
        if (hasBilingual) {
          const name = resolveOptionLabel(option, fmt.locale, fmt.knownOptionName);
          if (name) labels.push(name);
        } else {
          const fromRef = option.code ? lookupSubjectName(option.code, fmt.subjectName) : null;
          if (fromRef) {
            labels.push(fromRef);
          } else {
            const name = resolveOptionLabel(option, fmt.locale, fmt.knownOptionName);
            if (name) labels.push(name);
          }
        }
      } else if (option.kind === "SUBJECT_CHOICE") {
        const name = resolveOptionLabel(option, fmt.locale, fmt.knownOptionName);
        if (name) {
          labels.push(name);
        } else if ((option.chooseSubjects ?? 0) > 0) {
          labels.push(fmt.subjectChoiceFallback(option.chooseSubjects!));
        }
      } else if (option.kind === "BRANCH") {
        const name = resolveOptionLabel(option, fmt.locale, fmt.knownOptionName);
        if (name) {
          labels.push(name);
        } else {
          unnamedBranches += 1;
        }
      }
    }
    if (unnamedBranches > 0) {
      labels.push(fmt.branches(unnamedBranches));
    }
    if (labels.length > 0) {
      formattedParts.push({ order: part.partOrder, text: listFormatter.format(labels) });
    }
  }
  const choiceLines =
    formattedParts.length === 0
      ? []
      : formattedParts.length === 1
        ? [fmt.elective(formattedParts[0]!.text)]
        : formattedParts.map((part) => fmt.partElective(part.order, part.text));

  if (exam.scope === "SUBJECT") {
    const subjectLine = exam.subjectCode ? fmt.subjectName(exam.subjectCode) : "";
    return [...(subjectLine ? [subjectLine] : []), ...choiceLines];
  }
  return choiceLines;
}

function mapChoiceParts(parts: readonly Schemas["ExamChoicePart"][] | undefined): ExamChoicePart[] {
  return (parts ?? []).map((part) => ({
    partId: nullable(part.partId),
    partOrder: part.partOrder,
    options: (part.options ?? []).map((option) => ({
      kind: option.kind,
      code: nullable(option.code),
      nameVi: nullable(option.nameVi),
      nameEn: nullable(option.nameEn),
      chooseSubjects: nullable(option.chooseSubjects),
      combinationCount: nullable(option.combinationCount),
    })),
  }));
}

const person = (value: Schemas["PersonRef"] | undefined) => value ?? { id: "", name: "" };

function mapExamCore(
  row: Omit<Schemas["ExamSummaryResponse"], "deletable" | "deleteBlockReason" | "totalDurationMinutes" | "choiceParts">,
): Omit<ExamSummary, "deletable" | "deleteBlockReason" | "choiceParts"> {
  return {
    id: row.id,
    code: row.code,
    name: row.name,
    kind: row.kind,
    scope: row.scope as ExamScope,
    status: row.status as ExamStatus,
    revision: row.revision,
    servingVersion: nullable(row.servingVersion),
    hasUnpublishedChanges: row.hasUnpublishedChanges,
    totalQuestions: row.questionCount,
    durationMinutes: row.durationMinutes ?? 0,
    combinationCount: row.combinationCount,
    partCode: nullable(row.partCode),
    partCodes: row.partCodes ?? (row.partCode ? [row.partCode] : []),
    subjectCode: nullable(row.subjectCode),
    timing: row.timing as ExamTiming,
    maxScore: nullable(row.maxScore),
    referenceMax: nullable(row.referenceMax),
    practiceScoring: row.practiceScoring as PracticeScoring,
    hasEssay: row.hasEssay,
    check: { status: row.check.status as ExamCheckStatus, issueCount: row.check.issueCount, checkedAt: nullable(row.check.checkedAt) },
    attemptCount: row.attemptCount,
    updatedAt: row.updatedAt,
    updatedBy: person(row.updatedBy),
  };
}

export function mapExamSummary(row: Schemas["ExamSummaryResponse"]): ExamSummary {
  const durationMinutes =
    row.timing === "SHARED"
      ? (row.durationMinutes ?? 0)
      : row.totalDurationMinutes !== undefined
        ? (row.totalDurationMinutes ?? 0)
        : (row.durationMinutes ?? 0);
  return {
    ...mapExamCore(row),
    durationMinutes,
    choiceParts: mapChoiceParts(row.choiceParts),
    deletable: row.deletable,
    deleteBlockReason: row.deletable ? null : ((row.deleteBlockReason ?? null) as ExamDeleteBlockReason | null),
  };
}

function mapVersion(version: Schemas["ExamVersionResponse"]): ExamVersion {
  return {
    version: nullable(version.version),
    state: version.state as ExamVersion["state"],
    publishedAt: nullable(version.publishedAt),
    publishedBy: version.publishedBy ?? null,
    attemptCount: version.attemptCount,
    note: nullable(version.note),
  };
}

export function mapExamDetail(response: Schemas["ExamDetailResponse"]): ExamDetail {
  const parts = mapParts(response.parts);
  const sum = sumDurations(parts);
  return {
    ...mapExamCore(response),
    navigationMode: (response.navigationMode ?? undefined) as ExamNavigationMode | undefined,
    aiEssayDraft: response.aiEssayDraft ?? false,
    // `timing = SHARED` dùng thời lượng chung của bài; `PER_PART` luôn cộng thời lượng từng phần để khớp xem trước & kiểm tra.
    durationMinutes: response.timing === "SHARED" ? (response.durationMinutes ?? sum) : sum,
    choiceParts: deriveChoicePartsFromParts(parts, response.combinationCount),
    description: nullable(response.description),
    instructions: nullable(response.instructions),
    templateCode: nullable(response.templateCode),
    buildMode: response.buildMode ?? "STANDARD",
    structureYear: nullable(response.structureYear),
    matrixYear: nullable(response.matrixYear),
    yearsConfirmed: response.yearsConfirmed,
    parts,
    versions: response.versions.map(mapVersion),
  };
}

export function mapAvailableCounts(response: Schemas["AvailableQuestionsResponse"]): AvailableQuestionCounts {
  return {
    total: response.total ?? 0,
    cells: (response.cells ?? []).map((cell) => ({
      gradeCode: cell.gradeCode ?? "",
      difficultyCode: cell.difficultyCode ?? "",
      value: cell.value ?? 0,
    })),
    byAnswerType: (response.byAnswerType ?? []).flatMap((item) =>
      item.answerType ? [{ answerType: item.answerType, value: item.value ?? 0 }] : [],
    ),
    ...(response.byCompetency?.length ? { byCompetency: mapDimension(response.byCompetency) } : {}),
  };
}


function templateBlock(block: QuestionBlock): ExamTemplateBlock {
  return {
    name: block.name,
    questionType: block.questionType,
    questionCount: block.questionCount,
    requiredPointsPerQuestion: block.requiredPointsPerQuestion,
    setCount: block.setCount,
    setSize: block.setSize,
    ...(block.expectedScoring ? { expectedScoring: block.expectedScoring } : {}),
    childAnswerType: block.childAnswerType,
    templateGroupCode: block.templateGroupCode,
    answerTypeLocked: block.answerTypeLocked,
    knowledgeScope: block.knowledgeScope,
    matrix: block.matrix,
    ...(block.childConditions?.length ? { childConditions: structuredClone(block.childConditions) } : {}),
    ...(block.itemShape ? { itemShape: { ...block.itemShape } } : {}),
    ...(block.questionPercent !== undefined ? { questionPercent: block.questionPercent } : {}),
    ...(block.setCountRange ? { setCountRange: { ...block.setCountRange } } : {}),
    ...(block.setSizeRange ? { setSizeRange: { ...block.setSizeRange } } : {}),
    ...(block.positionRow ? { positionRow: true } : {}),
    ...(block.topicLabel ? { topicLabel: block.topicLabel } : {}),
  };
}

function templateSection(section: ExamSection): ExamTemplateSection {
  return {
    sectionId: section.id || null,
    subjectCode: section.subjectCode,
    questionCount: section.questionCount,
    blocks: section.blocks.map(templateBlock),
    knowledgeScope: section.knowledgeScope,
    answerQuotas: section.answerQuotas,
    matrix: section.matrix,
    choiceGroup: section.choiceGroup,
    ...(section.audioRequirement ? { audioRequirement: section.audioRequirement } : {}),
    ...(section.layoutMode ? { layoutMode: section.layoutMode } : {}),
    ...(section.topicMatrix?.length ? { topicMatrix: structuredClone(section.topicMatrix) } : {}),
  };
}

type TemplateOption = NonNullable<ExamTemplatePart["options"]>[number];

function templateOption(option: ExamPartOption): TemplateOption {
  const base = {
    kind: option.kind,
    code: option.code,
    name: option.name ?? null,
    ...(option.expertConfirmed !== undefined ? { expertConfirmed: option.expertConfirmed } : {}),
  };
  if (option.kind === "SUBJECT_CHOICE") {
    return {
      ...base,
      subjectChoice: {
        sections: option.sections.map(templateSection),
        chooseSubjects: option.chooseSubjects ?? 0,
        countsByPick: option.countsByPick ?? [],
      },
    };
  }
  // Khối gợi ý của lựa chọn (tổ hợp một môn, nhánh) nằm ở môn đầu tiên hoặc ở `blocks` của lựa chọn.
  const blocks = [...option.sections.slice(0, 1).flatMap((section) => section.blocks), ...(option.blocks ?? [])];
  return {
    ...base,
    subjectCounts: option.sections.length ? option.sections.map((section) => section.questionCount ?? 0) : (option.countsByPick ?? []),
    ...(blocks.length ? { blocks: blocks.map(templateBlock) } : {}),
  };
}

function mapTypeCounts(counts: readonly Schemas["ExamTemplateQuestionTypeCount"][] | undefined): TypeCount[] {
  return (counts ?? []).map((item) => ({ questionType: item.questionType as TypeCount["questionType"], questionCount: item.questionCount }));
}

function templatePart(part: ExamPart, index: number, summary: Schemas["ExamTemplatePartSummary"] | undefined): ExamTemplatePart {
  const sections = part.sections.map(templateSection);
  return {
    partId: part.id || null,
    order: part.order ?? index + 1,
    name: part.name,
    questionCount: part.questionCount,
    durationMinutes: part.durationMinutes,
    mode: part.mode,
    subjectCode: null,
    points: part.maxPoints ?? null,
    maxPoints: part.maxPoints ?? null,
    ...(sections.length ? { sections } : {}),
    ...(part.mode === "CHOICE" ? { options: part.options.map(templateOption) } : {}),
    ...(part.displaySegments?.length ? { displaySegments: structuredClone(part.displaySegments) } : {}),
    ...(summary?.questionTypes?.length ? { questionTypes: mapTypeCounts(summary.questionTypes) } : {}),
  };
}

/** Mẫu cấu trúc; máy chủ không trả tên nên `name` để trống, giao diện dựng tên theo ngôn ngữ (`useExamTemplates`). */
export function mapExamTemplate(response: Schemas["ExamTemplateResponse"]): ExamTemplate {
  const document = response.structure ?? { parts: [] };
  const summaries = response.parts ?? [];
  const hasIds = summaries.some((summary) => Boolean(summary.partId));
  return {
    code: response.code,
    kind: response.kindCode,
    scope: response.scope as ExamScope,
    name: response.label ?? "",
    partCode: nullable(response.partCode),
    subjectCode: nullable(response.subjectCode),
    structureYear: nullable(response.structureYear),
    matrixYear: nullable(response.matrixYear),
    timing: response.timing as ExamTiming,
    durationMinutes: nullable(response.durationMinutes),
    maxScore: nullable(response.maxScore),
    buildMode: nullable(response.buildMode) as ExamTemplate["buildMode"],
    isDefault: nullable(response.isDefault),
    label: nullable(response.label),
    summary: nullable(response.summary),
    expertNote: nullable(response.expertNote),
    active: nullable(response.active),
    parts: mapParts(document.parts).map((part, index) => {
      // Khi bản tóm tắt có `partId`, khớp đúng theo id phần (không ghép nhầm theo vị trí nếu thiếu hoặc lệch thứ tự).
      const summary = hasIds ? (part.id ? summaries.find((item) => item.partId === part.id) : undefined) : summaries[index];
      return templatePart(part, index, summary);
    }),
  };
}
