// node --test perf/seed/hsa-full.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { CHOICE_PART, FIRST_PART, MAX_SCORE, SCIENCE, bankPlan, combinations, shapeStructure } from "./hsa-full.exam.mjs";

const MIGRATIONS = resolve(dirname(fileURLToPath(import.meta.url)), "../../backend/src/main/resources/db/migration/exam");

// V202611190100: mục Toán có chỉ tiêu dạng đáp án đúng 35/15 và có nhóm bộ câu thì chỉ tiêu thành 32/15/3.
function answerQuotaQuestionSet(parts) {
  const before = [{ answerType: "SINGLE_CHOICE", value: 35 }, { answerType: "SHORT_ANSWER", value: 15 }];
  const after = {
    unit: "COUNT",
    items: [{ answerType: "SINGLE_CHOICE", value: 32 }, { answerType: "SHORT_ANSWER", value: 15 }, { answerType: "QUESTION_SET", value: 3 }],
  };
  return parts.map((part) =>
    !part.sections
      ? part
      : {
          ...part,
          sections: part.sections.map((s) =>
            s.subjectCode === "TOAN" &&
            JSON.stringify(s.answerQuotas?.items) === JSON.stringify(before) &&
            s.blocks.some((b) => b.questionType === "QUESTION_SET")
              ? { ...s, answerQuotas: after }
              : s,
          ),
        },
  );
}

// Mẫu HSA_FULL mà POST /admin/exams nạp: bản V202611180652 (ghi lại toàn bộ cấu trúc) rồi áp V202611190100, migration
// duy nhất sửa HSA_FULL sau đó. V202611181116, V202611182201 chỉ thêm cột cờ (không bật cho HSA_FULL); V202611200710
// chỉ sửa BCA; V202611200712 chỉ đổi id phần không phải UUID (HSA_FULL đã là UUID).
function hsaFullTemplate() {
  const sql = readFileSync(resolve(MIGRATIONS, "V202611180652__exam_templates_ba_numbers.sql"), "utf8");
  const update = sql.slice(0, sql.indexOf("WHERE code = 'HSA_FULL'"));
  const literal = /structure = '((?:[^']|'')*)'/.exec(update.slice(update.lastIndexOf("UPDATE exam.exam_template")))[1];
  return answerQuotaQuestionSet(JSON.parse(literal.replace(/''/g, "'")).parts);
}

const firstLeafId = "leaf-toan";
const optionOf = (code) => shapeStructure(hsaFullTemplate(), firstLeafId)[1].options.find((o) => o.code === code);
const units = (plan) => plan.reduce((n, q) => n + q.size, 0);
const tally = (plan, field) => {
  const out = {};
  for (const q of plan) out[q[field]] = (out[q[field]] ?? 0) + q.size;
  return out;
};

test("phần chung Toán thu nhỏ; phần tự chọn giữ nguyên văn mẫu (Tiếng Anh và Khoa học) trừ thời lượng và thứ tự", () => {
  const template = hsaFullTemplate();
  const templateChoice = template.find((p) => p.participation.mode === "CHOICE");
  const parts = shapeStructure(template, firstLeafId);
  assert.equal(parts.length, 2);
  const [first, chosen] = parts;

  assert.deepEqual(
    [first.order, first.participation.mode, first.durationMinutes, first.questionCount],
    [1, "ALL", FIRST_PART.minutes, FIRST_PART.questions],
  );
  assert.deepEqual(first.sections.map((s) => [s.subjectCode, s.questionCount, s.blocks.length]), [["TOAN", FIRST_PART.questions, 1]]);
  assert.deepEqual(first.sections[0].blocks[0].knowledgeScope.nodeIds, [firstLeafId]);

  assert.deepEqual(chosen.options.map((o) => o.code), ["SCIENCE", "ANH"]);
  assert.deepEqual(chosen.options.find((o) => o.code === "SCIENCE"), templateChoice.options.find((o) => o.code === "SCIENCE"));
  assert.deepEqual(chosen.options.find((o) => o.code === "ANH"), templateChoice.options.find((o) => o.code === "ANH"));
  const unchanged = ({ durationMinutes, order, ...rest }) => rest;
  assert.deepEqual(unchanged(chosen), unchanged(templateChoice));
  assert.deepEqual([chosen.order, chosen.durationMinutes, chosen.questionCount], [2, CHOICE_PART.minutes, CHOICE_PART.questions]);
  assert.equal(first.maxPoints + chosen.maxPoints, MAX_SCORE);
});

test("ngân hàng Tiếng Anh khớp từng nhóm của mẫu: số câu theo nhãn, bộ câu đúng số bộ và cỡ bộ", () => {
  const option = optionOf("ANH");
  const plan = bankPlan(option);

  const expected = {};
  for (const block of option.sections[0].blocks) expected[block.tagCodes[0]] = block.questionCount;
  assert.deepEqual(tally(plan.map((q) => ({ ...q, tag: q.tagCodes[0] })), "tag"), expected);

  for (const block of option.sections[0].blocks) {
    const roots = plan.filter((q) => q.tagCodes[0] === block.tagCodes[0]);
    assert.ok(roots.every((q) => q.type === block.questionType && q.points === block.requiredPointsPerQuestion));
    if (block.questionType === "QUESTION_SET") {
      assert.deepEqual(roots.map((q) => [q.size, q.childType]), Array.from({ length: block.setCount }, () => [block.setSize, block.childAnswerType]));
    }
  }
  assert.equal(units(plan), CHOICE_PART.questions);
  assert.equal(new Set(plan.map((q) => q.key)).size, plan.length);
  assert.equal(tally(plan, "gradeCode").G11, 15);
});

test("ngân hàng Khoa học: mỗi môn đủ đúng 17 câu theo từng nhóm và đúng từng ô ma trận lớp, độ khó bắt buộc", () => {
  const option = optionOf("SCIENCE");
  const plan = bankPlan(option);
  assert.deepEqual(option.sections.map((s) => s.subjectCode), ["LY", "HOA", "SINH", "SU", "DIA"]);

  for (const section of option.sections) {
    const own = plan.filter((q) => q.subjectCode === section.subjectCode);
    assert.equal(units(own), section.questionCount);
    assert.equal(units(own), Math.max(...option.countsByPick));
    assert.deepEqual(tally(own, "gradeCode"), Object.fromEntries(section.matrix.byGrade.map((v) => [v.code, v.value])));
    assert.deepEqual(tally(own, "difficultyCode"), Object.fromEntries(section.matrix.byDifficulty.map((v) => [v.code, v.value])));
    for (const block of section.blocks) {
      const roots = own.filter((q) => q.type === block.questionType);
      assert.ok(roots.every((q) => q.points === block.requiredPointsPerQuestion && q.tagCodes.length === 0));
      if (block.questionType === "QUESTION_SET") {
        assert.deepEqual(roots.map((q) => [q.size, q.childType]), Array.from({ length: block.setCount }, () => [block.setSize, block.childAnswerType]));
      } else {
        assert.equal(roots.length, block.questionCount);
      }
    }
    assert.equal(new Set(own.map((q) => q.key)).size, own.length);
  }
});

test("tổ hợp 3/5 môn Khoa học khai sẵn cho k6 khớp mẫu: 10 tổ hợp, không trùng, theo thứ tự môn của mẫu", () => {
  const option = optionOf("SCIENCE");
  assert.deepEqual(SCIENCE.subjects, option.sections.map((s) => s.subjectCode));
  assert.equal(SCIENCE.choose, option.chooseSubjects);
  const combos = combinations(SCIENCE.subjects, SCIENCE.choose);
  assert.equal(combos.length, 10);
  assert.equal(new Set(combos.map((c) => c.join())).size, 10);
  assert.deepEqual([combos[0], combos[9]], [["LY", "HOA", "SINH"], ["SINH", "SU", "DIA"]]);
});

test("giữ id của mẫu và áp lại lên chính kết quả thì không đổi (chạy lại công cụ không lệch cấu trúc)", () => {
  const template = hsaFullTemplate();
  const once = shapeStructure(template, firstLeafId);

  assert.equal(once[0].id, template[0].id);
  assert.equal(once[1].id, template[2].id);
  assert.equal(once[0].sections[0].blocks[0].id, template[0].sections[0].blocks[0].id);
  assert.deepEqual(shapeStructure(once, firstLeafId), once);
});
