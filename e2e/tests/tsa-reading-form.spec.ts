import { expect, test, type Locator, type Page, type Response } from "@playwright/test";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { ADMIN_URL, adminApi, loginAdmin, RUN_ID, type AdminApi } from "./helpers/editor-qa";
import { applyMatrixCookies, expectMatrixClean, launchMatrixBrowser, matrixCells, openMatrixContext } from "./helpers/visual-matrix";
import { allSections, getStructure, SCENARIO_TIMEOUT_MS, type StructurePart } from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = resolve(HERE, "../..");
const SAVE = "Tiếp tục: Thông tin bán";

interface ReadingBlock {
  id: string;
  name: string;
  questionCount?: number | null;
  setCount?: number | null;
  setSize?: number | null;
  setCountRange?: { min: number; max: number };
  setSizeRange?: { min: number; max: number };
  childConditions?: Array<{ from: number; to: number; answerType?: string; difficultyCode?: string; label?: string }>;
  [key: string]: unknown;
}

interface ReadingSection {
  id: string;
  subjectCode: string;
  blocks?: ReadingBlock[];
  mapidRules?: Array<{ unresolved?: Array<{ code: string; name: string }>; [key: string]: unknown }>;
  [key: string]: unknown;
}

interface ReadingPart extends StructurePart {
  sections?: ReadingSection[];
}

interface ReadingTemplate {
  code: string;
  scope: "PART";
  partCode?: string | null;
  maxScore?: number | null;
  structure: { parts: ReadingPart[] };
}

const openedApis: AdminApi[] = [];
test.afterEach(async () => {
  for (const admin of openedApis.splice(0)) await admin.api.dispose();
});

/** Mẫu `TSA_PART_READING` dựng tay từ đặc tả (fixture của T9), cùng nội dung với mẫu T8 nạp. */
function readingTemplate(): ReadingTemplate {
  const file = resolve(REPO_ROOT, "apps/web-admin/src/features/exams/__tests__/fixtures/exam-templates-tsa.json");
  const raw = JSON.parse(readFileSync(file, "utf8")) as { templates: ReadingTemplate[] };
  return structuredClone(raw.templates.find((item) => item.code === "TSA_PART_READING")!);
}

async function createReadingExam(
  suffix: string,
  mutate?: (block: ReadingBlock, section: ReadingSection, part: ReadingPart) => void,
  examName = `TSA Đọc hiểu ${suffix} ${RUN_ID}`,
) {
  const admin = await adminApi();
  openedApis.push(admin);
  const template = readingTemplate();
  const parts = template.structure.parts;
  const part = parts[0]!;
  const sectionObj = part.sections![0]!;
  mutate?.(sectionObj.blocks![0]!, sectionObj, part);
  const created = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": crypto.randomUUID() },
    data: {
      code: `TSA-RD-${suffix}-${RUN_ID}`.toUpperCase(),
      name: examName,
      kind: "TSA",
      scope: template.scope,
      ...(template.partCode ? { partCode: template.partCode } : {}),
      buildMode: "STANDARD",
      durationMinutes: null,
      maxScore: template.maxScore ?? 20,
    },
  });
  expect(created.status(), await created.text()).toBe(201);
  const { id } = (await created.json()) as { id: string };
  const current = await getStructure(admin, id);
  const updated = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${id}/structure`, {
    headers: admin.headers,
    data: { parts, examQuotas: current.examQuotas ?? [], expectedRevision: current.revision },
  });
  expect(updated.status(), await updated.text()).toBe(200);
  const saved = await getStructure(admin, id);
  const section = allSections(saved).find((item) => item.subjectCode === "VAN")!;
  const blockId = section.blocks?.[0]?.id;
  expect(blockId, "dòng chùm Đọc hiểu đã lưu").toBeTruthy();
  return { admin, id, sectionId: section.id, blockId: blockId! };
}

const isStructurePut = (examId: string) => (response: Response) =>
  response.request().method() === "PUT" && response.url().endsWith(`/api/v1/admin/exams/${examId}/structure`);

/** Đếm mọi `PUT …/structure` rời trang, kể cả bị máy chủ từ chối: phép kiểm "không gửi PUT" không lọt `PUT` lỗi 4xx/5xx. */
function countPuts(page: Page, examId: string): () => number {
  let puts = 0;
  page.on("request", (request) => {
    if (request.method() === "PUT" && request.url().endsWith(`/api/v1/admin/exams/${examId}/structure`)) puts += 1;
  });
  return () => puts;
}

async function saveAndWaitPut(page: Page, examId: string): Promise<void> {
  const [response] = await Promise.all([
    page.waitForResponse(isStructurePut(examId), { timeout: 20_000 }),
    page.getByRole("button", { name: SAVE, exact: true }).click(),
  ]);
  expect(response.status(), await response.text()).toBe(200);
}

async function tabTo(page: Page, target: Locator, key: "Tab" | "Shift+Tab", maxSteps = 20): Promise<void> {
  for (let step = 0; step < maxSteps; step += 1) {
    if (await target.evaluate((el) => el === document.activeElement)) break;
    await page.keyboard.press(key);
  }
  await expect(target).toBeFocused();
}

async function openRow(page: Page, examId: string, sectionId: string, blockId: string) {
  await page.goto(`${ADMIN_URL}/exams/${examId}/structure?section=${sectionId}`);
  const row = page.locator(`[data-form-row='${blockId}']`);
  await expect(row).toBeVisible({ timeout: 20_000 });
  await row.getByRole("button", { name: /^(Sửa dòng|Edit row)/ }).click();
  const editor = page.locator(`[data-form-row-editor='${blockId}']`);
  await expect(editor).toBeVisible();
  return { row, editor };
}

async function waitForSettled(page: Page): Promise<void> {
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0, { timeout: 20_000 });
  await expect(page.locator(".animate-pulse")).toHaveCount(0, { timeout: 20_000 });
  await page.evaluate(() => document.fonts.ready);
}

test.describe("TSA Đọc hiểu (T14)", () => {
  test("AC-1: một dòng 2 × 10, bảng 10 vị trí, tổng 14/4/2 và 4/8/8; sửa vị trí 10 thì tổng đổi và lưu được", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const { admin, id, sectionId, blockId } = await createReadingExam("AC1");
    const puts = countPuts(page, id);
    const { row, editor } = await openRow(page, id, sectionId, blockId);
    await expect(page.locator("[data-form-row]")).toHaveCount(1);
    await expect(row).toContainText("2 chùm × 10 (20 câu)");
    await expect(page.locator(`[data-tsa-reading-positions='${blockId}'] tbody tr`)).toHaveCount(10);
    await expect(page.locator("[data-tsa-reading-totals-type]")).toHaveText("Theo dạng trả lời: Một đáp án 14 · Đúng/Sai 4 · Kéo thả 2");
    await expect(page.locator("[data-tsa-reading-totals-difficulty]")).toHaveText("Theo độ khó: Nhận biết 4 · Thông hiểu 8 · Vận dụng 8");

    await editor.getByRole("combobox", { name: "Dạng trả lời ở vị trí 10", exact: true }).click();
    await page.getByRole("option", { name: "Một đáp án", exact: true }).click();
    await expect(page.locator("[data-tsa-reading-totals-type]")).toHaveText("Theo dạng trả lời: Một đáp án 16 · Đúng/Sai 4");

    await saveAndWaitPut(page, id);
    expect(puts()).toBe(1);
    const saved = await getStructure(admin, id);
    const block = allSections(saved).find((item) => item.subjectCode === "VAN")!.blocks![0] as unknown as ReadingBlock;
    expect(block.childConditions?.find((condition) => condition.from === 10)).toMatchObject({ answerType: "SINGLE_CHOICE", difficultyCode: "VD", label: "Hoàn thành đoạn tóm tắt" });
  });

  test("AC-3: 2–3 × 3–5 tổng 16 lỗi tại ô tổng, không gửi PUT; 2 bài cỡ 5–7 tổng 12 lưu được, tải lại vẫn vậy", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const { admin, id, sectionId, blockId } = await createReadingExam("AC3", (block) => {
      delete block.childConditions;
      block.setCount = null;
      block.setSize = null;
      block.setCountRange = { min: 2, max: 3 };
      block.setSizeRange = { min: 3, max: 5 };
      block.questionCount = 15;
    });
    const puts = countPuts(page, id);
    const { editor } = await openRow(page, id, sectionId, blockId);
    await expect(editor.getByRole("radio", { name: "Chùm trong khoảng" })).toBeChecked();
    const total = editor.getByRole("textbox", { name: "Tổng số câu con" });
    await total.fill("16");
    await expect(total).toHaveAttribute("aria-invalid", "true");
    await expect(editor.getByText("Tối đa 15 câu với 3 chùm × 5")).toBeVisible();
    await page.getByRole("button", { name: SAVE, exact: true }).click();
    await page.waitForTimeout(1_000);
    expect(puts()).toBe(0);

    await editor.getByRole("textbox", { name: "Số chùm tối đa" }).fill("2");
    await editor.getByRole("textbox", { name: "Cỡ chùm tối thiểu" }).fill("5");
    await editor.getByRole("textbox", { name: "Cỡ chùm tối đa" }).fill("7");
    await total.fill("12");
    await expect(editor.getByRole("alert")).toHaveCount(0);
    await saveAndWaitPut(page, id);
    expect(puts()).toBe(1);

    const saved = await getStructure(admin, id);
    const block = allSections(saved).find((item) => item.subjectCode === "VAN")!.blocks![0] as unknown as ReadingBlock;
    expect(block).toMatchObject({ setCountRange: { min: 2, max: 2 }, setSizeRange: { min: 5, max: 7 }, questionCount: 12 });
    expect(block.setCount ?? null).toBeNull();

    const reopened = await openRow(page, id, sectionId, blockId);
    await expect(reopened.editor.getByRole("textbox", { name: "Tổng số câu con" })).toHaveValue("12");
    await expect(reopened.editor.getByRole("textbox", { name: "Cỡ chùm tối đa" })).toHaveValue("7");
  });

  test("AC-5: bảng vị trí và nút bỏ điều kiện dùng được chỉ bằng bàn phím, tên trợ năng đúng", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const { id, sectionId, blockId } = await createReadingExam("AC5KB");
    const { editor } = await openRow(page, id, sectionId, blockId);

    const skill = editor.getByRole("textbox", { name: "Kỹ năng ở vị trí 1", exact: true });
    await skill.focus();
    await page.keyboard.press("Tab");
    const type = editor.getByRole("combobox", { name: "Dạng trả lời ở vị trí 1", exact: true });
    await expect(type).toBeFocused();
    await page.keyboard.press("Enter");
    await expect(page.getByRole("listbox")).toBeVisible();
    await page.keyboard.press("ArrowDown");
    await page.keyboard.press("ArrowDown");
    await page.keyboard.press("Enter");
    await expect(type).not.toHaveText("Một đáp án");
    await page.keyboard.press("Tab");
    await expect(editor.getByRole("combobox", { name: "Độ khó ở vị trí 1", exact: true })).toBeFocused();

    const removeAll = editor.getByRole("button", { name: "Bỏ mọi điều kiện vị trí", exact: true });
    await tabTo(page, removeAll, "Shift+Tab", 12);
    await page.keyboard.press("Enter");
    const dialog = page.getByRole("dialog", { name: "Bỏ mọi điều kiện vị trí?", exact: true });
    await expect(dialog).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(dialog).toBeHidden();
    await expect(removeAll).toBeFocused();
    await expect(page.locator(`[data-tsa-reading-positions='${blockId}'] tbody tr`)).toHaveCount(10);

    await page.keyboard.press("Enter");
    await expect(dialog).toBeVisible();
    await tabTo(page, dialog.getByRole("button", { name: "Bỏ điều kiện", exact: true }), "Tab", 10);
    await page.keyboard.press("Enter");
    await expect(dialog).toBeHidden();
    await expect(editor.getByRole("button", { name: "Bỏ mọi điều kiện vị trí", exact: true })).toHaveCount(0);

    const fixedRadio = editor.getByRole("radio", { name: "Cỡ cố định" });
    const rangedRadio = editor.getByRole("radio", { name: "Chùm trong khoảng" });
    await fixedRadio.focus();
    await page.keyboard.press("ArrowRight");
    await expect(rangedRadio).toBeFocused();
    await expect(rangedRadio).toBeChecked();
    await expect(editor.locator("[data-tsa-set-fields]")).toBeVisible();
  });

  test("AC-5: ma trận 8 ô (390/1280 × sáng/tối × vi/en) của màn sửa dòng Đọc hiểu sạch tràn, tương phản, ngôn ngữ", async () => {
    const { id, sectionId, blockId } = await createReadingExam(
      "VIS",
      (block, section, part) => {
        part.name = "TSA Reading";
        block.name = "TSA Passage";
        section.mapidRules?.forEach((rule) =>
          rule.unresolved?.forEach((node) => {
            node.name = "TSA Source";
          }),
        );
        block.childConditions?.forEach((condition, index) => {
          condition.label = `Skill ${index + 1}`;
        });
      },
      `TSA VIS ${RUN_ID}`,
    );
    const browser = await launchMatrixBrowser();
    const allowLanguage = [/^TSA\b/i, /TSA-RD-VIS/i];
    const elementOverflow = { scope: "main", allowAccessibleScroller: true, ignore: "pre,input,textarea,select,nav ul.overflow-x-auto" };
    const failures: string[] = [];
    try {
      for (const cell of matrixCells()) {
        const context = await openMatrixContext(browser, cell, ADMIN_URL);
        try {
          await loginAdmin(context, cell.lang);
          await applyMatrixCookies(context, cell, ADMIN_URL);
          const page = await context.newPage();
          await page.emulateMedia({ reducedMotion: "reduce" });
          await openRow(page, id, sectionId, blockId);
          await waitForSettled(page);
          await page.locator(`[data-tsa-reading-positions='${blockId}']`).scrollIntoViewIfNeeded();
          if (cell.lang === "en") {
            await expect(page.locator(`[data-tsa-reading-positions='${blockId}'] thead`)).toHaveText(/Position\s*Skill\s*Answer type\s*Difficulty\s*MAPID\s*Actions/);
          }
          await expectMatrixClean(page, "tsa-reading-row", cell, { allowLanguage, elementOverflow }).catch((error: Error) => failures.push(error.message));
        } finally {
          await context.close();
        }
      }
    } finally {
      await browser.close();
    }
    expect(failures, "mọi ô của ma trận phải sạch").toEqual([]);
  });
});
