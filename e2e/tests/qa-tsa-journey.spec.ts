import { randomUUID } from "node:crypto";
import { expect, test, type Locator, type Page } from "@playwright/test";

import { ADMIN_URL, KNOWLEDGE_GROUP_ID, RUN_ID, WEB_URL, adminApi, loginAdmin, type AdminApi } from "./helpers/editor-qa";
import { createVerifiedAccount } from "./helpers/mail";
import {
  API_URL,
  advanceTestClock,
  answerOpenPartAndAssertMatching,
  ensureDsReady,
  getAttemptStateApi,
  getTestClockNow,
  parseTimerSeconds,
  purchaseExamViaUi,
  resetTestClock,
  resolveActiveDeadlineIso,
} from "./helpers/attempt-fixtures";
import {
  SCENARIO_TIMEOUT_MS,
  SOLVER_TIMEOUT_MS,
  allSections,
  clickAndCapturePreview,
  collectIssues,
  continueToReviewInUi,
  examCode,
  expandPathsSection,
  expectWellFormedPaper,
  getExam,
  getStructure,
  openPreviewTab,
  paperQuestions,
  publishApi,
  publishInUi,
  type CheckIssue,
  type CheckResult,
  type PreviewResultLite,
  type Structure,
  type StructureSection,
} from "./helpers/wave-2b";
import { ensureExamScoring } from "./helpers/exam-scoring";

const TSA_KIND_ITEM_ID = "00000000-0000-7000-8400-000000000110";

const EXPECTED_TSA_TEMPLATE_CODES = [
  "TSA_FULL",
  "TSA_PART_MATH",
  "TSA_PART_READING",
  "TSA_PART_SCIENCE",
  "TSA_SUBJECT_TOAN",
  "TSA_SUBJECT_VAN",
  "TSA_SUBJECT_LY",
  "TSA_SUBJECT_HOA",
  "TSA_SUBJECT_SINH",
] as const;

interface TsaTemplateSummary {
  code: string;
  kindCode: string;
  scope: "FULL" | "PART" | "SUBJECT";
  partCode?: string | null;
  subjectCode?: string | null;
  maxScore?: number | null;
  durationMinutes?: number | null;
}

interface StorefrontCardPart {
  name?: string | null;
  questionCount?: number | null;
  durationMinutes?: number | null;
}

interface StorefrontCard {
  code: string;
  name: string;
  examKind?: { code?: string | null } | null;
  questionCount?: { min?: number | null; max?: number | null } | null;
  durationMinutes?: { min?: number | null; max?: number | null } | null;
  maxPoints?: number | null;
  parts?: StorefrontCardPart[] | null;
}

interface PreparePart {
  partCode?: string | null;
  ord?: number | null;
  name?: string | null;
  durationMinutes?: number | null;
  questionCount?: number | null;
  maxPoints?: number | null;
}

interface PreparePayload {
  entitlementId: string;
  examId: string;
  examCode: string;
  examName: string;
  scope?: string | null;
  durationMinutes?: number | null;
  parts: PreparePart[];
}

interface CatalogItem {
  id: string;
  code: string;
  nameVi: string;
  nameEn: string | null;
  version: number;
}

interface ExpectedPartSpec {
  name: string;
  questions: number;
  minutes: number;
  points: number;
}

interface RemainingTemplateSpec {
  templateCode: string;
  scope: "PART" | "SUBJECT";
  partCode?: string;
  subjectCode?: string;
  durationMinutes: number;
  maxScore: number;
}

interface MatrixTotalMismatchIssue extends CheckIssue {
  dimension?: string;
  required?: number;
  available?: number;
}

interface PreviewKnowledgeRef {
  nodeId?: string | null;
  code?: string | null;
  name?: string | null;
}

interface PreviewQuestionWithKnowledge {
  number?: number;
  code?: string;
  knowledge?: PreviewKnowledgeRef | null;
}

interface PreviewKnowledgeStat {
  nodeId?: string;
  code?: string;
  subjectCode?: string;
  count?: number;
}

const REMAINING_TSA_TEMPLATES: readonly RemainingTemplateSpec[] = [
  { templateCode: "TSA_PART_MATH", scope: "PART", partCode: "MATH", durationMinutes: 55, maxScore: 40 },
  { templateCode: "TSA_PART_READING", scope: "PART", partCode: "READING", durationMinutes: 25, maxScore: 20 },
  { templateCode: "TSA_PART_SCIENCE", scope: "PART", partCode: "SCIENCE", durationMinutes: 55, maxScore: 40 },
  { templateCode: "TSA_SUBJECT_VAN", scope: "SUBJECT", subjectCode: "VAN", durationMinutes: 30, maxScore: 20 },
  { templateCode: "TSA_SUBJECT_LY", scope: "SUBJECT", subjectCode: "LY", durationMinutes: 20, maxScore: 14 },
  { templateCode: "TSA_SUBJECT_SINH", scope: "SUBJECT", subjectCode: "SINH", durationMinutes: 20, maxScore: 13 },
];

function escapeRegex(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function previewRawQuestions(preview: PreviewResultLite): PreviewQuestionWithKnowledge[] {
  const collected: PreviewQuestionWithKnowledge[] = [];
  for (const part of preview.paper.parts) {
    for (const block of part.blocks ?? []) {
      for (const item of block.items ?? []) {
        if (item.kind === "QUESTION" && item.question) {
          collected.push(item.question as unknown as PreviewQuestionWithKnowledge);
        } else {
          for (const child of item.children ?? []) {
            collected.push(child as unknown as PreviewQuestionWithKnowledge);
          }
        }
      }
    }
  }
  return collected;
}

function previewKnowledgeStats(preview: PreviewResultLite): PreviewKnowledgeStat[] {
  const paper = preview.paper as PreviewResultLite["paper"] & { knowledgeStats?: PreviewKnowledgeStat[] };
  return paper.knowledgeStats ?? [];
}

async function lookupKnowledgeNodeId(admin: AdminApi, code: string): Promise<string> {
  const res = await admin.api.get(
    `${ADMIN_URL}/api/v1/admin/catalog/groups/${KNOWLEDGE_GROUP_ID}/items?q=${encodeURIComponent(code)}&size=50`,
  );
  const bodyText = await res.text();
  expect(res.status(), bodyText).toBe(200);
  const payload = JSON.parse(bodyText) as { items?: Array<{ id: string; code: string }> };
  const exact = payload.items?.find((item) => item.code === code);
  expect(exact, `Không tìm thấy nút kiến thức ${code}`).toBeDefined();
  return exact!.id;
}

async function createTsaDraftApi(
  admin: AdminApi,
  payload: {
    code: string;
    name: string;
    scope: "FULL" | "PART" | "SUBJECT";
    partCode?: string;
    subjectCode?: string;
    durationMinutes?: number | null;
    maxScore?: number | null;
  },
): Promise<string> {
  const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": randomUUID() },
    data: {
      kind: "TSA",
      scope: payload.scope,
      ...(payload.partCode ? { partCode: payload.partCode } : {}),
      ...(payload.subjectCode ? { subjectCode: payload.subjectCode } : {}),
      code: payload.code,
      name: payload.name,
      buildMode: "STANDARD",
      durationMinutes: payload.durationMinutes ?? null,
      maxScore: payload.maxScore ?? null,
    },
  });
  const bodyText = await res.text();
  expect(res.status(), bodyText).toBe(201);
  return (JSON.parse(bodyText) as { id: string }).id;
}

async function putStructureApi(admin: AdminApi, examId: string, structure: Structure): Promise<Structure> {
  const res = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/structure`, {
    headers: admin.headers,
    data: {
      parts: structure.parts,
      examQuotas: structure.examQuotas ?? [],
      expectedRevision: structure.revision,
    },
  });
  const bodyText = await res.text();
  expect(res.status(), bodyText).toBe(200);
  return JSON.parse(bodyText) as Structure;
}

async function fillListingApi(admin: AdminApi, examId: string): Promise<void> {
  const exam = await getExam(admin, examId);
  const res = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`, {
    headers: admin.headers,
    data: {
      summary: `Đề TSA QA1 ${exam.code}`,
      description: `Mô tả đề TSA QA1 ${exam.code}`,
      listPriceVnd: 100000,
      attemptsGranted: 3,
      expectedRevision: exam.revision,
    },
  });
  const bodyText = await res.text();
  expect(res.status(), bodyText).toBe(200);
}

async function runCheckExamApi(admin: AdminApi, examId: string): Promise<CheckResult> {
  const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`, {
    headers: admin.headers,
    data: { scope: "EXAM" },
  });
  const bodyText = await res.text();
  if (res.status() === 200) {
    return JSON.parse(bodyText) as CheckResult;
  }
  expect(res.status(), bodyText).toBe(202);
  let polled: CheckResult | null = null;
  await expect
    .poll(
      async () => {
        const latestRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`);
        if (!latestRes.ok()) return null;
        const json = (await latestRes.json()) as CheckResult | null;
        if (!json || !json.status || json.status === "RUNNING") return null;
        polled = json;
        return json.status;
      },
      { timeout: SOLVER_TIMEOUT_MS, message: `Chờ kết quả kiểm tra bài ${examId}` },
    )
    .not.toBeNull();
  return polled!;
}

async function checkExamApi(admin: AdminApi, examId: string): Promise<CheckResult> {
  const result = await runCheckExamApi(admin, examId);
  expect(result.status, `Check failed for ${examId}: ${JSON.stringify(result)}`).toBe("VALID");
  expect((result.paths ?? []).length).toBeGreaterThanOrEqual(1);
  return result;
}

async function previewExamApi(admin: AdminApi, examId: string, pathId: string): Promise<PreviewResultLite> {
  const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/preview`, {
    headers: admin.headers,
    data: {
      seed: 202612,
      target: { kind: "PATH", pathId },
    },
  });
  const bodyText = await res.text();
  expect(res.status(), bodyText).toBe(200);
  const result = JSON.parse(bodyText) as PreviewResultLite;
  expect(result.status, bodyText).toBe("GENERATED");
  expectWellFormedPaper(result);
  return result;
}

async function cleanupCreatedExamBestEffort(admin: AdminApi, examId: string): Promise<void> {
  try {
    const exam = await getExam(admin, examId);
    if (exam.status !== "PUBLISHED") return;
    await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/discontinue`, {
      headers: { ...admin.headers, "idempotency-key": randomUUID() },
      data: { expectedRevision: exam.revision },
    });
  } catch {
    return;
  }
}

async function fetchStorefrontCard(page: Page, code: string): Promise<StorefrontCard> {
  let matched: StorefrontCard | undefined;
  await expect
    .poll(
      async () => {
        const res = await page.request.get(
          `${API_URL}/api/v1/public/storefront/products?q=${encodeURIComponent(code)}&size=20`,
        );
        if (!res.ok()) return false;
        const body = (await res.json()) as { items?: StorefrontCard[] };
        matched = body.items?.find((item) => item.code === code);
        return Boolean(matched);
      },
      { timeout: 25_000, message: `Chờ sản phẩm ${code} xuất hiện trên storefront API` },
    )
    .toBe(true);
  return matched!;
}

async function fetchPrepareApi(page: Page, entitlementId: string): Promise<PreparePayload> {
  const res = await page.request.get(`${WEB_URL}/api/v1/me/entitlements/${encodeURIComponent(entitlementId)}/prepare`);
  const bodyText = await res.text();
  expect(res.status(), bodyText).toBe(200);
  return JSON.parse(bodyText) as PreparePayload;
}

async function assertCardAndPrepareParity(
  page: Page,
  code: string,
  name: string,
  entitlementId: string,
  expected: {
    questions: number;
    minutes: number;
    points: number;
    parts: readonly ExpectedPartSpec[];
    expectDragDropFormatChip?: boolean;
  },
): Promise<void> {
  const [card, prepare] = await Promise.all([
    fetchStorefrontCard(page, code),
    fetchPrepareApi(page, entitlementId),
  ]);

  expect(card.examKind?.code).toBe("TSA");
  expect(card.questionCount?.min).toBe(expected.questions);
  expect(card.questionCount?.max).toBe(expected.questions);
  expect(card.durationMinutes?.min).toBe(expected.minutes);
  expect(card.durationMinutes?.max).toBe(expected.minutes);
  expect(card.maxPoints).toBe(expected.points);

  const prepareTotalQuestions = prepare.parts.reduce((sum, part) => sum + (part.questionCount ?? 0), 0);
  const prepareTotalMinutes =
    prepare.durationMinutes ?? prepare.parts.reduce((sum, part) => sum + (part.durationMinutes ?? 0), 0);
  const prepareTotalPoints = prepare.parts.reduce((sum, part) => sum + (part.maxPoints ?? 0), 0);

  expect(prepare.examCode).toBe(code);
  expect(prepareTotalQuestions).toBe(expected.questions);
  expect(prepareTotalMinutes).toBe(expected.minutes);
  expect(prepareTotalPoints).toBe(expected.points);
  expect(prepare.parts.length).toBe(expected.parts.length);

  expect(card.parts, `Thẻ storefront ${code} thiếu danh sách parts`).toBeTruthy();
  expect(card.parts!).toHaveLength(expected.parts.length);
  expect(card.parts!.length).toBe(prepare.parts.length);
  for (let i = 0; i < expected.parts.length; i += 1) {
    expect(card.parts![i]?.name).toBe(expected.parts[i]!.name);
    expect(card.parts![i]?.questionCount).toBe(expected.parts[i]!.questions);
    expect(card.parts![i]?.durationMinutes).toBe(expected.parts[i]!.minutes);
  }

  for (let i = 0; i < expected.parts.length; i += 1) {
    expect(prepare.parts[i]?.name).toBe(expected.parts[i]!.name);
    expect(prepare.parts[i]?.questionCount).toBe(expected.parts[i]!.questions);
    expect(prepare.parts[i]?.durationMinutes).toBe(expected.parts[i]!.minutes);
    expect(prepare.parts[i]?.maxPoints).toBe(expected.parts[i]!.points);
  }

  await page.goto(`${WEB_URL}/?q=${encodeURIComponent(code)}`);
  const cardArticle = page.getByRole("article").filter({ has: page.getByRole("heading", { name }) }).first();
  await expect(cardArticle).toBeVisible({ timeout: 25_000 });
  await expect(cardArticle).toContainText(
    `${expected.questions} câu · ${expected.minutes} phút · Thang ${expected.points} điểm`,
  );
  const cardPartItems = cardArticle.getByRole("listitem");
  await expect(cardPartItems).toHaveCount(expected.parts.length);
  for (let i = 0; i < expected.parts.length; i += 1) {
    const part = expected.parts[i]!;
    const cardPartItem = cardPartItems.nth(i);
    await expect(cardPartItem).toContainText(part.name);
    await expect(cardPartItem).toContainText(`${part.questions} câu`);
    await expect(cardPartItem).toContainText(`${part.minutes} phút`);
  }

  await page.goto(`${WEB_URL}/prepare/${encodeURIComponent(entitlementId)}`);
  await expect(page.locator("h1[data-exam-content]")).toContainText(name, { timeout: 20_000 });
  const sidebar = page.getByRole("complementary", { name: "Sẵn sàng làm bài" });
  await expect(sidebar).toContainText(`${expected.questions} câu`);
  await expect(sidebar).toContainText(`${expected.minutes} phút`);
  await expect(sidebar).toContainText(`${expected.points} điểm`);

  const structureRegion = page.getByRole("region", { name: "Cấu trúc bài thi" });
  await expect(structureRegion).toBeVisible();
  for (const part of expected.parts) {
    const partRow = structureRegion.locator("ol > li").filter({ hasText: part.name }).first();
    await expect(partRow).toBeVisible();
    await expect(partRow).toContainText(`${part.questions} câu`);
    await expect(partRow).toContainText(`${part.minutes} phút`);
    await expect(partRow).toContainText(`${part.points} điểm`);
  }
  const wholeItemNote = page.getByText(/đúng trọn câu mới được điểm/i);
  await expect(wholeItemNote).toBeVisible();
  await expect(wholeItemNote).toContainText("Đúng/Sai");
  await expect(wholeItemNote).toContainText("Kéo thả");
  if (expected.expectDragDropFormatChip) {
    await expect(structureRegion.getByText("Kéo thả", { exact: true }).first()).toBeVisible();
  }
}

async function startAttemptFromPrepareUi(page: Page): Promise<string> {
  const startBtn = page.getByRole("button", { name: "Bắt đầu bài thi" });
  await expect(startBtn).toBeEnabled({ timeout: 15_000 });
  const [startRes] = await Promise.all([
    page.waitForResponse((res) => res.url().endsWith("/api/v1/me/attempts") && res.request().method() === "POST"),
    startBtn.click(),
  ]);
  expect(startRes.ok(), `POST /api/v1/me/attempts failed: ${startRes.status()}`).toBe(true);
  const { attemptId } = (await startRes.json()) as { attemptId: string };
  await page.waitForURL(new RegExp(`/attempts/${attemptId}`), { timeout: 45_000 });
  await expect(page.locator("main fieldset[data-attempt-question-fieldset]")).toBeVisible({ timeout: 45_000 });
  return attemptId;
}

async function navQuestionButtons(page: Page): Promise<Locator> {
  return page.locator('aside[aria-label="Danh sách câu hỏi"] button').filter({ hasText: /^\d+$/ });
}

async function answerableDisplayNos(page: Page): Promise<number[]> {
  const buttons = await navQuestionButtons(page);
  await expect(buttons.first()).toBeVisible({ timeout: 15_000 });
  const texts = await buttons.allInnerTexts();
  return texts.map((text) => Number.parseInt(text.trim(), 10)).filter((n) => Number.isFinite(n));
}

async function finishActivePartViaUi(page: Page): Promise<void> {
  const finishBtn = page.getByRole("button", { name: "Hoàn thành phần" });
  await expect(finishBtn).toBeEnabled({ timeout: 15_000 });
  await finishBtn.click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  await dialog.getByRole("button", { name: "Hoàn thành phần" }).click();
  await expect(dialog).toBeHidden({ timeout: 20_000 });
  await expect(page.locator("main fieldset[data-attempt-question-fieldset]")).toBeVisible({ timeout: 30_000 });
}

async function submitAttemptViaUiAndOpenResult(page: Page, attemptId: string): Promise<void> {
  const submitBtn = page.getByRole("button", { name: "Nộp bài" });
  await expect(submitBtn).toBeEnabled({ timeout: 15_000 });
  await submitBtn.click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  await dialog.getByRole("button", { name: "Nộp bài" }).click();
  await expect(page.getByRole("heading", { name: "Nộp bài thành công" })).toBeVisible({ timeout: 25_000 });

  const viewResultLink = page.getByRole("link", { name: "Xem kết quả" });
  await expect(viewResultLink).toHaveAttribute("href", `/attempts/${attemptId}/result`);
  await viewResultLink.click();
  await page.waitForURL(new RegExp(`/attempts/${attemptId}/result`), { timeout: 45_000 });

  await expect
    .poll(
      async () => {
        const res = await page.request.get(`${WEB_URL}/api/v1/me/attempts/${encodeURIComponent(attemptId)}/result`);
        if (!res.ok()) return "";
        return ((await res.json()) as { state?: string }).state ?? "";
      },
      { timeout: 45_000, message: `Chờ lượt thi ${attemptId} sang trạng thái SCORED` },
    )
    .toBe("SCORED");

  await page.reload();
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible({ timeout: 20_000 });
  await expect(page.getByText("Đã chấm", { exact: true }).first()).toBeVisible({ timeout: 15_000 });
}

function mathCustomBlock(
  id: string,
  name: string,
  questionType: "SINGLE_CHOICE" | "SHORT_ANSWER" | "TRUE_FALSE",
  questionCount: number,
  itemShape?: Record<string, number[]>,
): NonNullable<StructureSection["blocks"]>[number] {
  return {
    id,
    name,
    questionType,
    questionCount,
    ...(itemShape ? { itemShape: itemShape as unknown as NonNullable<StructureSection["blocks"]>[number]["itemShape"] } : {}),
  };
}

function appendQaLabelToStructure(structure: Structure): Structure {
  const mutated = structuredClone(structure);
  const sections = allSections(mutated);
  const firstBlock = sections.flatMap((section) => section.blocks ?? []).find((block) => block.name);
  if (firstBlock?.name) {
    firstBlock.name = `${firstBlock.name} QA1`;
    return mutated;
  }
  const firstPart = mutated.parts[0];
  if (firstPart?.name) {
    firstPart.name = `${firstPart.name} QA1`;
  }
  return mutated;
}

async function fetchCatalogItem(admin: AdminApi, id: string): Promise<CatalogItem> {
  const res = await admin.api.get(`${ADMIN_URL}/api/v1/admin/catalog/items/${id}`);
  const bodyText = await res.text();
  expect(res.status(), bodyText).toBe(200);
  return JSON.parse(bodyText) as CatalogItem;
}

test.describe.serial("QA1 AC-2: hành trình TSA trên máy chủ thật (admin -> storefront -> prepare -> attempt -> result -> review)", () => {
  let admin: AdminApi;
  let studentCookies: Awaited<ReturnType<typeof createVerifiedAccount>>["cookies"] = [];
  const createdExamIds: string[] = [];

  const hoaCode = examCode("QA1-TSA-HOA");
  const hoaName = `TSA Hóa 13đ QA1 ${RUN_ID}`;
  const fullEditedCode = examCode("QA1-TSA-F99");
  const fullEditedName = `TSA Full 99đ QA1 ${RUN_ID}`;
  const math10Code = examCode("QA1-TSA-M10");
  const math10Name = `TSA Toán Hàm số 10đ QA1 ${RUN_ID}`;
  let hoaPartName = "";
  let fullPartNames: string[] = [];
  let math10PartName = "";

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(SCENARIO_TIMEOUT_MS);
    await ensureDsReady(browser);
    admin = await adminApi();
    ({ cookies: studentCookies } = await createVerifiedAccount("qa.tsa.journey"));
  });

  test.afterAll(async () => {
    await resetTestClock().catch(() => undefined);
    if (admin) {
      for (const examId of createdExamIds) {
        await cleanupCreatedExamBestEffort(admin, examId);
      }
      await admin.api.dispose();
    }
  });

  test("1. 9 mẫu TSA: tạo, sửa thật, kiểm tra VALID, xem trước GENERATED và công bố (UI 4 bước cho SUBJECT_HOA + FULL 99 + Toán 40->10)", async ({
    context,
    page,
  }) => {
    test.setTimeout(SCENARIO_TIMEOUT_MS);
    await loginAdmin(context, "vi");

    const templatesRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/exam-templates?kind=TSA`);
    const templatesBody = await templatesRes.text();
    expect(templatesRes.status(), templatesBody).toBe(200);
    const templates = JSON.parse(templatesBody) as TsaTemplateSummary[];
    expect(templates).toHaveLength(9);
    expect([...templates.map((item) => item.code)].sort()).toEqual([...EXPECTED_TSA_TEMPLATE_CODES].sort());

    await test.step("TSA_SUBJECT_HOA: đủ 4 bước giao diện admin (tổng quan 13/20/13, sửa bước 2, xem trước 1-13, công bố)", async () => {
      await page.goto(`${ADMIN_URL}/exams/new`);
      await expect(page.getByRole("heading", { name: "Tạo bài thi", level: 1 })).toBeVisible({ timeout: 20_000 });
      await page.getByRole("combobox", { name: /^Kỳ thi/ }).click();
      await page.getByRole("option", { name: /\(TSA\)/ }).click();

      await page.getByRole("radio", { name: /^Theo môn/ }).check();
      await page.getByRole("combobox", { name: /^Môn/ }).click();
      await page.getByRole("option", { name: "Hóa học", exact: true }).click();

      await expect(page.getByRole("textbox", { name: "Số câu của Hóa học" })).toHaveValue("13");
      await expect(page.getByRole("textbox", { name: "Điểm của Hóa học" })).toHaveValue("13");
      await page.getByRole("textbox", { name: "Thời lượng của Hóa học" }).fill("20");
      await page.getByRole("textbox", { name: /Mã bài thi/ }).fill(hoaCode);
      await page.getByRole("textbox", { name: /Tên bài thi/ }).fill(hoaName);

      const summary = page.getByRole("region", { name: "Tóm tắt" });
      await expect(summary).toContainText("13");
      await expect(summary).toContainText("20 phút");

      await page.getByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận" }).click();
      await page.waitForURL(/\/exams\/[^/]+\/structure$/, { timeout: 30_000 });
      const hoaId = /\/exams\/([^/]+)\/structure$/.exec(page.url())![1]!;
      createdExamIds.push(hoaId);
      hoaPartName = (await getStructure(admin, hoaId)).parts[0]?.name ?? "";
      expect(hoaPartName).toBe("Hóa học");

      await expect(page.locator('[data-form-kind="MATRIX"]')).toBeVisible({ timeout: 20_000 });
      const firstRowName = page.getByRole("textbox", { name: "Tên hiển thị dòng 1", exact: true });
      await firstRowName.fill(`${await firstRowName.inputValue()} QA1`);

      const [putStructureRes] = await Promise.all([
        page.waitForResponse(
          (res) => res.url().endsWith(`/exams/${hoaId}/structure`) && res.request().method() === "PUT",
          { timeout: SOLVER_TIMEOUT_MS },
        ),
        page.getByRole("button", { name: "Tiếp tục: Thiết lập điểm", exact: true }).click(),
      ]);
      expect(putStructureRes.status(), await putStructureRes.text()).toBe(200);
      await page.waitForURL(new RegExp(`/exams/${hoaId}/scoring`), { timeout: 30_000 });
      // UNI-3061: bước 3 "Thiết lập điểm" nằm giữa Cấu trúc và Thông tin bán; không sửa gì thì đi tiếp.
      await page.getByRole("button", { name: /^(Hoàn tất bước 3|Tiếp tục: Thông tin bán)$/ }).click();
      await page.waitForURL(new RegExp(`/exams/${hoaId}/listing`), { timeout: 30_000 });

      const listingForm = page.getByRole("form", { name: "Thông tin bán" });
      await expect(listingForm).toBeVisible({ timeout: 20_000 });
      await listingForm.getByRole("textbox", { name: "Giá bán", exact: true }).fill("100000");
      await listingForm.getByRole("spinbutton", { name: "Số lượt mỗi lần mua" }).fill("3");
      await listingForm.getByRole("textbox", { name: "Mô tả", exact: true }).fill(`Đề Hóa 13 câu ${RUN_ID}`);
      const [putListingRes] = await Promise.all([
        page.waitForResponse(
          (res) => res.url().endsWith(`/exams/${hoaId}/listing`) && res.request().method() === "PUT",
          { timeout: 30_000 },
        ),
        page.getByRole("button", { name: "Tiếp tục: Kiểm tra và xem trước", exact: true }).click(),
      ]);
      expect(putListingRes.status(), await putListingRes.text()).toBe(200);
      await page.waitForURL(new RegExp(`/exams/${hoaId}/review`), { timeout: 30_000 });

      const check = await continueToReviewInUi(page, hoaId);
      expect(check.status).toBe("VALID");
      const pathsSection = await expandPathsSection(page);
      await expect(pathsSection.getByText("13 câu · 20 phút", { exact: true }).first()).toBeVisible();

      const previewPanel = await openPreviewTab(page);
      const { result } = await clickAndCapturePreview(
        page,
        hoaId,
        previewPanel.getByRole("button", { name: "Sinh đề xem trước", exact: true }),
      );
      expectWellFormedPaper(result);
      expect(result.paper.totalQuestions).toBe(13);
      expect(result.paper.totalMinutes).toBe(20);
      expect(paperQuestions(result).map((q) => q.number)).toEqual(Array.from({ length: 13 }, (_, idx) => idx + 1));
      await expect(
        previewPanel.getByRole("heading", { name: new RegExp(`${escapeRegex(hoaPartName)}.*câu 1–13.*20 phút`) }),
      ).toBeVisible();

      await publishInUi(page, hoaId);
    });

    await test.step("TSA_FULL sửa (AC-89): Toán 39 câu · 55 phút · tổng 99 câu / 145 phút / 99 điểm, xem trước và công bố", async () => {
      const fullId = await createTsaDraftApi(admin, {
        code: fullEditedCode,
        name: fullEditedName,
        scope: "FULL",
        maxScore: 99,
      });
      createdExamIds.push(fullId);

      const initial = await getStructure(admin, fullId);
      fullPartNames = initial.parts.map((part) => part.name ?? "");
      expect(fullPartNames).toHaveLength(3);
      expect(fullPartNames.every((partName) => partName.length > 0)).toBe(true);

      const mutated = structuredClone(initial);
      const mathPart = mutated.parts[0]!;
      mathPart.questionCount = 39;
      mathPart.questionCountOnPaper = 39;
      mathPart.questionCountRequired = 39;
      mathPart.durationMinutes = 55;
      mathPart.maxPoints = 39;

      // Toán TSA là ma trận như Toán HSA (UNI-3060): bớt một câu ở dòng đầu và ở giá trị khác 0 đầu tiên của mỗi chiều.
      const mathSection = mathPart.sections![0]!;
      const firstBlock = mathSection.blocks![0]!;
      firstBlock.questionCount = (firstBlock.questionCount ?? 0) - 1;
      mathSection.questionCount = 39;
      for (const values of [mathSection.matrix?.byGrade ?? [], mathSection.matrix?.byDifficulty ?? []]) {
        const first = values.find((item) => (item.value ?? 0) > 0);
        if (first) first.value = (first.value ?? 0) - 1;
      }

      await putStructureApi(admin, fullId, mutated);
      await fillListingApi(admin, fullId);

      await page.goto(`${ADMIN_URL}/exams/${fullId}`);
      await expect(page.getByRole("textbox", { name: `Số câu của ${fullPartNames[0]!}` })).toHaveValue("39");
      await expect(page.getByRole("textbox", { name: `Thời lượng của ${fullPartNames[0]!}` })).toHaveValue("55");
      await expect(page.getByRole("textbox", { name: `Điểm của ${fullPartNames[0]!}` })).toHaveValue("39");
      const summary = page.getByRole("region", { name: "Tóm tắt" });
      await expect(summary).toContainText("99");
      await expect(summary).toContainText("145 phút");

      await page.goto(`${ADMIN_URL}/exams/${fullId}/review`);
      const check = await continueToReviewInUi(page, fullId);
      expect(check.status).toBe("VALID");
      const pathsSection = await expandPathsSection(page);
      await expect(pathsSection.getByText("99 câu · 145 phút", { exact: true }).first()).toBeVisible();

      const previewPanel = await openPreviewTab(page);
      const { result } = await clickAndCapturePreview(
        page,
        fullId,
        previewPanel.getByRole("button", { name: "Sinh đề xem trước", exact: true }),
      );
      expectWellFormedPaper(result);
      expect(result.paper.totalQuestions).toBe(99);
      expect(result.paper.totalMinutes).toBe(145);
      expect(result.paper.parts[0]).toMatchObject({ firstNumber: 1, lastNumber: 39 });
      expect(result.paper.parts[1]).toMatchObject({ firstNumber: 40, lastNumber: 59 });
      expect(result.paper.parts[2]).toMatchObject({ firstNumber: 60, lastNumber: 99 });

      const partTabs = previewPanel.getByRole("tablist", { name: "Các phần của đề xem trước" });
      await expect(
        previewPanel.getByRole("heading", { name: new RegExp(`${escapeRegex(fullPartNames[0]!)}.*câu 1–39.*55 phút`) }),
      ).toBeVisible();
      await partTabs.getByRole("tab").nth(1).click();
      await expect(
        previewPanel.getByRole("heading", { name: new RegExp(`${escapeRegex(fullPartNames[1]!)}.*câu 40–59.*30 phút`) }),
      ).toBeVisible();
      await partTabs.getByRole("tab").nth(2).click();
      await expect(
        previewPanel.getByRole("heading", { name: new RegExp(`${escapeRegex(fullPartNames[2]!)}.*câu 60–99.*60 phút`) }),
      ).toBeVisible();
      // Khoa học theo ma trận: mỗi dòng (Lý, Hóa, Sinh, hai dòng mỗi môn) là một khối.
      for (const [first, last] of [[60, 69], [70, 73], [74, 81], [82, 86], [87, 94], [95, 99]]) {
        await expect(previewPanel.getByRole("heading", { level: 4, name: new RegExp(`câu ${first}–${last}(?!\\d)`) })).toBeVisible();
      }

      await publishInUi(page, fullId);
    });

    await test.step("TSA_SUBJECT_TOAN 40->10 (AC-13): vế lỗi lệch ma trận -> vế sửa 2/3/5, 1/4/4/1, 6/3/1, nguồn DS-TSA-HAM-SO, xem trước UI", async () => {
      const hamSoNodeId = await lookupKnowledgeNodeId(admin, "DS-TSA-HAM-SO");
      const math10Id = await createTsaDraftApi(admin, {
        code: math10Code,
        name: math10Name,
        scope: "SUBJECT",
        subjectCode: "TOAN",
        durationMinutes: 30,
        maxScore: 10,
      });
      createdExamIds.push(math10Id);

      const initial = await getStructure(admin, math10Id);
      math10PartName = initial.parts[0]?.name ?? "";
      expect(math10PartName).toBe("Toán");

      const customBlocks = [
        mathCustomBlock("b-sc", "Một lựa chọn", "SINGLE_CHOICE", 6, { optionsIn: [4] }),
        mathCustomBlock("b-sa", "Điền đáp án", "SHORT_ANSWER", 3),
        mathCustomBlock("b-tf", "Đúng/Sai", "TRUE_FALSE", 1, { statementsIn: [3, 4] }),
      ];

      const mismatched = structuredClone(initial);
      const mismatchedPart = mismatched.parts[0]!;
      mismatchedPart.durationMinutes = 30;
      mismatchedPart.questionCount = 10;
      mismatchedPart.questionCountOnPaper = 10;
      mismatchedPart.questionCountRequired = 10;
      mismatchedPart.maxPoints = 10;
      const mismatchedSection: StructureSection = mismatchedPart.sections![0]!;
      mismatchedSection.questionCount = 10;
      mismatchedSection.blocks = structuredClone(customBlocks);

      await putStructureApi(admin, math10Id, mismatched);
      await fillListingApi(admin, math10Id);

      const mismatchCheck = await runCheckExamApi(admin, math10Id);
      expect(mismatchCheck.status).toBe("INVALID");
      const matrixMismatches = collectIssues(mismatchCheck).filter(
        (issue): issue is MatrixTotalMismatchIssue => issue.code === "SUBJECT_MATRIX_TOTAL_MISMATCH",
      );
      expect(matrixMismatches).toEqual(
        expect.arrayContaining([
          expect.objectContaining({ code: "SUBJECT_MATRIX_TOTAL_MISMATCH", dimension: "GRADE", required: 10, available: 40 }),
          expect.objectContaining({
            code: "SUBJECT_MATRIX_TOTAL_MISMATCH",
            dimension: "DIFFICULTY",
            required: 10,
            available: 40,
          }),
        ]),
      );

      const blockedPublish = await publishApi(admin, math10Id, [mismatchCheck.paths[0]!.pathId]);
      expect(blockedPublish.status(), await blockedPublish.text()).toBe(422);
      expect(((await blockedPublish.json()) as { code?: string }).code).toBe("PATH_NOT_VALID");

      const afterMismatch = await getStructure(admin, math10Id);
      const fixed = structuredClone(afterMismatch);
      const fixedSection: StructureSection = fixed.parts[0]!.sections![0]!;
      fixedSection.mapidMode = "MATRIX";
      fixedSection.knowledgeScope = null;
      fixedSection.mapidRules = [{ id: "src-ham-so", type: "SOURCE", nodeIds: [hamSoNodeId] }];
      fixedSection.matrix = {
        mode: "SEPARATE",
        unit: "COUNT",
        basis: "QUESTION",
        gradeEnforcement: "REQUIRED",
        difficultyEnforcement: "REQUIRED",
        cells: [],
        byGrade: [
          { code: "G10", value: 2 },
          { code: "G11", value: 3 },
          { code: "G12", value: 5 },
        ],
        byDifficulty: [
          { code: "NB", value: 1 },
          { code: "TH", value: 4 },
          { code: "VD", value: 4 },
          { code: "VDC", value: 1 },
        ],
      };

      await putStructureApi(admin, math10Id, fixed);
      // UNI-3061: nhóm tự dựng chưa có quy tắc điểm; đặt 1 điểm/câu để thang 10 khớp.
      await ensureExamScoring(admin, math10Id);

      await page.goto(`${ADMIN_URL}/exams/${math10Id}`);
      await expect(page.getByRole("textbox", { name: `Số câu của ${math10PartName}` })).toHaveValue("10");
      await expect(page.getByRole("textbox", { name: `Thời lượng của ${math10PartName}` })).toHaveValue("30");
      await expect(page.getByRole("textbox", { name: `Điểm của ${math10PartName}` })).toHaveValue("10");
      const summary = page.getByRole("region", { name: "Tóm tắt" });
      await expect(summary).toContainText("10");
      await expect(summary).toContainText("30 phút");

      await page.goto(`${ADMIN_URL}/exams/${math10Id}/review`);
      const check = await continueToReviewInUi(page, math10Id);
      expect(check.status).toBe("VALID");
      const pathsSection = await expandPathsSection(page);
      await expect(pathsSection.getByText("10 câu · 30 phút", { exact: true }).first()).toBeVisible();

      const previewPanel = await openPreviewTab(page);
      const { result: preview } = await clickAndCapturePreview(
        page,
        math10Id,
        previewPanel.getByRole("button", { name: "Sinh đề xem trước", exact: true }),
      );
      expectWellFormedPaper(preview);
      expect(preview.paper.totalQuestions).toBe(10);
      expect(preview.paper.totalMinutes).toBe(30);
      expect(paperQuestions(preview).map((q) => q.number)).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]);
      await expect(
        previewPanel.getByRole("heading", { name: new RegExp(`${escapeRegex(math10PartName)}.*câu 1–10.*30 phút`) }),
      ).toBeVisible();

      const rawQuestions = previewRawQuestions(preview);
      expect(rawQuestions).toHaveLength(10);
      for (const question of rawQuestions) {
        expect(
          question.knowledge?.code,
          `Câu ${question.code ?? question.number} phải thuộc nhánh DS-TSA-HAM-SO`,
        ).toMatch(/^DS-TSA-HAM-SO($|-)/);
      }
      const stats = previewKnowledgeStats(preview);
      expect(stats.length).toBeGreaterThan(0);
      expect(stats.every((stat) => stat.code === "DS-TSA-HAM-SO")).toBe(true);

      await publishInUi(page, math10Id);
    });

    await test.step("6 mẫu TSA còn lại: tạo, sửa thật, kiểm tra VALID, xem trước GENERATED và công bố", async () => {
      for (const item of REMAINING_TSA_TEMPLATES) {
        const suffix = item.partCode ?? item.subjectCode ?? item.templateCode;
        const examId = await createTsaDraftApi(admin, {
          code: examCode(`QA1-T-${suffix}`),
          name: `TSA ${item.templateCode} QA1 ${RUN_ID}`,
          scope: item.scope,
          partCode: item.partCode,
          subjectCode: item.subjectCode,
          durationMinutes: item.scope === "SUBJECT" ? item.durationMinutes : null,
          maxScore: item.maxScore,
        });
        createdExamIds.push(examId);

        const current = await getStructure(admin, examId);
        const edited = appendQaLabelToStructure(current);
        edited.parts[0]!.durationMinutes = item.durationMinutes;
        await putStructureApi(admin, examId, edited);
        await fillListingApi(admin, examId);
        await ensureExamScoring(admin, examId);

        const check = await checkExamApi(admin, examId);
        await previewExamApi(admin, examId, check.paths![0]!.pathId!);
        const pubRes = await publishApi(admin, examId, [check.paths![0]!.pathId!]);
        expect(pubRes.status(), await pubRes.text()).toBe(200);
      }
    });
  });

  test("2. Học viên: đối chiếu cặp API + UI thẻ bán + chuẩn bị + lượt thi thật cho SUBJECT_HOA (13/20/13) và Toán 40->10 (10/30/10)", async ({
    browser,
  }) => {
    test.setTimeout(SCENARIO_TIMEOUT_MS);
    const context = await browser.newContext();
    await context.addCookies(studentCookies);
    const page = await context.newPage();
    page.setDefaultTimeout(25_000);

    try {
      await test.step("TSA_SUBJECT_HOA (13 câu · 20 phút · 13 điểm): API + UI + lượt thi đánh số 1-13", async () => {
        const { entitlementId } = await purchaseExamViaUi(page, hoaCode);
        await assertCardAndPrepareParity(page, hoaCode, hoaName, entitlementId, {
          questions: 13,
          minutes: 20,
          points: 13,
          parts: [{ name: hoaPartName, questions: 13, minutes: 20, points: 13 }],
        });
        const attemptId = await startAttemptFromPrepareUi(page);
        expect(await answerableDisplayNos(page)).toEqual(Array.from({ length: 13 }, (_, idx) => idx + 1));
        await answerOpenPartAndAssertMatching(page);
        await submitAttemptViaUiAndOpenResult(page, attemptId);
      });

      await test.step("Toán 40->10 (10 câu · 30 phút · 10 điểm): API + UI + lượt thi đánh số 1-10", async () => {
        const { entitlementId } = await purchaseExamViaUi(page, math10Code);
        await assertCardAndPrepareParity(page, math10Code, math10Name, entitlementId, {
          questions: 10,
          minutes: 30,
          points: 10,
          parts: [{ name: math10PartName, questions: 10, minutes: 30, points: 10 }],
        });
        const attemptId = await startAttemptFromPrepareUi(page);
        expect(await answerableDisplayNos(page)).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]);
        await answerOpenPartAndAssertMatching(page);
        await submitAttemptViaUiAndOpenResult(page, attemptId);
      });
    } finally {
      await context.close();
    }
  });

  test("3. Học viên: TSA FULL đã sửa (99/145/99) — hết giờ Phần 1 qua TestClock, làm tiếp Phần 2 & Phần 3, /result và /review", async ({
    browser,
  }) => {
    test.setTimeout(SCENARIO_TIMEOUT_MS);
    const context = await browser.newContext();
    await context.addCookies(studentCookies);
    const page = await context.newPage();
    page.setDefaultTimeout(25_000);

    try {
      const { entitlementId } = await purchaseExamViaUi(page, fullEditedCode);
      await assertCardAndPrepareParity(page, fullEditedCode, fullEditedName, entitlementId, {
        questions: 99,
        minutes: 145,
        points: 99,
        parts: [
          { name: fullPartNames[0]!, questions: 39, minutes: 55, points: 39 },
          { name: fullPartNames[1]!, questions: 20, minutes: 30, points: 20 },
          { name: fullPartNames[2]!, questions: 40, minutes: 60, points: 40 },
        ],
        expectDragDropFormatChip: true,
      });

      const attemptId = await startAttemptFromPrepareUi(page);
      const initialState = await getAttemptStateApi(page.request, attemptId);
      expect(initialState.timing).toBe("PER_PART");
      expect(initialState.navigationMode).toBe("SEQUENTIAL");
      expect(initialState.parts).toHaveLength(3);
      expect(initialState.parts.map((part) => part.state)).toEqual(["OPEN", "PENDING", "PENDING"]);

      expect(await answerableDisplayNos(page)).toEqual(Array.from({ length: 39 }, (_, idx) => idx + 1));
      const timerSeconds = parseTimerSeconds(await page.getByRole("timer").innerText());
      expect(timerSeconds).toBeGreaterThanOrEqual(45 * 60);
      expect(timerSeconds).toBeLessThanOrEqual(55 * 60);

      await answerOpenPartAndAssertMatching(page, { requireMatching: true });

      const deadlineIso = resolveActiveDeadlineIso(initialState);
      expect(deadlineIso).toBeTruthy();

      try {
        const nowMs = Date.parse(await getTestClockNow());
        const stepSeconds = Math.max(5, Math.ceil((Date.parse(deadlineIso!) - nowMs) / 1000) + 10);
        await advanceTestClock(stepSeconds);
        await page.reload();

        await expect
          .poll(
            async () => {
              const state = await getAttemptStateApi(page.request, attemptId);
              return state.parts.map((part) => part.state);
            },
            { timeout: 25_000, message: "Chờ Phần 1 hết giờ đóng và tự mở Phần 2" },
          )
          .toEqual(["CLOSED", "OPEN", "PENDING"]);

        await expect(page.locator("main fieldset[data-attempt-question-fieldset]")).toBeVisible({ timeout: 25_000 });
        const partNav = page.locator('nav[aria-label="Các phần của bài thi"]');
        await expect(partNav).toContainText("Đã hoàn thành");
        await expect(partNav).toContainText("Đang làm");
      } finally {
        await resetTestClock();
      }

      expect(await answerableDisplayNos(page)).toEqual(Array.from({ length: 20 }, (_, idx) => idx + 40));
      await answerOpenPartAndAssertMatching(page);
      await finishActivePartViaUi(page);

      expect(await answerableDisplayNos(page)).toEqual(Array.from({ length: 40 }, (_, idx) => idx + 60));
      await expect(page.locator('[data-subject-header="LY"]')).toContainText("Câu 60–73");
      await expect(page.locator('[data-subject-header="LY"]')).toContainText("14 câu");
      await expect(page.locator('[data-subject-header="HOA"]')).toContainText("Câu 74–86");
      await expect(page.locator('[data-subject-header="HOA"]')).toContainText("13 câu");
      await expect(page.locator('[data-subject-header="SINH"]')).toContainText("Câu 87–99");
      await expect(page.locator('[data-subject-header="SINH"]')).toContainText("13 câu");

      await answerOpenPartAndAssertMatching(page);
      await submitAttemptViaUiAndOpenResult(page, attemptId);

      await expect(page.locator('section[aria-labelledby="result-total-title"]')).toContainText("/99");
      const partsSection = page.locator('section[aria-labelledby="result-parts-title"]');
      await expect(partsSection.getByRole("article")).toHaveCount(3);
      await expect(partsSection).toContainText("/39");
      await expect(partsSection).toContainText("/20");
      await expect(partsSection).toContainText("/40");

      const subjectsSection = page.locator('section[aria-labelledby="result-subjects-title"]');
      await expect(subjectsSection).toContainText(/Vật lí[\s\S]*\/14/);
      await expect(subjectsSection).toContainText(/Hóa học[\s\S]*\/13/);
      await expect(subjectsSection).toContainText(/Sinh học[\s\S]*\/13/);

      const reviewLink = page.getByRole("link", { name: "Xem lại bài" });
      await expect(reviewLink).toHaveAttribute("href", `/attempts/${attemptId}/review`);
      await reviewLink.click();
      await page.waitForURL(new RegExp(`/attempts/${attemptId}/review`), { timeout: 30_000 });

      await expect(page.getByRole("heading", { name: "Xem lại bài làm" })).toBeVisible({ timeout: 20_000 });
      await expect(page.getByText(/đúng trọn câu mới được điểm/i).first()).toBeVisible();
      await expect(page.getByText("Kéo thả", { exact: true }).first()).toBeVisible();
      await expect(page.getByRole("columnheader", { name: "Điểm" })).toHaveCount(0);
    } finally {
      await context.close();
    }
  });

  test("4. Danh mục hệ thống TSA (AC-40): đổi tên cập nhật Bước 1 và khóa sửa mã / cấm xóa", async ({
    context,
    page,
  }) => {
    await loginAdmin(context, "vi");
    const original = await fetchCatalogItem(admin, TSA_KIND_ITEM_ID);
    const renamedVi = `Đánh giá tư duy TSA QA1 ${RUN_ID}`;
    const renamedEn = `HUST TSA QA1 ${RUN_ID}`;

    try {
      await page.goto(`${ADMIN_URL}/catalog?group=EXAM`);
      await page.getByRole("searchbox", { name: "Tìm theo mã hoặc tên" }).fill("TSA");

      const editBtn = page.getByRole("button", { name: new RegExp(`^Sửa ${escapeRegex(original.nameVi)}$`) }).first();
      await expect(editBtn).toBeVisible({ timeout: 20_000 });
      await editBtn.click();

      const dialog = page.getByRole("dialog");
      await expect(dialog).toBeVisible();
      await expect(dialog.getByRole("textbox", { name: /^Mã giá trị/ })).toBeDisabled();
      await dialog.getByRole("textbox", { name: /^Tên tiếng Việt/ }).fill(renamedVi);
      await dialog.getByRole("textbox", { name: "Tên tiếng Anh" }).fill(renamedEn);

      const [patchRes] = await Promise.all([
        page.waitForResponse(
          (res) => res.url().endsWith(`/catalog/items/${TSA_KIND_ITEM_ID}`) && res.request().method() === "PATCH",
        ),
        dialog.getByRole("button", { name: "Lưu", exact: true }).click(),
      ]);
      expect(patchRes.status(), await patchRes.text()).toBe(200);
      await expect(dialog).toBeHidden({ timeout: 15_000 });

      await page.goto(`${ADMIN_URL}/exams/new`);
      await page.getByRole("combobox", { name: /^Kỳ thi/ }).click();
      const renamedOption = page.getByRole("option", { name: new RegExp(escapeRegex(renamedVi)) });
      await expect(renamedOption).toBeVisible({ timeout: 15_000 });
      await renamedOption.click();
      await expect(page.getByRole("region", { name: "Tóm tắt" })).toContainText(renamedVi);

      const current = await fetchCatalogItem(admin, TSA_KIND_ITEM_ID);
      const patchCodeRes = await admin.api.patch(`${ADMIN_URL}/api/v1/admin/catalog/items/${TSA_KIND_ITEM_ID}`, {
        headers: admin.headers,
        data: { code: "TSA_EDIT", version: current.version },
      });
      expect(patchCodeRes.status()).toBe(409);
      expect(((await patchCodeRes.json()) as { code?: string }).code).toBe("CATALOG_ITEM_SYSTEM");

      const deleteRes = await admin.api.delete(
        `${ADMIN_URL}/api/v1/admin/catalog/items/${TSA_KIND_ITEM_ID}?reason=QA1`,
        { headers: admin.headers },
      );
      expect(deleteRes.status()).toBe(409);
      expect(((await deleteRes.json()) as { code?: string }).code).toBe("CATALOG_ITEM_SYSTEM");
    } finally {
      const latest = await fetchCatalogItem(admin, TSA_KIND_ITEM_ID);
      const restoreRes = await admin.api.patch(`${ADMIN_URL}/api/v1/admin/catalog/items/${TSA_KIND_ITEM_ID}`, {
        headers: admin.headers,
        data: { nameVi: original.nameVi, nameEn: original.nameEn, version: latest.version },
      });
      expect(restoreRes.status(), await restoreRes.text()).toBe(200);
    }
  });
});
