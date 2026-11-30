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

/** Ngữ văn thêm, xóa được dòng (R-17): số câu theo mẫu không khóa, tổng tự cập nhật. */
export function isLiteratureSection(kindCode: string, subjectCode: string): boolean {
  return subjectFormFor(kindCode, subjectCode)?.rowsEditable === "ADD_AND_REMOVE";
}

const allSections = (part: ExamPart): ExamSection[] => [...part.sections, ...(part.subjectPool ?? []), ...part.options.flatMap((option) => option.sections)];

export function rowLimitReached(part: ExamPart): boolean {
  return sum(allSections(part).map((section) => section.blocks.length)) >= MAX_PART_ROWS;
}

/** Nút thêm dòng: mục chỉ có dòng tạm bỏ qua thì không có, phần đủ 30 nhóm thì tắt kèm lý do. */
export function rowAddState(part: ExamPart, section: ExamSection): "HIDDEN" | "FULL" | "OPEN" {
  if (section.blocks.length > 0 && activeBlocks(section).length === 0) return "HIDDEN";
  return rowLimitReached(part) ? "FULL" : "OPEN";
}

export function newLiteratureRow(section: ExamSection, name: string): QuestionBlock {
  return {
    id: draftId("blk"),
    name,
    questionType: "SINGLE_CHOICE",
    questionCount: 1,
    setCount: null,
    setSize: null,
    requiredPointsPerQuestion: activeBlocks(section).at(-1)?.requiredPointsPerQuestion ?? null,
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
 * Dòng tạm bỏ qua ở bản đã lưu (R-17) không xóa được dù trong bản nháp đã bật lại: máy chủ so với bản đã lưu và trả
 * `OMITTED_BLOCK_LOCKED`. Lưu lần bật lại trước rồi mới xóa.
 */
export function omittedWhenSaved(saved: ExamSection | null | undefined, blockId: string): boolean {
  return saved?.blocks.some((block) => block.id === blockId && block.omitted === true) ?? false;
}

export function removableRow(section: ExamSection, blockId: string, saved?: ExamSection | null): boolean {
  const active = activeBlocks(section);
  return active.length > 1 && active.some((block) => block.id === blockId) && !omittedWhenSaved(saved, blockId);
}

export function removeLiteratureRow(section: ExamSection, blockId: string, saved?: ExamSection | null): ExamSection {
  if (!removableRow(section, blockId, saved)) return section;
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

/** Số câu của từng dạng trả lời theo các dòng đang tính; câu con của chùm vào chỉ tiêu Bộ câu hỏi khi môn có chỉ tiêu đó. */
function answerCounts(section: ExamSection, setRow: boolean): Map<string, number> {
  const counts = new Map<string, number>();
  for (const block of activeBlocks(section)) {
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

/** Điểm các dòng đang tính của mục, như `LiteratureScale.sum`: `null` khi có dòng không rõ số câu, lấy 0 câu hoặc thiếu điểm. */
const pointsOf = (section: ExamSection): number | null => knownPoints([section]);

/**
 * Sau một lần sửa bản nháp: số câu của mục Ngữ văn bằng tổng các dòng đang tính, phần cộng đúng phần chênh. Mục có dòng lấy
 * phần còn lại giữ số câu. Mục không đổi dòng giữ nguyên.
 */
export function syncLiterature(kindCode: string, before: readonly ExamPart[], after: ExamPart[], saved?: readonly ExamPart[]): ExamPart[] {
  let changed = false;
  const savedSections = saved ? new Map(saved.flatMap(allSections).map((section) => [section.id, section])) : null;
  // Như `LiteratureScale.literature`: điểm Ngữ văn ở môn chung của cả bài; một mục không tính được thì cả bài không tính được.
  const knownAcross = (parts: readonly ExamPart[]) =>
    knownPoints(parts.flatMap((part) => part.sections).filter((section) => isLiteratureSection(kindCode, section.subjectCode))) !== null;
  const afterKnown = knownAcross(after);
  const beforeKnown = knownAcross(before);
  const baseKnown = saved ? knownAcross(saved) : beforeKnown;
  const parts = after.map((part) => {
    const old = before.find((item) => item.id === part.id);
    // Phần không sửa vẫn phải xét khi điểm Văn của cả bài vừa thành tính được hay không tính được (R2-10).
    if (!old || (old === part && afterKnown === beforeKnown)) return part;
    const previous = new Map(allSections(old).map((section) => [section.id, section]));
    let touched = false;
    let quotasChanged = false;
    const sync = (section: ExamSection): ExamSection => {
      const last = previous.get(section.id);
      if (!last || last === section || !isLiteratureSection(kindCode, section.subjectCode)) return section;
      let next = section;
      if (countsOf(last) !== countsOf(section)) {
        touched = true;
        const remainder = activeBlocks(section).some((block) => block.questionCount === null && !isSetBlock(block));
        if (!remainder) next = { ...section, questionCount: sum(activeBlocks(section).map(countOf)) };
      }
      const answerQuotas = syncAnswerQuotas(last, next);
      if (answerQuotas === next.answerQuotas) return next;
      quotasChanged = true;
      return { ...next, answerQuotas };
    };
    const sections = part.sections.map(sync);
    const literature = sections.filter((section) => isLiteratureSection(kindCode, section.subjectCode) && previous.has(section.id));
    const questions = sum(literature.map((section) => (section.questionCount ?? 0) - (previous.get(section.id)!.questionCount ?? 0)));
    // Như `LiteratureScale.change`: điểm đổi so với bản đã lưu, 0 khi một bên không tính được (dòng không rõ số câu, 0 câu,
    // thiếu điểm). Mỗi bước cộng phần chênh của "so với bản đã lưu" giữa trước và sau, nên sau nhiều bước `maxPoints` lệch
    // bản đã lưu đúng bằng phần máy chủ cộng vào thang. Không có bản đã lưu thì so với bước trước.
    const versusBase = (pick: (section: ExamSection) => ExamSection, known: boolean) =>
      round(
        sum(
          literature.map((section) => {
            const base = savedSections ? (savedSections.get(section.id) ?? null) : previous.get(section.id)!;
            const now = pointsOf(pick(section));
            const then = base ? pointsOf(base) : null;
            return !known || !baseKnown || now === null || then === null ? 0 : now - then;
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
    const points = partMatched
      ? round(kept(versusBase((section) => section, afterKnown)) - kept(versusBase((section) => previous.get(section.id)!, beforeKnown)))
      : 0;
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

/** Điểm của các dòng đang tính; `null` khi có dòng thiếu điểm hoặc không lấy câu nào. */
function knownPoints(sections: ReadonlyArray<Pick<ExamSection, "questionCount" | "blocks">>): number | null {
  let total = 0;
  for (const section of sections) {
    for (const block of activeBlocks(section)) {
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
 * Thang của bài sau khi lưu, cùng công thức với `LiteratureScale`: cộng phần chênh điểm của Ngữ văn ở môn chung khi mọi
 * lộ trình trước khi sửa đang khớp thang. `null`: thang không đổi.
 */
export function scaleChange(
  exam: Pick<ExamDetail, "kind" | "buildMode" | "practiceScoring" | "maxScore" | "referenceMax">,
  baseline: readonly ExamPart[],
  draft: readonly ExamPart[],
  combinations: readonly StructureCombination[],
): { from: number; to: number } | null {
  const from = exam.practiceScoring === "LINEAR" ? exam.referenceMax : exam.maxScore;
  if (from === null || exam.buildMode === "REVIEW") return null;
  const literature = (parts: readonly ExamPart[]) =>
    knownPoints(parts.flatMap((part) => part.sections).filter((section) => isLiteratureSection(exam.kind, section.subjectCode)));
  const old = literature(baseline);
  const now = literature(draft);
  if (old === null || now === null || round(now - old) === 0) return null;
  const totals = pathTotals(baseline, combinations);
  const matched = totals.length > 0 && totals.every((total) => Math.abs(total - from) <= 1e-6);
  const to = round(from + now - old);
  // ES-D-9: thang không tự về số ≤ 0.
  return matched && to > 0 ? { from, to } : null;
}
