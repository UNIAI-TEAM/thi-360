// node --test perf/seed/hsa-full.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { CHOSEN_PART, FIRST_PART, MAX_SCORE, bankPlan, shapeStructure } from "./hsa-full.exam.mjs";

// Mẫu HSA_FULL mà POST /admin/exams nạp cho đề HSA phạm vi FULL. V202611180652 ghi lại toàn bộ cấu trúc; sau đó chỉ
// V202611190100 sửa HSA_FULL, và chỉ sửa chỉ tiêu dạng đáp án của mục Toán (shapeStructure bỏ chỉ tiêu này), nên
// phần tự chọn của bản trong V202611180652 là bản đang chạy.
function hsaFullTemplate() {
  const sql = readFileSync(
    resolve(dirname(fileURLToPath(import.meta.url)), "../../backend/src/main/resources/db/migration/exam/V202611180652__exam_templates_ba_numbers.sql"),
    "utf8",
  );
  const update = sql.slice(0, sql.indexOf("WHERE code = 'HSA_FULL'"));
  const literal = /structure = '((?:[^']|'')*)'/.exec(update.slice(update.lastIndexOf("UPDATE exam.exam_template")))[1];
  return JSON.parse(literal.replace(/''/g, "'")).parts;
}

const firstLeafId = "leaf-toan";

test("phần chung Toán thu nhỏ; phần tự chọn chỉ còn phương án Tiếng Anh, giữ nguyên văn mẫu trừ thời lượng và thứ tự", () => {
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

  assert.deepEqual(chosen.options, [templateChoice.options.find((o) => o.code === "ANH")]);
  assert.equal(chosen.questionCount, CHOSEN_PART.questions);
  const unchanged = ({ durationMinutes, order, options, ...rest }) => rest;
  assert.deepEqual(unchanged(chosen), unchanged(templateChoice));
  assert.deepEqual([chosen.order, chosen.durationMinutes], [2, CHOSEN_PART.minutes]);
  assert.equal(first.maxPoints + chosen.maxPoints, MAX_SCORE);
});

test("ngân hàng Tiếng Anh khớp từng nhóm của mẫu: số câu theo nhãn, bộ câu đúng số bộ và cỡ bộ", () => {
  const option = shapeStructure(hsaFullTemplate(), firstLeafId)[1].options[0];
  const plan = bankPlan(option);

  const unitsByTag = {};
  for (const q of plan) unitsByTag[q.tagCodes[0]] = (unitsByTag[q.tagCodes[0]] ?? 0) + q.size;
  const expected = {};
  for (const block of option.sections[0].blocks) expected[block.tagCodes[0]] = block.questionCount;
  assert.deepEqual(unitsByTag, expected);

  for (const block of option.sections[0].blocks) {
    const roots = plan.filter((q) => q.tagCodes[0] === block.tagCodes[0]);
    assert.ok(roots.every((q) => q.type === block.questionType && q.points === block.requiredPointsPerQuestion));
    if (block.questionType === "QUESTION_SET") {
      assert.deepEqual(roots.map((q) => [q.size, q.childType]), Array.from({ length: block.setCount }, () => [block.setSize, block.childAnswerType]));
    }
  }
  assert.equal(plan.reduce((n, q) => n + q.size, 0), CHOSEN_PART.questions);
  assert.equal(new Set(plan.map((q) => q.key)).size, plan.length);
  assert.equal(plan.filter((q) => q.gradeCode === "G11").reduce((n, q) => n + q.size, 0), 15);
});

test("giữ id của mẫu và áp lại lên chính kết quả thì không đổi (chạy lại công cụ không lệch cấu trúc)", () => {
  const template = hsaFullTemplate();
  const once = shapeStructure(template, firstLeafId);

  assert.equal(once[0].id, template[0].id);
  assert.equal(once[1].id, template[2].id);
  assert.equal(once[0].sections[0].blocks[0].id, template[0].sections[0].blocks[0].id);
  assert.deepEqual(shapeStructure(once, firstLeafId), once);
});
