import { expect, test, type Locator, type Page } from "@playwright/test";
import { ADMIN_URL, adminApi, createKnowledgeTree, loginAdmin, RUN_ID, type AdminApi } from "./helpers/editor-qa";
import { auditHorizontalOverflow } from "./helpers/visual-matrix";
import { allSections, getStructure, saveStructureInUi } from "./helpers/wave-2b";

test.setTimeout(180_000);

const openedApis: AdminApi[] = [];
async function openAdmin(): Promise<AdminApi> {
  const admin = await adminApi();
  openedApis.push(admin);
  return admin;
}
test.afterEach(async () => {
  for (const admin of openedApis.splice(0)) await admin.api.dispose();
});

async function createExamFromServerTemplate(
  admin: AdminApi,
  payload: Record<string, unknown>,
  suffix: string,
  name: string,
): Promise<{ id: string; sectionId: string }> {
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
  const section = allSections(structure).find((item) => item.subjectCode === "TOAN");
  expect(section?.id).toBeTruthy();
  return { id, sectionId: section!.id };
}

async function openReferenceBlock(page: Page): Promise<Locator> {
  const ref = page.locator("[data-reference-block]");
  await expect(ref).toBeVisible();
  if ((await ref.getAttribute("open")) === null) {
    await ref.locator("summary").click();
  }
  await expect(ref).toHaveAttribute("open", "");
  return ref;
}

async function openMatrixUnitDraft(ref: Locator, page: Page, targetUnit: "Tỷ lệ %" | "Số câu"): Promise<Locator> {
  const unitGroup = ref.locator('[data-matrix-unit="SUBJECT"]');
  await expect(unitGroup).toBeVisible();
  await unitGroup.getByRole("radio", { name: targetUnit, exact: true }).click();
  const confirm = page.getByRole("dialog", { name: `Đổi ma trận sang ${targetUnit}?` });
  await expect(confirm).toBeVisible();
  await confirm.getByRole("button", { name: "Đổi đơn vị", exact: true }).click();
  const draft = unitGroup.locator("[data-matrix-unit-draft]");
  await expect(draft).toBeVisible();
  return draft;
}

async function fillDraftDimension(
  draft: Locator,
  dimension: "GRADE" | "DIFFICULTY",
  entries: Array<[string, string]>,
): Promise<void> {
  const fieldset = draft.locator(`[data-draft-dimension="${dimension}"]`);
  const prefix = dimension === "GRADE" ? "Khối lớp" : "Độ khó";
  for (const [label, value] of entries) {
    await fieldset.getByRole("textbox", { name: new RegExp(`^${prefix} ${label},`) }).fill(value);
  }
}

async function expectDraftConverted(
  draft: Locator,
  dimension: "GRADE" | "DIFFICULTY",
  entries: Array<[string, string]>,
): Promise<void> {
  const fieldset = draft.locator(`[data-draft-dimension="${dimension}"]`);
  for (const [label, expected] of entries) {
    const row = fieldset.locator("li").filter({ has: draft.page().locator("label", { hasText: new RegExp(`^${label}$`) }) });
    await expect(row.getByTestId("matrix-unit-converted")).toHaveText(expected);
  }
}

test.describe("Form Toán TSA (T13): tỷ lệ, vùng soạn đơn vị, mục tiêu và khả năng dùng", () => {
  test("AC-3: lưu PUT tỷ lệ 42,5 % / 37,5 / 47,5 % / dòng 50 %, tải lại giữ form DS; 37,55 báo lỗi và không lưu", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, sectionId } = await createExamFromServerTemplate(
      admin,
      { kind: "TSA", scope: "SUBJECT", subjectCode: "TOAN", durationMinutes: null, maxScore: 40 },
      "T13-AC3",
      `TSA Math AC3 ${RUN_ID}`,
    );

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}`);
    await expect(page.locator('[data-subject-form="ROWS"]')).toBeVisible();

    const ref = await openReferenceBlock(page);
    const draft = await openMatrixUnitDraft(ref, page, "Tỷ lệ %");
    await fillDraftDimension(draft, "GRADE", [
      ["Lớp 10", "15"],
      ["Lớp 11", "37,5"],
      ["Lớp 12", "47,5"],
    ]);
    await fillDraftDimension(draft, "DIFFICULTY", [
      ["Nhận biết", "10"],
      ["Thông hiểu", "42,5"],
      ["Vận dụng", "35"],
      ["Vận dụng cao", "12,5"],
    ]);

    await expectDraftConverted(draft, "GRADE", [
      ["Lớp 10", "= 6 câu"],
      ["Lớp 11", "= 15 câu"],
      ["Lớp 12", "= 19 câu"],
    ]);
    await expectDraftConverted(draft, "DIFFICULTY", [
      ["Nhận biết", "= 4 câu"],
      ["Thông hiểu", "= 17 câu"],
      ["Vận dụng", "= 14 câu"],
      ["Vận dụng cao", "= 5 câu"],
    ]);
    await draft.getByRole("button", { name: "Áp dụng", exact: true }).click();
    await expect(draft).toBeHidden();

    // Mẫu TSA_SUBJECT_TOAN trong DB thật mở với 4 dòng COUNT (20/11/7/2): đổi sang Tỷ lệ % (D-107, không hộp xác nhận) cho dòng đầu = 50 %.
    const header = page.locator("[data-math-header]");
    await expect(header).toBeVisible();
    await header.getByRole("radio", { name: "Tỷ lệ %", exact: true }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(page.getByTestId("row-percent-status")).toContainText("Tỷ lệ dòng 100 / 100 %");

    await page.locator("[data-form-row]").first().getByRole("button").first().click();
    await expect(page.locator('[data-form-field="questionPercent"] input')).toHaveValue("50");

    await saveStructureInUi(page, id);
    const saved = allSections(await getStructure(admin, id)).find((item) => item.id === sectionId)!;
    expect(saved.matrix?.unit).toBe("PERCENT");
    expect(saved.matrix?.byGrade?.map((item) => item.value)).toEqual([15, 37.5, 47.5]);
    expect(saved.matrix?.byDifficulty?.map((item) => item.value)).toEqual([10, 42.5, 35, 12.5]);
    expect((saved.blocks?.[0] as { questionPercent?: number } | undefined)?.questionPercent).toBe(50);

    await page.reload();
    await expect(page.locator('[data-subject-form="ROWS"]')).toBeVisible();
    await expect(page.getByTestId("full-form-notice")).toHaveCount(0);
    const reloadedRef = await openReferenceBlock(page);
    await expect(reloadedRef.getByRole("textbox", { name: "Khối lớp: Lớp 11, tỷ lệ" })).toHaveValue("37,5");
    await expect(reloadedRef.getByRole("textbox", { name: "Khối lớp: Lớp 12, tỷ lệ" })).toHaveValue("47,5");
    await expect(reloadedRef.getByRole("textbox", { name: "Độ khó: Thông hiểu, tỷ lệ" })).toHaveValue("42,5");

    const revisionBefore = (await getStructure(admin, id)).revision;
    const grade11Cell = reloadedRef.getByRole("textbox", { name: "Khối lớp: Lớp 11, tỷ lệ" });
    await grade11Cell.fill("37,55");
    await expect(reloadedRef.locator("[data-percent-decimals-error]")).toBeVisible();
    await expect(grade11Cell).toHaveAttribute("aria-invalid", "true");

    await page.getByRole("button", { name: "Tiếp tục: Thông tin bán", exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/exams/${id}/structure`));
    expect((await getStructure(admin, id)).revision).toBe(revisionBefore);
  });

  test("AC-4: công tắc đơn vị duy nhất của ma trận môn TSA; Hủy giữ số cũ; R-16 tắt Áp dụng; lưu tải lại giữ %; BCA giữ công tắc inline", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, sectionId } = await createExamFromServerTemplate(
      admin,
      { kind: "TSA", scope: "SUBJECT", subjectCode: "TOAN", durationMinutes: null, maxScore: 40 },
      "T13-AC4",
      `TSA Math AC4 ${RUN_ID}`,
    );

    const initial = await getStructure(admin, id);
    const mutatedParts = structuredClone(initial.parts);
    const targetSection = mutatedParts.flatMap((part) => part.sections ?? []).find((item) => item.id === sectionId)!;
    targetSection.blocks![0]!.matrix = {
      mode: "SEPARATE",
      unit: "COUNT",
      basis: "QUESTION",
      gradeEnforcement: "REQUIRED",
      difficultyEnforcement: "REQUIRED",
      cells: [],
      byGrade: [],
      byDifficulty: [{ code: "TH", value: 5 }],
    };
    const seedPut = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${id}/structure`, {
      headers: admin.headers,
      data: { parts: mutatedParts, examQuotas: initial.examQuotas ?? [], expectedRevision: initial.revision },
    });
    expect(seedPut.status(), await seedPut.text()).toBe(200);

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}`);
    const ref = await openReferenceBlock(page);
    await expect(ref.locator('[data-matrix-unit="SUBJECT"]')).toHaveCount(1);
    await expect(ref.getByRole("group", { name: "Đơn vị nhập" })).toHaveCount(0);

    await ref.locator('[data-matrix-unit="SUBJECT"]').getByRole("radio", { name: "Tỷ lệ %", exact: true }).click();
    const confirmCancel = page.getByRole("dialog", { name: "Đổi ma trận sang Tỷ lệ %?" });
    await confirmCancel.getByRole("button", { name: "Hủy", exact: true }).click();
    await expect(ref.locator("[data-matrix-unit-draft]")).toHaveCount(0);
    await expect(ref.getByRole("textbox", { name: "Độ khó: Thông hiểu, số câu" })).toHaveValue("17");

    let draft = await openMatrixUnitDraft(ref, page, "Tỷ lệ %");
    await expect(draft.getByRole("button", { name: "Áp dụng", exact: true })).toBeDisabled();
    await expect(draft.getByTestId("matrix-unit-breaches")).toContainText("Thông hiểu");

    await fillDraftDimension(draft, "DIFFICULTY", [
      ["Nhận biết", "25"],
      ["Thông hiểu", "10"],
      ["Vận dụng", "52,5"],
      ["Vận dụng cao", "12,5"],
    ]);
    await expect(draft.getByTestId("matrix-unit-breaches")).toContainText("4");
    await expect(draft.getByTestId("matrix-unit-breaches")).toContainText("5");
    await expect(draft.getByRole("button", { name: "Áp dụng", exact: true })).toBeDisabled();
    await draft.getByRole("button", { name: "Hủy", exact: true }).click();
    await expect(ref.getByRole("textbox", { name: "Độ khó: Thông hiểu, số câu" })).toHaveValue("17");

    draft = await openMatrixUnitDraft(ref, page, "Tỷ lệ %");
    await fillDraftDimension(draft, "GRADE", [
      ["Lớp 10", "15"],
      ["Lớp 11", "37,5"],
      ["Lớp 12", "47,5"],
    ]);
    await fillDraftDimension(draft, "DIFFICULTY", [
      ["Nhận biết", "10"],
      ["Thông hiểu", "42,5"],
      ["Vận dụng", "35"],
      ["Vận dụng cao", "12,5"],
    ]);
    await expect(draft.getByTestId("matrix-unit-breaches")).toHaveCount(0);
    const applyButton = draft.getByRole("button", { name: "Áp dụng", exact: true });
    await expect(applyButton).toBeEnabled();
    await applyButton.click();

    await saveStructureInUi(page, id);
    await page.reload();
    await expect(page.locator('[data-subject-form="ROWS"]')).toBeVisible();
    const reloadedRef = await openReferenceBlock(page);
    await expect(reloadedRef.getByRole("textbox", { name: "Độ khó: Thông hiểu, tỷ lệ" })).toHaveValue("42,5");
    expect(allSections(await getStructure(admin, id)).find((item) => item.id === sectionId)?.matrix?.unit).toBe("PERCENT");

    // Bài BCA trên cùng màn cấu trúc: vẫn dùng công tắc inline cũ, không hộp xác nhận hay vùng soạn.
    const bca = await createExamFromServerTemplate(
      admin,
      { kind: "BCA", scope: "SUBJECT", subjectCode: "TOAN", durationMinutes: 60 },
      "T13-BCA",
      `BCA Inline Unit ${RUN_ID}`,
    );
    const bcaInit = await getStructure(admin, bca.id);
    const bcaParts = structuredClone(bcaInit.parts);
    const bcaSection = bcaParts.flatMap((part) => part.sections ?? []).find((item) => item.id === bca.sectionId)!;
    // Đặt ma trận riêng ở nhóm đầu để mở màn mặc định (có công tắc inline của BlockMatrixEditor) giống luồng BCA cũ.
    bcaSection.blocks![0]!.matrix = {
      mode: "SEPARATE",
      unit: "COUNT",
      basis: "QUESTION",
      gradeEnforcement: "REFERENCE",
      difficultyEnforcement: "REFERENCE",
      cells: [],
      byGrade: [],
      byDifficulty: [{ code: "NB", value: 1 }],
    };
    const bcaPut = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${bca.id}/structure`, {
      headers: admin.headers,
      data: { parts: bcaParts, examQuotas: bcaInit.examQuotas ?? [], expectedRevision: bcaInit.revision },
    });
    expect(bcaPut.status(), await bcaPut.text()).toBe(200);

    await page.goto(`${ADMIN_URL}/exams/${bca.id}/structure?section=${bca.sectionId}`);
    const bcaUnitGroup = page.getByRole("group", { name: "Nhập theo", exact: true });
    await expect(bcaUnitGroup).toBeVisible();
    await expect(page.locator("[data-matrix-unit]")).toHaveCount(0);
    await bcaUnitGroup.getByRole("radio", { name: "Tỷ lệ %", exact: true }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(page.locator("[data-matrix-unit-draft]")).toHaveCount(0);
    await expect(bcaUnitGroup.getByRole("radio", { name: "Tỷ lệ %", exact: true })).toBeChecked();
  });

  test("AC-5: đổi mục tiêu 40 -> 10 hai vế (báo lệch phân bố -> sửa 2/3/5, 1/4/4/1, 6/3/1, quy tắc MAPID môn -> lưu sạch)", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const knowledge = await createKnowledgeTree(admin, "TOAN", "AC5-HAMSO");
    const { id, sectionId } = await createExamFromServerTemplate(
      admin,
      { kind: "TSA", scope: "SUBJECT", subjectCode: "TOAN", durationMinutes: null, maxScore: 40 },
      "T13-AC5",
      `TSA Math AC5 ${RUN_ID}`,
    );
    const initial = await getStructure(admin, id);
    const prepParts = structuredClone(initial.parts);
    prepParts[0]!.durationMinutes = 60;
    prepParts[0]!.maxPoints = null;
    const prepPut = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${id}/structure`, {
      headers: admin.headers,
      data: { parts: prepParts, examQuotas: initial.examQuotas ?? [], expectedRevision: initial.revision },
    });
    expect(prepPut.status(), await prepPut.text()).toBe(200);

    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}`);
    const header = page.locator("[data-math-header]");
    await expect(header).toBeVisible();
    const targetInput = page.getByTestId("subject-target-input");
    await targetInput.fill("10");

    const ref = await openReferenceBlock(page);
    await expect(ref.locator('[data-reference-dimension="GRADE"]')).toContainText("Đã khai 40/10 câu");
    await expect(ref.locator('[data-reference-dimension="DIFFICULTY"]')).toContainText("Đã khai 40/10 câu");

    await page.getByRole("button", { name: "Kiểm tra cấu trúc", exact: true }).click();
    const quickCheck = page.getByTestId("structure-quick-check-result");
    await expect(quickCheck).toBeVisible();
    await expect(quickCheck).not.toContainText("Cấu trúc hợp lệ");

    await ref.getByRole("textbox", { name: "Khối lớp: Lớp 10, số câu" }).fill("2");
    await ref.getByRole("textbox", { name: "Khối lớp: Lớp 11, số câu" }).fill("3");
    await ref.getByRole("textbox", { name: "Khối lớp: Lớp 12, số câu" }).fill("5");
    await ref.getByRole("textbox", { name: "Độ khó: Nhận biết, số câu" }).fill("1");
    await ref.getByRole("textbox", { name: "Độ khó: Thông hiểu, số câu" }).fill("4");
    await ref.getByRole("textbox", { name: "Độ khó: Vận dụng, số câu" }).fill("4");
    await ref.getByRole("textbox", { name: "Độ khó: Vận dụng cao, số câu" }).fill("1");

    await page.locator("[data-row-delete]").last().click();
    await expect(page.locator("[data-form-row]")).toHaveCount(3);

    const rowCounts = ["6", "3", "1"];
    for (const [index, value] of rowCounts.entries()) {
      await page.locator("[data-form-row]").nth(index).getByRole("button").first().click();
      const editor = page.locator("[data-form-row-editor]");
      await expect(editor).toBeVisible();
      await editor.locator('input[data-form-field="COUNT"]').fill(value);
      await editor.getByRole("button", { name: "Về danh sách", exact: true }).click();
    }

    // D-107: đổi đơn vị dòng giữa Số câu và Tỷ lệ % tính thẳng theo mục tiêu, không mở hộp xác nhận.
    await header.getByRole("radio", { name: "Tỷ lệ %", exact: true }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(page.getByTestId("row-percent-status")).toContainText("Tỷ lệ dòng 100 / 100 %");
    await header.getByRole("radio", { name: "Số câu", exact: true }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);

    const matrixModeRadio = page.getByTestId("mapid-mode-matrix");
    if (!(await matrixModeRadio.isChecked())) await matrixModeRadio.check();
    await page.getByTestId("mapid-rule-add").click();
    const ruleDialog = page.getByRole("dialog", { name: "Thêm quy tắc" });
    await ruleDialog.getByTestId("mapid-rule-type-SOURCE").click();
    await ruleDialog.getByTestId("mapid-rule-mapid-picker").click();
    const picker = page.getByRole("dialog", { name: /Chọn kiến thức/ });
    await picker.getByPlaceholder("Tìm theo mã hoặc tên").fill(knowledge.leafCode);
    const leafCheckbox = picker.getByRole("checkbox", { name: new RegExp(`^${knowledge.leafCode} `) });
    await expect(leafCheckbox).toHaveCount(1);
    await leafCheckbox.check();
    await picker.getByRole("button", { name: /^Áp dụng/ }).click();
    await expect(picker).toBeHidden();
    await ruleDialog.getByTestId("mapid-rule-save").click();
    await expect(ruleDialog).toBeHidden();

    await page.getByRole("button", { name: "Kiểm tra cấu trúc", exact: true }).click();
    await expect(page.getByTestId("structure-quick-check-result")).toContainText("Cấu trúc hợp lệ");

    await saveStructureInUi(page, id);
    const saved = allSections(await getStructure(admin, id)).find((item) => item.id === sectionId)!;
    expect(saved.questionCount).toBe(10);
    expect(saved.blocks).toHaveLength(3);
    expect(saved.blocks?.map((item) => item.questionCount)).toEqual([6, 3, 1]);
    for (const item of saved.blocks ?? []) {
      const row = item as { positionRow?: unknown };
      expect(row.positionRow).toBeFalsy();
    }
    expect(saved.blocks?.map((item) => (item as { positionRange?: unknown }).positionRange)).toEqual([
      { from: 1, to: 6 },
      { from: 7, to: 9 },
      { from: 10, to: 10 },
    ]);
    expect(saved.matrix?.byGrade?.map((item) => item.value)).toEqual([2, 3, 5]);
    expect(saved.matrix?.byDifficulty?.map((item) => item.value)).toEqual([1, 4, 4, 1]);
    const rules = (saved as { mapidRules?: Array<{ groupId?: string | null; nodeIds?: string[] }> }).mapidRules ?? [];
    expect(rules.some((rule) => !rule.groupId && rule.nodeIds?.includes(knowledge.leafId))).toBe(true);
  });

  test("AC-7: phần Toán 40 dòng dùng được bằng bàn phím, ô có nhãn; 390 px không cuộn ngang cả trang", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const admin = await openAdmin();
    const { id, sectionId } = await createExamFromServerTemplate(
      admin,
      { kind: "TSA", scope: "PART", partCode: "MATH", durationMinutes: null, maxScore: 40 },
      "T13-AC7",
      `TSA Math AC7 ${RUN_ID}`,
    );

    await page.setViewportSize({ width: 1280, height: 900 });
    await page.goto(`${ADMIN_URL}/exams/${id}/structure?section=${sectionId}`);
    await expect(page.locator("[data-form-row]")).toHaveCount(40);
    await expect(page.getByTestId("math-position-totals")).toBeVisible();

    const firstRowButton = page.locator("[data-form-row]").first().getByRole("button").first();
    await firstRowButton.focus();
    await page.keyboard.press("Enter");
    const editor = page.locator("[data-form-row-editor]");
    await expect(editor).toBeVisible();

    const unlabeledInputs = await editor.locator("input:visible").evaluateAll((elements) =>
      elements
        .map((element) => {
          const input = element as HTMLInputElement;
          const hasLabel =
            Boolean(input.getAttribute("aria-label")?.trim()) ||
            Boolean(input.getAttribute("aria-labelledby")?.trim()) ||
            (input.labels?.length ?? 0) > 0;
          return hasLabel ? null : input.outerHTML;
        })
        .filter((item): item is string => item !== null),
    );
    expect(unlabeledInputs).toEqual([]);

    const closeButton = editor.getByRole("button", { name: "Về danh sách", exact: true });
    await closeButton.focus();
    await page.keyboard.press("Enter");
    await expect(editor).toBeHidden();

    await page.setViewportSize({ width: 390, height: 844 });
    const closedOverflow = await auditHorizontalOverflow(page);
    expect(closedOverflow.scrollWidth, JSON.stringify(closedOverflow)).toBeLessThanOrEqual(closedOverflow.clientWidth);

    await firstRowButton.click();
    await expect(editor).toBeVisible();
    const openOverflow = await auditHorizontalOverflow(page);
    expect(openOverflow.scrollWidth, JSON.stringify(openOverflow)).toBeLessThanOrEqual(openOverflow.clientWidth);
  });
});
