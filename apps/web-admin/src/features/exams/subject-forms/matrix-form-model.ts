import type { QuestionType } from "@/features/content/types";
import { draftId } from "../components/exam-structure-draft";
import { convertValuesByUnit, countsToPercents, isFlexibleSet, type MatrixAxes, sum } from "../matrix";
import { configuredCount, configuredSets } from "../row-counts";
import type {
  AnswerQuotas,
  BlockMatrix,
  ExamPart,
  ExamSection,
  ExamTemplate,
  ExamTemplateBlock,
  ExamTemplateSection,
  MatrixDimensionValue,
  MatrixUnit,
  QuestionBlock,
  QuotaEnforcement,
} from "../types";

type MatrixRole = "SINGLE" | "SET" | "FILL";

/** Vai trò chuẩn của nhóm trong MT; `null` với các định dạng mở rộng (Đúng/Sai, Nhiều đáp án, Điền khuyết, Ghép đôi, Tự luận). */
function roleOf(block: Pick<QuestionBlock, "questionType">): MatrixRole | null {
  if (block.questionType === null || block.questionType === "SINGLE_CHOICE") return "SINGLE";
  if (block.questionType === "QUESTION_SET") return "SET";
  if (block.questionType === "SHORT_ANSWER") return "FILL";
  return null;
}

interface MatrixRoleBlocks {
  single: QuestionBlock | null;
  set: QuestionBlock | null;
  fill: QuestionBlock | null;
}

export function roleBlocks(section: Pick<ExamSection, "blocks">): MatrixRoleBlocks {
  const active = section.blocks.filter((block) => !block.omitted);
  const find = (role: MatrixRole) => active.find((block) => roleOf(block) === role) ?? null;
  return { single: find("SINGLE"), set: find("SET"), fill: find("FILL") };
}

/** Các số tổng hợp của Cấu trúc thành phần đọc từ bản nháp. */
export interface MatrixStructure {
  blocks: MatrixRoleBlocks;
  flexible: boolean;
  /** Số chùm (cỡ cố định của dòng chùm đầu tiên); `null` khi không có chùm hoặc chùm cỡ linh hoạt. */
  sets: number | null;
  /** Tổng câu con của mọi dòng chùm. */
  children: number;
  /** Cỡ chùm cố định của dòng chùm đầu tiên; `null` khi không có chùm hoặc cỡ linh hoạt. */
  setSize: number | null;
  /** Tổng câu của các dòng trắc nghiệm đơn. */
  single: number;
  /** Trắc nghiệm T: câu đơn cộng câu con của chùm. */
  choice: number;
  /** Tổng câu của các dòng điền đáp án. */
  fill: number;
  /** Tổng câu đã phân bổ của tất cả các dòng thành phần đang bật. */
  total: number;
}

export function structureOf(section: Pick<ExamSection, "blocks">): MatrixStructure {
  const active = section.blocks.filter((block) => !block.omitted);
  const blocks = roleBlocks(section);
  const flexible = blocks.set !== null && isFlexibleSet(blocks.set);
  const single = sum(active.filter((block) => roleOf(block) === "SINGLE").map((block) => configuredCount(block) ?? 0));
  const children = sum(active.filter((block) => roleOf(block) === "SET").map((block) => configuredCount(block) ?? 0));
  const fill = sum(active.filter((block) => roleOf(block) === "FILL").map((block) => configuredCount(block) ?? 0));
  const total = sum(active.map((block) => configuredCount(block) ?? 0));
  const sets = blocks.set && !flexible ? configuredSets(blocks.set) : null;
  return {
    blocks,
    flexible,
    sets: sets ? (sets.count ?? 0) : null,
    children,
    setSize: sets ? (sets.size ?? 0) : null,
    single,
    choice: single + children,
    fill,
    total,
  };
}

export interface StructureInput {
  choice?: number;
  sets?: number;
  children?: number;
  fill?: number;
}

interface StructureWrite {
  section: ExamSection;
  choiceBelowChildren: boolean;
}

function setBlock(block: QuestionBlock, patch: Partial<QuestionBlock>): QuestionBlock {
  const changed = (Object.keys(patch) as Array<keyof QuestionBlock>).some((key) => block[key] !== patch[key]);
  return changed ? { ...block, ...patch } : block;
}

const STANDARD_QUOTA_TYPES = new Set<QuestionType | null>([null, "SINGLE_CHOICE", "QUESTION_SET", "SHORT_ANSWER"]);

export function recomputeAnswerQuotas(quotas: AnswerQuotas | null, structure: MatrixStructure, sectionCount: number | null): AnswerQuotas | null {
  if (quotas === null) return null;
  const hsaShape = quotas.items.some((item) => item.answerType === "QUESTION_SET");
  const counts = quotas.items.map((item) => {
    if (item.answerType === "SINGLE_CHOICE") return structure.blocks.single || structure.blocks.set ? (hsaShape ? structure.single : structure.single + structure.children) : item.value;
    if (item.answerType === "QUESTION_SET") return structure.blocks.set ? structure.children : item.value;
    if (item.answerType === "SHORT_ANSWER") return structure.blocks.fill ? structure.fill : item.value;
    return item.value;
  });
  if (quotas.unit === "COUNT") return { unit: "COUNT", items: quotas.items.map((item, index) => ({ ...item, value: counts[index] ?? 0 })) };
  const percents = countsToPercents(counts, sectionCount ?? structure.total);
  return { unit: "PERCENT", items: quotas.items.map((item, index) => ({ ...item, value: percents[index] ?? 0 })) };
}

/** Đồng bộ `answerQuotas` sau mọi thay đổi dòng thành phần; giữ nguyên chỉ tiêu dạng "Ít nhất" / có tập định dạng (ví dụ câu điền định lượng Khoa học TSA); nếu có loại câu ngoài 3 loại chuẩn thì bỏ `answerQuotas` cấp mục để mỗi dòng tự quyết định loại câu. */
export function syncSectionAnswerQuotas(section: ExamSection, nextBlocks: readonly QuestionBlock[]): AnswerQuotas | null {
  if (section.answerQuotas === null) return null;
  if (section.answerQuotas.items.some((item) => item.operator === "AT_LEAST" || (item.answerFormats?.length ?? 0) > 0)) {
    return section.answerQuotas;
  }
  const active = nextBlocks.filter((block) => !block.omitted);
  if (active.some((block) => !STANDARD_QUOTA_TYPES.has(block.questionType))) return null;
  const hasSetRow = section.answerQuotas.items.some((item) => item.answerType === "QUESTION_SET");
  if (
    !hasSetRow &&
    active.some(
      (block) => block.questionType === "QUESTION_SET" && block.childAnswerType !== null && block.childAnswerType !== "SINGLE_CHOICE",
    )
  ) {
    return null;
  }
  return recomputeAnswerQuotas(section.answerQuotas, structureOf({ blocks: [...nextBlocks] }), section.questionCount);
}

export function commitBlocks(section: ExamSection, nextBlocks: QuestionBlock[]): ExamSection {
  if (nextBlocks.length === section.blocks.length && nextBlocks.every((item, idx) => item === section.blocks[idx])) {
    return section;
  }
  const activeIds = new Set(nextBlocks.map((item) => item.id));
  const removedNames = new Map(
    section.blocks.filter((item) => !activeIds.has(item.id)).map((item) => [item.id, item.name.trim()]),
  );
  const nextRules = section.mapidRules?.map((rule) =>
    rule.groupId && removedNames.has(rule.groupId) && rule.deletedGroupName === undefined
      ? { ...rule, deletedGroupName: removedNames.get(rule.groupId)! }
      : rule,
  );
  return {
    ...section,
    blocks: nextBlocks,
    answerQuotas: syncSectionAnswerQuotas(section, nextBlocks),
    ...(nextRules ? { mapidRules: nextRules } : {}),
  };
}

export function writeStructure(section: ExamSection, input: StructureInput): StructureWrite {
  const current = structureOf(section);
  const { single, set, fill } = current.blocks;
  const otherSingle = current.single - (single ? (configuredCount(single) ?? 0) : 0);
  const otherChildren = current.children - (set ? (configuredCount(set) ?? 0) : 0);
  const otherFill = current.fill - (fill ? (configuredCount(fill) ?? 0) : 0);

  const choice = input.choice ?? current.choice;
  const firstSetChildren = set
    ? current.flexible
      ? Math.max(0, (input.children ?? current.children) - otherChildren)
      : (input.sets ?? current.sets ?? 0) * (current.setSize ?? 0)
    : 0;
  const children = firstSetChildren + otherChildren;
  const choiceBelowChildren = single !== null && choice < children + otherSingle;
  const singleCount = choiceBelowChildren ? 0 : choice - children - otherSingle;
  const fillCount = Math.max(0, (input.fill ?? current.fill) - otherFill);

  const blocks = section.blocks.map((block) => {
    if (single && block.id === single.id) return setBlock(block, { questionCount: singleCount });
    if (fill && block.id === fill.id) return setBlock(block, { questionCount: fillCount });
    if (set && block.id === set.id) {
      return current.flexible
        ? setBlock(block, { questionCount: firstSetChildren })
        : setBlock(block, { setCount: input.sets ?? current.sets ?? 0, questionCount: firstSetChildren });
    }
    return block;
  });
  return { section: commitBlocks(section, blocks), choiceBelowChildren };
}

function inferUniformPoints(blocks: readonly QuestionBlock[]): number | null {
  const active = blocks.filter((item) => !item.omitted);
  if (active.length === 0) return null;
  const first = active[0]!.requiredPointsPerQuestion;
  if (first === null) return null;
  return active.every((item) => item.requiredPointsPerQuestion === first) ? first : null;
}

/** Thêm một dòng thành phần mới vào cuối bảng Bước 1. */
export function addMatrixBlock(
  section: ExamSection,
  questionType: QuestionType,
  name: string,
  options: { childAnswerType?: QuestionType | null } = {},
): ExamSection {
  const isSet = questionType === "QUESTION_SET";
  const setChildType = options.childAnswerType !== undefined ? options.childAnswerType : "SINGLE_CHOICE";
  const block: QuestionBlock = {
    id: draftId("block"),
    name,
    questionType,
    questionCount: isSet ? 3 : 0,
    requiredPointsPerQuestion: inferUniformPoints(section.blocks),
    setCount: isSet ? 1 : null,
    setSize: isSet ? 3 : null,
    knowledgeScope: null,
    tagCodes: [],
    matrix: null,
    childAnswerType: isSet ? setChildType : null,
    templateGroupCode: null,
    answerTypeLocked: false,
    shuffleUnits: true,
    shuffleEditable: false,
  };
  return commitBlocks(section, [...section.blocks, block]);
}

/** Xóa một dòng thành phần (giữ ít nhất 1 dòng). Quy tắc MAPID trỏ vào dòng bị xóa được gắn `deletedGroupName` để cảnh báo trước khi lưu. */
export function removeMatrixBlock(section: ExamSection, blockId: string): ExamSection {
  const activeCount = section.blocks.filter((item) => !item.omitted).length;
  if (activeCount <= 1) return section;
  return commitBlocks(
    section,
    section.blocks.filter((item) => item.id !== blockId),
  );
}

/** Đổi thứ tự xuất hiện của dòng trên đề (vô hiệu khi đang bật trộn lẫn toàn môn); bỏ qua dòng tạm bỏ qua (omitted) để lần bấm đầu đổi ngay thứ tự hiển thị. */
export function moveMatrixBlock(section: ExamSection, blockId: string, offset: -1 | 1): ExamSection {
  if (section.mixBlocks === true) return section;
  const activeIndices = section.blocks.flatMap((item, idx) => (item.omitted ? [] : [idx]));
  const activePos = activeIndices.findIndex((idx) => section.blocks[idx]!.id === blockId);
  const targetPos = activePos + offset;
  if (activePos < 0 || targetPos < 0 || targetPos >= activeIndices.length) return section;
  const index = activeIndices[activePos]!;
  const target = activeIndices[targetPos]!;
  const next = [...section.blocks];
  const [moved] = next.splice(index, 1);
  next.splice(target, 0, moved!);
  return commitBlocks(section, next);
}

export function updateMatrixBlockName(section: ExamSection, blockId: string, name: string): ExamSection {
  return commitBlocks(
    section,
    section.blocks.map((item) => (item.id === blockId ? setBlock(item, { name }) : item)),
  );
}

export function updateMatrixBlockCount(section: ExamSection, blockId: string, questionCount: number): ExamSection {
  return commitBlocks(
    section,
    section.blocks.map((item) => (item.id === blockId ? setBlock(item, { questionCount }) : item)),
  );
}

/** Đổi loại câu của một dòng, dọn các thuộc tính không tương thích giữa câu chùm và câu đơn lẻ. */
export function changeMatrixBlockType(
  section: ExamSection,
  blockId: string,
  nextType: QuestionType,
  options: { nextName?: string; childAnswerType?: QuestionType | null } = {},
): ExamSection {
  const setChildType = options.childAnswerType !== undefined ? options.childAnswerType : "SINGLE_CHOICE";
  const nextBlocks = section.blocks.map((item) => {
    if (item.id !== blockId) return item;
    const currentEffective = item.questionType ?? "SINGLE_CHOICE";
    if (currentEffective === nextType && options.nextName === undefined) return item;
    const base: QuestionBlock = {
      ...item,
      ...(options.nextName !== undefined ? { name: options.nextName } : {}),
      questionType: nextType,
      itemShape: null,
    };
    delete base.expectedScoring;
    delete base.answerFormats;
    if (nextType === "QUESTION_SET") {
      if (item.questionType === "QUESTION_SET") return base;
      return {
        ...base,
        setCount: 1,
        setSize: 3,
        questionCount: 3,
        childAnswerType: setChildType,
      };
    }
    delete base.childConditions;
    delete base.slots;
    return {
      ...base,
      setCount: null,
      setSize: null,
      childAnswerType: null,
    };
  });
  return commitBlocks(section, nextBlocks);
}

/** Đổi loại câu con (`childAnswerType`) của dòng `QUESTION_SET`, đồng bộ `answerQuotas` và dọn thuộc tính không tương thích. */
export function updateMatrixBlockChildType(
  section: ExamSection,
  blockId: string,
  childAnswerType: QuestionType | null,
): ExamSection {
  const nextBlocks = section.blocks.map((item) => {
    if (item.id !== blockId || item.questionType !== "QUESTION_SET") return item;
    if (item.childAnswerType === childAnswerType) return item;
    const next: QuestionBlock = {
      ...item,
      childAnswerType,
      itemShape: null,
    };
    delete next.expectedScoring;
    delete next.answerFormats;
    delete next.childConditions;
    return next;
  });
  return commitBlocks(section, nextBlocks);
}

/** Chuyển dòng `QUESTION_SET` giữa chế độ Cố định cỡ (`setCount × setSize`) và Linh hoạt cỡ (`setCount = null, setSize = null`). */
export function toggleMatrixSetMode(section: ExamSection, blockId: string, mode: "FIXED" | "FLEXIBLE"): ExamSection {
  const nextBlocks = section.blocks.map((item) => {
    if (item.id !== blockId || item.questionType !== "QUESTION_SET") return item;
    if (mode === "FLEXIBLE") {
      if (isFlexibleSet(item)) return item;
      return setBlock(item, { setCount: null, setSize: null });
    }
    if (!isFlexibleSet(item)) return item;
    const setSize = 3;
    const currentCount = configuredCount(item) ?? 3;
    const setCount = Math.max(1, Math.round(currentCount / setSize) || 1);
    return setBlock(item, { setCount, setSize, questionCount: setCount * setSize });
  });
  return commitBlocks(section, nextBlocks);
}

/** Cập nhật số chùm hoặc số câu/chùm của dòng `QUESTION_SET` cỡ cố định, tự tính `questionCount = setCount × setSize`. */
export function updateMatrixSetDimensions(
  section: ExamSection,
  blockId: string,
  patch: { setCount?: number; setSize?: number },
): ExamSection {
  const nextBlocks = section.blocks.map((item) => {
    if (item.id !== blockId || item.questionType !== "QUESTION_SET") return item;
    const { count, size } = configuredSets(item);
    const setCount = patch.setCount ?? count ?? 1;
    const setSize = patch.setSize ?? size ?? 3;
    const questionCount = Math.max(0, setCount) * Math.max(0, setSize);
    return setBlock(item, { setCount, setSize, questionCount });
  });
  return commitBlocks(section, nextBlocks);
}

/** Bật/tắt cờ trộn lẫn giữa các loại câu trên toàn môn; khi tắt xóa hẳn khóa `mixBlocks` để giữ nguyên trạng thái sạch ban đầu. */
export function toggleSectionMixBlocks(section: ExamSection, enabled: boolean): ExamSection {
  if (enabled) {
    return section.mixBlocks === true ? section : { ...section, mixBlocks: true };
  }
  if (section.mixBlocks === undefined) return section;
  const rest: ExamSection = { ...section };
  delete rest.mixBlocks;
  return rest;
}

export interface MatrixDefaultSnapshot {
  blocks: QuestionBlock[];
  answerQuotas: AnswerQuotas | null;
  mixBlocks?: boolean;
}

function templateSectionsOf(template: ExamTemplate): ExamTemplateSection[] {
  const result: ExamTemplateSection[] = [];
  for (const part of template.parts) {
    if (part.sections) result.push(...part.sections);
    const branchSubject = part.sections?.[0]?.subjectCode ?? template.subjectCode ?? null;
    for (const option of part.options ?? []) {
      if (option.subjectChoice?.sections) {
        result.push(...option.subjectChoice.sections);
      } else if (option.kind === "BRANCH" && option.blocks?.length && branchSubject) {
        result.push({
          subjectCode: branchSubject,
          questionCount: option.subjectCounts?.[0] ?? null,
          blocks: option.blocks,
        });
      }
    }
  }
  return result;
}

function fromTemplateBlock(tpl: ExamTemplateBlock, reusedId: string): QuestionBlock {
  return {
    id: reusedId,
    name: tpl.name,
    questionType: tpl.questionType,
    questionCount: tpl.questionCount ?? 0,
    requiredPointsPerQuestion: tpl.requiredPointsPerQuestion,
    setCount: tpl.setCount ?? null,
    setSize: tpl.setSize ?? null,
    knowledgeScope: null,
    tagCodes: [],
    matrix: null,
    childAnswerType: tpl.childAnswerType ?? null,
    templateGroupCode: tpl.templateGroupCode ?? null,
    answerTypeLocked: false,
    ...(tpl.expectedScoring ? { expectedScoring: tpl.expectedScoring } : {}),
    shuffleUnits: true,
    shuffleEditable: false,
    ...(tpl.childConditions?.length ? { childConditions: tpl.childConditions } : {}),
    ...(tpl.itemShape ? { itemShape: tpl.itemShape } : {}),
  };
}

function findBaselineSection(parts: readonly ExamPart[] | undefined, sectionId: string): ExamSection | null {
  for (const part of parts ?? []) {
    for (const item of part.sections) if (item.id === sectionId) return item;
    for (const option of part.options) {
      for (const item of option.sections) if (item.id === sectionId) return item;
    }
    for (const item of part.subjectPool ?? []) if (item.id === sectionId) return item;
  }
  return null;
}

/** Tìm cấu hình dòng mặc định của môn từ mẫu bài thi, danh sách mẫu chuẩn cùng kỳ, hoặc bản lưu gốc. */
export function resolveMatrixDefaultSnapshot(
  section: ExamSection,
  kindCode: string,
  template?: ExamTemplate | null,
  templates?: readonly ExamTemplate[],
  baselineParts?: readonly ExamPart[],
): MatrixDefaultSnapshot | null {
  const candidates: ExamTemplate[] = [];
  if (template) candidates.push(template);
  if (templates?.length) {
    const standard = templates.filter((item) => item.kind === kindCode && item.buildMode !== "REVIEW" && item.code !== template?.code);
    candidates.push(
      ...standard.filter((item) => item.scope === "SUBJECT"),
      ...standard.filter((item) => item.scope !== "SUBJECT"),
    );
  }
  const baseline = findBaselineSection(baselineParts, section.id);
  const groupCodes = new Set(
    [...section.blocks, ...(baseline?.blocks ?? [])]
      .map((item) => item.templateGroupCode)
      .filter((code): code is string => Boolean(code)),
  );
  for (const candidate of candidates) {
    const tplSections = templateSectionsOf(candidate).filter((item) => (item.blocks?.length ?? 0) > 0);
    const sameSubject = tplSections.filter((item) => item.subjectCode === section.subjectCode);
    const matched =
      tplSections.find((item) => item.sectionId && item.sectionId === section.id) ??
      (groupCodes.size > 0
        ? sameSubject.find((item) => item.blocks?.some((block) => block.templateGroupCode != null && groupCodes.has(block.templateGroupCode)))
        : undefined) ??
      (sameSubject.length === 1 ? sameSubject[0] : undefined);
    const omittedCodes = new Set(
      (matched?.omittedBlocks ?? [])
        .map((item) => item.templateGroupCode)
        .filter((code): code is string => Boolean(code)),
    );
    const activeTplBlocks = (matched?.blocks ?? []).filter(
      (tpl) => tpl.omitted !== true && !(tpl.templateGroupCode && omittedCodes.has(tpl.templateGroupCode)),
    );
    if (matched && activeTplBlocks.length > 0) {
      const usedIds = new Set<string>();
      const blocks = activeTplBlocks.map((tpl) => {
        const reusable = section.blocks.find(
          (existing) =>
            !existing.omitted &&
            !usedIds.has(existing.id) &&
            ((tpl.templateGroupCode && existing.templateGroupCode === tpl.templateGroupCode && (existing.questionType ?? "SINGLE_CHOICE") === (tpl.questionType ?? "SINGLE_CHOICE")) ||
              (existing.questionType ?? "SINGLE_CHOICE") === (tpl.questionType ?? "SINGLE_CHOICE")),
        );
        const id = reusable ? reusable.id : draftId("block");
        usedIds.add(id);
        return fromTemplateBlock(tpl, id);
      });
      // Giữ lại các dòng Tự luận tạm bỏ qua đang gắn với mục (SPT V1) để khôi phục mặc định không làm mất dòng tham chiếu.
      const omitted = section.blocks.filter((item) => item.omitted === true);
      return {
        blocks: [...blocks, ...omitted],
        answerQuotas: matched.answerQuotas ?? section.answerQuotas,
      };
    }
  }
  if (baseline && baseline.blocks.length > 0) {
    return {
      blocks: baseline.blocks.map((item) => {
        const clean: QuestionBlock = {
          ...item,
          tagCodes: [],
          knowledgeScope: null,
          matrix: null,
        };
        delete clean.slots;
        delete clean.topicQuotas;
        return clean;
      }),
      answerQuotas: baseline.answerQuotas,
      ...(baseline.mixBlocks === true ? { mixBlocks: true } : {}),
    };
  }
  return null;
}

/** Khôi phục danh sách dòng thành phần và cờ đảo câu về mặc định của môn. */
export function resetMatrixSectionBlocks(section: ExamSection, snapshot: MatrixDefaultSnapshot): ExamSection {
  const seeded: ExamSection = {
    ...toggleSectionMixBlocks(section, snapshot.mixBlocks === true),
    answerQuotas: snapshot.answerQuotas,
  };
  return commitBlocks(seeded, snapshot.blocks);
}

export type MatrixDimensionKey = "grade" | "difficulty";

const DIMENSION_FIELD = { grade: "byGrade", difficulty: "byDifficulty" } as const;
const ENFORCEMENT_FIELD = { grade: "gradeEnforcement", difficulty: "difficultyEnforcement" } as const;

export function initialEnforcement(defaultEnforcement: QuotaEnforcement): QuotaEnforcement | undefined {
  return defaultEnforcement === "REFERENCE" ? "REFERENCE" : undefined;
}

interface MatrixCellEdit {
  dimension: MatrixDimensionKey;
  code: string;
  unit: MatrixUnit;
  value: number | null;
}

interface MatrixEditContext {
  total: number;
  axes: MatrixAxes;
  enforcement?: QuotaEnforcement;
}

export function convertDeclaredDimensions(matrix: BlockMatrix, unit: MatrixUnit, total: number): BlockMatrix {
  const convert = (items: readonly MatrixDimensionValue[]): MatrixDimensionValue[] => {
    const next = convertValuesByUnit(items.map((item) => item.value), unit, total);
    return items.map((item, index) => ({ code: item.code, value: next[index] ?? 0 }));
  };
  return { ...matrix, unit, byGrade: convert(matrix.byGrade), byDifficulty: convert(matrix.byDifficulty) };
}

export function editMatrixCell(matrix: BlockMatrix | null, edit: MatrixCellEdit, context: MatrixEditContext): BlockMatrix | null {
  if (matrix === null && edit.value === null) return null;
  const base: BlockMatrix =
    matrix ??
    ({
      mode: "SEPARATE",
      unit: edit.unit,
      cells: [],
      byGrade: [],
      byDifficulty: [],
      ...(context.enforcement ? { gradeEnforcement: context.enforcement, difficultyEnforcement: context.enforcement } : {}),
    } satisfies BlockMatrix);
  const unified = base.mode === "SEPARATE" ? base : { ...base, mode: "SEPARATE" as const };
  const converted = unified.unit === edit.unit ? unified : convertDeclaredDimensions(unified, edit.unit, context.total);
  const codes = edit.dimension === "grade" ? context.axes.grades : context.axes.difficulties;
  const field = DIMENSION_FIELD[edit.dimension];
  const byCode = new Map(converted[field].map((item) => [item.code, item.value]));
  if (edit.value === null) byCode.delete(edit.code);
  else byCode.set(edit.code, edit.value);
  const values = codes.filter((code) => byCode.has(code)).map((code) => ({ code, value: byCode.get(code)! }));
  const extra = converted[field].filter((item) => !codes.includes(item.code));
  return { ...converted, [field]: [...values, ...extra] };
}

export function matrixCell(matrix: BlockMatrix | null, dimension: MatrixDimensionKey, code: string): number | null {
  return matrix?.[DIMENSION_FIELD[dimension]].find((item) => item.code === code)?.value ?? null;
}

export function dimensionDeclared(matrix: BlockMatrix | null, dimension: MatrixDimensionKey): boolean {
  return (matrix?.[DIMENSION_FIELD[dimension]].length ?? 0) > 0;
}

export function dimensionEnforcement(matrix: BlockMatrix | null, dimension: MatrixDimensionKey): QuotaEnforcement {
  return matrix?.[ENFORCEMENT_FIELD[dimension]] ?? "REQUIRED";
}

export function setDimensionEnforcement(matrix: BlockMatrix | null, dimension: MatrixDimensionKey, enforcement: QuotaEnforcement): BlockMatrix | null {
  if (matrix === null || dimensionEnforcement(matrix, dimension) === enforcement) return matrix;
  return { ...matrix, [ENFORCEMENT_FIELD[dimension]]: enforcement };
}

export function dimensionTotal(matrix: BlockMatrix | null, dimension: MatrixDimensionKey): number {
  return sum((matrix?.[DIMENSION_FIELD[dimension]] ?? []).map((item) => item.value));
}
