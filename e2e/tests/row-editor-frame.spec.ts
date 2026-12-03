import { expect, test, type Browser, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { ADMIN_URL, adminApi, loginAdmin, RUN_ID, type AdminApi } from "./helpers/editor-qa";
import { applyMatrixCookies, cellLabel, expectMatrixClean, launchMatrixBrowser, matrixCells, openMatrixContext } from "./helpers/visual-matrix";
import { allSections, getStructure, SCENARIO_TIMEOUT_MS } from "./helpers/wave-2b";

/**
 * UNI-3007 (QA1-D3): biểu mẫu "Sửa dòng" mở trong bảng dòng lấy câu phải nằm gọn trong phần nhìn thấy của khung, ở
 * 1280 và 390, dù bảng ngoài đang cuộn tới đâu; bảng con rộng trong biểu mẫu tự cuộn trong khung của nó và có dòng
 * nhắc cuộn khi tràn. `auditElementOverflow` coi khung bảng là vùng cuộn hợp lệ nên không thấy lỗi này: đo hình học.
 */

test.setTimeout(SCENARIO_TIMEOUT_MS);

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = resolve(HERE, "../..");
const EDIT_ROW = /^(Sửa dòng|Edit row)/;
const VIEWPORTS = [
  { width: 1280, height: 900 },
  { width: 390, height: 844 },
] as const;
const ELEMENT_OVERFLOW = { scope: "main", allowAccessibleScroller: true, ignore: "pre,input,textarea,select,nav ul.overflow-x-auto" };

interface Block {
  id: string;
  name: string;
  childConditions?: Array<{ label?: string }>;
  [key: string]: unknown;
}

interface Section {
  id: string;
  subjectCode: string;
  blocks?: Block[];
  topicMatrix?: Array<{ name: string; unresolved?: Array<{ name: string }> }>;
  mapidRules?: Array<{ unresolved?: Array<{ name: string }> }>;
  [key: string]: unknown;
}

interface Part {
  name?: string;
  sections?: Section[];
  [key: string]: unknown;
}

interface Scenario {
  id: string;
  sectionId: string;
}

const openedApis: AdminApi[] = [];
async function openAdmin(): Promise<AdminApi> {
  const admin = await adminApi();
  openedApis.push(admin);
  return admin;
}
test.afterEach(async () => {
  for (const admin of openedApis.splice(0)) await admin.api.dispose();
});

async function createExam(admin: AdminApi, data: Record<string, unknown>): Promise<string> {
  const created = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": crypto.randomUUID() },
    data: { buildMode: "STANDARD", ...data },
  });
  expect(created.status(), await created.text()).toBe(201);
  const { id } = (await created.json()) as { id: string };
  return id;
}

async function putParts(admin: AdminApi, id: string, parts: Part[]): Promise<void> {
  const current = await getStructure(admin, id);
  const updated = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${id}/structure`, {
    headers: admin.headers,
    data: { parts, examQuotas: current.examQuotas ?? [], expectedRevision: current.revision },
  });
  expect(updated.status(), await updated.text()).toBe(200);
}

async function sectionOf(admin: AdminApi, id: string, subjectCode: string): Promise<Scenario> {
  const section = allSections(await getStructure(admin, id)).find((item) => item.subjectCode === subjectCode);
  expect(section?.blocks?.[0]?.id, `môn ${subjectCode} có dòng lấy câu`).toBeTruthy();
  return { id, sectionId: section!.id };
}

/** Bài Đọc hiểu một dòng 2 × 10 có đủ 10 điều kiện vị trí (mẫu `TSA_PART_READING` như `tsa-reading-form`), tên dữ liệu tiếng Anh. */
async function createReading(admin: AdminApi): Promise<Scenario> {
  const file = resolve(REPO_ROOT, "apps/web-admin/src/features/exams/__tests__/fixtures/exam-templates-tsa.json");
  const raw = JSON.parse(readFileSync(file, "utf8")) as { templates: Array<{ code: string; maxScore?: number | null; partCode?: string | null; structure: { parts: Part[] } }> };
  const template = structuredClone(raw.templates.find((item) => item.code === "TSA_PART_READING")!);
  const parts = template.structure.parts;
  const part = parts[0]!;
  const section = part.sections![0]!;
  part.name = "TSA Reading";
  section.blocks![0]!.name = "TSA Passage";
  section.blocks![0]!.childConditions?.forEach((condition, index) => {
    condition.label = `Skill ${index + 1}`;
  });
  section.mapidRules?.forEach((rule) => rule.unresolved?.forEach((node) => (node.name = "TSA Source")));
  const id = await createExam(admin, {
    code: `TSA-RF-RD-${RUN_ID}`.toUpperCase().slice(0, 30),
    name: `TSA Row frame reading ${RUN_ID}`,
    kind: "TSA",
    scope: "PART",
    ...(template.partCode ? { partCode: template.partCode } : {}),
    durationMinutes: null,
    maxScore: template.maxScore ?? 20,
  });
  await putParts(admin, id, parts);
  return sectionOf(admin, id, "VAN");
}

/** Bài Hóa học TSA (dòng chùm trong khoảng), tên dữ liệu tiếng Anh như ca ma trận của `tsa-science-form`. */
async function createScience(admin: AdminApi): Promise<Scenario> {
  const id = await createExam(admin, {
    code: `TSA-RF-SCI-${RUN_ID}`.toUpperCase().slice(0, 30),
    name: `TSA Row frame science ${RUN_ID}`,
    kind: "TSA",
    scope: "SUBJECT",
    subjectCode: "HOA",
    durationMinutes: null,
    maxScore: 13,
  });
  const parts = structuredClone((await getStructure(admin, id)).parts) as Part[];
  const part = parts[0]!;
  part.name = "TSA Chemistry";
  const section = part.sections!.find((item) => item.subjectCode === "HOA")!;
  section.blocks![0]!.name = "TSA Set";
  section.topicMatrix?.forEach((row, index) => {
    row.name = `TSA-T${index + 1}`;
    row.unresolved?.forEach((node) => (node.name = "TSA Source"));
  });
  await putParts(admin, id, parts);
  return sectionOf(admin, id, "HOA");
}

async function openEditor(page: Page, scenario: Scenario, rowIndex = 0): Promise<void> {
  await page.goto(`${ADMIN_URL}/exams/${scenario.id}/structure?section=${scenario.sectionId}`);
  const row = page.locator("[data-form-row]").nth(rowIndex);
  await expect(row).toBeVisible({ timeout: 20_000 });
  await row.getByRole("button", { name: EDIT_ROW }).click();
  await expect(page.locator("[data-form-row-editor]")).toBeVisible();
}

async function openReadingEditor(page: Page, scenario: Scenario): Promise<void> {
  await openEditor(page, scenario);
  await expect(page.locator("[data-tsa-reading-positions] tbody tr")).toHaveCount(10);
}

/** Như QA1 ca 06: nhập "Số chùm tối đa" vượt giới hạn của môn để biểu mẫu chùm hiện câu lỗi. */
async function openScienceErrorEditor(page: Page, scenario: Scenario): Promise<void> {
  await openEditor(page, scenario);
  const setCountMax = page.locator('[data-tsa-science-row] input[data-set-field="setCountMax"]');
  await setCountMax.fill("4");
  await expect(setCountMax).toHaveAttribute("aria-invalid", "true");
  await expect(page.locator('[data-tsa-science-row] [role="alert"]').first()).toBeVisible();
}

async function waitForSettled(page: Page): Promise<void> {
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0, { timeout: 20_000 });
  await expect(page.locator(".animate-pulse")).toHaveCount(0, { timeout: 20_000 });
  await page.evaluate(() => document.fonts.ready);
}

/**
 * Đo biểu mẫu sửa dòng đang mở ở ba vị trí cuộn của các khung cắt chứa nó (như đang có sau khi bấm "Sửa dòng", cuộn
 * hết về phải, cuộn hết về trái). Phần nhìn thấy = khung nhìn giao với mọi tổ tiên có `overflow-x` khác `visible`.
 * Trường của biểu mẫu (tiêu đề, nhãn, ô nhập, nút, câu lỗi) phải nằm trọn trong đó. Khung cuộn con trong biểu mẫu
 * (bảng 10 vị trí) phải nằm trọn trong đó; ô bên trong nó được phép cuộn trong khung con, nhưng khung con tràn thì
 * dòng nhắc cuộn của nó phải hiện. Trả về danh sách vi phạm, rỗng là đạt; khung để lại ở vị trí cuộn hết về trái.
 */
function auditEditorFrame(page: Page): Promise<string[]> {
  return page.evaluate(() => {
    const editor = document.querySelector<HTMLElement>("[data-form-row-editor]");
    if (!editor) return ["không thấy [data-form-row-editor]"];
    const scrollers: HTMLElement[] = [];
    for (let el = editor.parentElement; el; el = el.parentElement) if (getComputedStyle(el).overflowX !== "visible") scrollers.push(el);
    const visibleBox = () => {
      let left = 0;
      let right = document.documentElement.clientWidth;
      for (const el of scrollers) {
        const rect = el.getBoundingClientRect();
        left = Math.max(left, rect.left + el.clientLeft);
        right = Math.min(right, rect.left + el.clientLeft + el.clientWidth);
      }
      return { left, right };
    };
    const shown = (el: Element) => {
      const rect = el.getBoundingClientRect();
      return rect.width > 1 && rect.height > 1 && el.checkVisibility({ visibilityProperty: true, opacityProperty: false });
    };
    /** Khung cuộn con gần nhất nằm giữa phần tử và biểu mẫu (không tính chính phần tử). */
    const innerScroller = (el: Element): Element | null => {
      for (let node = el.parentElement; node && node !== editor; node = node.parentElement) {
        if (["auto", "scroll"].includes(getComputedStyle(node).overflowX)) return node;
      }
      return null;
    };
    const describe = (el: Element) => {
      const name = el.getAttribute("aria-label") ?? el.getAttribute("data-set-field") ?? (el.textContent ?? "").trim().slice(0, 40);
      return `${el.tagName.toLowerCase()}${name ? ` "${name}"` : ""}`;
    };
    const fields = "h3, h4, label, legend, input, select, textarea, button, [role=combobox], [role=radio], [role=checkbox], [role=switch], [role=alert], [role=region]";

    const findings: string[] = [];
    const audit = (moment: string) => {
      const box = visibleBox();
      const candidates = [editor, ...editor.querySelectorAll(fields)];
      for (const el of candidates) {
        if (el !== editor && innerScroller(el) !== null) continue;
        if (!shown(el)) continue;
        const rect = el.getBoundingClientRect();
        if (rect.left < box.left - 1 || rect.right > box.right + 1) {
          findings.push(`${moment}: ${describe(el)} ${Math.round(rect.left)}–${Math.round(rect.right)} ngoài phần nhìn thấy ${Math.round(box.left)}–${Math.round(box.right)}`);
        }
      }
      for (const region of editor.querySelectorAll<HTMLElement>("[role=region]")) {
        if (!shown(region) || region.scrollWidth - region.clientWidth <= 1) continue;
        const cue = region.parentElement?.querySelector(":scope > p");
        if (!cue || !shown(cue)) findings.push(`${moment}: khung cuộn con ${describe(region)} tràn (${region.scrollWidth} > ${region.clientWidth}) mà không có dòng nhắc cuộn`);
      }
    };

    audit("sau khi mở");
    for (const el of scrollers) el.scrollLeft = el.scrollWidth;
    audit("cuộn hết về phải");
    for (const el of scrollers) el.scrollLeft = 0;
    audit("cuộn hết về trái");
    return findings;
  });
}

/** Bố cục còn đổi sau lần vẽ đầu (đo khung bằng `ResizeObserver`): đo lại tới khi sạch hoặc hết 5 giây, trả lần đo cuối. */
async function editorFrameFindings(page: Page): Promise<string[]> {
  let findings: string[] = [];
  await expect
    .poll(async () => (findings = await auditEditorFrame(page)), { timeout: 5_000 })
    .toEqual([])
    .catch(() => undefined);
  return findings;
}

async function runMatrix(
  browser: Browser,
  screen: string,
  scenario: Scenario,
  open: (page: Page, scenario: Scenario) => Promise<void>,
  allowLanguage: RegExp[],
): Promise<{ geometry: string[]; clean: string[] }> {
  const geometry: string[] = [];
  const clean: string[] = [];
  for (const cell of matrixCells()) {
    const context = await openMatrixContext(browser, cell, ADMIN_URL);
    try {
      await loginAdmin(context, cell.lang);
      await applyMatrixCookies(context, cell, ADMIN_URL);
      const page = await context.newPage();
      await page.emulateMedia({ reducedMotion: "reduce" });
      await open(page, scenario);
      await waitForSettled(page);
      geometry.push(...(await editorFrameFindings(page)).map((finding) => `${screen} ${cellLabel(cell)} ${finding}`));
      await expectMatrixClean(page, screen, cell, { allowLanguage, elementOverflow: ELEMENT_OVERFLOW }).catch((error: Error) => clean.push(error.message));
    } finally {
      await context.close();
    }
  }
  return { geometry, clean };
}

test.describe("UNI-3007 biểu mẫu sửa dòng nằm trong khung đọc được", () => {
  test("Đọc hiểu TSA: ma trận 1280/390 × sáng/tối × vi/en, mọi trường của 'Sửa dòng: Bài đọc' nằm trong khung, bảng 10 vị trí tự cuộn có dòng nhắc", async () => {
    const scenario = await createReading(await openAdmin());
    const browser = await launchMatrixBrowser();
    try {
      const { geometry, clean } = await runMatrix(browser, "row-editor-reading", scenario, openReadingEditor, [/^TSA\b/i, /TSA-RF-RD/i]);
      expect(geometry, "biểu mẫu sửa dòng Đọc hiểu nằm trong phần nhìn thấy của khung").toEqual([]);
      expect(clean, "mọi ô của ma trận sạch tràn trang, tương phản, ngôn ngữ").toEqual([]);
    } finally {
      await browser.close();
    }
  });

  test("Khoa học TSA: ma trận 1280/390 × sáng/tối × vi/en, 'Sửa dòng: Chùm' có câu lỗi số chùm vẫn nằm trong khung", async () => {
    const scenario = await createScience(await openAdmin());
    const browser = await launchMatrixBrowser();
    try {
      const { geometry, clean } = await runMatrix(browser, "row-editor-science-error", scenario, openScienceErrorEditor, [/^TSA\b/i, /TSA-RF-SCI/i]);
      expect(geometry, "biểu mẫu sửa dòng Khoa học nằm trong phần nhìn thấy của khung").toEqual([]);
      expect(clean, "mọi ô của ma trận sạch tràn trang, tương phản, ngôn ngữ").toEqual([]);
    } finally {
      await browser.close();
    }
  });

  test("HSA Văn (trước đợt TSA): biểu mẫu sửa dòng của nhóm 5 nằm trong khung ở 1280 và 390", async ({ browser }) => {
    const admin = await openAdmin();
    const id = await createExam(admin, { code: `HSA-RF-${RUN_ID}`.toUpperCase().slice(0, 30), name: `HSA Row frame ${RUN_ID}`, kind: "HSA", scope: "SUBJECT", subjectCode: "VAN" });
    const scenario = await sectionOf(admin, id, "VAN");
    const geometry: string[] = [];
    for (const viewport of VIEWPORTS) {
      const context = await browser.newContext({ viewport, deviceScaleFactor: 1 });
      try {
        await loginAdmin(context, "vi");
        const page = await context.newPage();
        await openEditor(page, scenario, 4);
        await waitForSettled(page);
        geometry.push(...(await editorFrameFindings(page)).map((finding) => `${viewport.width}: ${finding}`));
      } finally {
        await context.close();
      }
    }
    expect(geometry, "biểu mẫu sửa dòng HSA nằm trong phần nhìn thấy của khung").toEqual([]);
  });
});
