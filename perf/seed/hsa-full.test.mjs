// node --test perf/seed/hsa-full.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { CHOSEN_PART, FIRST_PART, MAX_SCORE, shapeStructure } from "./hsa-full.exam.mjs";

// Mẫu HSA_FULL mà POST /admin/exams nạp cho đề HSA phạm vi FULL (bản mới nhất trong migration).
function hsaFullTemplate() {
  const sql = readFileSync(
    resolve(dirname(fileURLToPath(import.meta.url)), "../../backend/src/main/resources/db/migration/exam/V202611180652__exam_templates_ba_numbers.sql"),
    "utf8",
  );
  const update = sql.slice(0, sql.indexOf("WHERE code = 'HSA_FULL'"));
  const literal = /structure = '((?:[^']|'')*)'/.exec(update.slice(update.lastIndexOf("UPDATE exam.exam_template")))[1];
  return JSON.parse(literal.replace(/''/g, "'")).parts;
}

const leafIds = { first: "leaf-toan", chosen: "leaf-anh" };

test("đề còn phần chung Toán rồi phần tự chọn chỉ có Tiếng Anh, tổng điểm bằng thang điểm của đề", () => {
  const parts = shapeStructure(hsaFullTemplate(), leafIds);
  assert.equal(parts.length, 2);
  const [first, chosen] = parts;
  assert.deepEqual(
    [first.order, first.participation.mode, first.durationMinutes, first.questionCount],
    [1, "ALL", FIRST_PART.minutes, FIRST_PART.questions],
  );
  assert.deepEqual(first.sections.map((s) => [s.subjectCode, s.questionCount, s.blocks.length]), [["TOAN", FIRST_PART.questions, 1]]);
  assert.equal(first.sections[0].blocks[0].questionType, "SINGLE_CHOICE");
  assert.deepEqual(first.sections[0].blocks[0].knowledgeScope.nodeIds, [leafIds.first]);

  assert.deepEqual([chosen.order, chosen.participation, chosen.durationMinutes], [2, { mode: "CHOICE", choose: 1 }, CHOSEN_PART.minutes]);
  assert.deepEqual(chosen.options.map((o) => [o.code, o.kind]), [["ANH", "SUBJECT"]]);
  assert.deepEqual(chosen.options[0].sections[0].blocks[0].knowledgeScope.nodeIds, [leafIds.chosen]);
  assert.equal(first.maxPoints + chosen.maxPoints, MAX_SCORE);
});

test("giữ id của mẫu và áp lại lên chính kết quả thì không đổi (chạy lại công cụ không lệch cấu trúc)", () => {
  const template = hsaFullTemplate();
  const once = shapeStructure(template, leafIds);

  assert.equal(once[0].id, template[0].id);
  assert.equal(once[1].id, template[2].id);
  assert.equal(once[0].sections[0].blocks[0].id, template[0].sections[0].blocks[0].id);
  assert.deepEqual(shapeStructure(once, leafIds), once);
});
