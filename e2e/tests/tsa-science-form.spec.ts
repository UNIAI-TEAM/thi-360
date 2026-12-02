import { expect, test, type Locator, type Page } from "@playwright/test";
import { ADMIN_URL, adminApi, loginAdmin, RUN_ID, type AdminApi } from "./helpers/editor-qa";
import { applyMatrixCookies, expectMatrixClean, launchMatrixBrowser, matrixCells, openMatrixContext } from "./helpers/visual-matrix";
import { allSections, getStructure, SCENARIO_TIMEOUT_MS } from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);

const SAVE_BUTTON = "Tiếp tục: Thông tin bán";

interface ScienceAnswerQuotaItem {
  answerType: string;
  value: number;
  operator?: string;
  answerFormats?: string[];
}

interface ScienceAnswerQuotas {
  unit: string;
  items: ScienceAnswerQuotaItem[];
}

interface TopicMatrixRowWire {
  id: string;
  name: string;
  gradeCode?: string;
  enforcement?: string;
  cells?: Array<{ difficultyCode: string; count: number }>;
  unresolved?: Array<{ code: string; name: string }>;
}

interface ScienceSectionWire {
  id: string;
  subjectCode: string;
  blocks?: Array<{ id?: string; name?: string; [key: string]: unknown }>;
  answerQuotas?: ScienceAnswerQuotas | null;
  topicMatrix?: TopicMatrixRowWire[];
  [key: string]: unknown;
}

interface SciencePartWire {
  id: string;
  name?: string;
  sections?: ScienceSectionWire[];
  [key: string]: unknown;
}

interface StructurePutBody {
  parts: SciencePartWire[];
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

async function createScienceExam(
  admin: AdminApi,
  payload: Record<string, unknown>,
  subjectCode: string,
  suffix: string,
  name: string,
): Promise<{ id: string; sectionId: string; blockId: string }> {
  const created = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": crypto.randomUUID() },
    data: {
      code: `TSA-${suffix}-${RUN_ID}`.toUpperCase().slice(0, 30),
      name,
      buildMode: "STANDARD",
      ...payload,
    },
  });
  expect(created.status(), await created.text()).toBe(201);
  const { id } = (await created.json()) as { id: string };
  const structure = await getStructure(admin, id);
  const section = allSections(structure).find((item) => item.subjectCode === subjectCode);
  const blockId = section?.blocks?.[0]?.id;
  expect(section?.id).toBeTruthy();
  expect(blockId).toBeTruthy();
  return { id, sectionId: section!.id, blockId: blockId! };
}

function countPuts(page: Page, examId: string): () => number {
  let puts = 0;
  page.on("request", (request) => {
    if (request.method() === "PUT" && request.url().endsWith(`/api/v1/admin/exams/${examId}/structure`)) puts += 1;
  });
  return () => puts;
}

async function saveStructureAndCapturePut(page: Page, examId: string): Promise<StructurePutBody> {
  const returnUrl = page.url();
  const [response] = await Promise.all([
    page.waitForResponse(
      (item) => item.request().method() === "PUT" && item.url().endsWith(`/api/v1/admin/exams/${examId}/structure`),
      { timeout: 30_000 },
    ),
    page.getByRole("button", { name: SAVE_BUTTON, exact: true }).click(),
  ]);
  expect(response.status(), await response.text()).toBe(200);
  const body = response.request().postDataJSON() as StructurePutBody;
  await page.waitForURL(new RegExp(`/exams/${examId}/listing`), { timeout: 30_000 });
  await page.goto(returnUrl, { timeout: 45_000 });
  return body;
}

async function openScienceRow(
  page: Page,
  examId: string,
  sectionId: string,
  blockId: string,
): Promise<{ row: Locator; panel: Locator }> {
  await page.goto(`${ADMIN_URL}/exams/${examId}/structure?section=${sectionId}`);
  const row = page.locator(`[data-form-row="${blockId}"]`);
  await expect(row).toBeVisible({ timeout: 20_000 });
  await row.getByRole("button", { name: /^(Sửa dòng|Edit row)/ }).click();
  const panel = page.locator(`[data-tsa-science-row="${blockId}"]`);
  await expect(panel).toBeVisible();
  return { row, panel };
}

async function tabTo(page: Page, target: Locator, key: "Tab" | "Shift+Tab", maxSteps = 20): Promise<void> {
  for (let step = 0; step < maxSteps; step += 1) {
    if (await target.evaluate((el) => el === document.activeElement)) break;
    await page.keyboard.press(key);
  }
  await expect(target).toBeFocused();
}

async function waitForSettled(page: Page): Promise<void> {
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0, { timeout: 20_000 });
  await expect(page.locator(".animate-pulse")).toHaveCount(0, { timeout: 20_000 });
  await page.evaluate(() => document.fonts.ready);
}

test.describe("Form Khoa học TSA (T15)", () => {
  test("AC-2: Hóa học giữ mục Điền định lượng sau sửa và tải lại; Vật lí ngoài giới hạn chùm báo lỗi tại ô và không gửi PUT", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();

    const hoa = await createScienceExam(
      admin,
      { kind: "TSA", scope: "SUBJECT", subjectCode: "HOA", durationMinutes: null, maxScore: 13 },
      "HOA",
      "T15-AC2H",
      `TSA Science AC2 HOA ${RUN_ID}`,
    );
    const hoaPuts = countPuts(page, hoa.id);

    await page.goto(`${ADMIN_URL}/exams/${hoa.id}/structure?section=${hoa.sectionId}`);
    await expect(page.getByTestId("subject-target-input")).toBeVisible({ timeout: 20_000 });
    const quotas = page.locator("[data-tsa-answer-quotas]");
    await expect(quotas).toBeVisible();
    const item = quotas.locator('[data-answer-quota-item="0"]');
    await expect(item.locator("[data-answer-quota-numeric]")).toHaveText("Điền định lượng");
    await expect(item.getByRole("combobox", { name: "Dạng trả lời của mục 1", exact: true })).toHaveText("Trả lời ngắn");
    await expect(item.getByRole("combobox", { name: "Toán tử của mục 1", exact: true })).toHaveText("Ít nhất");
    const valueInput = item.getByRole("textbox", { name: "Số câu của mục 1", exact: true });
    await expect(valueInput).toHaveValue("1");

    const formats = item.getByRole("group", { name: "Định dạng đáp án của mục 1", exact: true });
    for (const label of ["Số nguyên", "Số thập phân", "Phân số"]) {
      await expect(formats.getByRole("checkbox", { name: label, exact: true })).toBeChecked();
    }
    for (const label of ["Văn bản", "Công thức hóa học", "Phương trình hóa học"]) {
      await expect(formats.getByRole("checkbox", { name: label, exact: true })).not.toBeChecked();
    }

    await valueInput.fill("2");
    await saveStructureAndCapturePut(page, hoa.id);
    expect(hoaPuts()).toBe(1);

    await page.reload();
    await expect(quotas).toBeVisible({ timeout: 20_000 });
    const hoaSaved = allSections(await getStructure(admin, hoa.id)).find((section) => section.id === hoa.sectionId) as ScienceSectionWire | undefined;
    expect(hoaSaved?.answerQuotas?.unit).toBe("COUNT");
    expect(hoaSaved?.answerQuotas?.items).toHaveLength(1);
    const savedItem = hoaSaved?.answerQuotas?.items[0];
    expect(savedItem).toMatchObject({ answerType: "SHORT_ANSWER", operator: "AT_LEAST", value: 2 });
    expect([...(savedItem?.answerFormats ?? [])].sort()).toEqual(["DECIMAL", "FRACTION", "INTEGER"]);

    await expect(item.locator("[data-answer-quota-numeric]")).toHaveText("Điền định lượng");
    await expect(item.getByRole("combobox", { name: "Toán tử của mục 1", exact: true })).toHaveText("Ít nhất");
    await expect(valueInput).toHaveValue("2");
    for (const label of ["Số nguyên", "Số thập phân", "Phân số"]) {
      await expect(formats.getByRole("checkbox", { name: label, exact: true })).toBeChecked();
    }

    const ly = await createScienceExam(
      admin,
      { kind: "TSA", scope: "PART", partCode: "SCIENCE", durationMinutes: null, maxScore: 40 },
      "LY",
      "T15-AC2L",
      `TSA Science AC2 LY ${RUN_ID}`,
    );
    const lyPuts = countPuts(page, ly.id);
    const { panel } = await openScienceRow(page, ly.id, ly.sectionId, ly.blockId);
    await expect(page.getByTestId("subject-target-locked")).toBeVisible();

    await panel.getByRole("radio", { name: "Cỡ cố định", exact: true }).click();
    const setCount = panel.locator('input[data-form-field="setCount"]');
    const setSize = panel.locator('input[data-form-field="setSize"]');
    await setCount.fill("4");
    await setSize.fill("4");
    await expect(setCount).toHaveAttribute("aria-invalid", "true");
    await expect(panel.getByRole("alert")).toContainText("Tổng số chùm của môn phải từ 2–3");

    await page.getByRole("button", { name: SAVE_BUTTON, exact: true }).click();
    await page.waitForTimeout(1_000);
    await expect(page).toHaveURL(new RegExp(`/exams/${ly.id}/structure`));
    expect(lyPuts()).toBe(0);
  });

  test("AC-3: Vật lí chuyển dòng Động lượng sang Chỉ đối chiếu, sửa ô độ khó, lưu PUT 200 và tải lại giữ nguyên", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, sectionId } = await createScienceExam(
      admin,
      { kind: "TSA", scope: "SUBJECT", subjectCode: "LY", durationMinutes: null, maxScore: 14 },
      "LY",
      "T15-AC3",
      `TSA Science AC3 ${RUN_ID}`,
    );
    const puts = countPuts(page, id);

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}`);
    const topicMatrix = page.locator("[data-tsa-topic-matrix]");
    await expect(topicMatrix).toBeVisible({ timeout: 20_000 });

    const enforcement = topicMatrix.getByRole("combobox", { name: "Mức của Động lượng", exact: true });
    await expect(enforcement).toHaveText("Bắt buộc");
    await enforcement.click();
    await page.getByRole("option", { name: "Chỉ đối chiếu", exact: true }).click();
    await expect(enforcement).toHaveText("Chỉ đối chiếu");

    const vdCell = topicMatrix.getByRole("textbox", { name: "Vận dụng của Động lượng", exact: true });
    await expect(vdCell).toHaveValue("1");
    await vdCell.fill("2");

    await saveStructureAndCapturePut(page, id);
    expect(puts()).toBe(1);

    await page.reload();
    await expect(topicMatrix).toBeVisible({ timeout: 20_000 });

    const savedSection = allSections(await getStructure(admin, id)).find((section) => section.id === sectionId) as ScienceSectionWire | undefined;
    const savedRow = savedSection?.topicMatrix?.find((row) => row.name === "Động lượng");
    expect(savedRow?.enforcement).toBe("REFERENCE");
    expect(savedRow?.cells).toContainEqual({ difficultyCode: "VD", count: 2 });

    await expect(enforcement).toHaveText("Chỉ đối chiếu");
    await expect(vdCell).toHaveValue("2");
  });

  test("AC-6: Hóa học đổi đơn vị chỉ tiêu dạng sang Tỷ lệ % (Hủy giữ Số câu, Áp dụng lưu PUT 200 và tải lại giữ ≥ 2 câu)", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, sectionId } = await createScienceExam(
      admin,
      { kind: "TSA", scope: "SUBJECT", subjectCode: "HOA", durationMinutes: null, maxScore: 13 },
      "HOA",
      "T15-AC6",
      `TSA Science AC6 ${RUN_ID}`,
    );
    const puts = countPuts(page, id);

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}`);
    const quotas = page.locator("[data-tsa-answer-quotas]");
    await expect(quotas).toBeVisible({ timeout: 20_000 });
    await expect(quotas.getByTestId("answer-quota-unit")).toHaveText("Đơn vị: Số câu");

    const switchButton = quotas.getByRole("button", { name: "Đổi sang Tỷ lệ %", exact: true });
    await switchButton.click();
    const confirm = page.getByRole("dialog", { name: "Đổi danh sách sang Tỷ lệ %?", exact: true });
    await expect(confirm).toBeVisible();
    await confirm.getByRole("button", { name: "Hủy", exact: true }).click();
    await expect(confirm).toBeHidden();
    await expect(quotas.locator("[data-answer-quota-draft]")).toHaveCount(0);
    await expect(quotas.getByTestId("answer-quota-unit")).toHaveText("Đơn vị: Số câu");
    await expect(quotas.getByRole("textbox", { name: "Số câu của mục 1", exact: true })).toHaveValue("1");

    await switchButton.click();
    await expect(confirm).toBeVisible();
    await confirm.getByRole("button", { name: "Đổi đơn vị", exact: true }).click();

    const draft = quotas.locator("[data-answer-quota-draft]");
    await expect(draft).toBeVisible();
    const applyButton = draft.getByRole("button", { name: "Áp dụng", exact: true });
    await expect(applyButton).toBeDisabled();

    await draft.getByRole("textbox", { name: "Tỷ lệ % của mục 1", exact: true }).fill("10");
    await expect(draft.getByTestId("answer-quota-draft-converted")).toHaveText("≥ 2 câu");
    await expect(applyButton).toBeEnabled();
    await applyButton.click();

    await expect(draft).toBeHidden();
    await expect(quotas.getByTestId("answer-quota-unit")).toHaveText("Đơn vị: Tỷ lệ %");
    await expect(quotas.getByTestId("answer-quota-converted")).toHaveText("≥ 2 câu");

    const putBody = await saveStructureAndCapturePut(page, id);
    expect(puts()).toBe(1);
    const putSection = putBody.parts.flatMap((part) => part.sections ?? []).find((section) => section.id === sectionId);
    expect(putSection?.answerQuotas?.unit).toBe("PERCENT");
    expect(putSection?.answerQuotas?.items).toHaveLength(1);
    const putItem = putSection?.answerQuotas?.items[0];
    expect(putItem).toMatchObject({ answerType: "SHORT_ANSWER", operator: "AT_LEAST", value: 10 });
    expect([...(putItem?.answerFormats ?? [])].sort()).toEqual(["DECIMAL", "FRACTION", "INTEGER"]);

    await page.reload();
    await expect(quotas).toBeVisible({ timeout: 20_000 });
    await expect(quotas.getByTestId("answer-quota-unit")).toHaveText("Đơn vị: Tỷ lệ %");
    await expect(quotas.getByTestId("answer-quota-converted")).toHaveText("≥ 2 câu");
    await expect(quotas.getByRole("textbox", { name: "Tỷ lệ % của mục 1", exact: true })).toHaveValue("10");
  });

  test("AC-5: bàn phím Tab tới trình sửa chỉ tiêu dạng và bảng chuyên đề, mở và đóng hộp xác nhận bằng bàn phím", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, sectionId } = await createScienceExam(
      admin,
      { kind: "TSA", scope: "SUBJECT", subjectCode: "HOA", durationMinutes: null, maxScore: 13 },
      "HOA",
      "T15-AC5KB",
      `TSA Science KB ${RUN_ID}`,
    );

    await page.setViewportSize({ width: 1280, height: 900 });
    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}`);

    const quotas = page.locator("[data-tsa-answer-quotas]");
    await expect(quotas).toBeVisible({ timeout: 20_000 });
    await quotas.getByRole("combobox", { name: "Dạng trả lời của mục 1", exact: true }).focus();
    await page.keyboard.press("Tab");
    await expect(quotas.getByRole("combobox", { name: "Toán tử của mục 1", exact: true })).toBeFocused();
    await page.keyboard.press("Tab");
    await expect(quotas.getByRole("textbox", { name: "Số câu của mục 1", exact: true })).toBeFocused();

    const switchButton = quotas.getByRole("button", { name: "Đổi sang Tỷ lệ %", exact: true });
    await tabTo(page, switchButton, "Shift+Tab", 10);
    await page.keyboard.press("Enter");

    const confirm = page.getByRole("dialog", { name: "Đổi danh sách sang Tỷ lệ %?", exact: true });
    await expect(confirm).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(confirm).toBeHidden();
    await expect(switchButton).toBeFocused();

    await page.keyboard.press("Enter");
    await expect(confirm).toBeVisible();
    await tabTo(page, confirm.getByRole("button", { name: "Đổi đơn vị", exact: true }), "Tab", 10);
    await page.keyboard.press("Enter");

    const draft = quotas.locator("[data-answer-quota-draft]");
    await expect(draft).toBeVisible();
    await draft.getByRole("textbox", { name: "Tỷ lệ % của mục 1", exact: true }).focus();
    await tabTo(page, draft.getByRole("button", { name: "Hủy", exact: true }), "Tab", 5);
    await page.keyboard.press("Enter");
    await expect(draft).toBeHidden();
    await expect(switchButton).toBeFocused();

    const topicMatrix = page.locator("[data-tsa-topic-matrix]");
    await expect(topicMatrix).toBeVisible();
    const firstRow = topicMatrix.locator("tr[data-topic-row]").first();
    await firstRow.getByRole("textbox", { name: "Tên chuyên đề ở dòng 1", exact: true }).focus();
    await page.keyboard.press("Tab");
    await expect(firstRow.getByRole("combobox", { name: /^Khối lớp của / })).toBeFocused();
    await tabTo(page, firstRow.getByRole("textbox", { name: /^Nhận biết của / }), "Tab", 15);
    await tabTo(page, firstRow.getByRole("combobox", { name: /^Mức của / }), "Tab", 15);
  });

  test("AC-5: 390 px không tràn ngang ngoài ScrollableTable; vi và en đúng nhãn trình sửa và bảng chuyên đề, không lẫn ngôn ngữ", async () => {
    const admin = await openAdmin();
    const { id, sectionId, blockId } = await createScienceExam(
      admin,
      { kind: "TSA", scope: "SUBJECT", subjectCode: "HOA", durationMinutes: null, maxScore: 13 },
      "HOA",
      "SCI-VIS",
      `TSA Science VIS ${RUN_ID}`,
    );

    const current = await getStructure(admin, id);
    const parts = structuredClone(current.parts) as SciencePartWire[];
    const part = parts[0]!;
    part.name = "TSA Chemistry";
    const section = part.sections!.find((item) => item.id === sectionId)!;
    section.blocks![0]!.name = "TSA Set";
    section.topicMatrix?.forEach((row, index) => {
      row.name = `TSA-T${index + 1}`;
      row.unresolved?.forEach((node) => {
        node.name = "TSA Source";
      });
    });
    const seedPut = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${id}/structure`, {
      headers: admin.headers,
      data: { parts, examQuotas: current.examQuotas ?? [], expectedRevision: current.revision },
    });
    expect(seedPut.status(), await seedPut.text()).toBe(200);

    const browser = await launchMatrixBrowser();
    const allowLanguage = [/^TSA\b/i, /TSA-SCI/i];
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
          await openScienceRow(page, id, sectionId, blockId);
          await waitForSettled(page);

          if (cell.lang === "vi") {
            await expect(page.locator("[data-tsa-answer-quotas] h4")).toHaveText("Chỉ tiêu dạng trả lời");
            await expect(page.locator("[data-tsa-answer-quotas] [data-answer-quota-numeric]")).toHaveText("Điền định lượng");
            await expect(page.getByTestId("answer-quota-unit")).toHaveText("Đơn vị: Số câu");
            await expect(page.locator("[data-tsa-topic-matrix] h3")).toHaveText("Bảng chuyên đề × độ khó");
            await expect(page.locator("[data-tsa-topic-matrix] thead")).toHaveText(/Chuyên đề\s*Khối lớp\s*MAPID\s*Nhận biết\s*Thông hiểu\s*Vận dụng.*Mức/);
          } else {
            await expect(page.locator("[data-tsa-answer-quotas] h4")).toHaveText("Answer type quotas");
            await expect(page.locator("[data-tsa-answer-quotas] [data-answer-quota-numeric]")).toHaveText("Numeric answer");
            await expect(page.getByTestId("answer-quota-unit")).toHaveText("Unit: Questions");
            await expect(page.locator("[data-tsa-topic-matrix] h3")).toHaveText("Topic × difficulty table");
            await expect(page.locator("[data-tsa-topic-matrix] thead")).toHaveText(/Topic\s*Grade\s*MAPID\s*Remembering\s*Understanding\s*Applying.*Level/);
          }

          if (cell.width === 390) {
            const scrollWidth = await page.evaluate(() => document.documentElement.scrollWidth);
            expect(scrollWidth).toBeLessThanOrEqual(390);
            await expect(page.locator('[data-tsa-topic-matrix] [role="region"][tabindex="0"]')).toBeVisible();
          }

          await expectMatrixClean(page, "tsa-science-form", cell, { allowLanguage, elementOverflow }).catch((error: Error) =>
            failures.push(error.message),
          );
        } finally {
          await context.close();
        }
      }
    } finally {
      await browser.close();
    }

    expect(failures, "mọi ô của ma trận phải sạch").toEqual([]);
  });

  test("D-118: mở ?section=<LY>&field=topicMatrix:<rowId> đặt tiêu điểm vào dòng chuyên đề thứ hai", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, sectionId } = await createScienceExam(
      admin,
      { kind: "TSA", scope: "PART", partCode: "SCIENCE", durationMinutes: null, maxScore: 40 },
      "LY",
      "T15-D118",
      `TSA Science D118 ${RUN_ID}`,
    );

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}`);
    const secondRow = page.locator("[data-tsa-topic-matrix] tr[data-topic-row]").nth(1);
    await expect(secondRow).toBeVisible({ timeout: 20_000 });
    const rowId = await secondRow.getAttribute("data-topic-row");
    expect(rowId).toBeTruthy();

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}&field=${encodeURIComponent(`topicMatrix:${rowId!}`)}`);
    const target = page.locator(`tr[data-topic-row="${rowId!}"]`);
    await expect(target.getByRole("textbox", { name: "Tên chuyên đề ở dòng 2" })).toBeFocused({ timeout: 20_000 });
    expect(await target.evaluate((row) => row.contains(document.activeElement))).toBe(true);
  });
});
