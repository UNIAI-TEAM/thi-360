import type { KnowledgeIndexEntry } from "@/features/content/knowledge-tree";
import type { QuestionType } from "@/features/content/types";
import { countFromPercent } from "./allocation";
import { setMapidUnitCount, subjectMapidUnits, subjectMaxMapidUnits } from "./mapid-units";
import { isSetBlock } from "./matrix";
import { configuredCount, configuredSets, resolveCounts } from "./row-counts";

export { subjectMapidUnits, subjectMaxMapidUnits };
import { subjectFormFor } from "./subject-forms/registry";
import { effectiveScope } from "./subject-matrix";
import type {
  CountKnowledgeScope,
  ExamPart,
  ExamSection,
  KnowledgeScope,
  MapidComparator,
  MapidMode,
  MapidQuestionKind,
  MapidRule,
  MapidRuleType,
  QuestionBlock,
  TopicQuota,
} from "./types";

/** Sáu môn MT của HSA: dữ liệu cũ tự chuyển khi mở. Kỳ và môn khác chỉ chuyển khi người dùng bấm (R-18). */
function convertsOnOpen(subjectCode: string): boolean {
  return subjectFormFor("HSA", subjectCode)?.form === "MATRIX";
}

const hasNodes = (scope: { nodeIds: readonly string[] } | null | undefined): boolean => (scope?.nodeIds.length ?? 0) > 0;

/** Mạch chỉ đối chiếu của mẫu, chưa gắn MAPID: không phải dữ liệu MAPID cũ, giữ nguyên khi đổi chế độ. */
export function isReferenceStrand(quota: TopicQuota): boolean {
  return quota.enforcement === "REFERENCE" && quota.nodeIds.length === 0;
}

const legacyQuotas = (quotas: readonly TopicQuota[] | undefined): TopicQuota[] => (quotas ?? []).filter((quota) => !isReferenceStrand(quota));

/** Môn còn phạm vi MAPID hoặc chỉ tiêu chủ đề kiểu cũ, ở môn hoặc ở nhóm. */
function hasLegacyMapid(section: ExamSection): boolean {
  return (
    hasNodes(section.knowledgeScope) ||
    legacyQuotas(section.topicQuotas).length > 0 ||
    section.blocks.some((block) => hasNodes(block.knowledgeScope) || legacyQuotas(block.topicQuotas).length > 0)
  );
}

type LegacyIssueCode =
  | "QUOTA_LEVELS"
  | "QUOTA_GROUPS"
  | "QUOTA_PROMPT"
  | "QUOTA_REFERENCE"
  | "QUOTA_NO_NODES"
  | "QUOTA_PERCENT"
  | "QUOTA_COUNT"
  | "QUOTA_CHOICE"
  | "SCOPE_BOTH"
  | "SCOPE_SET";

/** Lý do môn không chuyển được, tại nhóm `blockId` hoặc ở môn (`null`). */
interface LegacyIssue {
  code: LegacyIssueCode;
  blockId: string | null;
}

function quotaIssue(quota: TopicQuota, units: number | null): LegacyIssueCode | null {
  if (quota.basis !== undefined && quota.basis !== "QUESTION") return "QUOTA_PROMPT";
  if (quota.enforcement !== "REQUIRED") return "QUOTA_REFERENCE";
  if (quota.nodeIds.length === 0) return "QUOTA_NO_NODES";
  if (quota.gradeCodes?.length || quota.difficultyCodes?.length) return "QUOTA_LEVELS";
  if (quota.groupIds?.length) return "QUOTA_GROUPS";
  return quota.percent != null && units === null ? "QUOTA_PERCENT" : null;
}

function quotaRule(quota: TopicQuota, id: string, groupId: string | null): MapidRule {
  return {
    id,
    type: "COUNT",
    groupId,
    nodeIds: [...quota.nodeIds],
    comparator: "AT_LEAST",
    count: quota.count,
    ...(quota.percent !== undefined && quota.percent !== null ? { percent: quota.percent } : {}),
  };
}

/** Phạm vi cũ sau khi bỏ MAPID: giữ lọc năng lực (máy chủ không đụng tới), còn lại bỏ; `null` khi không còn gì. */
function withoutNodes(scope: QuestionBlock["knowledgeScope"]): QuestionBlock["knowledgeScope"] {
  return scope?.competencyCodes?.length ? { nodeIds: [], competencyCodes: scope.competencyCodes } : null;
}

/** Chỉ tiêu cũ theo từng nơi đặt: môn (`blockId` là `null`) rồi từng nhóm. */
function quotasByLevel(section: ExamSection): Array<{ blockId: string | null; quotas: TopicQuota[]; units: number | null }> {
  return [
    { blockId: null, quotas: legacyQuotas(section.topicQuotas), units: subjectMapidUnits(section) },
    ...section.blocks.map((block) => ({ blockId: block.id, quotas: legacyQuotas(block.topicQuotas), units: ruleUnits(section, { groupId: block.id }) })),
  ];
}

function sourceIssue(section: ExamSection): LegacyIssue | null {
  if (hasNodes(section.knowledgeScope) && section.blocks.some((block) => hasNodes(block.knowledgeScope))) return { code: "SCOPE_BOTH", blockId: null };
  const set = section.blocks.find((block) => {
    const scope = isSetBlock(block) ? effectiveScope(block, section) : null;
    return scope && hasNodes(scope) && !(scope.nodeIds.length === 1 && scope.everyChildInScope === true);
  });
  return set ? { code: "SCOPE_SET", blockId: set.id } : null;
}

function conversionIssue(section: ExamSection): LegacyIssue | null {
  for (const { blockId, quotas, units } of quotasByLevel(section)) {
    const code = quotas.map((quota) => quotaIssue(quota, units)).find((item) => item !== null);
    if (code) return { code, blockId };
  }
  return sourceIssue(section);
}

/**
 * Lý do môn chưa chuyển được khi người dùng bấm chuyển; `null`: chuyển được. Ngoài các điều kiện của bản tự chuyển HSA còn chặn chỗ
 * kết quả sinh đề có thể khác: tỷ lệ lệch số câu đã lưu, số câu vượt môn, bớt câu ở môn tự chọn.
 */
export function legacyConversionIssue(section: ExamSection): LegacyIssue | null {
  const issue = conversionIssue(section);
  if (issue) return issue;
  for (const { blockId, quotas, units } of quotasByLevel(section)) {
    if (quotas.length === 0) continue;
    const total = subjectMaxMapidUnits(section);
    if (section.questionCount === null) return { code: "QUOTA_CHOICE", blockId };
    if (quotas.some((quota) => quota.percent != null && countFromPercent(quota.percent, units ?? 0) !== quota.count)) return { code: "QUOTA_PERCENT", blockId };
    if (total !== null && quotas.some((quota) => quota.count > total)) return { code: "QUOTA_COUNT", blockId };
  }
  return null;
}

export function convertLegacySection(section: ExamSection): ExamSection {
  if (section.mapidMode !== undefined || !hasLegacyMapid(section) || conversionIssue(section)) return section;

  const ids = new Set<string>();
  const unique = (base: string): string => {
    let id = base;
    for (let index = 2; ids.has(id); index += 1) id = `${base}-${index}`;
    ids.add(id);
    return id;
  };
  const rules: MapidRule[] = [];
  if (hasNodes(section.knowledgeScope)) {
    rules.push({ id: unique("legacy-source"), type: "SOURCE", groupId: null, nodeIds: [...section.knowledgeScope!.nodeIds] });
  }
  legacyQuotas(section.topicQuotas).forEach((quota, index) => rules.push(quotaRule(quota, unique(`legacy-${quota.id || `q${index + 1}`}`), null)));
  for (const block of section.blocks) {
    if (hasNodes(block.knowledgeScope)) {
      rules.push({ id: unique(`legacy-source-${block.id}`), type: "SOURCE", groupId: block.id, nodeIds: [...block.knowledgeScope!.nodeIds] });
    }
    legacyQuotas(block.topicQuotas).forEach((quota, index) => rules.push(quotaRule(quota, unique(`legacy-${quota.id || `${block.id}-q${index + 1}`}`), block.id)));
  }
  if (rules.length === 0) return section;

  const converted: ExamSection = {
    ...section,
    knowledgeScope: withoutNodes(section.knowledgeScope),
    blocks: section.blocks.map((block) => {
      const cleared: QuestionBlock = { ...block, knowledgeScope: withoutNodes(block.knowledgeScope) };
      delete cleared.topicQuotas;
      const strands = block.topicQuotas?.filter(isReferenceStrand) ?? [];
      return strands.length > 0 ? { ...cleared, topicQuotas: strands } : cleared;
    }),
    mapidMode: "MATRIX",
    mapidRules: rules,
  };
  delete converted.topicQuotas;
  const strands = section.topicQuotas?.filter(isReferenceStrand) ?? [];
  return strands.length > 0 ? { ...converted, topicQuotas: strands } : converted;
}

/** Chế độ đang hiện của môn dùng quy tắc MAPID; `null`: môn còn dữ liệu MAPID cũ. Nơi gọi tự xét môn có trong bảng đăng ký. */
export function mapidViewMode(section: ExamSection): MapidMode | null {
  if (section.mapidMode !== undefined) return section.mapidMode;
  return hasLegacyMapid(section) ? null : "ALL";
}

/**
 * Số đơn vị MAPID của một nhóm trong môn (UNI-1790): nhóm câu chùm có số chùm cố định tính theo số chùm (mỗi chùm = 1 câu),
 * chùm linh hoạt hoặc khoảng biến thiên đếm theo số câu con, nhóm câu đơn tính theo số cố định, tỷ lệ đã giải hoặc phần còn lại.
 */
function unitsInSection(section: Pick<ExamSection, "questionCount" | "blocks">, block: QuestionBlock): number | null {
  if (isSetBlock(block)) return setMapidUnitCount(block);
  if (block.omitted === true) return configuredCount(block);
  if (block.questionPercent === undefined && configuredCount(block) === null) {
    // 9 kỳ (R1-5): một nhóm lấy phần còn lại khác không bị trừ khỏi mẫu số của nhóm đang xét.
    const isolated: Pick<ExamSection, "questionCount" | "blocks"> = {
      questionCount: section.questionCount,
      blocks: section.blocks.filter(
        (other) => other.id === block.id || other.questionPercent !== undefined || isSetBlock(other) || configuredCount(other) !== null,
      ),
    };
    return resolveCounts(isolated).of(block.id);
  }
  return resolveCounts(section).of(block.id);
}

interface GroupSize {
  /** Chùm: số chùm và số câu con mỗi chùm; nhóm câu đơn: `null`. */
  sets: number | null;
  size: number | null;
  units: number | null;
  /** Nhóm lấy phần còn lại: `units` là phần môn còn lại sau các nhóm khác (`null` khi chưa tính được). */
  remainder: boolean;
  /** Số câu của cả môn (mẫu số của cột "câu của bài"); `null` khi chưa biết. */
  total: number | null;
  type: QuestionType | null;
}

/** Cỡ hiển thị của nhóm trong hộp thoại, ví dụ "1 chùm × 3 câu con" (mẫu số MAPID tính mỗi chùm = 1 câu). */
export function groupSize(section: ExamSection, block: QuestionBlock): GroupSize {
  const { count: setCount, size: setSize } = configuredSets(block);
  const set = isSetBlock(block) && setCount && setSize;
  const remainder = !isSetBlock(block) && block.questionPercent === undefined && configuredCount(block) === null;
  return {
    sets: set ? setCount : null,
    size: set ? setSize : null,
    units: unitsInSection(section, block),
    remainder,
    total: subjectMapidUnits(section),
    type: block.questionType,
  };
}

/** Dòng thuộc loại câu `kind` (cùng phép chia với `MapidQuestionKind.covers` ở máy chủ); dòng tạm bỏ qua không lấy câu nên không thuộc loại nào. */
export function kindBlocks(section: Pick<ExamSection, "blocks">, kind: MapidQuestionKind): QuestionBlock[] {
  return section.blocks.filter((block) => block.omitted !== true && isSetBlock(block) === (kind === "SET"));
}

/** Loại câu chọn được làm phạm vi quy tắc: chỉ khi môn có cả dòng câu đơn và dòng câu chùm (uniworkos UNI-1770). */
export function ruleQuestionKinds(section: Pick<ExamSection, "blocks">): MapidQuestionKind[] {
  const kinds: MapidQuestionKind[] = ["SINGLE", "SET"];
  return kinds.every((kind) => kindBlocks(section, kind).length > 0) ? kinds : [];
}

export function ruleUnits(section: ExamSection, rule: Pick<MapidRule, "groupId" | "questionKind">): number | null {
  if (!rule.groupId && rule.questionKind) {
    const units = kindBlocks(section, rule.questionKind).map((block) => unitsInSection(section, block));
    return units.length === 0 || units.some((value) => value === null) ? null : units.reduce<number>((total, value) => total + (value ?? 0), 0);
  }
  if (!rule.groupId) return subjectMapidUnits(section);
  const block = section.blocks.find((item) => item.id === rule.groupId);
  return block ? unitsInSection(section, block) : null;
}

/** Quy tắc của môn thu hẹp vào một loại câu: không phải quy tắc của cả môn, cũng không của riêng dòng nào. */
export const isKindRule = (rule: Pick<MapidRule, "groupId" | "questionKind">): boolean => !rule.groupId && !!rule.questionKind;

/** Số câu của quy tắc: nhập theo tỷ lệ thì quy ra số câu theo mẫu số hiện tại (làm tròn nửa lên); không thì số đã nhập. */
export function ruleCount(section: ExamSection, rule: MapidRule): number {
  if (rule.percent !== undefined && rule.percent !== null) {
    const units = ruleUnits(section, rule);
    return units === null ? (rule.count ?? 0) : countFromPercent(rule.percent, units);
  }
  return rule.count ?? 0;
}

export function recomputeMapidRules(section: ExamSection): ExamSection {
  const rules = section.mapidRules;
  if (!rules?.length) return section;
  let changed = false;
  const next = rules.map((rule) => {
    if (rule.percent === undefined || rule.percent === null) return rule;
    const count = ruleCount(section, rule);
    if (count === rule.count) return rule;
    changed = true;
    return { ...rule, count };
  });
  return changed ? { ...section, mapidRules: next } : section;
}

/** Sau một lần sửa bản nháp: tính lại số câu của quy tắc theo tỷ lệ ở các môn vừa đổi. */
export function recomputeChangedRules(before: readonly ExamPart[], after: ExamPart[]): ExamPart[] {
  return after.map((part) => {
    const old = before.find((item) => item.id === part.id);
    if (!old || old === part) return part;
    const sections = [...old.sections, ...(old.subjectPool ?? []), ...old.options.flatMap((option) => option.sections)];
    const recompute = (section: ExamSection) => (sections.includes(section) ? section : recomputeMapidRules(section));
    return {
      ...part,
      sections: part.sections.map(recompute),
      ...(part.subjectPool ? { subjectPool: part.subjectPool.map(recompute) } : {}),
      options: part.options.map((option) => ({ ...option, sections: option.sections.map(recompute) })),
    };
  });
}

/** Chuẩn hóa một môn HSA khi nạp hoặc sửa: chuyển dữ liệu cũ, rồi tính lại số câu của quy tắc theo tỷ lệ. */
export function normalizeMapidSection(section: ExamSection): ExamSection {
  return convertsOnOpen(section.subjectCode) ? recomputeMapidRules(convertLegacySection(section)) : section;
}

/** Quy tắc trỏ tới nhóm không còn trong môn: máy chủ từ chối `groupId` lạ nên phải sửa hoặc xóa trước khi lưu. */
export function deletedGroupRules(section: Pick<ExamSection, "mapidRules" | "blocks">): MapidRule[] {
  const ids = new Set(section.blocks.map((block) => block.id));
  return (section.mapidRules ?? []).filter((rule) => !!rule.groupId && !ids.has(rule.groupId));
}

type RuleSentenceKind =
  | "PRESENT"
  | "COUNT_EXACT"
  | "COUNT_AT_LEAST"
  | "ONLY_IN_GROUP"
  | "ONLY_IN_GROUP_EXACT"
  | "ONLY_IN_GROUP_AT_LEAST"
  | "SOURCE";

export interface RuleSentence {
  kind: RuleSentenceKind;
  scope: "SUBJECT" | "KIND" | "GROUP" | "DELETED";
  /** Loại câu của quy tắc khi `scope` là `KIND`. */
  questionKind: MapidQuestionKind | null;
  /** Nhóm của quy tắc; `null` khi quy tắc cả môn hoặc nhóm đã xóa. */
  group: QuestionBlock | null;
  /** Tên nhóm đã xóa còn ghi trên quy tắc (`MapidRule.deletedGroupName`) cho tới khi lưu; `null` khi không có. */
  deletedGroupName: string | null;
  /** Chỉ tiêu dạng "3/15" (số câu trên mẫu số), "3/15 (20%)" khi nhập theo tỷ lệ; "20%" khi chưa biết mẫu số; `null` khi quy tắc không có số. */
  amount: string | null;
}

function amountText(section: ExamSection, rule: MapidRule): string | null {
  const percent = rule.percent ?? null;
  if (percent === null && (rule.count === undefined || rule.count === null)) return null;
  const units = ruleUnits(section, rule);
  if (units === null) return percent === null ? String(rule.count) : `${percent}%`;
  const ratio = `${ruleCount(section, rule)}/${units}`;
  return percent === null ? ratio : `${ratio} (${percent}%)`;
}

function sentenceKind(rule: MapidRule): RuleSentenceKind {
  const suffix = rule.comparator === "EXACT" ? "EXACT" : "AT_LEAST";
  const numbered = rule.count !== undefined && rule.count !== null ? true : rule.percent !== undefined && rule.percent !== null;
  switch (rule.type) {
    case "PRESENT":
      return "PRESENT";
    case "SOURCE":
      return "SOURCE";
    case "COUNT":
      return `COUNT_${suffix}`;
    case "ONLY_IN_GROUP":
      return numbered ? `ONLY_IN_GROUP_${suffix}` : "ONLY_IN_GROUP";
  }
}

/** Định dạng tên các nút MAPID của quy tắc (dùng chung cho bảng quy tắc và hộp thoại kiểm tra chéo). */
export function formatRuleTopicNames(
  nodeIds: readonly string[],
  knowledgeIndex: ReadonlyMap<string, KnowledgeIndexEntry>,
  formatDisjunction: (items: readonly string[]) => string,
  wrapTopic?: (name: string) => string,
): string {
  return formatDisjunction(
    nodeIds.map((nodeId) => {
      const node = knowledgeIndex.get(nodeId)?.node;
      const label = node?.name || node?.code || nodeId;
      return wrapTopic ? wrapTopic(label) : label;
    }),
  );
}

/** Dữ liệu cho câu của một quy tắc; chữ do màn dịch (khóa `exams.mapidRules.sentence.<kind>`). */
export function describeRule(section: ExamSection, rule: MapidRule): RuleSentence {
  const group = rule.groupId ? (section.blocks.find((block) => block.id === rule.groupId) ?? null) : null;
  return {
    kind: sentenceKind(rule),
    scope: isKindRule(rule) ? "KIND" : !rule.groupId ? "SUBJECT" : group ? "GROUP" : "DELETED",
    questionKind: isKindRule(rule) ? rule.questionKind! : null,
    group,
    deletedGroupName: !group && rule.groupId ? (rule.deletedGroupName ?? null) : null,
    amount: amountText(section, rule),
  };
}

export interface GroupRule {
  rule: MapidRule;
  /**
   * OWN: quy tắc của chính nhóm; SUBJECT: giới hạn nguồn của cả môn, nhóm cũng phải theo; KIND: quy tắc của loại câu chứa nhóm;
   * ELSEWHERE: MAPID chỉ được ở nhóm khác nên nhóm này loại ra.
   */
  role: "OWN" | "SUBJECT" | "KIND" | "ELSEWHERE";
}

/** Quy tắc có hiệu lực với nguồn của một nhóm, cho cột "Phạm vi nguồn" của bảng nhóm lấy câu. */
export function groupEffectiveRules(section: ExamSection, blockId: string): GroupRule[] {
  const exists = new Set(section.blocks.map((block) => block.id));
  const result: GroupRule[] = [];
  for (const rule of section.mapidRules ?? []) {
    if (rule.groupId === blockId) result.push({ rule, role: "OWN" });
    else if (isKindRule(rule)) {
      if (kindBlocks(section, rule.questionKind!).some((block) => block.id === blockId)) result.push({ rule, role: "KIND" });
    } else if (!rule.groupId && rule.type === "SOURCE") result.push({ rule, role: "SUBJECT" });
    else if (rule.type === "ONLY_IN_GROUP" && rule.groupId && exists.has(rule.groupId)) result.push({ rule, role: "ELSEWHERE" });
  }
  return result;
}

export interface MapidRuleForm {
  id: string;
  type: MapidRuleType | null;
  /** `null`: cả môn. */
  groupId: string | null;
  /** Chỉ khi `groupId` là `null`: quy tắc của một loại câu; `null` là toàn môn. */
  questionKind: MapidQuestionKind | null;
  nodeIds: string[];
  comparator: MapidComparator;
  /** ONLY_IN_GROUP chỉ có số khi người dùng bật "Kèm số lượng". */
  withNumber: boolean;
  entry: "COUNT" | "PERCENT";
  count: number;
  percent: number;
}

/** Quy tắc cần ô số: COUNT luôn; ONLY_IN_GROUP khi kèm số lượng; PRESENT và SOURCE không bao giờ. */
export function ruleNeedsNumber(type: MapidRuleType | null, withNumber: boolean): boolean {
  return type === "COUNT" || (type === "ONLY_IN_GROUP" && withNumber);
}

export function emptyRuleForm(id: string, groupId: string | null = null): MapidRuleForm {
  return { id, type: "PRESENT", groupId, questionKind: null, nodeIds: [], comparator: "AT_LEAST", withNumber: false, entry: "COUNT", count: 1, percent: 10 };
}

export function formFromRule(rule: MapidRule): MapidRuleForm {
  const percent = rule.percent !== undefined && rule.percent !== null;
  return {
    id: rule.id,
    type: rule.type,
    groupId: rule.groupId ?? null,
    questionKind: rule.groupId ? null : (rule.questionKind ?? null),
    nodeIds: [...rule.nodeIds],
    comparator: rule.comparator ?? "AT_LEAST",
    withNumber: rule.count !== undefined && rule.count !== null ? true : percent,
    entry: percent ? "PERCENT" : "COUNT",
    count: rule.count ?? 1,
    percent: rule.percent ?? 10,
  };
}

/** Quy tắc lưu từ biểu mẫu: chỉ giữ trường mà loại quy tắc dùng; nhập theo tỷ lệ ghi cả `percent` và `count` đã quy đổi. */
export function ruleFromForm(form: MapidRuleForm, section: ExamSection): MapidRule {
  if (!form.type) {
    throw new Error("MapidRuleForm.type is required");
  }
  const base: MapidRule = {
    id: form.id,
    type: form.type,
    groupId: form.groupId,
    ...(form.groupId === null && form.questionKind ? { questionKind: form.questionKind } : {}),
    nodeIds: [...form.nodeIds],
  };
  if (!ruleNeedsNumber(form.type, form.withNumber)) return base;
  const withComparator: MapidRule = { ...base, comparator: form.comparator };
  if (form.entry === "COUNT") return { ...withComparator, count: form.count };
  return { ...withComparator, count: ruleCount(section, { ...withComparator, percent: form.percent }), percent: form.percent };
}

export type RuleIssue =
  | "TYPE_REQUIRED"
  | "NO_NODES"
  | "GROUP_MISSING"
  | "ONLY_IN_GROUP_NEEDS_GROUP"
  | "PERCENT_RANGE"
  | "PERCENT_DENOMINATOR_UNKNOWN"
  | "PERCENT_POOL"
  | "COUNT_ABOVE_GROUP"
  | "COUNT_ABOVE_TOTAL";

export function ruleFormIssues(form: MapidRuleForm, section: ExamSection): RuleIssue[] {
  const issues: RuleIssue[] = [];
  const groupGone = !!form.groupId && !section.blocks.some((block) => block.id === form.groupId);
  if (groupGone) issues.push("GROUP_MISSING");
  if (form.type === null) issues.push("TYPE_REQUIRED");
  if (form.nodeIds.length === 0) issues.push("NO_NODES");
  if (form.type === "ONLY_IN_GROUP" && !form.groupId) issues.push("ONLY_IN_GROUP_NEEDS_GROUP");
  const units = !groupGone ? ruleUnits(section, form) : null;
  if (ruleNeedsNumber(form.type, form.withNumber)) {
    let resolvedCount: number | null = null;
    if (form.entry === "PERCENT") {
      if (form.percent < 0 || form.percent > 100) issues.push("PERCENT_RANGE");
      else if (!groupGone && units === null) {
        // Bản nháp cũ của môn tự chọn chưa ghi số câu cụ thể (`questionCount === null`): chưa có mẫu số để quy đổi theo % nên chỉ nhập theo số câu.
        issues.push(section.questionCount === null && section.choiceGroup !== null ? "PERCENT_POOL" : "PERCENT_DENOMINATOR_UNKNOWN");
      } else if (units !== null) {
        resolvedCount = countFromPercent(form.percent, units);
      }
    } else {
      resolvedCount = form.count;
    }
    if (resolvedCount !== null) {
      if ((form.groupId !== null || form.questionKind !== null) && !groupGone && units !== null && resolvedCount > units) {
        issues.push("COUNT_ABOVE_GROUP");
      }
      // Máy chủ từ chối cả bản lưu khi số câu của quy tắc vượt số đơn vị MAPID của môn (`ExamStructureValidator.validateMapidRules`).
      const subjectTotal = subjectMaxMapidUnits(section);
      if (subjectTotal !== null && resolvedCount > subjectTotal) {
        issues.push("COUNT_ABOVE_TOTAL");
      }
    }
  }
  return issues;
}

/** Mỏ neo của dòng quy tắc (`id` và `data-field`): kết quả kiểm tra, xem thử cuộn tới đúng dòng bằng `focusMapidRule`. */
export function mapidRuleAnchor(ruleId: string): string {
  return `mapid-rule-${ruleId}`;
}

function mapidRuleSelector(ruleId: string): string {
  return `[data-field="${CSS.escape(mapidRuleAnchor(ruleId))}"]`;
}

const highlightTimers = new WeakMap<HTMLElement, number>();

/** Đưa focus tới dòng quy tắc; trả `false` khi màn không có dòng đó (ví dụ môn đang ở chế độ Toàn bài). */
export function focusMapidRule(ruleId: string, root: ParentNode = document): boolean {
  const target = root.querySelector<HTMLElement>(mapidRuleSelector(ruleId));
  if (!target) return false;
  target.scrollIntoView({ block: "center" });
  target.focus();
  if (!target.hasAttribute("data-mapid-focus")) {
    target.setAttribute("data-mapid-focus", "");
    target.addEventListener("blur", () => target.removeAttribute("data-mapid-focus"), { once: true });
  }
  target.setAttribute("data-mapid-highlight", "");
  window.clearTimeout(highlightTimers.get(target));
  highlightTimers.set(target, window.setTimeout(() => {
    target.removeAttribute("data-mapid-highlight");
    highlightTimers.delete(target);
  }, 3000));
  return true;
}

/** Báo danh sách dòng mở màn sửa của dòng giữ quy tắc: bảng quy tắc của dòng chỉ vẽ khi dòng mở. */
export const MAPID_RULE_TARGET_EVENT = "thi360:mapid-rule-target";

export function focusMapidRuleWhenReady(ruleId: string, root: ParentNode = document, frames = 30): Promise<boolean> {
  const { promise, resolve } = Promise.withResolvers<boolean>();
  let left = frames;
  const openRow = () => !document.dispatchEvent(new CustomEvent(MAPID_RULE_TARGET_EVENT, { cancelable: true, detail: ruleId }));
  const look = () => {
    if (focusMapidRule(ruleId, root) || (openRow() && focusMapidRule(ruleId, root))) resolve(true);
    else if (--left <= 0) resolve(false);
    else requestAnimationFrame(look);
  };
  requestAnimationFrame(look);
  return promise;
}

export function revealMapidRulesTable(root: ParentNode = document, frames = 30): Promise<boolean> {
  const { promise, resolve } = Promise.withResolvers<boolean>();
  let left = frames;
  const look = () => {
    const table = root.querySelector<HTMLElement>('[data-testid="mapid-rules-table"]');
    if (table) {
      table.scrollIntoView({ block: "start" });
      table.focus();
      resolve(true);
    } else if (--left <= 0) {
      resolve(false);
    } else {
      requestAnimationFrame(look);
    }
  };
  requestAnimationFrame(look);
  return promise;
}

const unique = (items: readonly string[]): string[] => [...new Set(items)];

/** Phạm vi chỉ còn lọc năng lực (MAPID cũ bị bỏ khi môn có `mapidMode`); `null` khi không còn gì. */
function competencyOnly(legacy: KnowledgeScope | null): CountKnowledgeScope | null {
  return legacy ? { nodeIds: [], competencyCodes: legacy.competencyCodes ?? [] } : null;
}

export function groupCountScope(block: QuestionBlock, section: ExamSection): CountKnowledgeScope | null {
  if (section.mapidMode === undefined) return effectiveScope(block, section);
  const rules = section.mapidMode === "MATRIX" ? (section.mapidRules ?? []) : [];
  const blockKind: MapidQuestionKind = isSetBlock(block) ? "SET" : "SINGLE";
  const sourceGroups = (applies: (rule: MapidRule) => boolean) =>
    rules
      .filter((rule) => rule.type === "SOURCE" && applies(rule))
      .map((rule) => unique(rule.nodeIds))
      .filter((nodes) => nodes.length > 0);
  // Nguồn của cả môn, của loại câu chứa dòng (uniworkos UNI-1770), rồi của chính dòng.
  const nodeGroups = [
    ...sourceGroups((rule) => !rule.groupId && !rule.questionKind),
    ...sourceGroups((rule) => isKindRule(rule) && rule.questionKind === blockKind),
    ...sourceGroups((rule) => rule.groupId === block.id),
  ];
  const inherited = effectiveScope({ knowledgeScope: competencyOnly(block.knowledgeScope) }, { knowledgeScope: competencyOnly(section.knowledgeScope) });
  const scope: CountKnowledgeScope | null =
    nodeGroups.length > 0
      ? {
          nodeIds: [],
          competencyCodes: inherited?.competencyCodes ?? [],
          nodeGroups,
          ...(isSetBlock(block) ? { everyChildInScope: true, everyChildSameNode: true } : {}),
        }
      : inherited;
  const groups = new Set(section.blocks.map((item) => item.id));
  const excluded = unique(
    rules
      .filter((rule) => rule.type === "ONLY_IN_GROUP" && rule.groupId && rule.groupId !== block.id && groups.has(rule.groupId))
      .flatMap((rule) => rule.nodeIds),
  );
  return excluded.length > 0 ? { ...(scope ?? { nodeIds: [] }), excludedNodeIds: excluded } : scope;
}
