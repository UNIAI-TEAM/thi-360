import { expect, request as playwrightRequest, test, type Locator } from "@playwright/test";
import crypto from "node:crypto";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import {
  ADMIN_URL,
  adminApi,
  KNOWLEDGE_GROUP_ID,
  loginAdmin,
  RUN_ID,
  UNIT_LABEL,
  WEB_URL,
  type AdminApi,
} from "./helpers/editor-qa";
import { newAccount, registerViaApi } from "./helpers/mail";
import {
  allSections,
  clickAndCapturePreview,
  continueToReviewInUi,
  createReadyQuestions,
  expandPathsSection,
  expectWellFormedPaper,
  getStructure,
  openPreviewTab,
  paperQuestions,
  SCENARIO_TIMEOUT_MS,
  SOLVER_TIMEOUT_MS,
  type PreviewResultLite,
  type QuestionDraft,
} from "./helpers/wave-2b";

test.describe.configure({ mode: "serial" });
test.setTimeout(SCENARIO_TIMEOUT_MS);

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = resolve(HERE, "../..");

const SUBJECT_CATALOG_IDS: Readonly<Record<string, string>> = {
  TOAN: "00000000-0000-7000-8200-000000000201",
  VAN: "00000000-0000-7000-8200-000000000202",
  LY: "00000000-0000-7000-8200-000000000204",
  HOA: "00000000-0000-7000-8200-000000000205",
  SINH: "00000000-0000-7000-8200-000000000206",
};

const GRADE_CATALOG_IDS: Readonly<Record<string, string>> = {
  G10: "00000000-0000-7000-8200-000000000301",
  G11: "00000000-0000-7000-8200-000000000302",
  G12: "00000000-0000-7000-8200-000000000303",
};

const LEVEL_CATALOG_IDS: Readonly<Record<string, string>> = {
  NB: "00000000-0000-7000-8200-000000000401",
  TH: "00000000-0000-7000-8200-000000000402",
  VD: "00000000-0000-7000-8200-000000000403",
  VDC: "00000000-0000-7000-8200-000000000404",
};

interface ViMessages {
  exams: {
    preview: {
      noteTitle: string;
      generate: string;
      regenerate: string;
      paperSummary: string;
      partRange: string;
    };
    review: {
      publishFirst: string;
      paths: {
        sub: string;
      };
      publishBlocked: {
        listing: string;
      };
      listing: {
        issue: {
          LISTING_PRICE_MISSING: string;
        };
      };
    };
    tsa: {
      check: {
        preview: {
          partsLabel: string;
        };
      };
    };
  };
}

interface TsaMatrixDim {
  code: string;
  value: number;
}

interface TsaChildCondition {
  from: number;
  to: number;
  answerType?: string;
  difficultyCode?: string;
  label?: string;
}

interface TsaTemplateBlock {
  id: string;
  name: string;
  questionType?: string;
  questionCount?: number;
  childConditions?: TsaChildCondition[];
  matrix?: {
    byGrade?: TsaMatrixDim[];
    byDifficulty?: TsaMatrixDim[];
  };
  [key: string]: unknown;
}

interface TsaTemplateSection {
  id: string;
  subjectCode: string;
  questionCount?: number;
  knowledgeScope?: unknown;
  mapidMode?: string;
  mapidRules?: unknown[];
  matrix?: {
    byGrade?: TsaMatrixDim[];
    byDifficulty?: TsaMatrixDim[];
  };
  blocks: TsaTemplateBlock[];
  [key: string]: unknown;
}

interface TsaTemplatePart {
  id: string;
  name?: string;
  questionCount?: number | null;
  durationMinutes?: number | null;
  maxPoints?: number | null;
  questionCountOnPaper?: number;
  questionCountRequired?: number;
  sections: TsaTemplateSection[];
  [key: string]: unknown;
}

interface TsaTemplate {
  code: string;
  scope: "FULL";
  maxScore: number;
  structure: { parts: TsaTemplatePart[] };
}

function loadMessages(): ViMessages {
  return JSON.parse(readFileSync(resolve(REPO_ROOT, "apps/web-admin/src/messages/vi.json"), "utf8")) as ViMessages;
}

function loadTsaFullTemplate(): TsaTemplate {
  const file = resolve(REPO_ROOT, "apps/web-admin/src/features/exams/__tests__/fixtures/exam-templates-tsa.json");
  const raw = JSON.parse(readFileSync(file, "utf8")) as { templates: TsaTemplate[] };
  const found = raw.templates.find((item) => item.code === "TSA_FULL");
  if (!found) throw new Error("Missing TSA_FULL template in fixture");
  return structuredClone(found);
}

const MSG = loadMessages();

async function createKnowledgeLeaf(admin: AdminApi, subjectCode: string, tag: string): Promise<string> {
  const subjectId = SUBJECT_CATALOG_IDS[subjectCode];
  if (!subjectId) throw new Error(`Unknown subject ${subjectCode}`);
  const base = `TSAPREV-${tag}-${RUN_ID}`.toUpperCase();
  const postItem = async (code: string, name: string, parentId: string | null, refItemIds: string[]): Promise<string> => {
    const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/catalog/groups/${KNOWLEDGE_GROUP_ID}/items`, {
      headers: admin.headers,
      data: { code, nameVi: name, nameEn: name, ...(parentId ? { parentId } : {}), ...(refItemIds.length ? { refItemIds } : {}) },
    });
    expect(res.status(), `create knowledge ${code}: ${await res.text()}`).toBe(201);
    return ((await res.json()) as { id: string }).id;
  };
  const root = await postItem(`${base}-C`, `TSA Prev Chapter ${subjectCode} ${RUN_ID}`, null, [
    subjectId,
    GRADE_CATALOG_IDS.G10!,
    GRADE_CATALOG_IDS.G11!,
    GRADE_CATALOG_IDS.G12!,
  ]);
  const lesson = await postItem(`${base}-L`, `TSA Prev Lesson ${subjectCode} ${RUN_ID}`, root, []);
  return postItem(`${base}-K`, `TSA Prev Leaf ${subjectCode} ${RUN_ID}`, lesson, []);
}

function singleQuestionBody(type: string): Record<string, unknown> {
  const option = (label: string, correct: boolean) => ({ id: crypto.randomUUID(), content: `<p>${label}</p>`, correct });
  switch (type) {
    case "SHORT_ANSWER":
      return { type: "SHORT_ANSWER", answers: ["1"], inputHint: null, answerFormat: "INTEGER" };
    case "TRUE_FALSE":
      return {
        type: "TRUE_FALSE",
        statements: Array.from({ length: 4 }, (_, idx) => ({
          id: crypto.randomUUID(),
          content: `<p>Statement ${idx + 1}</p>`,
          answer: idx % 2 === 0,
        })),
      };
    case "MATCHING":
      return {
        type: "MATCHING",
        left: Array.from({ length: 4 }, (_, idx) => ({ id: `l${idx + 1}`, content: `<p>Left ${idx + 1}</p>` })),
        right: Array.from({ length: 5 }, (_, idx) => ({ id: `r${idx + 1}`, content: `<p>Right ${idx + 1}</p>` })),
        pairs: Array.from({ length: 4 }, (_, idx) => ({ leftId: `l${idx + 1}`, rightId: `r${idx + 1}` })),
        reuseRight: false,
      };
    case "SINGLE_CHOICE":
    default:
      return {
        type: "SINGLE_CHOICE",
        options: Array.from({ length: 4 }, (_, idx) => option(String.fromCharCode(65 + idx), idx === 0)),
        shuffleOptions: true,
      };
  }
}

function expandDim(rows: readonly TsaMatrixDim[]): string[] {
  const out: string[] = [];
  for (const row of rows) {
    for (let i = 0; i < row.value; i += 1) out.push(row.code);
  }
  return out;
}

function buildTsaSourceDrafts(leaves: Readonly<Record<string, string>>): QuestionDraft[] {
  const template = loadTsaFullTemplate();
  const drafts: QuestionDraft[] = [];
  let seq = 0;
  const nextSource = (prefix: string) => {
    seq += 1;
    return `TSAP-${prefix}-${seq}-${RUN_ID}`.toUpperCase().slice(0, 60);
  };

  // Toán dùng MT như Toán HSA (UNI-3060): bốn dạng câu, ma trận lớp × độ khó của môn. Câu thứ i nhận lớp và mức thứ i của
  // hai chiều đã trải ra, nên mỗi bản sao tự thỏa cả số câu theo dạng lẫn hai chiều của ma trận.
  const mathSection = template.structure.parts[0]!.sections[0]!;
  const mathGrades = expandDim(mathSection.matrix?.byGrade ?? []);
  const mathLevels = expandDim(mathSection.matrix?.byDifficulty ?? []);
  for (let copy = 1; copy <= 2; copy += 1) {
    let slot = 0;
    for (const block of mathSection.blocks) {
      const type = block.questionType ?? "SINGLE_CHOICE";
      for (let index = 0; index < (block.questionCount ?? 0); index += 1, slot += 1) {
        drafts.push({
          type,
          subjectCode: "TOAN",
          gradeCode: mathGrades[slot] ?? "G12",
          difficultyCode: mathLevels[slot] ?? "TH",
          knowledge: [{ nodeId: leaves.TOAN!, primary: true }],
          content: `<p>${UNIT_LABEL}TSA Math ${type} ${slot + 1} copy ${copy} ${RUN_ID}</p>`,
          body: singleQuestionBody(type),
          sourceCode: nextSource(`M${slot + 1}`),
        });
      }
    }
  }

  // Đọc hiểu dùng MT như Toán HSA (uniworkos 1764): 2 bài đọc × 10 câu con, độ khó cấp môn (NB 4, TH 8, VD 8 → mỗi bài 2 NB, 4 TH, 4 VD).
  const readingSection = template.structure.parts[1]!.sections[0]!;
  const readingBlock = readingSection.blocks[0]!;
  const readingSetSize = Number(readingBlock.setSize ?? 10);
  const readingSetCount = Number(readingBlock.setCount ?? 2);
  const perSetLevels = expandDim(
    (readingSection.matrix?.byDifficulty ?? []).map((item) => ({
      code: item.code,
      value: Math.round(item.value / readingSetCount),
    })),
  );
  for (let copy = 1; copy <= 4; copy += 1) {
    const children = Array.from({ length: readingSetSize }, (_, idx) => {
      const childType = idx === 2 || idx === 7 ? "TRUE_FALSE" : idx === 9 ? "SHORT_ANSWER" : "SINGLE_CHOICE";
      const diff = perSetLevels[idx] ?? "TH";
      return {
        type: childType,
        content: `<p>${UNIT_LABEL}TSA Reading set ${copy} child ${idx + 1} ${RUN_ID}</p>`,
        body: singleQuestionBody(childType),
        gradeItemId: GRADE_CATALOG_IDS.G12!,
        levelItemId: LEVEL_CATALOG_IDS[diff]!,
        knowledgeItemIds: [leaves.VAN!],
      };
    });
    drafts.push({
      type: "QUESTION_SET",
      subjectCode: "VAN",
      gradeCode: "G12",
      difficultyCode: "TH",
      knowledge: [{ nodeId: leaves.VAN!, primary: true }],
      content: `<p>${UNIT_LABEL}TSA Reading passage ${copy} ${RUN_ID}</p>`,
      body: {
        type: "QUESTION_SET",
        passage: `<p>${UNIT_LABEL}TSA Reading passage ${copy} ${RUN_ID}</p>`,
        children,
      },
      sourceCode: nextSource(`R${copy}`),
    });
  }

  const scienceSizes: Readonly<Record<string, readonly number[]>> = {
    LY: [5, 5, 4],
    HOA: [5, 4, 4],
    SINH: [5, 4, 4],
  };
  for (const section of template.structure.parts[2]!.sections) {
    const subject = section.subjectCode;
    const grades = expandDim(section.matrix?.byGrade ?? []);
    const levels = expandDim(section.matrix?.byDifficulty ?? []);
    const sizes = scienceSizes[subject]!;
    for (let copy = 1; copy <= 2; copy += 1) {
      let cursor = 0;
      for (const [setIdx, size] of sizes.entries()) {
        const children = Array.from({ length: size }, (_, childIdx) => {
          const slot = cursor + childIdx;
          const grade = grades[slot] ?? "G12";
          const level = levels[slot] ?? "TH";
          const childType = setIdx === 0 && childIdx === 0 ? "SHORT_ANSWER" : "SINGLE_CHOICE";
          return {
            type: childType,
            content: `<p>${UNIT_LABEL}TSA ${subject} bundle ${copy} set ${setIdx + 1} child ${childIdx + 1} ${RUN_ID}</p>`,
            body: singleQuestionBody(childType),
            gradeItemId: GRADE_CATALOG_IDS[grade]!,
            levelItemId: LEVEL_CATALOG_IDS[level]!,
            knowledgeItemIds: [leaves[subject]!],
          };
        });
        cursor += size;
        drafts.push({
          type: "QUESTION_SET",
          subjectCode: subject,
          gradeCode: grades[cursor - size] ?? "G12",
          difficultyCode: levels[cursor - size] ?? "TH",
          knowledge: [{ nodeId: leaves[subject]!, primary: true }],
          content: `<p>${UNIT_LABEL}TSA ${subject} set ${copy}-${setIdx + 1} ${RUN_ID}</p>`,
          body: {
            type: "QUESTION_SET",
            passage: `<p>${UNIT_LABEL}TSA ${subject} passage ${copy}-${setIdx + 1} ${RUN_ID}</p>`,
            children,
          },
          sourceCode: nextSource(`${subject}${copy}`),
        });
      }
    }
  }

  return drafts;
}

async function createTsaFullExam(
  admin: AdminApi,
  leaves: Readonly<Record<string, string>>,
  options: { suffix: string; name: string; mathCount39?: boolean },
): Promise<string> {
  const template = loadTsaFullTemplate();
  const parts = template.structure.parts;
  for (const part of parts) {
    for (const section of part.sections) {
      section.mapidMode = "ALL";
      delete section.mapidRules;
      section.knowledgeScope = { nodeIds: [leaves[section.subjectCode]!] };
    }
  }
  if (options.mathCount39) {
    const mathPart = parts[0]!;
    mathPart.questionCount = 39;
    mathPart.questionCountOnPaper = 39;
    mathPart.questionCountRequired = 39;
    mathPart.durationMinutes = 55;
    mathPart.maxPoints = 39;
    // Bớt câu Một lựa chọn đầu tiên: một câu ở dòng đầu và ở mức đầu (còn câu) của mỗi chiều ma trận môn, đúng lớp và mức mà
    // buildTsaSourceDrafts gán cho câu đó.
    const mathSection = mathPart.sections[0]!;
    mathSection.questionCount = 39;
    mathSection.blocks[0]!.questionCount = mathSection.blocks[0]!.questionCount! - 1;
    for (const values of [mathSection.matrix?.byGrade ?? [], mathSection.matrix?.byDifficulty ?? []]) {
      const first = values.find((item) => item.value > 0);
      if (first) first.value -= 1;
    }
  }

  const maxScore = options.mathCount39 ? 99 : template.maxScore;
  const created = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": crypto.randomUUID() },
    data: {
      code: `TSA-PRV-${options.suffix}-${RUN_ID}`.toUpperCase().slice(0, 30),
      name: options.name,
      kind: "TSA",
      scope: "FULL",
      buildMode: "STANDARD",
      durationMinutes: null,
      maxScore,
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
  expect(allSections(saved).length).toBeGreaterThanOrEqual(5);
  return id;
}

async function visibleQuestionCodes(panel: Locator): Promise<string[]> {
  return panel.getByText(/^[A-Z0-9-]+ · v\d+$/).allInnerTexts();
}

test.describe("TSA xem trước & bước 4 (T17)", () => {
  let leaves: Record<string, string> = {};
  let fullExamId = "";

  test.beforeAll(async () => {
    const admin = await adminApi();
    try {
      const codes = ["TOAN", "VAN", "LY", "HOA", "SINH"] as const;
      const entries = await Promise.all(codes.map(async (code) => [code, await createKnowledgeLeaf(admin, code, code)] as const));
      leaves = Object.fromEntries(entries);
      await createReadyQuestions(admin, buildTsaSourceDrafts(leaves));
      fullExamId = await createTsaFullExam(admin, leaves, { suffix: "FULL", name: `TSA Preview ${RUN_ID}` });
    } finally {
      await admin.api.dispose();
    }
  });

  test("AC-2 (TSA AC 50): chuyển thẻ ba phần giữ mã câu (0 POST), Sinh lại gọi 1 lần seed mới, 2 hạt cho 2 đề khác, double-click không gọi chồng", async ({
    context,
    page,
  }) => {
    await loginAdmin(context, "vi");
    await page.goto(`${ADMIN_URL}/exams/${fullExamId}/review`);
    const panel = await openPreviewTab(page);

    const generateBtn = panel.getByRole("button", { name: MSG.exams.preview.generate, exact: true });
    const first = await clickAndCapturePreview(page, fullExamId, generateBtn);
    expectWellFormedPaper(first.result);
    const firstSeed = first.request.seed as number;

    const partTabs = panel.getByRole("tablist", { name: MSG.exams.tsa.check.preview.partsLabel });
    await expect(partTabs.getByRole("tab")).toHaveCount(3);
    const initialMathCodes = await visibleQuestionCodes(panel);
    expect(initialMathCodes.length).toBeGreaterThan(0);

    let switchCalls = 0;
    const countSwitches = (req: { method: () => string; url: () => string }) => {
      if (req.method() === "POST" && req.url().endsWith(`/exams/${fullExamId}/preview`)) switchCalls += 1;
    };
    page.on("request", countSwitches);

    await partTabs.getByRole("tab").nth(1).click();
    await expect(panel.getByRole("heading", { name: new RegExp(first.result.paper.parts[1]!.name ?? "") })).toBeVisible();
    await partTabs.getByRole("tab").nth(2).click();
    await expect(panel.getByRole("heading", { name: new RegExp(first.result.paper.parts[2]!.name ?? "") })).toBeVisible();
    await partTabs.getByRole("tab").nth(0).click();
    await expect(panel.getByRole("heading", { name: new RegExp(first.result.paper.parts[0]!.name ?? "") })).toBeVisible();

    expect(await visibleQuestionCodes(panel)).toEqual(initialMathCodes);
    expect(switchCalls).toBe(0);
    page.off("request", countSwitches);

    const regenerateBtn = panel.getByRole("button", { name: MSG.exams.preview.regenerate, exact: true });
    let regenCalls = 0;
    const countRegen = (req: { method: () => string; url: () => string }) => {
      if (req.method() === "POST" && req.url().endsWith(`/exams/${fullExamId}/preview`)) regenCalls += 1;
    };
    page.on("request", countRegen);
    const regenerated = await clickAndCapturePreview(page, fullExamId, regenerateBtn);
    expectWellFormedPaper(regenerated.result);
    expect(regenCalls).toBe(1);
    expect(regenerated.request.seed).not.toBe(firstSeed);
    page.off("request", countRegen);

    let activeSeed = 101;
    const previewPattern = `**/api/v1/admin/exams/${fullExamId}/preview`;
    await page.route(previewPattern, async (route) => {
      const payload = route.request().postDataJSON() as Record<string, unknown>;
      await route.continue({ postData: JSON.stringify({ ...payload, seed: activeSeed }) });
    });

    const captureSeeded = async (seed: number): Promise<PreviewResultLite> => {
      activeSeed = seed;
      const run = await clickAndCapturePreview(page, fullExamId, regenerateBtn);
      expectWellFormedPaper(run.result);
      expect(run.request.seed).toBe(seed);
      return run.result;
    };

    const paperA = await captureSeeded(101);
    const paperB = await captureSeeded(202);
    expect(paperQuestions(paperA).map((q) => q.code)).not.toEqual(paperQuestions(paperB).map((q) => q.code));
    await page.unroute(previewPattern);

    let heldCalls = 0;
    let releaseHold!: () => void;
    const holdPromise = new Promise<void>((resolveHold) => {
      releaseHold = resolveHold;
    });
    await page.route(previewPattern, async (route) => {
      heldCalls += 1;
      await holdPromise;
      await route.continue();
    });

    const responsePromise = page.waitForResponse(
      (res) => res.url().endsWith(`/exams/${fullExamId}/preview`) && res.request().method() === "POST",
      { timeout: SOLVER_TIMEOUT_MS },
    );
    await regenerateBtn.click();
    await expect.poll(() => heldCalls, { timeout: 5_000 }).toBe(1);
    await regenerateBtn.click({ force: true });
    await page.waitForTimeout(150);
    expect(heldCalls).toBe(1);
    releaseHold();
    const settled = await responsePromise;
    expect(settled.status()).toBe(200);
    await page.unroute(previewPattern);
  });

  test("AC-3 (TSA AC 49): đủ nguồn chưa có giá -> xem trước mở, Công bố khóa và dẫn tới lỗi giá, lượt và lịch sử học viên không đổi", async ({
    context,
    page,
  }) => {
    const admin = await adminApi();
    const studentCookies = await registerViaApi(newAccount("tsaac3"));
    const studentApi = await playwrightRequest.newContext({
      baseURL: WEB_URL,
      storageState: { cookies: studentCookies, origins: [] },
    });

    try {
      const [beforeExamRes, beforeAllRes, beforeHistoryRes] = await Promise.all([
        admin.api.get(`${ADMIN_URL}/api/v1/admin/attempts?exam=${encodeURIComponent(fullExamId)}&size=1`),
        admin.api.get(`${ADMIN_URL}/api/v1/admin/attempts?size=1`),
        studentApi.get(`${WEB_URL}/api/v1/me/attempts?size=20`),
      ]);
      expect(beforeExamRes.status()).toBe(200);
      expect(beforeAllRes.status()).toBe(200);
      expect(beforeHistoryRes.status()).toBe(200);
      const beforeExamTotal = ((await beforeExamRes.json()) as { totalItems: number }).totalItems;
      const beforeAllTotal = ((await beforeAllRes.json()) as { totalItems: number }).totalItems;
      const beforeHistory = (await beforeHistoryRes.json()) as { totalItems: number; items: unknown[] };

      const attemptApiCalls: string[] = [];
      page.on("request", (req) => {
        if (req.url().includes("/api/v1/me/attempts")) attemptApiCalls.push(`${req.method()} ${req.url()}`);
      });

      await loginAdmin(context, "vi");
      await page.goto(`${ADMIN_URL}/exams/${fullExamId}/review`);
      await continueToReviewInUi(page, fullExamId);

      // UNI-3219: lý do chặn công bố khi cấu trúc hợp lệ nhưng Thông tin bán có lỗi nằm ở liên kết dưới nút Công bố.
      const [listingBefore, listingAfter] = MSG.exams.review.publishBlocked.listing.split("{count, number}");
      const escapeRegex = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
      await expect(page.getByTestId("publish-blocked-reason")).toHaveText(
        new RegExp(`^${escapeRegex(listingBefore!)}\\d+${escapeRegex(listingAfter ?? "")}$`),
      );
      const publishBtn = page.getByRole("button", { name: MSG.exams.review.publishFirst, exact: true });
      await expect(publishBtn).toBeDisabled();

      const priceError = page.getByText(MSG.exams.review.listing.issue.LISTING_PRICE_MISSING, { exact: true });
      await expect(priceError).toBeVisible();
      const priceRow = priceError.locator("xpath=ancestor::li[1]");
      await expect(priceRow.getByRole("link")).toHaveAttribute(
        "href",
        `/exams/${fullExamId}/listing?field=listPriceVnd&from=review`,
      );

      const panel = await openPreviewTab(page);
      await expect(panel.getByText(MSG.exams.preview.noteTitle, { exact: true }).first()).toBeVisible();
      const generated = await clickAndCapturePreview(
        page,
        fullExamId,
        panel.getByRole("button", { name: MSG.exams.preview.generate, exact: true }),
      );
      expectWellFormedPaper(generated.result);
      await expect(publishBtn).toBeDisabled();
      expect(attemptApiCalls).toEqual([]);

      const [afterExamRes, afterAllRes, afterHistoryRes] = await Promise.all([
        admin.api.get(`${ADMIN_URL}/api/v1/admin/attempts?exam=${encodeURIComponent(fullExamId)}&size=1`),
        admin.api.get(`${ADMIN_URL}/api/v1/admin/attempts?size=1`),
        studentApi.get(`${WEB_URL}/api/v1/me/attempts?size=20`),
      ]);
      expect(((await afterExamRes.json()) as { totalItems: number }).totalItems).toBe(beforeExamTotal);
      expect(((await afterAllRes.json()) as { totalItems: number }).totalItems).toBe(beforeAllTotal);
      expect(await afterHistoryRes.json()).toEqual(beforeHistory);
    } finally {
      await studentApi.dispose();
      await admin.api.dispose();
    }
  });

  test("AC-5 (TSA AC 89): bài TSA FULL Toán 39 câu -> bước 4 và xem trước hiện 99 câu, 145 phút, dải 1–39, 40–59, 60–99 theo ma trận", async ({
    context,
    page,
  }) => {
    const admin = await adminApi();
    let exam39Id = "";
    try {
      exam39Id = await createTsaFullExam(admin, leaves, {
        suffix: "39Q",
        name: `TSA 39Q ${RUN_ID}`,
        mathCount39: true,
      });
    } finally {
      await admin.api.dispose();
    }

    await loginAdmin(context, "vi");
    await page.goto(`${ADMIN_URL}/exams/${exam39Id}/review`);
    await continueToReviewInUi(page, exam39Id);
    const pathsSection = await expandPathsSection(page);
    const expectedPathSub = MSG.exams.review.paths.sub
      .replace("{questions, number}", "99")
      .replace("{minutes, number}", "145");
    await expect(pathsSection.getByText(expectedPathSub, { exact: true })).toBeVisible();

    const panel = await openPreviewTab(page);
    const { result } = await clickAndCapturePreview(
      page,
      exam39Id,
      panel.getByRole("button", { name: MSG.exams.preview.generate, exact: true }),
    );
    expectWellFormedPaper(result);
    expect(result.paper.totalQuestions).toBe(99);
    expect(result.paper.totalMinutes).toBe(145);

    const expectedSummary = MSG.exams.preview.paperSummary
      .replace("{questions, number}", "99")
      .replace("{points}", "99")
      .replace("{minutes, number}", "145")
      .replace(/\{shared[\s\S]*\}$/, "");
    await expect(panel.getByText(expectedSummary, { exact: true })).toBeVisible();
    expect(result.paper.parts[0]).toMatchObject({ firstNumber: 1, lastNumber: 39 });
    expect(result.paper.parts[1]).toMatchObject({ firstNumber: 40, lastNumber: 59 });
    expect(result.paper.parts[2]).toMatchObject({ firstNumber: 60, lastNumber: 99 });

    const rangeText = (first: number, last: number, minutes?: number) => {
      const base = MSG.exams.preview.partRange.split("{hasMinutes")[0]!
        .replace("{first, number}", String(first))
        .replace("{last, number}", String(last));
      if (minutes === undefined) return base;
      const minsChunk = MSG.exams.preview.partRange.match(/yes \{([^}]*\{minutes, number\}[^}]*)\}/)?.[1] ?? "";
      return `${base}${minsChunk.replace("{minutes, number}", String(minutes))}`;
    };

    const partTabs = panel.getByRole("tablist", { name: MSG.exams.tsa.check.preview.partsLabel });
    await expect(panel.getByRole("heading", { name: new RegExp(`· ${rangeText(1, 39, 55)}`) })).toBeVisible();

    await partTabs.getByRole("tab").nth(1).click();
    await expect(panel.getByRole("heading", { name: new RegExp(`· ${rangeText(40, 59, 30)}`) })).toBeVisible();

    await partTabs.getByRole("tab").nth(2).click();
    await expect(panel.getByRole("heading", { name: new RegExp(`· ${rangeText(60, 99, 60)}`) })).toBeVisible();
    const scienceBlocks = result.paper.parts[2]!.blocks ?? [];
    // Khoa học như HSA (UNI-3060): mỗi môn hai dòng chùm cố định cỡ (Lý 2 × 5 + 1 × 4, Hóa và Sinh 2 × 4 + 1 × 5).
    expect(scienceBlocks.map((blk) => [blk.subjectCode, blk.firstNumber, blk.lastNumber])).toEqual([
      ["LY", 60, 69],
      ["LY", 70, 73],
      ["HOA", 74, 81],
      ["HOA", 82, 86],
      ["SINH", 87, 94],
      ["SINH", 95, 99],
    ]);
    // Mỗi dòng ma trận là một khối có tiêu đề riêng, như HSA.
    for (const [first, last] of [[60, 69], [70, 73], [74, 81], [82, 86], [87, 94], [95, 99]]) {
      await expect(panel.getByRole("heading", { level: 4, name: new RegExp(`câu ${first}–${last}(?!\\d)`) })).toBeVisible();
    }
  });
});
