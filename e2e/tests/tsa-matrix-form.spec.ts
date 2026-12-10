import { expect, test, type Page } from "@playwright/test";
import { ADMIN_URL, adminApi, loginAdmin, type AdminApi } from "./helpers/editor-qa";
import { allSections, examCode, getStructure, issueCodes, saveStructureInUi, type Structure, type StructureSection } from "./helpers/wave-2b";

test.setTimeout(180_000);

/**
 * UNI-3060 (uniworkos 1764): cả 5 môn TSA (Toán, Đọc hiểu, Lý, Hóa, Sinh) thiết lập như Toán HSA (ma trận dạng câu,
 * khối lớp × độ khó, mặc định Không giới hạn MAPID); Đọc hiểu ẩn Khối lớp và dùng 2 bài đọc × 10 câu con.
 * Bản đã lưu theo cách cũ mở bằng thiết lập đầy đủ, giữ dữ liệu.
 */

const MATRIX_STRUCTURE_HEADING = "Cấu trúc thành phần câu hỏi";

const openedApis: AdminApi[] = [];
async function openAdmin(): Promise<AdminApi> {
  const admin = await adminApi();
  openedApis.push(admin);
  return admin;
}
test.afterEach(async () => {
  for (const admin of openedApis.splice(0)) await admin.api.dispose();
});

async function createTsaExam(admin: AdminApi, data: Record<string, unknown>, prefix: string): Promise<string> {
  const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": crypto.randomUUID() },
    data: { code: examCode(`${prefix}-MT`), name: `TSA ma trận ${prefix}`, kind: "TSA", buildMode: "STANDARD", ...data },
  });
  expect(res.status(), await res.text()).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

function sectionOf(structure: Structure, subjectCode: string): StructureSection {
  const found = allSections(structure).find((section) => section.subjectCode === subjectCode);
  expect(found, `bài không có môn ${subjectCode}`).toBeDefined();
  return found!;
}

const rowCounts = (section: StructureSection) => (section.blocks ?? []).map((block) => [block.name, block.questionType, block.questionCount]);

async function expectMatrixForm(page: Page, options: { hideGrade?: boolean } = {}): Promise<void> {
  await expect(page.locator('[data-form-kind="MATRIX"]')).toBeVisible();
  await expect(page.getByRole("heading", { level: 3, name: MATRIX_STRUCTURE_HEADING })).toBeVisible();
  await expect(page.getByRole("heading", { level: 3, name: options.hideGrade ? "Độ khó" : "Khối lớp và độ khó" })).toBeVisible();
  await expect(page.locator('[data-subject-form="ROWS"]')).toHaveCount(0);
  await expect(page.getByTestId("full-form-notice")).toHaveCount(0);
}

test.describe("TSA: cả 5 môn dùng ma trận như Toán HSA, không mặc định MAPID (UNI-1764)", () => {
  test("Toán: bốn dạng 20/11/7/2, mặc định Không giới hạn MAPID; sửa số câu lưu PUT 200, tải lại giữ, không có dòng vị trí", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const id = await createTsaExam(admin, { scope: "PART", partCode: "MATH" }, "TSA-TOAN");
    const before = sectionOf(await getStructure(admin, id), "TOAN");
    expect(rowCounts(before)).toEqual([
      ["Một lựa chọn", "SINGLE_CHOICE", 20],
      ["Điền đáp án", "SHORT_ANSWER", 11],
      ["Đúng/Sai", "TRUE_FALSE", 7],
      ["Kéo thả", "MATCHING", 2],
    ]);
    expect(before.mapidMode ?? null).toBeNull();
    expect(before.mapidRules ?? []).toEqual([]);

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${before.id}`);
    await expectMatrixForm(page);
    await expect(page.getByTestId("mapid-mode-all")).toBeChecked();
    for (const [name, count] of [["Một lựa chọn", "20"], ["Điền đáp án", "11"], ["Đúng/Sai", "7"], ["Kéo thả", "2"]] as const) {
      await expect(page.getByRole("textbox", { name: `Số câu của ${name}`, exact: true })).toHaveValue(count);
    }

    await page.getByRole("textbox", { name: "Số câu của Một lựa chọn", exact: true }).fill("19");
    await page.getByRole("textbox", { name: "Số câu của Điền đáp án", exact: true }).fill("12");
    await saveStructureInUi(page, id);

    const after = sectionOf(await getStructure(admin, id), "TOAN");
    expect(rowCounts(after).map((row) => row[2])).toEqual([19, 12, 7, 2]);
    expect(after.layoutMode ?? null).toBeNull();
    expect((after.blocks ?? []).some((block) => (block as Record<string, unknown>).positionRow === true)).toBe(false);
    await expectMatrixForm(page);
    await expect(page.getByRole("textbox", { name: "Số câu của Một lựa chọn", exact: true })).toHaveValue("19");
  });

  test("Đọc hiểu (Ngữ văn): dùng form ma trận như Toán HSA, 2 bài đọc × 10 câu con, ẩn Khối lớp, mặc định Không giới hạn MAPID", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const id = await createTsaExam(admin, { scope: "PART", partCode: "READING" }, "TSA-VAN");
    const van = sectionOf(await getStructure(admin, id), "VAN");
    expect((van.blocks ?? []).map((block) => [block.name, block.questionType, block.setCount, block.setSize, block.questionCount])).toEqual([
      ["Bài đọc", "QUESTION_SET", 2, 10, 20],
    ]);
    expect(van.mapidMode ?? null).toBeNull();
    expect(van.mapidRules ?? []).toEqual([]);

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${van.id}`);
    await expectMatrixForm(page, { hideGrade: true });
    await expect(page.getByTestId("mapid-mode-all")).toBeChecked();
    await expect(page.getByRole("textbox", { name: "Số chùm của Bài đọc", exact: true })).toHaveValue("2");
    await expect(page.getByRole("textbox", { name: "Số câu mỗi chùm của Bài đọc", exact: true })).toHaveValue("10");
    await expect(page.getByRole("heading", { level: 4, name: "Khối lớp" })).toHaveCount(0);
    await expect(page.getByRole("heading", { level: 3, name: "Độ khó" })).toBeVisible();
  });

  test("Khoa học: Hóa học có hai dòng chùm 2 × 4 và 1 × 5, lớp 3/5/5, mức độ 3/6/4; mặc định Không giới hạn MAPID", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const id = await createTsaExam(admin, { scope: "SUBJECT", subjectCode: "HOA" }, "TSA-HOA");
    const hoa = sectionOf(await getStructure(admin, id), "HOA");
    expect((hoa.blocks ?? []).map((block) => [block.name, block.setCount, block.setSize])).toEqual([
      ["Chùm 4 câu", 2, 4],
      ["Chùm 5 câu", 1, 5],
    ]);
    expect(hoa.topicMatrix ?? null).toBeNull();
    expect(hoa.mapidMode ?? null).toBeNull();
    expect(hoa.mapidRules ?? []).toEqual([]);

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${hoa.id}`);
    await expectMatrixForm(page);
    await expect(page.getByTestId("mapid-mode-all")).toBeChecked();
    await expect(page.getByRole("textbox", { name: "Số chùm của Chùm 4 câu", exact: true })).toHaveValue("2");
    await expect(page.getByRole("textbox", { name: "Số chùm của Chùm 5 câu", exact: true })).toHaveValue("1");

    const check = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${id}/check`, { headers: admin.headers, data: { scope: "SECTION", sectionId: hoa.id } });
    expect(check.ok(), await check.text()).toBe(true);
    expect(issueCodes(await check.json()).filter((code) => code.startsWith("KIND_") || code.startsWith("SET_") || code === "NUMERIC_ANSWER_REQUIRED")).toEqual([]);
  });

  test("bản Toán đã lưu theo vị trí mở bằng thiết lập đầy đủ kèm thông báo, dữ liệu giữ nguyên", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const id = await createTsaExam(admin, { scope: "PART", partCode: "MATH" }, "TSA-POS");
    const structure = await getStructure(admin, id);
    const math = sectionOf(structure, "TOAN");
    math.layoutMode = "POSITION";
    for (const block of math.blocks ?? []) (block as Record<string, unknown>).positionRow = true;
    const put = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${id}/structure`, {
      headers: admin.headers,
      data: { parts: structure.parts, examQuotas: structure.examQuotas ?? [], expectedRevision: structure.revision },
    });
    expect(put.status(), await put.text()).toBe(200);

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${math.id}`);
    const notice = page.getByTestId("full-form-notice");
    await expect(notice).toBeVisible();
    await expect(notice).toHaveAttribute("data-reason", "KIND_LAYOUT");
    await expect(notice).toContainText("cách thiết lập cũ của TSA");
    await expect(page.locator('[data-form-kind="MATRIX"]')).toHaveCount(0);

    const stored = sectionOf(await getStructure(admin, id), "TOAN");
    expect(stored.layoutMode).toBe("POSITION");
    expect((stored.blocks ?? []).every((block) => (block as Record<string, unknown>).positionRow === true)).toBe(true);
  });
});
