import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { ADMIN_URL, adminApi, loginAdmin, RUN_ID, type AdminApi } from "./helpers/editor-qa";
import { applyMatrixCookies, expectMatrixClean, launchMatrixBrowser, matrixCells, openMatrixContext } from "./helpers/visual-matrix";
import { allSections, getStructure, saveStructureInUi, SCENARIO_TIMEOUT_MS, type StructurePart } from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);

const openedApis: AdminApi[] = [];
async function openAdmin(): Promise<AdminApi> {
  const admin = await adminApi();
  openedApis.push(admin);
  return admin;
}
test.afterEach(async () => {
  for (const admin of openedApis.splice(0)) await admin.api.dispose();
});

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = resolve(HERE, "../..");
const TSA_KIND_ITEM_ID = "00000000-0000-7000-8400-000000000110";

const CONFLICT_TEXT =
  "Bài thi vừa được người khác sửa. Tải lại trang để xem bản mới nhất; thay đổi chưa lưu của bạn vẫn còn trên màn hình.";
const SAVE_ERROR_TEXT = "Không lưu được cấu trúc. Thay đổi vẫn còn trên màn hình; thử lại sau.";

interface FixtureBlock {
  id: string;
  name: string;
  questionCount?: number;
  [key: string]: unknown;
}

interface FixtureSection {
  id: string;
  subjectCode: string;
  questionCount?: number;
  blocks?: FixtureBlock[];
  [key: string]: unknown;
}

interface FixturePart extends StructurePart {
  questionCountOnPaper?: number;
  questionCountRequired?: number;
  sections?: FixtureSection[];
}

interface FixtureTemplate {
  code: string;
  scope: "FULL" | "PART" | "SUBJECT";
  partCode?: string | null;
  subjectCode?: string | null;
  maxScore?: number | null;
  structure: { parts: FixturePart[] };
}

interface CatalogItem {
  id: string;
  code: string;
  nameVi: string;
  nameEn: string;
  version: number;
}

function loadTsaFixtureTemplate(code: string): FixtureTemplate {
  const file = resolve(REPO_ROOT, "apps/web-admin/src/features/exams/__tests__/fixtures/exam-templates-tsa.json");
  const raw = JSON.parse(readFileSync(file, "utf8")) as { templates: FixtureTemplate[] };
  const found = raw.templates.find((item) => item.code === code);
  if (!found) throw new Error(`Missing TSA fixture template: ${code}`);
  return structuredClone(found);
}

/** Phần Toán 40 dòng vị trí vượt trần 30 dòng chung của máy chủ trước T6; thay bằng bốn dòng tỷ lệ của mẫu môn Toán. */
function useShortMathRows(parts: FixturePart[]): void {
  const short = loadTsaFixtureTemplate("TSA_SUBJECT_TOAN").structure.parts[0]!.sections![0]!;
  const section = parts[0]!.sections![0]!;
  parts[0]!.sections = [{ ...short, id: section.id, questionCount: section.questionCount }];
}

async function createTsaExam(
  admin: AdminApi,
  templateCode: string,
  options: {
    suffix: string;
    name: string;
    maxScore?: number | null;
    mutateParts?: (parts: FixturePart[]) => void;
  },
): Promise<{ id: string; revision: number; parts: FixturePart[]; firstSectionId: string }> {
  const template = loadTsaFixtureTemplate(templateCode);
  const parts = template.structure.parts;
  options.mutateParts?.(parts);

  const created = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": crypto.randomUUID() },
    data: {
      code: `TSA-${options.suffix}-${RUN_ID}`.toUpperCase(),
      name: options.name,
      kind: "TSA",
      scope: template.scope,
      ...(template.partCode ? { partCode: template.partCode } : {}),
      ...(template.subjectCode ? { subjectCode: template.subjectCode } : {}),
      buildMode: "STANDARD",
      durationMinutes: null,
      maxScore: options.maxScore ?? template.maxScore ?? 100,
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
  const firstSection = allSections(saved)[0];
  expect(firstSection?.id).toBeTruthy();
  return { id, revision: saved.revision, parts: saved.parts as FixturePart[], firstSectionId: firstSection!.id };
}

async function editFirstRowName(page: Page, examId: string, sectionId: string, suffix: string): Promise<string> {
  await page.goto(`${ADMIN_URL}/exams/${examId}/structure?section=${sectionId}`);
  const rows = page.locator("[data-form-row]");
  await expect(rows.first()).toBeVisible();
  await rows.first().getByRole("button", { name: /^Sửa dòng/ }).click();
  const nameInput = page.getByRole("textbox", { name: /^Tên nhóm/ });
  const nextName = `${await nameInput.inputValue()} ${suffix}`;
  await nameInput.fill(nextName);
  await expect(page.getByText("Có thay đổi chưa lưu")).toBeVisible();
  return nextName;
}

async function fetchTsaCatalogItem(api: APIRequestContext, headers: Record<string, string>): Promise<CatalogItem> {
  const response = await api.get(`${ADMIN_URL}/api/v1/admin/catalog/items/${TSA_KIND_ITEM_ID}`, { headers });
  expect(response.status(), await response.text()).toBe(200);
  const item = (await response.json()) as CatalogItem;
  expect(item.code).toBe("TSA");
  return item;
}

async function waitForSettled(page: Page): Promise<void> {
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0, { timeout: 20_000 });
  await expect(page.locator(".animate-pulse")).toHaveCount(0, { timeout: 20_000 });
  await page.evaluate(() => document.fonts.ready);
}

test.describe("TSA AC-4: xử lý lỗi 500 / 412 / mất phản hồi khi lưu cấu trúc", () => {
  test("lỗi 500 giữ thay đổi đã nhập trên màn hình; bấm Lưu lần 2 thành công", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, firstSectionId } = await createTsaExam(admin, "TSA_SUBJECT_TOAN", {
      suffix: "AC4-500",
      name: `TSA AC4 500 ${RUN_ID}`,
    });

    let failOnce = true;
    await page.route(`**/api/v1/admin/exams/${id}/structure`, async (route) => {
      if (route.request().method() === "PUT" && failOnce) {
        failOnce = false;
        await route.fulfill({
          status: 500,
          contentType: "application/json",
          body: JSON.stringify({ code: "INTERNAL_ERROR", message: "Simulated save error" }),
        });
        return;
      }
      await route.continue();
    });

    const editedName = await editFirstRowName(page, id, firstSectionId, "500-retry");
    await page.getByRole("button", { name: "Tiếp tục: Thông tin bán", exact: true }).click();

    await expect(page.getByText(SAVE_ERROR_TEXT).first()).toBeVisible();
    await expect(page.getByRole("textbox", { name: /^Tên nhóm/ })).toHaveValue(editedName);
    await expect(page.getByText("Có thay đổi chưa lưu")).toBeVisible();

    await saveStructureInUi(page, id);
    const saved = await getStructure(admin, id);
    expect(allSections(saved)[0]?.blocks?.[0]?.name).toBe(editedName);
  });

  test("xung đột 412 hiện cảnh báo xung đột, giữ thay đổi và không ghi đè im lặng", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, firstSectionId } = await createTsaExam(admin, "TSA_SUBJECT_TOAN", {
      suffix: "AC4-412",
      name: `TSA AC4 412 ${RUN_ID}`,
    });

    await page.route(`**/api/v1/admin/exams/${id}/structure`, async (route) => {
      if (route.request().method() === "PUT") {
        await route.fulfill({
          status: 412,
          contentType: "application/json",
          body: JSON.stringify({ code: "PRECONDITION_FAILED", message: "Stale revision" }),
        });
        return;
      }
      await route.continue();
    });

    const editedName = await editFirstRowName(page, id, firstSectionId, "412-conflict");
    await page.getByRole("button", { name: "Tiếp tục: Thông tin bán", exact: true }).click();

    await expect(page.getByText(CONFLICT_TEXT).first()).toBeVisible();
    await expect(page.getByRole("textbox", { name: /^Tên nhóm/ })).toHaveValue(editedName);
    await expect(page.getByText("Có thay đổi chưa lưu")).toBeVisible();
  });

  test("mất phản hồi sau khi máy chủ tăng revision -> thử lưu lại bị 412 thật và hiện cảnh báo", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, firstSectionId } = await createTsaExam(admin, "TSA_SUBJECT_TOAN", {
      suffix: "AC4-LOST",
      name: `TSA AC4 LOST ${RUN_ID}`,
    });

    let dropFirstPut = true;
    await page.route(`**/api/v1/admin/exams/${id}/structure`, async (route) => {
      if (route.request().method() === "PUT" && dropFirstPut) {
        dropFirstPut = false;
        await route.fetch();
        await route.abort("failed");
        return;
      }
      await route.continue();
    });

    const editedName = await editFirstRowName(page, id, firstSectionId, "lost-reply");
    const saveButton = page.getByRole("button", { name: "Tiếp tục: Thông tin bán", exact: true });
    await saveButton.click();

    await expect(page.getByText(SAVE_ERROR_TEXT).first()).toBeVisible();
    await expect(page.getByRole("textbox", { name: /^Tên nhóm/ })).toHaveValue(editedName);

    const [retryResponse] = await Promise.all([
      page.waitForResponse((item) => item.url().endsWith(`/exams/${id}/structure`) && item.request().method() === "PUT"),
      saveButton.click(),
    ]);
    expect(retryResponse.status()).toBe(412);
    await expect(page.getByText(CONFLICT_TEXT).first()).toBeVisible();
    await expect(page.getByRole("textbox", { name: /^Tên nhóm/ })).toHaveValue(editedName);
  });
});

test("TSA AC-8: bước 1 hiện số thực của bài thi FULL (99/145) và SUBJECT_HOA (13/20/13)", async ({ context, page }) => {
  await loginAdmin(context, "vi");
  const admin = await openAdmin();

  const fullExam = await createTsaExam(admin, "TSA_FULL", {
    suffix: "AC8-FULL",
    name: `TSA FULL 99 ${RUN_ID}`,
    maxScore: 99,
    mutateParts: (parts) => {
      const mathPart = parts[0]!;
      mathPart.questionCount = 39;
      mathPart.questionCountOnPaper = 39;
      mathPart.questionCountRequired = 39;
      mathPart.durationMinutes = 55;
      mathPart.maxPoints = 39;
      useShortMathRows(parts);
      mathPart.sections![0]!.questionCount = 39;
    },
  });

  await page.goto(`${ADMIN_URL}/exams/${fullExam.id}`);
  await expect(page.getByRole("textbox", { name: "Số câu của Tư duy Toán học" })).toHaveValue("39");
  await expect(page.getByRole("textbox", { name: "Thời lượng của Tư duy Toán học" })).toHaveValue("55");
  await expect(page.getByRole("textbox", { name: "Điểm của Tư duy Toán học" })).toHaveValue("39");
  const summary = page.getByRole("region", { name: "Tóm tắt" });
  await expect(summary).toContainText("99");
  await expect(summary).toContainText("145 phút");
  await expect(summary).not.toContainText("150 phút");

  const hoaExam = await createTsaExam(admin, "TSA_SUBJECT_HOA", {
    suffix: "AC8-HOA",
    name: `TSA HOA 13 ${RUN_ID}`,
    maxScore: 13,
    mutateParts: (parts) => {
      parts[0]!.durationMinutes = 20;
    },
  });

  await page.goto(`${ADMIN_URL}/exams/${hoaExam.id}`);
  await expect(page.getByRole("textbox", { name: "Số câu của Hóa học" })).toHaveValue("13");
  await expect(page.getByRole("textbox", { name: "Thời lượng của Hóa học" })).toHaveValue("20");
  await expect(page.getByRole("textbox", { name: "Điểm của Hóa học" })).toHaveValue("13");
  await expect(summary).toContainText("13");
  await expect(summary).toContainText("20 phút");
});

test("TSA AC-9: đổi tên TSA trong danh mục cập nhật bước 1 và danh sách bài thi rồi hoàn trả", async ({ context, page }) => {
  await loginAdmin(context, "vi");
  const admin = await openAdmin();
  const original = await fetchTsaCatalogItem(admin.api, admin.headers);
  const renamedVi = `Đánh giá tư duy TSA E2E ${RUN_ID}`;
  const renamedEn = `HUST TSA E2E ${RUN_ID}`;

  await createTsaExam(admin, "TSA_SUBJECT_TOAN", {
    suffix: "AC9",
    name: `TSA Catalog Check ${RUN_ID}`,
  });

  try {
    const patched = await admin.api.patch(`${ADMIN_URL}/api/v1/admin/catalog/items/${original.id}`, {
      headers: admin.headers,
      data: { nameVi: renamedVi, nameEn: renamedEn, version: original.version },
    });
    expect(patched.status(), await patched.text()).toBe(200);

    await page.goto(`${ADMIN_URL}/exams/new`);
    const kindCombo = page.getByRole("combobox", { name: /^Kỳ thi/ });
    await kindCombo.click();
    await page.getByRole("option", { name: renamedVi }).click();
    await expect(page.getByRole("region", { name: "Tóm tắt" })).toContainText(renamedVi);

    // Cột Kỳ thi của danh sách ẩn khi khung hẹp hơn 66rem (exam-list-view.tsx), nên kiểm ở khổ 1440.
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto(`${ADMIN_URL}/exams`);
    await page.getByRole("combobox", { name: "Kỳ thi", exact: true }).click();
    await expect(page.getByRole("option", { name: renamedVi, exact: true })).toBeVisible();
    await expect(page.getByRole("option", { name: original.nameVi, exact: true })).toHaveCount(0);
    await expect(page.getByRole("option", { name: "TSA", exact: true })).toHaveCount(0);
    await page.getByRole("option", { name: renamedVi, exact: true }).click();

    const row = page
      .getByRole("table", { name: "Danh sách bài thi" })
      .getByRole("row")
      .filter({ hasText: `TSA Catalog Check ${RUN_ID}` });
    await expect(row.locator('[data-col="kind"]').filter({ hasText: renamedVi })).toBeVisible();
  } finally {
    const latest = await fetchTsaCatalogItem(admin.api, admin.headers);
    const restored = await admin.api.patch(`${ADMIN_URL}/api/v1/admin/catalog/items/${latest.id}`, {
      headers: admin.headers,
      data: { nameVi: original.nameVi, nameEn: original.nameEn, version: latest.version },
    });
    expect(restored.status(), await restored.text()).toBe(200);
  }
});

test("TSA ma trận ảnh màn hình 8 ô: Bước 1 và trang môn cấu trúc DS", async () => {
  const admin = await openAdmin();
  const examCode = `TSA-VIS-${RUN_ID}`.toUpperCase();
  const { id, firstSectionId } = await createTsaExam(admin, "TSA_FULL", {
    suffix: "VIS",
    name: `TSA Visual ${RUN_ID}`,
    mutateParts: useShortMathRows,
  });

  const browser = await launchMatrixBrowser();
  const allowLanguage = [new RegExp(`^${examCode}$`, "i"), /^TSA\b/i];
  const elementOverflow = {
    scope: "main",
    allowAccessibleScroller: true,
    ignore: "pre,input,textarea,select,.katex-display,nav ul.overflow-x-auto",
  };

  const failures: string[] = [];
  try {
    for (const cell of matrixCells()) {
      const context = await openMatrixContext(browser, cell, ADMIN_URL);
      try {
        await loginAdmin(context, cell.lang);
        await applyMatrixCookies(context, cell, ADMIN_URL);
        const page = await context.newPage();
        await page.emulateMedia({ reducedMotion: "reduce" });

        await page.goto(`${ADMIN_URL}/exams/${id}`);
        await expect(page.getByRole("heading", { level: 1 })).toBeVisible({ timeout: 20_000 });
        await waitForSettled(page);
        await expectMatrixClean(page, "tsa-step1", cell, { allowLanguage, elementOverflow }).catch((error: Error) => failures.push(error.message));

        await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${firstSectionId}`);
        await expect(page.locator("[data-form-row]").first()).toBeVisible({ timeout: 20_000 });
        await waitForSettled(page);
        await expectMatrixClean(page, "tsa-subject", cell, { allowLanguage, elementOverflow }).catch((error: Error) => failures.push(error.message));
      } finally {
        await context.close();
      }
    }
  } finally {
    await browser.close();
  }
  expect(failures, "mọi ô của ma trận phải sạch").toEqual([]);
});
