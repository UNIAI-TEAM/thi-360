import { draftId } from "./components/exam-structure-draft";
import { apportionByPercent, countOf, countsToPercents, isSetBlock, sum } from "./matrix";
import { commitBlocks } from "./subject-forms/matrix-form-model";
import { subjectFormFor } from "./subject-forms/registry";
import { groupAnswerType } from "./subject-matrix";
import type { AnswerQuotas, ExamDetail, ExamPart, ExamPartOption, ExamSection, QuestionBlock, StructureCombination } from "./types";

/** Số nhóm nhiều nhất của một phần (cùng giới hạn với `ExamStructureValidator`). */
export const MAX_PART_ROWS = 30;

const round = (value: number) => Math.round(value * 1e9) / 1e9;
const activeBlocks = (section: Pick<ExamSection, "blocks">) => section.blocks.filter((block) => block.omitted !== true);

/** Ngữ văn thêm, xóa được dòng (R-17): số câu và thang điểm tự cập nhật. */
export function isLiteratureSection(kindCode: string, subjectCode: string): boolean {
  return subjectFormFor(kindCode, subjectCode)?.literatureSync === true;
}

const allSections = (part: ExamPart): ExamSection[] => [...part.sections, ...(part.subjectPool ?? []), ...part.options.flatMap((option) => option.sections)];

export function rowLimitReached(part: ExamPart): boolean {
  return sum(allSections(part).map((section) => section.blocks.length)) >= MAX_PART_ROWS;
}

/** Nút thêm dòng: phần đủ 30 nhóm thì tắt kèm lý do; mở cả ở mục đang toàn dòng tạm bỏ qua (UNI-3060 / 1769). */
export function rowAddState(part: ExamPart, _section?: ExamSection): "FULL" | "OPEN" {
  return rowLimitReached(part) ? "FULL" : "OPEN";
}

/**
 * Dòng mới lấy điểm mỗi câu của dòng đang tính cuối. `plain` (SP2E, SPT, THPTQG, H-SCA, uniworkos 1759, 1761): dòng mới không mang
 * sẵn điều kiện nào, kể cả điểm mỗi câu; người soạn tự thêm ở màn sửa dòng.
 */
export function newLiteratureRow(section: ExamSection, name: string, plain = false): QuestionBlock {
  return {
    id: draftId("blk"),
    name,
    questionType: "SINGLE_CHOICE",
    questionCount: 1,
    setCount: null,
    setSize: null,
    requiredPointsPerQuestion: plain ? null : (activeBlocks(section).at(-1)?.requiredPointsPerQuestion ?? null),
    knowledgeScope: null,
    tagCodes: [],
    matrix: null,
    childAnswerType: null,
    templateGroupCode: null,
    answerTypeLocked: false,
  };
}

export function addLiteratureRow(section: ExamSection, row: QuestionBlock): ExamSection {
  return { ...section, blocks: [...section.blocks, row] };
}

/**
 * Dòng xóa được khi môn còn nhiều hơn 1 dòng: dòng đang tạm bỏ qua luôn xóa được (khi còn ít nhất 1 dòng khác),
 * dòng đang tính giữ lại ít nhất 1 dòng đang tính (UNI-3060 / 1769: không còn khóa dòng tạm bỏ qua theo mẫu).
 */
export function removableRow(section: ExamSection, blockId: string): boolean {
  if (section.blocks.length <= 1) return false;
  const target = section.blocks.find((block) => block.id === blockId);
  if (!target) return false;
  if (target.omitted === true) return true;
  return activeBlocks(section).length > 1;
}

export function removeLiteratureRow(section: ExamSection, blockId: string): ExamSection {
  if (!removableRow(section, blockId)) return section;
  // Chỉ tiêu dạng trả lời do `syncLiterature` cập nhật: `commitBlocks` bỏ chỉ tiêu khi môn có dạng ngoài ba dạng chuẩn.
  const next = {
    ...commitBlocks(
      section,
      section.blocks.filter((block) => block.id !== blockId),
    ),
    answerQuotas: section.answerQuotas,
  };
  if (!section.topicQuotas?.some((quota) => quota.groupIds?.includes(blockId))) return next;
  return {
    ...next,
    topicQuotas: section.topicQuotas.flatMap((quota) => {
      if (!quota.groupIds?.includes(blockId)) return [quota];
      const groupIds = quota.groupIds.filter((id) => id !== blockId);
      // `groupIds` rỗng nghĩa là cả môn: chỉ tiêu chỉ của dòng bị xóa thì bỏ hẳn.
      return groupIds.length > 0 ? [{ ...quota, groupIds }] : [];
    }),
  };
}

/** Những gì của dòng làm đổi tổng và thứ tự câu. */
const countsOf = (section: ExamSection) => JSON.stringify(section.blocks.map((block) => [block.id, block.questionCount, block.setCount, block.setSize, block.omitted === true]));

/** Đánh lại số thứ tự câu của phần, cùng cách với `ExamStructurePresentation`. */
function numbered(part: ExamPart): ExamPart {
  let next = 1;
  const number = (section: ExamSection): ExamSection => ({
    ...section,
    blocks: section.blocks.map((block) => {
      if (block.omitted === true) return block;
      const count = block.questionCount ?? (block.setCount ?? 0) * (block.setSize ?? 0);
      const from = next;
      next += Math.max(0, count);
      const shown = section.mixBlocks !== true && count > 0;
      if (!shown && !block.positionRange) return block;
      return { ...block, positionRange: shown ? { from, to: next - 1 } : undefined };
    }),
  });
  const sections = part.sections.map(number);
  const start = next;
  const restart = (group: readonly ExamSection[]) => {
    next = start;
    return group.map(number);
  };
  return {
    ...part,
    sections,
    ...(part.subjectPool ? { subjectPool: part.subjectPool.map((section) => restart([section])[0]!) } : {}),
    options: part.options.map((option) => ({ ...option, sections: restart(option.sections) })),
  };
}

/** Số câu của từng dạng trả lời theo các dòng đang tính và dòng lấy phần còn lại đang lược (môn giữ chỗ cho nó, R2-22); câu con của chùm vào chỉ tiêu Bộ câu hỏi khi môn có chỉ tiêu đó. */
function answerCounts(section: ExamSection, setRow: boolean): Map<string, number> {
  const counts = new Map<string, number>();
  for (const block of section.blocks.filter((item) => item.omitted !== true || isRest(item))) {
    const isSet = block.questionType === "QUESTION_SET";
    const type = isSet && setRow ? "QUESTION_SET" : (groupAnswerType(block) ?? (isSet ? "SINGLE_CHOICE" : null));
    if (type) counts.set(type, (counts.get(type) ?? 0) + (rowCount(section, block) ?? 0));
  }
  return counts;
}

/** Cộng phần chênh của từng dạng vào chỉ tiêu cấp môn; phần đã lệch từ trước giữ nguyên. */
function syncAnswerQuotas(before: ExamSection, after: ExamSection): AnswerQuotas | null {
  const quotas = after.answerQuotas;
  if (!quotas) return quotas;
  const setRow = quotas.items.some((item) => item.answerType === "QUESTION_SET");
  const old = answerCounts(before, setRow);
  const now = answerCounts(after, setRow);
  const delta = (type: string) => (now.get(type) ?? 0) - (old.get(type) ?? 0);
  const types = [...new Set([...quotas.items.map((item) => item.answerType), ...now.keys()])] as AnswerQuotas["items"][number]["answerType"][];
  if (![...types, ...old.keys()].some((type) => delta(type) !== 0)) return quotas;
  const values = quotas.items.map((item) => item.value);
  const counts = quotas.unit === "PERCENT" ? apportionByPercent(values, countOf(before)).results : values;
  const next = types.map((type, index) => Math.max(0, (counts[index] ?? 0) + delta(type)));
  const shown = quotas.unit === "PERCENT" ? countsToPercents(next, sum(next)) : next;
  return { ...quotas, items: types.flatMap((answerType, index) => (index < values.length || next[index]! > 0 ? [{ ...quotas.items[index], answerType, value: shown[index]! }] : [])) };
}

/** Dòng lấy phần còn lại, kể cả khi đang lược. */
const isRest = (block: QuestionBlock) => block.questionCount === null && !isSetBlock(block);

/** Các mục Ngữ văn ở môn chung của cả bài, như `LiteratureScale.literature`. */
const literatureSections = (kindCode: string, parts: readonly ExamPart[]) =>
  parts.flatMap((part) => part.sections).filter((section) => isLiteratureSection(kindCode, section.subjectCode));

/**
 * So điểm Ngữ văn của bản nháp với bản đã lưu, như `LiteratureScale.moved`: dòng đang lược ở một trong hai bản được bỏ khỏi
 * cả hai, nên bật hay tắt "Tạm bỏ qua" không đổi điểm (ES-D-10). Dòng lấy phần còn lại tính theo số câu thật của nó ở mỗi bản:
 * số câu của môn đã đổi theo dòng bị gạt (ES-D-11). Dòng lấy phần còn lại bị lược vẫn tính như đang tính, vì số câu của môn giữ
 * chỗ cho nó (R2-21); ở bản đã lưu mà môn không còn chỗ cho nó thì bỏ như dòng lược khác. `null` khi điểm không tính được: một mục có dòng không rõ
 * số câu, lấy 0 câu hoặc thiếu điểm thì cả bài không tính được.
 */
function comparedPoints(kindCode: string, saved: readonly ExamPart[], draft: readonly ExamPart[]): ((section: ExamSection) => number) | null {
  const sections = [literatureSections(kindCode, saved), literatureSections(kindCode, draft)] as const;
  const held = (section: ExamSection, block: QuestionBlock) => isRest(block) && block.requiredPointsPerQuestion !== null && (rowCount(section, block) ?? 0) > 0;
  const left = (section: ExamSection, kept: (block: QuestionBlock) => boolean) => section.blocks.filter((block) => block.omitted === true && !kept(block));
  const skipped = new Set(
    [...sections[0].flatMap((section) => left(section, (block) => held(section, block))), ...sections[1].flatMap((section) => left(section, isRest))].map((block) => block.id),
  );
  const compared = (section: ExamSection) =>
    knownPoints([section], (item) => item.blocks.filter((block) => !skipped.has(block.id)));
  if (knownPoints(sections[0]) === null || sections[1].some((section) => compared(section) === null)) return null;
  return (section) => compared(section) ?? 0;
}

/** Số câu riêng của dòng; dòng lấy phần còn lại không có. */
const ownCount = (section: ExamSection, block: QuestionBlock) => (isRest(block) ? 0 : (rowCount(section, block) ?? 0));

const fixedCount = (section: ExamSection) => sum(activeBlocks(section).map((block) => ownCount(section, block)));

/** Số câu của các dòng vừa bật lại trừ đi các dòng vừa tạm bỏ qua. */
function switchedCount(before: ExamSection, after: ExamSection): number {
  return sum(
    after.blocks.map((block) => {
      const old = before.blocks.find((item) => item.id === block.id);
      if (!old || (old.omitted === true) === (block.omitted === true)) return 0;
      return block.omitted === true ? -ownCount(before, old) : ownCount(after, block);
    }),
  );
}

/** Số câu môn giữ chỗ cho dòng lấy phần còn lại đang lược: dòng bật lại thì nhận đúng số đó (R2-21). */
function heldCount(before: ExamSection, rest: QuestionBlock): number {
  const old = before.blocks.find((block) => block.id === rest.id);
  if (!old) return 0;
  if (!isRest(old)) return ownCount(before, old);
  return before.questionCount === null ? 0 : before.questionCount - fixedCount(before);
}

/**
 * Số câu của mục Ngữ văn sau khi sửa dòng: tổng các dòng đang tính. Mục có dòng lấy phần còn lại giữ số câu, trừ khi gạt "Tạm
 * bỏ qua" dòng khác: đổi đúng số câu của dòng bị gạt, nên dòng lấy phần còn lại không đổi (ES-D-11). Khi chính dòng lấy phần còn
 * lại đang lược thì môn giữ chỗ cho nó, các dòng khác đổi bao nhiêu môn đổi bấy nhiêu: lược rồi bật lại, qua bao nhiêu lần lưu,
 * cũng về đúng bài lúc đầu (R2-21).
 */
function literatureCount(before: ExamSection, after: ExamSection): number | null {
  const rest = after.blocks.filter(isRest);
  if (rest.length === 0) return sum(activeBlocks(after).map(countOf));
  if (after.questionCount === null) return null;
  const count = rest.every((block) => block.omitted === true) ? fixedCount(after) + heldCount(before, rest[0]!) : after.questionCount + switchedCount(before, after);
  // Dòng khác đang vượt số câu của môn: máy chủ không nhận số câu âm.
  return count < 0 ? after.questionCount : count;
}

/** Sau một lần sửa bản nháp: số câu của mục Ngữ văn theo `literatureCount`, phần cộng đúng phần chênh. Mục không đổi dòng giữ nguyên. */
export function syncLiterature(kindCode: string, before: readonly ExamPart[], after: ExamPart[], saved?: readonly ExamPart[]): ExamPart[] {
  let changed = false;
  const savedSections = saved ? new Map(saved.flatMap(allSections).map((section) => [section.id, section])) : null;
  const pointsBefore = comparedPoints(kindCode, saved ?? before, before);
  // Đổi số câu của mọi mục trước: điểm của dòng lấy phần còn lại tính theo số câu mới của mục.
  const previousSections = new Map(before.flatMap(allSections).map((section) => [section.id, section]));
  const counted = (section: ExamSection): ExamSection => {
    const last = previousSections.get(section.id);
    if (!last || last === section || !isLiteratureSection(kindCode, section.subjectCode) || countsOf(last) === countsOf(section)) return section;
    return { ...section, questionCount: literatureCount(last, section) };
  };
  const pointsAfter = comparedPoints(
    kindCode,
    saved ?? before,
    after.map((part) => ({ ...part, sections: part.sections.map(counted) })),
  );
  const parts = after.map((part) => {
    const old = before.find((item) => item.id === part.id);
    // Phần không sửa vẫn phải xét khi điểm Văn của cả bài vừa thành tính được hay không tính được (R2-10).
    if (!old || (old === part && (pointsBefore === null) === (pointsAfter === null))) return part;
    const previous = new Map(allSections(old).map((section) => [section.id, section]));
    let touched = false;
    let quotasChanged = false;
    const sync = (section: ExamSection): ExamSection => {
      const last = previous.get(section.id);
      if (!last || last === section || !isLiteratureSection(kindCode, section.subjectCode)) return section;
      const next = counted(section);
      if (next !== section) touched = true;
      const answerQuotas = syncAnswerQuotas(last, next);
      if (answerQuotas === next.answerQuotas) return next;
      quotasChanged = true;
      return { ...next, answerQuotas };
    };
    const sections = part.sections.map(sync);
    const literature = sections.filter((section) => isLiteratureSection(kindCode, section.subjectCode) && previous.has(section.id));
    const questions = sum(literature.map((section) => (section.questionCount ?? 0) - (previous.get(section.id)!.questionCount ?? 0)));
    // Như `LiteratureScale.change`: điểm đổi so với bản đã lưu, 0 khi không tính được. Mỗi bước cộng phần chênh của "so với
    // bản đã lưu" giữa trước và sau, nên sau nhiều bước `maxPoints` lệch bản đã lưu đúng bằng phần máy chủ cộng vào thang.
    // Không có bản đã lưu thì so với bước trước.
    const versusBase = (points: typeof pointsAfter, pick: (section: ExamSection) => ExamSection) =>
      round(
        sum(
          literature.map((section) => {
            const base = savedSections ? savedSections.get(section.id) : previous.get(section.id);
            return points && base ? points(pick(section)) - points(base) : 0;
          }),
        ),
      );
    // ES-D-8: maxPoints của phần chỉ theo dòng khi ở bản đã lưu (hoặc bước trước) tổng điểm của phần đang khớp maxPoints,
    // như máy chủ chỉ đổi thang khi tổng điểm đang khớp thang; bài lệch từ trước giữ nguyên để người dùng tự sửa.
    const basePart = saved ? saved.find((item) => item.id === part.id) : old;
    const baseTotals = basePart ? pathTotals([basePart], []) : [];
    const baseMax = basePart?.maxPoints ?? null;
    const partMatched = baseMax !== null && baseTotals.length > 0 && baseTotals.every((total) => Math.abs(total - baseMax) <= 1e-6);
    // ES-D-9: phần không tự về số ≤ 0 (như `LiteratureScale.change` với thang); khi đó phần giữ số của bản đã lưu.
    const kept = (change: number) => (baseMax !== null && baseMax + change > 0 ? change : 0);
    const already = kept(versusBase(pointsBefore, (section) => previous.get(section.id)!));
    // R2-12: điểm của phần đã sửa tay trong bản nháp thì giữ số người dùng gõ.
    const typed = baseMax === null || old.maxPoints == null || Math.abs(old.maxPoints - baseMax - already) > 1e-6;
    const points = partMatched && !typed ? round(kept(versusBase(pointsAfter, (section) => section)) - already) : 0;
    const subjectPool = part.subjectPool?.map(sync);
    const options = part.options.map((option) => ({ ...option, sections: option.sections.map(sync) }));
    if (!touched && !quotasChanged && points === 0) return part;
    changed = true;
    const next: ExamPart = {
      ...part,
      sections,
      ...(subjectPool ? { subjectPool } : {}),
      options,
      questionCount: part.questionCount + questions,
      questionCountOnPaper: part.questionCountOnPaper + questions,
      questionCountRequired: part.questionCountRequired + questions,
      ...(part.maxPoints != null ? { maxPoints: round(part.maxPoints + points) } : {}),
    };
    return touched ? numbered(next) : next;
  });
  return changed ? parts : after;
}

/** Số câu của dòng như `BlockCounts`: chùm = số chùm × câu mỗi chùm, dòng trống số câu nhận phần còn lại của môn. */
export function rowCount(section: Pick<ExamSection, "questionCount" | "blocks">, block: QuestionBlock): number | null {
  if (isSetBlock(block)) {
    if (block.setCount === null && block.setSize === null) return block.questionCount;
    return block.setCount === null || block.setSize === null ? null : block.setCount * block.setSize;
  }
  if (block.questionCount !== null) return block.questionCount;
  const others = activeBlocks(section).filter((row) => row.id !== block.id);
  if (section.questionCount === null || others.some((row) => row.questionCount === null && !isSetBlock(row))) return null;
  const counts = others.map((row) => rowCount(section, row));
  const left = section.questionCount - sum(counts.map((count) => count ?? 0));
  return counts.includes(null) || left < 0 ? null : left;
}

/** Điểm của các dòng đang tính (hay các dòng `rows`), như `LiteratureScale.sum`; `null` khi có dòng thiếu điểm, không rõ số câu hoặc không lấy câu nào. */
function knownPoints(
  sections: ReadonlyArray<Pick<ExamSection, "questionCount" | "blocks">>,
  rows: (section: Pick<ExamSection, "blocks">) => QuestionBlock[] = activeBlocks,
): number | null {
  let total = 0;
  for (const section of sections) {
    for (const block of rows(section)) {
      const count = rowCount(section, block);
      if (!count || block.requiredPointsPerQuestion === null) return null;
      total += count * block.requiredPointsPerQuestion;
    }
  }
  return total;
}

function optionPoints(option: ExamPartOption): number | null {
  if (option.kind === "SUBJECT_CHOICE") {
    const each = new Set(option.sections.flatMap(activeBlocks).map((block) => block.requiredPointsPerQuestion));
    const [points] = each;
    return each.size !== 1 || points == null || !option.countsByPick ? null : sum(option.countsByPick) * points;
  }
  return knownPoints([...option.sections, { questionCount: null, blocks: option.blocks ?? [] }]);
}

function choicePoints(part: ExamPart, combinations: readonly StructureCombination[]): Array<number | null> {
  if (part.codeSource) {
    return combinations
      .filter((item) => item.partId === part.id)
      .map((item) => knownPoints((part.subjectPool ?? []).filter((section) => item.subjectCodes.includes(section.subjectCode))));
  }
  if (part.participation.mode !== "CHOICE") return [0];
  return part.participation.choose === 1 ? part.options.map(optionPoints) : [null];
}

/** Tổng điểm của từng lộ trình (phương án, tổ hợp); rỗng khi có lộ trình không biết được tổng. */
function pathTotals(parts: readonly ExamPart[], combinations: readonly StructureCombination[]): number[] {
  let totals = [0];
  for (const part of parts) {
    const common = knownPoints(part.sections);
    const choices = choicePoints(part, combinations);
    if (common === null || choices.includes(null)) return [];
    totals = [...new Set(totals.flatMap((total) => choices.map((choice) => round(total + common + choice!))))];
  }
  return totals;
}

/**
 * Thang của bài sau khi lưu, cùng công thức với `LiteratureScale`: cộng phần chênh điểm của Ngữ văn ở môn chung (trừ dòng
 * đang lược ở một trong hai bản) khi mọi lộ trình trước khi sửa đang khớp thang. `null`: thang không đổi.
 */
export function scaleChange(
  exam: Pick<ExamDetail, "kind" | "buildMode" | "practiceScoring" | "maxScore" | "referenceMax">,
  baseline: readonly ExamPart[],
  draft: readonly ExamPart[],
  combinations: readonly StructureCombination[],
): { from: number; to: number } | null {
  const from = exam.practiceScoring === "LINEAR" ? exam.referenceMax : exam.maxScore;
  if (from === null || exam.buildMode === "REVIEW") return null;
  const points = comparedPoints(exam.kind, baseline, draft);
  const total = (parts: readonly ExamPart[]) => (points ? sum(literatureSections(exam.kind, parts).map(points)) : 0);
  const change = round(total(draft) - total(baseline));
  if (change === 0) return null;
  const totals = pathTotals(baseline, combinations);
  const matched = totals.length > 0 && totals.every((total) => Math.abs(total - from) <= 1e-6);
  const to = round(from + change);
  // ES-D-9: thang không tự về số ≤ 0.
  return matched && to > 0 ? { from, to } : null;
}
