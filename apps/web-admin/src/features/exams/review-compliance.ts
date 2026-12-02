import type { ContentReference } from "@/features/content/types";
import type { ExamSection, ExamStructure, MapidRule, QuestionBlock } from "./types";
import type { PreviewCompliance, PreviewPaper, PreviewQuestion, TopicQuotaIndex } from "./review-types";

/** Sai lệch số thập phân nhỏ hơn mức này coi là bằng nhau (điểm và số câu máy chủ tính bằng BigDecimal). */
const EPSILON = 1e-9;

export type ComplianceLevel = "OK" | "REFERENCE_DEVIATION" | "REQUIRED_DEVIATION";

export type CriterionRef =
  | { kind: "GRADE" | "DIFFICULTY" | "COMPETENCY" | "TOPIC"; code: string }
  | { kind: "ANSWER_TYPE"; /** Khóa của mục (plan B1), không phải khóa dịch. */ code: string; answerType: string; formats: string[] }
  | { kind: "TOPIC_MATRIX"; rowId: string; difficultyCode: string }
  | { kind: "CELL"; gradeCode: string; difficultyCode: string }
  | { kind: "EXAM"; quotaId: string; codes: string[] }
  | { kind: "MAPID"; ruleId: string; count: boolean }
  | { kind: "UNKNOWN"; raw: string };

/** Khóa của mục chỉ tiêu dạng: tên dạng, kèm tập định dạng trong ngoặc (`SHORT_ANSWER{DECIMAL,INTEGER}`, plan B1). */
export function parseAnswerQuotaKey(key: string): { answerType: string; formats: string[] } {
  const open = key.indexOf("{");
  if (open < 0 || !key.endsWith("}")) return { answerType: key, formats: [] };
  return { answerType: key.slice(0, open), formats: key.slice(open + 1, -1).split(",").filter(Boolean) };
}

/** Tiêu chí của một dòng (`ANSWER_TYPE:SINGLE_CHOICE`, `CELL:G12:VD`, `EXAM:<id>:G10,G11`, `TOPIC_MATRIX:<dòng>/<mức>`, ...). */
export function parseCriterion(raw: string): CriterionRef {
  const [kind = "", first = "", second = ""] = raw.split(":");
  switch (kind) {
    case "ANSWER_TYPE": {
      const code = [first, second].filter(Boolean).join(":");
      return { kind, code, ...parseAnswerQuotaKey(code) };
    }
    case "GRADE":
    case "DIFFICULTY":
    case "COMPETENCY":
    case "TOPIC":
      return { kind, code: [first, second].filter(Boolean).join(":") };
    case "TOPIC_MATRIX": {
      // `TOPIC_MATRIX:<id dòng>/<mức>`: id dòng do người soạn đặt có thể chứa `:`, nên tách theo `/` cuối của cả phần sau tiền tố.
      const rest = raw.slice("TOPIC_MATRIX:".length);
      const slash = rest.lastIndexOf("/");
      if (slash <= 0 || slash === rest.length - 1) return { kind: "UNKNOWN", raw };
      return { kind, rowId: rest.slice(0, slash), difficultyCode: rest.slice(slash + 1) };
    }
    case "CELL":
      return { kind, gradeCode: first, difficultyCode: second };
    case "EXAM":
      return { kind, quotaId: first, codes: second ? second.split(",") : [] };
    case "MAPID": {
      // `MAPID:<ruleId>` hoặc `MAPID:<ruleId>:COUNT` (số câu trong nhóm của "Chỉ xuất hiện ở nhóm này"): mã quy tắc là phần giữa.
      const rest = raw.slice("MAPID:".length);
      const count = rest.endsWith(":COUNT");
      return { kind, ruleId: count ? rest.slice(0, -":COUNT".length) : rest, count };
    }
    default:
      return { kind: "UNKNOWN", raw };
  }
}

export type ScopeRef = { kind: "SECTION" | "BLOCK"; id: string } | { kind: "EXAM" };

/** Phạm vi của một dòng: `SECTION:<id môn>`, `BLOCK:<id khối>` hoặc `EXAM`. */
export function parseScope(raw: string): ScopeRef {
  const separator = raw.indexOf(":");
  const kind = separator < 0 ? raw : raw.slice(0, separator);
  if (kind === "SECTION" || kind === "BLOCK") return { kind, id: raw.slice(separator + 1) };
  return { kind: "EXAM" };
}

/** Môn theo id môn và theo id nhóm của cấu trúc, để tra quy tắc MAPID của dòng `MAPID:<ruleId>` theo phạm vi của nó. */
export interface MapidRuleIndex {
  bySection: Map<string, ExamSection>;
  byBlock: Map<string, ExamSection>;
}

/** Chỉ mục quy tắc của các môn đang ở chế độ có quy tắc (`mapidRules`); `undefined` khi chưa có cấu trúc. */
export function buildMapidRuleIndex(structure: Pick<ExamStructure, "parts"> | undefined): MapidRuleIndex | undefined {
  if (!structure) return undefined;
  const index: MapidRuleIndex = { bySection: new Map(), byBlock: new Map() };
  const add = (section: ExamSection) => {
    if (!section.mapidRules?.length) return;
    index.bySection.set(section.id, section);
    section.blocks.forEach((block) => index.byBlock.set(block.id, section));
  };
  for (const part of structure.parts) {
    part.sections.forEach(add);
    part.subjectPool?.forEach(add);
    part.options.forEach((option) => option.sections.forEach(add));
  }
  return index;
}

/** Môn và quy tắc của một dòng MAPID; `null` khi dòng không phải MAPID, hoặc môn hay quy tắc không còn trong cấu trúc. */
export function resolveMapidRow(row: PreviewCompliance, rules: MapidRuleIndex): { section: ExamSection; rule: MapidRule; count: boolean } | null {
  const ref = parseCriterion(row.criterion);
  if (ref.kind !== "MAPID") return null;
  const scope = parseScope(row.scope);
  const section = scope.kind === "SECTION" ? rules.bySection.get(scope.id) : scope.kind === "BLOCK" ? rules.byBlock.get(scope.id) : undefined;
  const rule = section?.mapidRules?.find((item) => item.id === ref.ruleId);
  return section && rule ? { section, rule, count: ref.count } : null;
}

export const UNCLASSIFIED_CODE = "UNCLASSIFIED";

/** Dòng "Chưa phân loại": không có yêu cầu để so, chỉ báo số lệnh còn thiếu nhãn. */
export function isUnclassifiedRow(row: PreviewCompliance): boolean {
  const ref = parseCriterion(row.criterion);
  return (ref.kind === "GRADE" || ref.kind === "DIFFICULTY") && ref.code === UNCLASSIFIED_CODE;
}

export interface CommandDenominator {
  /** Phạm vi của các dòng (`SECTION:<id>`, `EXAM`): cùng chuỗi với `PreviewCompliance.scope`. */
  scope: string;
  /** Tổng số lệnh của mẫu: cộng yêu cầu của các dòng khối lớp, không có thì của các dòng độ khó (Địa lí, Tiếng Anh không có lớp). Phạm vi `EXAM` lấy tổng của chỉ tiêu cấp bài đầu tiên theo thứ tự máy chủ. */
  total: number;
}

export function commandDenominators(rows: readonly PreviewCompliance[]): CommandDenominator[] {
  const byScope = new Map<string, { grade: number; difficulty: number; hasGrade: boolean; examQuotas: Map<string, number> }>();
  for (const row of rows) {
    if (row.basis !== "PROMPT" || row.enforcement !== "REFERENCE" || isUnclassifiedRow(row)) continue;
    const ref = parseCriterion(row.criterion);
    if (ref.kind === "EXAM" && parseScope(row.scope).kind === "EXAM") {
      const entry = byScope.get(row.scope) ?? { grade: 0, difficulty: 0, hasGrade: false, examQuotas: new Map<string, number>() };
      entry.examQuotas.set(ref.quotaId, (entry.examQuotas.get(ref.quotaId) ?? 0) + (row.required ?? 0));
      byScope.set(row.scope, entry);
      continue;
    }
    if (ref.kind !== "GRADE" && ref.kind !== "DIFFICULTY") continue;
    const entry = byScope.get(row.scope) ?? { grade: 0, difficulty: 0, hasGrade: false, examQuotas: new Map<string, number>() };
    if (ref.kind === "GRADE") {
      entry.grade += row.required ?? 0;
      entry.hasGrade = true;
    } else {
      entry.difficulty += row.required ?? 0;
    }
    byScope.set(row.scope, entry);
  }
  return [...byScope].map(([scope, entry]) => {
    const firstQuota = entry.examQuotas.values().next();
    return { scope, total: firstQuota.done ? (entry.hasGrade ? entry.grade : entry.difficulty) : firstQuota.value };
  });
}

export function isAtLeastRow(row: PreviewCompliance, rules?: MapidRuleIndex): boolean {
  if (row.operator === "AT_LEAST") return true;
  const ref = parseCriterion(row.criterion);
  // Ô của bảng chuyên đề là mức tối thiểu như chỉ tiêu chủ đề (TSA R-5).
  if (ref.kind === "TOPIC" || ref.kind === "TOPIC_MATRIX") return true;
  if (ref.kind !== "MAPID") return false;
  const found = rules ? resolveMapidRow(row, rules) : null;
  if (!found) return (row.required ?? 0) > 0;
  if (found.rule.type === "PRESENT") return true;
  if (found.rule.type === "ONLY_IN_GROUP" && !ref.count) return false;
  return found.rule.comparator !== "EXACT";
}

export function complianceLevel(row: PreviewCompliance, rules?: MapidRuleIndex): ComplianceLevel {
  if (isUnclassifiedRow(row)) return "OK";
  const atLeast = isAtLeastRow(row, rules);
  const required = row.required ?? 0;
  const deviates = atLeast ? row.actual < required - EPSILON : Math.abs(row.actual - required) > EPSILON;
  if (!deviates) return "OK";
  return row.enforcement === "REQUIRED" ? "REQUIRED_DEVIATION" : "REFERENCE_DEVIATION";
}

export function complianceDifference(row: PreviewCompliance): number {
  const difference = row.actual - (row.required ?? 0);
  return Math.abs(difference) > EPSILON ? difference : 0;
}

export function buildTopicQuotaIndex(structure: ExamStructure | undefined): TopicQuotaIndex | undefined {
  if (!structure) return undefined;
  const index: TopicQuotaIndex = new Map();
  const addQuotas = (items: readonly (ExamSection | QuestionBlock)[] | undefined) => {
    for (const item of items ?? []) {
      for (const quota of item.topicQuotas ?? []) {
        index.set(quota.id, {
          name: quota.name,
          enforcement: quota.enforcement,
          nodeIds: quota.nodeIds,
          difficultyCodes: quota.difficultyCodes ?? [],
        });
      }
    }
  };
  const addSection = (section: ExamSection) => {
    addQuotas([section]);
    addQuotas(section.blocks);
  };
  for (const part of structure.parts) {
    part.sections.forEach(addSection);
    part.subjectPool?.forEach(addSection);
    for (const option of part.options) {
      option.sections.forEach(addSection);
      addQuotas(option.blocks);
    }
  }
  return index;
}

export function topicQuotaPending(row: PreviewCompliance, quotas: TopicQuotaIndex | undefined, unavailable = false): boolean {
  const ref = parseCriterion(row.criterion);
  if (ref.kind !== "TOPIC" || row.enforcement !== "REFERENCE") return false;
  // Cấu trúc đang tải hoặc không tải được: chưa biết dòng đã gắn MAPID chưa, nên không tính là lệch (hiện trung tính).
  if (unavailable) return true;
  const quota = quotas?.get(ref.code);
  return quota !== undefined && quota.enforcement === "REFERENCE" && quota.nodeIds.length === 0;
}

/** Số câu đã bỏ ghi trong `note` của máy chủ (`dropped 1`); 0 khi không bỏ câu nào. */
export function droppedCount(note: string | null): number {
  const match = /^dropped (\d+)$/.exec(note ?? "");
  return match ? Number(match[1]) : 0;
}

type NameCatalog = Pick<ContentReference, "grades" | "difficulties" | "competencies">;

export function examQuotaNames(codes: readonly string[], reference: Pick<NameCatalog, "grades" | "difficulties"> | undefined): string[] {
  const grades = new Map((reference?.grades ?? []).map((option) => [option.code, option.name]));
  const difficulties = new Map((reference?.difficulties ?? []).map((option) => [option.code, option.name]));
  return codes.map((code) => grades.get(code) ?? difficulties.get(code) ?? code);
}

/** Tên năng lực theo danh mục; mã không có trong danh mục thì giữ nguyên mã. */
export function competencyName(code: string, reference: Pick<NameCatalog, "competencies"> | undefined): string {
  return reference?.competencies?.find((item) => item.code === code)?.name ?? code;
}

export function topicAssignments(paper: PreviewPaper, original = false): Map<string, number[]> {
  const assigned = new Map<string, number[]>();
  const add = (question: PreviewQuestion) => {
    const number = original ? (question.originalNumber ?? question.number) : question.number;
    for (const id of question.assignedTopicQuotaIds) assigned.set(id, [...(assigned.get(id) ?? []), number]);
  };
  for (const part of paper.parts) {
    for (const block of part.blocks) {
      for (const item of block.items) {
        if (item.kind === "QUESTION") add(item.question);
        else item.children.forEach(add);
      }
    }
  }
  for (const numbers of assigned.values()) numbers.sort((a, b) => a - b);
  return assigned;
}
