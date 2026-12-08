import { expect, request as playwrightRequest, test, type Browser, type BrowserContext, type Page } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { copyFileSync, existsSync, mkdirSync } from "node:fs";
import path from "node:path";
import {
  ADMIN_URL,
  RUN_ID,
  WEB_URL,
  adminApi,
  createKnowledgeTree,
  loginAdmin,
  type AdminApi,
} from "./helpers/editor-qa";
import {
  answerUnitAt,
  ensureDsReady,
  purchaseExamViaUi,
  startAttemptFromPrepare,
  waitForSavedStatus,
} from "./helpers/attempt-fixtures";
import { ACCOUNT_PASSWORD, createVerifiedAccount, type E2eAccount, type SessionCookies } from "./helpers/mail";
import {
  cellLabel,
  expectMatrixClean,
  launchMatrixBrowser,
  matrixCells,
  openMatrixContext,
  applyMatrixCookies,
  type MatrixCell,
  type MatrixLang,
} from "./helpers/visual-matrix";
import { SCENARIO_TIMEOUT_MS, SOLVER_TIMEOUT_MS, allSections, getStructure, publishApi, type CheckResult } from "./helpers/wave-2b";
import { ensureExamScoring } from "./helpers/exam-scoring";

const SHOTS_DIR = path.resolve(process.cwd(), "test-results", "qa-tsa-visual");
process.env.THI360_VISUAL_DIR ||= SHOTS_DIR;

const EXAM_CATALOG_GROUP_ID = "00000000-0000-7000-8100-000000000001";
const SESSION_MAX_AGE_MS = 3 * 60 * 1000;

const ADMIN_OVERFLOW = {
  scope: "main",
  allowAccessibleScroller: true,
  ignore: 'pre,input,textarea,select,.katex-display,nav ul.overflow-x-auto,[role="tablist"][data-variant="content"].overflow-x-auto',
} as const;

const STUDENT_STRICT_OVERFLOW = {
  allowAccessibleScroller: true,
} as const;

const STUDENT_REVIEW_OVERFLOW = {
  allowAccessibleScroller: true,
  ignore: "pre,input,textarea,select,.katex-display,nav ul.overflow-x-auto",
} as const;

const PLAYER_OVERFLOW = {
  allowAccessibleScroller: true,
  ignore: "pre,input,textarea,select,.katex-display,nav.overflow-x-auto",
} as const;

const RAW_I18N_KEY_RE =
  /(?:^|[\s:([{"'`])((?:exams|attempt|storefront|catalog|questions|common|auth)\.[a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_-]+)+)(?=$|[\s.,;:!?)\]"'`])/g;

type ScreenApp = "admin" | "student";

export interface TsaVisualScreen {
  id: string;
  app: ScreenApp;
  specRefs: readonly string[];
  description: string;
  dataSource: string;
}

export const TSA_VISUAL_SCREENS: readonly TsaVisualScreen[] = [
  {
    id: "admin-catalog-tsa",
    app: "admin",
    specRefs: ["R-1", "AC-1", "AC-2", "R-13", "AC-63"],
    description: "Danh mục Kỳ thi hiển thị mã TSA song ngữ theo dữ liệu máy chủ",
    dataSource: "GET /api/v1/admin/catalog/groups/{id}/items trên /catalog?group=EXAM",
  },
  {
    id: "admin-step1-tsa",
    app: "admin",
    specRefs: ["R-1", "R-2", "AC-1", "AC-5", "AC-6", "R-8", "R-13", "AC-63"],
    description: "Bước 1 tạo đề chọn kỳ TSA với tóm tắt và bảng 3 phần",
    dataSource: "Trang /exams/new chọn mẫu TSA_FULL mặc định",
  },
  {
    id: "admin-structure-math-matrix",
    app: "admin",
    specRefs: ["R-3", "R-6", "R-9", "R-13", "AC-63", "UNI-3060"],
    description: "Cấu trúc Tư duy Toán học theo ma trận như Toán HSA: bốn dạng câu, lớp × độ khó, mặc định Không giới hạn MAPID",
    dataSource: "Bản nháp TSA_FULL thật (môn TOAN)",
  },
  {
    id: "admin-structure-reading",
    app: "admin",
    specRefs: ["R-4", "R-6", "R-13", "AC-63", "UNI-1764"],
    description: "Tư duy Đọc hiểu (Ngữ văn) theo ma trận như Toán HSA: 2 bài đọc × 10 câu con, độ khó 4/8/8, ẩn Khối lớp, mặc định Không giới hạn MAPID",
    dataSource: "Bản nháp TSA_FULL thật (môn VAN)",
  },
  {
    id: "admin-structure-science-matrix",
    app: "admin",
    specRefs: ["R-5", "R-13", "AC-63", "UNI-3060"],
    description: "Khoa học Hóa học theo ma trận như Toán HSA: dòng chùm 4 câu và 5 câu, lớp × độ khó, mặc định Không giới hạn MAPID",
    dataSource: "Bản nháp TSA_FULL thật (môn HOA)",
  },
  {
    id: "admin-step4-review",
    app: "admin",
    specRefs: ["R-10", "AC-49", "AC-51", "R-13", "AC-63"],
    description: "Bước 4 kiểm tra cấu hình toàn bài của đề TSA FULL công bố",
    dataSource: "Đề công bố thật DS-TSA-FULL",
  },
  {
    id: "admin-preview-tsa",
    app: "admin",
    specRefs: ["R-10", "R-14", "AC-49", "AC-50", "AC-75", "R-13", "AC-63"],
    description: "Đề xem trước tĩnh 3 phần TSA giữ bảng xem lại, không có ô kéo thả",
    dataSource: "Đề xem trước của DS-TSA-FULL",
  },
  {
    id: "admin-trial-tsa-drag",
    app: "admin",
    specRefs: ["R-10", "R-14", "AC-49", "AC-74", "AC-75", "R-13", "AC-63"],
    description: "Màn làm thử đề của quản trị với câu Kéo thả và khay thẻ",
    dataSource: "Phiên làm thử đề xem trước trên DS-TSA-FULL",
  },
  {
    id: "admin-trial-tsa-result",
    app: "admin",
    specRefs: ["R-7", "R-10", "R-14", "AC-33", "AC-75", "AC-87", "R-13", "AC-63"],
    description: "Kết quả chấm thử của quản trị sau khi bấm Nộp bài & Chấm thử",
    dataSource: "Kết quả POST /preview/{previewId}/grade của DS-TSA-FULL",
  },
  {
    id: "admin-question-preview-drag",
    app: "admin",
    specRefs: ["R-14", "AC-75", "R-13", "AC-63"],
    description: "Xem trước câu hỏi Kéo thả đơn lẻ trong ngân hàng câu hỏi",
    dataSource: "Câu MATCHING trích từ đề xem trước DS-TSA-FULL",
  },
  {
    id: "student-storefront-tsa",
    app: "student",
    specRefs: ["R-1", "R-8", "AC-3", "AC-41", "R-13", "AC-63"],
    description: "Cửa hàng học viên lọc theo kỳ thi TSA",
    dataSource: "Trang /?kind=TSA với sản phẩm DS-TSA-* công bố thật",
  },
  {
    id: "student-prepare-tsa",
    app: "student",
    specRefs: ["R-7", "R-11", "AC-33", "AC-53", "R-13", "AC-63"],
    description: "Màn chuẩn bị thi TSA FULL hiển thị 3 phần và quy tắc chấm Đúng/Sai",
    dataSource: "Quyền thi đã mua của DS-TSA-FULL",
  },
  {
    id: "student-start-failure-tsa",
    app: "student",
    specRefs: ["R-11", "AC-57", "R-13", "AC-63"],
    description: "Thông báo lỗi khi bắt đầu lượt thi TSA bị thiếu câu nguồn",
    dataSource: "Đề TSA Toán 3 vị trí đã công bố rồi retire câu nguồn vị trí 2",
  },
  {
    id: "student-attempt-tsa-drag",
    app: "student",
    specRefs: ["R-11", "R-14", "AC-54", "AC-64", "AC-69", "AC-70", "AC-74", "R-13", "AC-63"],
    description: "Màn làm bài học viên phần Tư duy Toán học hiển thị câu Kéo thả và khay thẻ",
    dataSource: "Lượt đang mở thật trên DS-TSA-FULL",
  },
  {
    id: "student-attempt-tsa-set",
    app: "student",
    specRefs: ["R-11", "AC-54", "AC-56", "R-13", "AC-63"],
    description: "Màn làm bài học viên phần Tư duy Đọc hiểu với chùm ngữ liệu và câu con",
    dataSource: "Lượt đang mở thật trên DS-TSA-PART-READING",
  },
  {
    id: "student-result-tsa",
    app: "student",
    specRefs: ["R-7", "R-11", "AC-33", "AC-37", "AC-58", "AC-59", "R-13", "AC-63"],
    description: "Kết quả bài thi TSA FULL với điểm tổng và chi tiết từng phần",
    dataSource: "Lượt thi thật trên DS-TSA-FULL đã nộp 3 phần",
  },
  {
    id: "student-review-tsa",
    app: "student",
    specRefs: ["R-7", "R-11", "AC-33", "AC-38", "AC-58", "R-13", "AC-63"],
    description: "Xem lại bài làm và đáp án chi tiết của bài thi TSA FULL",
    dataSource: "Lượt thi thật đã hoàn thành trên DS-TSA-FULL",
  },
] as const;

interface AdminSessionState {
  cookies: SessionCookies;
  issuedAt: number;
}

interface StudentSessionState {
  account: E2eAccount;
  cookies: SessionCookies;
  issuedAt: number;
}

interface PreviewPaperShape {
  parts?: Array<{
    blocks?: Array<{
      items?: Array<{
        kind?: string;
        question?: { questionId?: string; type?: string; code?: string; content?: string };
        set?: {
          passage?: string;
          children?: Array<{ questionId?: string; type?: string; code?: string; content?: string }>;
        };
      }>;
    }>;
  }>;
}

interface KnowledgeTreeNode {
  id: string;
  code: string;
  name: string;
  children?: KnowledgeTreeNode[];
}

interface AdminContentReference {
  knowledgeTree?: KnowledgeTreeNode[];
}

interface TsaSectionExtras {
  mapidMode?: "ALL" | "MATRIX";
  blocks?: Array<{ id?: string; name?: string; topicLabel?: string }>;
  mapidRules?: Array<{
    type?: string;
    groupId?: string | null;
    nodeIds?: string[];
    unresolved?: Array<{ name?: string }>;
  }>;
}

interface TsaVisualFixtureState {
  dsFullId: string;
  dsFullPreviewId: string;
  matchingQuestionId: string;
  draftFullId: string;
  draftFullMathSectionId: string;
  draftFullReadingSectionId: string;
  draftFullHoaSectionId: string;
  shortageEntitlementId: string;
  prepareFullEntitlementId: string;
  dragAttemptId: string;
  setAttemptId: string;
  completedAttemptId: string;
  studentPrepare: StudentSessionState;
  studentPlayer: StudentSessionState;
  studentShortage: StudentSessionState;
  catalogAllow: RegExp[];
  partDurationAllow: RegExp[];
  readingAllow: RegExp[];
  scienceAllow: RegExp[];
  questionPreviewAllow: RegExp[];
  storefrontAllow: RegExp[];
}

test.setTimeout(360_000);

let sharedBrowser: Browser | undefined;
let state: TsaVisualFixtureState | undefined;
let adminSession: AdminSessionState | undefined;
const createdExamIds: string[] = [];
const createdQuestions: Array<{ id: string; revision: number }> = [];

function getState(): TsaVisualFixtureState {
  if (!state) throw new Error("Fixture QA1 TSA visual chưa được khởi tạo");
  return state;
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function stripHtml(html: string): string {
  return html
    .replace(/<[^>]*>/g, " ")
    .replace(/&nbsp;/g, " ")
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/\s+/g, " ")
    .trim();
}

function exactPatterns(values: Iterable<string>): RegExp[] {
  const unique = new Set<string>();
  for (const raw of values) {
    const clean = raw.replace(/\s+/g, " ").trim();
    if (clean) unique.add(clean);
  }
  return [...unique].map((text) => new RegExp(`^${escapeRegExp(text)}$`));
}

function buildMapidRuleAriaPatterns(
  section: TsaSectionExtras | undefined,
  knowledgeEn: ReadonlyMap<string, { code: string; name: string }>,
): RegExp[] {
  if (!section || section.mapidMode === "ALL") return [];

  const patterns: RegExp[] = [];
  const blockNameById = new Map<string, string>();
  for (const block of section.blocks ?? []) {
    const clean = (block.name ?? "").replace(/\s+/g, " ").trim();
    if (!clean) continue;
    if (block.id) blockNameById.set(block.id, clean);
    const esc = escapeRegExp(clean);
    patterns.push(
      new RegExp(`^MAPID rules of row ${esc}$`),
      new RegExp(`^Add a MAPID rule for row ${esc}$`),
    );
  }

  const listFormat = new Intl.ListFormat("en", { type: "disjunction" });
  for (const rule of section.mapidRules ?? []) {
    if (rule.type !== "SOURCE" || !rule.groupId || !rule.nodeIds?.length) continue;
    const blockName = blockNameById.get(rule.groupId);
    if (!blockName) continue;
    const topicLabels = rule.nodeIds.map((nodeId) => {
      const node = knowledgeEn.get(nodeId);
      return node?.name || node?.code || nodeId;
    });
    const topics = listFormat.format(topicLabels).replace(/\s+/g, " ").trim();
    patterns.push(
      new RegExp(`^(?:Edit|Delete) rule: ${escapeRegExp(blockName)} · Source only from ${escapeRegExp(topics)}$`),
    );
  }
  return patterns;
}

async function fetchAdminContentReferenceEn(admin: AdminApi): Promise<{
  knowledgeEn: Map<string, { code: string; name: string }>;
}> {
  const storage = await admin.api.storageState();
  const adminHost = new URL(ADMIN_URL).hostname;
  const ctx = await playwrightRequest.newContext({
    baseURL: ADMIN_URL,
    storageState: {
      ...storage,
      cookies: [
        ...storage.cookies.filter((c) => c.name !== "thi360_locale"),
        {
          name: "thi360_locale",
          value: "en",
          domain: adminHost,
          path: "/",
          expires: -1,
          httpOnly: false,
          secure: ADMIN_URL.startsWith("https://"),
          sameSite: "Lax",
        },
      ],
    },
  });
  try {
    const res = await ctx.get(`${ADMIN_URL}/api/v1/admin/content-reference`, {
      headers: admin.headers,
    });
    expect(res.status(), `GET /api/v1/admin/content-reference (en): ${await res.text()}`).toBe(200);
    const body = (await res.json()) as AdminContentReference;
    const knowledgeEn = new Map<string, { code: string; name: string }>();
    const visit = (nodes: readonly KnowledgeTreeNode[]) => {
      for (const node of nodes) {
        knowledgeEn.set(node.id, { code: node.code, name: node.name });
        if (node.children?.length) visit(node.children);
      }
    };
    visit(body.knowledgeTree ?? []);
    return { knowledgeEn };
  } finally {
    await ctx.dispose();
  }
}

async function fetchCatalogExamAllow(admin: AdminApi): Promise<RegExp[]> {
  const [itemsRes, groupsRes] = await Promise.all([
    admin.api.get(`${ADMIN_URL}/api/v1/admin/catalog/groups/${EXAM_CATALOG_GROUP_ID}/items?size=100`, {
      headers: admin.headers,
    }),
    admin.api.get(`${ADMIN_URL}/api/v1/admin/catalog/groups?size=100`, {
      headers: admin.headers,
    }),
  ]);
  expect(itemsRes.status(), `GET catalog EXAM items: ${await itemsRes.text()}`).toBe(200);
  expect(groupsRes.status(), `GET catalog groups: ${await groupsRes.text()}`).toBe(200);
  const itemsBody = (await itemsRes.json()) as { items?: Array<{ nameVi?: string; nameEn?: string }> };
  const groupsBody = (await groupsRes.json()) as { items?: Array<{ nameVi?: string; nameEn?: string }> };
  const names: string[] = [];
  for (const item of itemsBody.items ?? []) {
    if (item.nameVi) names.push(item.nameVi);
    if (item.nameEn) names.push(item.nameEn);
  }
  // Cột trái (và hộp chọn ở 390px) hiển thị mọi nhóm danh mục, gồm cả nhóm tuỳ chỉnh từ các spec khác trong cùng bộ CI.
  for (const group of groupsBody.items ?? []) {
    for (const label of [group.nameVi, group.nameEn]) {
      if (!label) continue;
      names.push(label, `${label} · Inactive`, `${label} · Ngừng sử dụng`);
    }
  }
  return exactPatterns(names);
}

async function fetchStorefrontFilterAllow(admin: AdminApi): Promise<RegExp[]> {
  const res = await admin.api.get(`${WEB_URL}/api/v1/public/storefront/filters`);
  expect(res.status(), `GET /api/v1/public/storefront/filters: ${await res.text()}`).toBe(200);
  const body = (await res.json()) as {
    parts?: Array<{ kindCode?: string; name?: string }>;
  };
  const names: string[] = [];
  for (const part of body.parts ?? []) {
    if (part.kindCode === "TSA" && part.name) names.push(part.name);
  }
  return exactPatterns(names);
}

async function auditRawI18nKeys(page: Page): Promise<string[]> {
  const strings = await page.evaluate(() => {
    const out: string[] = [];
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      const node = walker.currentNode as Text;
      const parent = node.parentElement;
      if (!parent || parent.closest("script,style,noscript,template")) continue;
      const value = node.data.replace(/\s+/g, " ").trim();
      if (value) out.push(value);
    }
    for (const el of document.body.querySelectorAll("[aria-label],[placeholder],[title],[alt]")) {
      for (const attr of ["aria-label", "placeholder", "title", "alt"]) {
        const value = el.getAttribute(attr)?.replace(/\s+/g, " ").trim();
        if (value) out.push(value);
      }
    }
    const title = document.title.replace(/\s+/g, " ").trim();
    if (title) out.push(title);
    return out;
  });

  const hits = new Set<string>();
  for (const value of strings) {
    for (const match of value.matchAll(RAW_I18N_KEY_RE)) {
      const key = match[1];
      if (key) hits.add(key);
    }
  }
  return [...hits];
}

async function waitForSettled(page: Page): Promise<void> {
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0, { timeout: 25_000 });
  await expect(page.locator(".animate-pulse")).toHaveCount(0, { timeout: 25_000 });
  await page.evaluate(async () => {
    if ("fonts" in document) await document.fonts.ready;
    await new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));
  });
}

async function runTsaVisualAudit(
  page: Page,
  screenId: string,
  cell: MatrixCell,
  options: Parameters<typeof expectMatrixClean>[3],
): Promise<void> {
  await page.evaluate(() => window.scrollTo({ top: 0, left: 0, behavior: "instant" }));
  await expect.poll(() => page.evaluate(() => window.scrollY), { timeout: 5_000 }).toBe(0);
  await waitForSettled(page);
  expect(
    await page.evaluate(() => window.scrollY),
    `${screenId} ${cellLabel(cell)}: trang phải ở đầu (scrollY = 0) trước khi chụp toàn trang`,
  ).toBe(0);
  const configuredDir = path.resolve(process.env.THI360_VISUAL_DIR ?? path.join("test-results", "visual"));
  const fileName = `${screenId}-${cell.width}-${cell.mode}-${cell.lang}.png`;
  try {
    await expectMatrixClean(page, screenId, cell, options);
  } finally {
    const produced = path.join(configuredDir, fileName);
    const target = path.join(SHOTS_DIR, fileName);
    if (configuredDir !== SHOTS_DIR && existsSync(produced)) {
      mkdirSync(SHOTS_DIR, { recursive: true });
      copyFileSync(produced, target);
    }
  }
  expect(await auditRawI18nKeys(page), `${screenId} ${cellLabel(cell)}: lộ raw i18n key`).toEqual([]);
}

async function runScreenMatrix(
  screenId: string,
  perCell: (cell: MatrixCell) => Promise<void>,
): Promise<void> {
  const failures: string[] = [];
  for (const cell of matrixCells()) {
    await test.step(cellLabel(cell), async () => {
      try {
        await perCell(cell);
      } catch (error) {
        failures.push(error instanceof Error ? error.message : String(error));
      }
    });
  }
  expect(failures, `${screenId}: mọi ô của ma trận hình phải sạch`).toEqual([]);
}

async function runAdminMatrix(
  screenId: string,
  perCell: (page: Page, cell: MatrixCell) => Promise<void>,
): Promise<void> {
  await runScreenMatrix(screenId, async (cell) => {
    const { context, page } = await openAdminCell(cell);
    try {
      await perCell(page, cell);
    } finally {
      await context.close();
    }
  });
}

async function runStudentMatrix(
  screenId: string,
  session: StudentSessionState,
  perCell: (page: Page, cell: MatrixCell) => Promise<void>,
): Promise<void> {
  await runScreenMatrix(screenId, async (cell) => {
    const { context, page } = await openStudentCell(cell, session);
    try {
      await perCell(page, cell);
    } finally {
      await context.close();
    }
  });
}
async function freshStudentCookies(browser: Browser, session: StudentSessionState): Promise<SessionCookies> {
  if (Date.now() - session.issuedAt < SESSION_MAX_AGE_MS) {
    return session.cookies;
  }
  const ctx = await browser.newContext();
  try {
    const res = await ctx.request.post(`${WEB_URL}/api/v1/auth/login`, {
      headers: { origin: WEB_URL },
      data: { identifier: session.account.username, password: ACCOUNT_PASSWORD },
    });
    expect(res.status(), `làm mới phiên học viên ${session.account.username}: ${await res.text()}`).toBe(200);
    session.cookies = await ctx.cookies();
    session.issuedAt = Date.now();
    return session.cookies;
  } finally {
    await ctx.close();
  }
}

async function freshAdminCookies(browser: Browser): Promise<SessionCookies> {
  if (adminSession && Date.now() - adminSession.issuedAt < SESSION_MAX_AGE_MS) {
    return adminSession.cookies;
  }
  const ctx = await browser.newContext();
  try {
    await loginAdmin(ctx, "vi");
    adminSession = { cookies: await ctx.cookies(), issuedAt: Date.now() };
    return adminSession.cookies;
  } finally {
    await ctx.close();
  }
}

async function openAdminCell(cell: MatrixCell): Promise<{ context: BrowserContext; page: Page }> {
  const browser = sharedBrowser;
  if (!browser) throw new Error("Browser chưa khởi tạo");
  const cookies = await freshAdminCookies(browser);
  const context = await openMatrixContext(browser, cell, ADMIN_URL);
  await context.addCookies(cookies);
  await applyMatrixCookies(context, cell, ADMIN_URL);
  const page = await context.newPage();
  return { context, page };
}

async function openStudentCell(cell: MatrixCell, session: StudentSessionState): Promise<{ context: BrowserContext; page: Page }> {
  const browser = sharedBrowser;
  if (!browser) throw new Error("Browser chưa khởi tạo");
  const cookies = await freshStudentCookies(browser, session);
  const context = await openMatrixContext(browser, cell, WEB_URL);
  await context.addCookies(cookies);
  await applyMatrixCookies(context, cell, WEB_URL);
  const page = await context.newPage();
  return { context, page };
}

async function ensurePlayerActiveSession(page: Page, attemptId: string): Promise<void> {
  const isSessionPost = (res: { url(): string; request(): { method(): string } }) =>
    res.url().includes(`/api/v1/me/attempts/${encodeURIComponent(attemptId)}/session`) &&
    res.request().method() === "POST";

  const [initialSessionRes] = await Promise.all([
    page.waitForResponse(isSessionPost, { timeout: 25_000 }),
    page.goto(`${WEB_URL}/attempts/${encodeURIComponent(attemptId)}`),
  ]);

  const takeoverBtn = page.getByRole("button", { name: /Tiếp tục tại đây|Continue here/i });
  if (initialSessionRes.status() === 409 || (await takeoverBtn.isVisible())) {
    await expect(takeoverBtn).toBeVisible({ timeout: 15_000 });
    await Promise.all([
      page.waitForResponse((res) => isSessionPost(res) && res.status() === 200, { timeout: 25_000 }),
      takeoverBtn.click(),
    ]);
    await expect(page.getByRole("dialog")).toHaveCount(0, { timeout: 15_000 });
  } else {
    expect(initialSessionRes.status(), `POST /session thất bại: ${initialSessionRes.status()}`).toBe(200);
  }

  const firstFieldset = page.locator("main fieldset[data-attempt-question-fieldset]").first();
  await expect(firstFieldset).toBeVisible({ timeout: 25_000 });
  await expect(firstFieldset).not.toHaveAttribute("disabled", "", { timeout: 15_000 });
  await expect(page.getByRole("dialog")).toHaveCount(0, { timeout: 15_000 });
}

async function findExamIdByCode(admin: AdminApi, code: string): Promise<string> {
  const res = await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams?q=${encodeURIComponent(code)}&size=20`, {
    headers: admin.headers,
  });
  expect(res.status(), `GET /exams?q=${code}: ${await res.text()}`).toBe(200);
  const payload = (await res.json()) as { items?: Array<{ id?: string; code?: string }> };
  const match = (payload.items ?? []).find((item) => item.code === code);
  if (!match?.id) throw new Error(`Không tìm thấy đề ${code} trên máy chủ`);
  return match.id;
}

async function createTsaDraft(
  admin: AdminApi,
  payload: { scope: "FULL" | "SUBJECT"; subjectCode?: string; maxScore: number; suffix: string; name: string },
  refEn: { knowledgeEn: ReadonlyMap<string, { code: string; name: string }> },
): Promise<{
  id: string;
  mathSectionId?: string;
  readingSectionId?: string;
  hoaSectionId?: string;
  partDurationAllow: RegExp[];
  readingAllow: RegExp[];
  hoaAllow: RegExp[];
}> {
  const code = `QA1-TSA-${payload.suffix}-${RUN_ID}`.toUpperCase().slice(0, 30);
  const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...admin.headers, "idempotency-key": randomUUID() },
    data: {
      code,
      name: payload.name,
      kind: "TSA",
      scope: payload.scope,
      ...(payload.subjectCode ? { subjectCode: payload.subjectCode } : {}),
      buildMode: "STANDARD",
      durationMinutes: null,
      maxScore: payload.maxScore,
    },
  });
  expect(res.status(), `POST /exams ${code}: ${await res.text()}`).toBe(201);
  const { id } = (await res.json()) as { id: string };
  createdExamIds.push(id);

  const structure = await getStructure(admin, id);
  const sections = allSections(structure);
  const toanSection = sections.find((s) => s.subjectCode === "TOAN");
  const vanSection = sections.find((s) => s.subjectCode === "VAN");
  const hoaSection = sections.find((s) => s.subjectCode === "HOA");

  const vanExtra = vanSection as (typeof vanSection & TsaSectionExtras) | undefined;
  const hoaExtra = hoaSection as (typeof hoaSection & TsaSectionExtras) | undefined;
  const partDurationAllow = [
    ...new Set(
      structure.parts
        .filter((part) => !(typeof part.durationMinutes === "number" && part.durationMinutes > 0))
        .map((part) => (part.name ?? "").replace(/\s+/g, " ").trim())
        .filter(Boolean),
    ),
  ].map((partName) => new RegExp(`^${escapeRegExp(partName)}: the duration must be greater than 0 minutes\\.$`));

  return {
    id,
    mathSectionId: toanSection?.id,
    readingSectionId: vanSection?.id,
    hoaSectionId: hoaSection?.id,
    partDurationAllow,
    readingAllow: buildMapidRuleAriaPatterns(vanExtra, refEn.knowledgeEn),
    hoaAllow: buildMapidRuleAriaPatterns(hoaExtra, refEn.knowledgeEn),
  };
}

async function setupPreviewAndMatchingQuestion(
  admin: AdminApi,
  examId: string,
): Promise<{ previewId: string; matchingQuestionId: string; matchingAllow: RegExp[] }> {
  const previewRes = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/preview`, {
    headers: admin.headers,
    data: { seed: 202612, target: { kind: "EXAM" } },
    timeout: SOLVER_TIMEOUT_MS,
  });
  const previewText = await previewRes.text();
  expect(previewRes.status(), `POST /preview: ${previewText}`).toBe(200);
  const previewBody = JSON.parse(previewText) as { status?: string; previewId?: string | null };
  expect(previewBody.status, previewText).toBe("GENERATED");
  expect(previewBody.previewId, previewText).toBeTruthy();
  const previewId = previewBody.previewId!;

  const trialRes = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/preview/${previewId}/trial`, {
    headers: admin.headers,
  });
  expect(trialRes.status(), `POST /preview/${previewId}/trial: ${await trialRes.text()}`).toBe(200);

  const paperRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/preview/${previewId}/paper`, {
    headers: admin.headers,
  });
  expect(paperRes.status(), `GET /preview/${previewId}/paper: ${await paperRes.text()}`).toBe(200);
  const paper = (await paperRes.json()) as PreviewPaperShape;

  let matchingQuestionId: string | undefined;
  let contentText = "";
  for (const part of paper.parts ?? []) {
    for (const block of part.blocks ?? []) {
      for (const item of block.items ?? []) {
        if (item.kind === "QUESTION" && item.question?.type === "MATCHING" && item.question.questionId) {
          matchingQuestionId = item.question.questionId;
          contentText = stripHtml(item.question.content ?? "");
          break;
        }
        if (!matchingQuestionId && item.kind === "SET") {
          const child = (item.set?.children ?? []).find((c) => c.type === "MATCHING" && c.questionId);
          if (child?.questionId) {
            matchingQuestionId = child.questionId;
            contentText = stripHtml(child.content ?? item.set?.passage ?? "");
          }
        }
      }
      if (matchingQuestionId) break;
    }
    if (matchingQuestionId) break;
  }

  if (!matchingQuestionId) {
    throw new Error(`Không tìm thấy câu MATCHING trong đề xem trước ${previewId}`);
  }

  return {
    previewId,
    matchingQuestionId,
    matchingAllow: contentText ? exactPatterns([contentText]) : [],
  };
}

async function setupShortageTsaExam(
  browser: Browser,
  admin: AdminApi,
  studentSession: StudentSessionState,
): Promise<{ examId: string; entitlementId: string }> {
  const { api, headers } = admin;
  const leafIds: string[] = [];
  let retiredTarget: { id: string; revision: number } | undefined;

  for (const pos of [1, 2, 3]) {
    const tree = await createKnowledgeTree(admin, "TOAN", `qa1p${pos}`);
    leafIds.push(tree.leafId);

    const createQRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions`, {
      headers: { ...headers, "idempotency-key": randomUUID() },
      data: {
        type: "SINGLE_CHOICE",
        subjectCode: "TOAN",
        gradeCode: "G12",
        difficultyCode: "TH",
        knowledge: [{ nodeId: tree.leafId, primary: true }],
        tagCodes: [],
        content: `<p>Câu TSA Toán QA1 vị trí ${pos} (${RUN_ID}).</p>`,
        solution: "<p>Lời giải mẫu.</p>",
        commonMistakes: [],
        attachmentIds: [],
        body: {
          type: "SINGLE_CHOICE",
          options: [
            { id: randomUUID(), content: "<p>Phương án A</p>", correct: true },
            { id: randomUUID(), content: "<p>Phương án B</p>", correct: false },
            { id: randomUUID(), content: "<p>Phương án C</p>", correct: false },
            { id: randomUUID(), content: "<p>Phương án D</p>", correct: false },
          ],
          shuffleOptions: false,
        },
        sourceCode: `QA1-VIS-P${pos}-${RUN_ID}`.slice(0, 60),
      },
    });
    expect(createQRes.status(), await createQRes.text()).toBe(201);
    const createdQ = (await createQRes.json()) as { summary: { id: string; revision: number } };
    createdQuestions.push({ id: createdQ.summary.id, revision: createdQ.summary.revision });

    const readyRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions/${createdQ.summary.id}/ready`, {
      headers,
      data: { expectedRevision: createdQ.summary.revision },
    });
    expect(readyRes.status(), await readyRes.text()).toBe(200);
    const readySummary = (await readyRes.json()) as { id: string; revision: number };
    const tracked = createdQuestions.find((q) => q.id === readySummary.id);
    if (tracked) tracked.revision = readySummary.revision;
    if (pos === 2) retiredTarget = readySummary;
  }

  if (!retiredTarget) throw new Error("Thiếu câu hỏi vị trí 2 để retire");

  const examCode = `QA1-TSA-SF-${RUN_ID}`.toUpperCase().slice(0, 30);
  const createExamRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    data: {
      code: examCode,
      name: `QA1 TSA Toán thiếu nguồn ${RUN_ID}`,
      kind: "TSA",
      scope: "PART",
      partCode: "MATH",
      buildMode: "STANDARD",
      durationMinutes: null,
      maxScore: 3,
    },
  });
  expect(createExamRes.status(), await createExamRes.text()).toBe(201);
  const { id: examId } = (await createExamRes.json()) as { id: string };
  createdExamIds.push(examId);

  const currentStructure = await getStructure(admin, examId);
  const blocks = [1, 2, 3].map((pos) => ({
    id: `pos-${pos}`,
    name: `Vị trí ${pos}`,
    questionType: "SINGLE_CHOICE",
    questionCount: 1,
    positionRow: true,
    topicLabel: `Chủ đề ${pos}`,
    itemShape: { optionsIn: [4] },
    matrix: {
      mode: "SEPARATE",
      unit: "COUNT",
      basis: "QUESTION",
      cells: [],
      byGrade: [{ code: "G12", value: 1 }],
      byDifficulty: [{ code: "TH", value: 1 }],
      gradeEnforcement: "REQUIRED",
      difficultyEnforcement: "REQUIRED",
    },
  }));
  const mapidRules = [1, 2, 3].map((pos, index) => ({
    id: `src-pos-${pos}`,
    type: "SOURCE",
    groupId: `pos-${pos}`,
    nodeIds: [leafIds[index]!],
  }));

  const putStructureRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/structure`, {
    headers,
    data: {
      parts: [
        {
          id: "tsa-part-math",
          order: 1,
          name: "Tư duy Toán học",
          durationMinutes: 15,
          questionCount: 3,
          questionCountOnPaper: 3,
          questionCountRequired: 3,
          maxPoints: 3,
          participation: { mode: "ALL" },
          options: [],
          sections: [
            {
              id: "tsa-toan",
              subjectCode: "TOAN",
              questionCount: 3,
              layoutMode: "POSITION",
              // Mẫu TSA Toán là ma trận từ UNI-3060: bản lưu dòng theo vị trí giữ độ khó môn bao các dòng (FTM R-16).
              matrix: {
                mode: "SEPARATE",
                unit: "COUNT",
                basis: "QUESTION",
                cells: [],
                byGrade: [{ code: "G12", value: 3 }],
                byDifficulty: [{ code: "TH", value: 3 }],
                gradeEnforcement: "REFERENCE",
                difficultyEnforcement: "REFERENCE",
              },
              mapidMode: "MATRIX",
              mapidRules,
              blocks,
            },
          ],
        },
      ],
      examQuotas: currentStructure.examQuotas ?? [],
      expectedRevision: currentStructure.revision,
    },
  });
  expect(putStructureRes.status(), await putStructureRes.text()).toBe(200);

  const getListingRes = await api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`, { headers });
  expect(getListingRes.status(), await getListingRes.text()).toBe(200);
  const listing = (await getListingRes.json()) as { revision: number; minPriceVnd?: number | null };

  const putListingRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`, {
    headers,
    data: {
      expectedRevision: listing.revision,
      summary: `Đề TSA 3 vị trí QA1 ${RUN_ID}`,
      description: `Đề TSA kiểm thử màn start-failure QA1 ${RUN_ID}`,
      listPriceVnd: Math.max(10_000, listing.minPriceVnd ?? 10_000),
      attemptsGranted: 2,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
      benefitPractice: false,
      resultView: "SCORE_AND_ANSWERS",
    },
  });
  expect(putListingRes.status(), await putListingRes.text()).toBe(200);

  // UNI-3061: câu không còn mang điểm; biểu điểm của bài phải đủ quy tắc trước khi kiểm tra và công bố.
  await ensureExamScoring(admin, examId);

  const checkRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`, {
    headers,
    data: {},
    timeout: SOLVER_TIMEOUT_MS,
  });
  expect(checkRes.status(), await checkRes.text()).toBe(200);
  const checkBody = (await checkRes.json()) as CheckResult;
  expect(checkBody.status).toBe("VALID");
  const validPathIds = checkBody.paths.filter((p) => p.result === "VALID").map((p) => p.pathId);
  expect(validPathIds.length).toBeGreaterThan(0);

  const publishRes = await publishApi(admin, examId, validPathIds);
  expect(publishRes.status(), await publishRes.text()).toBe(200);

  await expect
    .poll(
      async () => (await api.get(`${WEB_URL}/api/v1/public/storefront/products/${encodeURIComponent(examCode)}`)).status(),
      { message: `chờ storefront đồng bộ ${examCode}`, timeout: 30_000, intervals: [250, 500, 1000] },
    )
    .toBe(200);

  let entitlementId = "";
  const ctx = await browser.newContext();
  try {
    await ctx.addCookies([...studentSession.cookies, { name: "thi360_locale", value: "vi", url: WEB_URL }]);
    const page = await ctx.newPage();
    const purchased = await purchaseExamViaUi(page, examCode);
    entitlementId = purchased.entitlementId;
  } finally {
    await ctx.close();
  }

  const retireRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions/${retiredTarget.id}/retire`, {
    headers,
    data: { expectedRevision: retiredTarget.revision },
  });
  expect(retireRes.status(), await retireRes.text()).toBe(200);

  return { examId, entitlementId };
}

async function purchaseForStudent(browser: Browser, session: StudentSessionState, productCode: string): Promise<string> {
  const cookies = await freshStudentCookies(browser, session);
  const ctx = await browser.newContext();
  try {
    await ctx.addCookies([...cookies, { name: "thi360_locale", value: "vi", url: WEB_URL }]);
    const page = await ctx.newPage();
    const purchased = await purchaseExamViaUi(page, productCode);
    return purchased.entitlementId;
  } finally {
    await ctx.close();
  }
}

async function createCompletedAndActiveAttempts(
  browser: Browser,
  session: StudentSessionState,
  fullEntitlementId: string,
  readingEntitlementId: string,
): Promise<{ completedAttemptId: string; dragAttemptId: string; setAttemptId: string }> {
  const cookies = await freshStudentCookies(browser, session);
  const ctx = await browser.newContext();
  try {
    await ctx.addCookies([...cookies, { name: "thi360_locale", value: "vi", url: WEB_URL }]);
    const page = await ctx.newPage();

    const completedAttemptId = await startAttemptFromPrepare(page, fullEntitlementId);
    const fieldsets = page.locator("fieldset[data-attempt-question-fieldset]");
    await expect(fieldsets.first()).toBeVisible({ timeout: 25_000 });
    await answerUnitAt(page, 0);
    await answerUnitAt(page, 4);
    await waitForSavedStatus(page);

    const partsNav = page.locator('nav[aria-label="Các phần của bài thi"]');
    await page.getByRole("button", { name: "Hoàn thành phần", exact: true }).click();
    await page.getByRole("dialog").getByRole("button", { name: "Hoàn thành phần", exact: true }).click();
    await expect(partsNav.getByText("Đã hoàn thành")).toHaveCount(1, { timeout: 30_000 });
    await expect(fieldsets.first()).toBeVisible({ timeout: 30_000 });

    await answerUnitAt(page, 0);
    await waitForSavedStatus(page);
    await page.getByRole("button", { name: "Hoàn thành phần", exact: true }).click();
    await page.getByRole("dialog").getByRole("button", { name: "Hoàn thành phần", exact: true }).click();
    await expect(page.getByRole("button", { name: "Nộp bài", exact: true })).toBeVisible({ timeout: 30_000 });
    await expect(fieldsets.first()).toBeVisible({ timeout: 30_000 });

    await answerUnitAt(page, 0);
    await waitForSavedStatus(page);
    await page.getByRole("button", { name: "Nộp bài", exact: true }).click();
    const submitDialog = page.getByRole("dialog");
    await expect(submitDialog).toBeVisible();
    await submitDialog.getByRole("button", { name: "Nộp bài", exact: true }).click();
    await expect(page.getByRole("heading", { name: "Nộp bài thành công" })).toBeVisible({ timeout: 25_000 });

    const viewResultLink = page.getByRole("link", { name: "Xem kết quả" });
    await expect(viewResultLink).toHaveAttribute("href", `/attempts/${completedAttemptId}/result`);
    await viewResultLink.click();
    await page.waitForURL(new RegExp(`/attempts/${completedAttemptId}/result`), { timeout: 45_000 });
    await expect
      .poll(
        async () => {
          const res = await page.request.get(
            `${WEB_URL}/api/v1/me/attempts/${encodeURIComponent(completedAttemptId)}/result`,
          );
          if (!res.ok()) return "";
          return ((await res.json()) as { state?: string }).state ?? "";
        },
        { message: `chờ lượt ${completedAttemptId} sang SCORED`, timeout: 45_000 },
      )
      .toBe("SCORED");
    await expect(page.locator('section[aria-labelledby="result-total-title"]')).toBeVisible({ timeout: 60_000 });

    const dragAttemptId = await startAttemptFromPrepare(page, fullEntitlementId);
    await expect(fieldsets.first()).toBeVisible({ timeout: 25_000 });

    const setAttemptId = await startAttemptFromPrepare(page, readingEntitlementId);
    await expect(fieldsets.first()).toBeVisible({ timeout: 25_000 });

    return { completedAttemptId, dragAttemptId, setAttemptId };
  } finally {
    await ctx.close();
  }
}

/**
 * UNI-3040: khóa câu trắc nghiệm ở màn xem lại vào đủ trạng thái huy hiệu trên component thật.
 * Lượt thi thật chỉ cho câu Một đáp án (một hàng hai huy hiệu hoặc hai hàng một huy hiệu), nên mọi câu
 * chọn phương án được đổi thành Nhiều đáp án: A chọn đúng (2), B chọn sai (1), C đúng chưa chọn (2), D (0).
 */
const CHOICE_TAG_OPTIONS = [
  { id: "uni3040-a", content: "<p>Phương án A có nội dung dài để kiểm tra bố cục khi có hai huy hiệu ở màn hẹp</p>", tags: 2 },
  { id: "uni3040-b", content: "<p>Option b</p>", tags: 1 },
  { id: "uni3040-c", content: "<p>Phương án C cũng dài, đúng nhưng chưa chọn nên có hai huy hiệu</p>", tags: 2 },
  { id: "uni3040-d", content: "<p>Option d</p>", tags: 0 },
] as const;

function pinChoiceTagStates(node: unknown): void {
  if (Array.isArray(node)) {
    node.forEach(pinChoiceTagStates);
    return;
  }
  if (node === null || typeof node !== "object") return;
  const item = node as Record<string, unknown>;
  if (item.questionType === "SINGLE_CHOICE" || item.questionType === "MULTIPLE_CHOICE") {
    const [a, b, c] = CHOICE_TAG_OPTIONS;
    item.questionType = "MULTIPLE_CHOICE";
    item.body = { ...(item.body as object), options: CHOICE_TAG_OPTIONS.map(({ id, content }) => ({ id, content })) };
    item.optionOrder = CHOICE_TAG_OPTIONS.map(({ id }) => id);
    item.studentAnswer = { optionIds: [a.id, b.id] };
    item.expectedAnswer = { ...(item.expectedAnswer as object), expectedOptionIds: [a.id, c.id] };
    item.outcome = "PARTIAL";
  }
  Object.values(item).forEach(pinChoiceTagStates);
}

type ChoiceRowGeometry = { textWidth: number; textLines: number; tagsBesideText: number; tags: number };

/** Đo từng hàng phương án của câu chọn đầu tiên: bề rộng chữ, số dòng chữ, số huy hiệu cùng hàng với chữ. */
async function measureChoiceRows(page: Page): Promise<ChoiceRowGeometry[]> {
  const fieldset = page.locator("fieldset[data-question-options]").first();
  await expect(fieldset).toBeVisible({ timeout: 25_000 });
  return fieldset.evaluate((root) =>
    Array.from(root.querySelectorAll(":scope > label")).map((row) => {
      const text = row.querySelector("[data-exam-content]");
      if (!text) throw new Error("hàng phương án thiếu [data-exam-content]");
      const tops = new Set<number>();
      const walker = document.createTreeWalker(text, NodeFilter.SHOW_TEXT);
      for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        const range = document.createRange();
        range.selectNodeContents(node);
        for (const rect of Array.from(range.getClientRects())) if (rect.width > 0) tops.add(Math.round(rect.top));
      }
      const textBox = text.getBoundingClientRect();
      const tags: Element[] = [];
      for (let next = text.nextElementSibling; next; next = next.nextElementSibling) tags.push(next);
      const tagsBesideText = tags.filter((tag) => {
        const box = tag.getBoundingClientRect();
        return box.top < textBox.bottom - 1 && box.bottom > textBox.top + 1;
      }).length;
      return { textWidth: textBox.width, textLines: tops.size, tagsBesideText, tags: tags.length };
    }),
  );
}

async function scrollFirstDragQuestionIntoView(page: Page, lang: MatrixLang): Promise<void> {
  const firstSlot = page.locator("[data-matching-slot]").first();
  await expect(firstSlot).toBeAttached({ timeout: 25_000 });
  await firstSlot.scrollIntoViewIfNeeded();
  await expect(firstSlot).toBeVisible({ timeout: 25_000 });
  await expect(page.locator("[data-matching-tray]").first()).toBeVisible({ timeout: 25_000 });
  const dragLabel = lang === "en" ? "Drag and drop" : "Kéo thả";
  await expect(page.locator("main").getByText(dragLabel, { exact: true }).first()).toBeVisible({ timeout: 15_000 });
}

test.describe("QA1 · Ma trận hình TSA (AC-4)", () => {
  test.describe.configure({ mode: "default" });

  test.beforeAll(async () => {
    test.setTimeout(SCENARIO_TIMEOUT_MS);
    sharedBrowser = await launchMatrixBrowser();
    await ensureDsReady(sharedBrowser);

    const admin = await adminApi();
    try {
      const dsFullId = await findExamIdByCode(admin, "DS-TSA-FULL");
      const previewData = await setupPreviewAndMatchingQuestion(admin, dsFullId);
      const refEn = await fetchAdminContentReferenceEn(admin);
      const catalogAllow = await fetchCatalogExamAllow(admin);
      const storefrontAllow = await fetchStorefrontFilterAllow(admin);

      const draftFull = await createTsaDraft(
        admin,
        {
          scope: "FULL",
          maxScore: 100,
          suffix: "FULL",
          name: `QA1 TSA FULL ${RUN_ID}`,
        },
        refEn,
      );

      if (!draftFull.mathSectionId || !draftFull.readingSectionId || !draftFull.hoaSectionId) {
        throw new Error("Không tìm thấy đủ môn TOAN, VAN, HOA trong mẫu TSA của máy chủ");
      }

      const prepAcc = await createVerifiedAccount("qa1-tsa-prep");
      const playAcc = await createVerifiedAccount("qa1-tsa-play");
      const shortAcc = await createVerifiedAccount("qa1-tsa-short");
      const now = Date.now();

      const studentPrepare: StudentSessionState = { ...prepAcc, issuedAt: now };
      const studentPlayer: StudentSessionState = { ...playAcc, issuedAt: now };
      const studentShortage: StudentSessionState = { ...shortAcc, issuedAt: now };

      const prepareFullEntitlementId = await purchaseForStudent(sharedBrowser, studentPrepare, "DS-TSA-FULL");
      const playerFullEntitlementId = await purchaseForStudent(sharedBrowser, studentPlayer, "DS-TSA-FULL");
      const playerReadingEntitlementId = await purchaseForStudent(sharedBrowser, studentPlayer, "DS-TSA-PART-READING");
      const { completedAttemptId, dragAttemptId, setAttemptId } = await createCompletedAndActiveAttempts(
        sharedBrowser,
        studentPlayer,
        playerFullEntitlementId,
        playerReadingEntitlementId,
      );
      const shortage = await setupShortageTsaExam(sharedBrowser, admin, studentShortage);

      state = {
        dsFullId,
        dsFullPreviewId: previewData.previewId,
        matchingQuestionId: previewData.matchingQuestionId,
        draftFullId: draftFull.id,
        draftFullMathSectionId: draftFull.mathSectionId,
        draftFullReadingSectionId: draftFull.readingSectionId,
        draftFullHoaSectionId: draftFull.hoaSectionId,
        shortageEntitlementId: shortage.entitlementId,
        prepareFullEntitlementId,
        dragAttemptId,
        setAttemptId,
        completedAttemptId,
        studentPrepare,
        studentPlayer,
        studentShortage,
        catalogAllow,
        partDurationAllow: draftFull.partDurationAllow,
        readingAllow: draftFull.readingAllow,
        scienceAllow: draftFull.hoaAllow,
        questionPreviewAllow: previewData.matchingAllow,
        storefrontAllow,
      };
    } finally {
      await admin.api.dispose();
    }
  });

  test.afterAll(async () => {
    test.setTimeout(120_000);
    adminSession = undefined;
    const cleanupErrors: string[] = [];
    let cleanupClient: AdminApi | undefined;

    try {
      if (createdQuestions.length > 0 || createdExamIds.length > 0) {
        cleanupClient = await adminApi();

        for (const item of createdQuestions) {
          try {
            const res = await cleanupClient.api.get(`${ADMIN_URL}/api/v1/admin/questions/${item.id}`, {
              headers: cleanupClient.headers,
            });
            if (!res.ok()) {
              cleanupErrors.push(`GET question ${item.id} trả ${res.status()}: ${await res.text()}`);
              continue;
            }
            const body = (await res.json()) as {
              status?: string;
              revision?: number;
              summary?: { status?: string; revision?: number };
            };
            const status = body.summary?.status ?? body.status;
            const revision = body.summary?.revision ?? body.revision ?? item.revision;
            if (status === "READY") {
              const retireRes = await cleanupClient.api.post(`${ADMIN_URL}/api/v1/admin/questions/${item.id}/retire`, {
                headers: cleanupClient.headers,
                data: { expectedRevision: revision },
              });
              if (retireRes.status() !== 200 && retireRes.status() !== 409) {
                cleanupErrors.push(
                  `POST question ${item.id}/retire trả ${retireRes.status()}: ${await retireRes.text()}`,
                );
              }
            }
          } catch (error) {
            cleanupErrors.push(`Dọn question ${item.id}: ${error instanceof Error ? error.message : String(error)}`);
          }
        }

        for (const examId of createdExamIds) {
          try {
            const res = await cleanupClient.api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}`, {
              headers: cleanupClient.headers,
            });
            if (!res.ok()) {
              cleanupErrors.push(`GET exam ${examId} trả ${res.status()}: ${await res.text()}`);
              continue;
            }
            const exam = (await res.json()) as { revision?: number; status?: string };
            if (exam.status === "PUBLISHED" && exam.revision !== undefined) {
              const discontinueRes = await cleanupClient.api.post(
                `${ADMIN_URL}/api/v1/admin/exams/${examId}/discontinue`,
                {
                  headers: { ...cleanupClient.headers, "idempotency-key": randomUUID() },
                  data: { expectedRevision: exam.revision },
                },
              );
              if (discontinueRes.status() !== 200 && discontinueRes.status() !== 409) {
                cleanupErrors.push(
                  `POST exam ${examId}/discontinue trả ${discontinueRes.status()}: ${await discontinueRes.text()}`,
                );
              }
            }
          } catch (error) {
            cleanupErrors.push(`Dọn exam ${examId}: ${error instanceof Error ? error.message : String(error)}`);
          }
        }
      }
    } finally {
      await cleanupClient?.api.dispose();
      if (sharedBrowser) {
        await sharedBrowser.close();
        sharedBrowser = undefined;
      }
    }

    expect(cleanupErrors, "Thu dọn dữ liệu QA1 trong afterAll thất bại").toEqual([]);
  });

  test("01. admin-catalog-tsa: danh mục Cấu hình chung có mã TSA", async () => {
    const s = getState();
    await runAdminMatrix("admin-catalog-tsa", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/catalog?group=EXAM`);
      await expect(page.locator("main").getByText("TSA", { exact: true }).first()).toBeVisible({ timeout: 25_000 });
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-catalog-tsa", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: s.catalogAllow,
      });
    });
  });

  test("02. admin-step1-tsa: bước 1 tạo đề chọn kỳ TSA", async () => {
    await runAdminMatrix("admin-step1-tsa", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/exams/new`);
      const kindRegex = cell.lang === "en" ? /^Exam type/ : /^Kỳ thi/;
      await page.getByRole("combobox", { name: kindRegex }).click();
      await page.getByRole("option", { name: /TSA/ }).click();
      await expect(page.getByRole("heading", { name: cell.lang === "en" ? "Summary" : "Tóm tắt" })).toBeVisible({
        timeout: 20_000,
      });
      await expect(page.locator("main").getByText("150").first()).toBeVisible();
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-step1-tsa", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("03. admin-structure-math-matrix: Toán theo ma trận như Toán HSA", async () => {
    const s = getState();
    await runAdminMatrix("admin-structure-math-matrix", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/exams/${s.draftFullId}/structure?section=${s.draftFullMathSectionId}`);
      await expect(page.locator('[data-form-kind="MATRIX"]')).toBeVisible({ timeout: 25_000 });
      await expect(page.getByTestId("mapid-mode-all")).toBeChecked();
      await expect(page.getByTestId("full-form-notice")).toHaveCount(0);
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-structure-math-matrix", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        // UNI-2998: ExamStructureAlertsBanner chưa bọc tên phần trong [data-exam-content].
        allowLanguage: cell.lang === "en" ? s.partDurationAllow : [],
      });
    });
  });

  test("05. admin-structure-reading: Tư duy Đọc hiểu (VAN) theo ma trận như Toán HSA", async () => {
    const s = getState();
    await runAdminMatrix("admin-structure-reading", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/exams/${s.draftFullId}/structure?section=${s.draftFullReadingSectionId}`);
      await expect(page.locator('[data-form-kind="MATRIX"]')).toBeVisible({ timeout: 25_000 });
      await expect(page.getByTestId("mapid-mode-all")).toBeChecked();
      await expect(page.getByTestId("full-form-notice")).toHaveCount(0);
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-structure-reading", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: [...s.readingAllow, ...(cell.lang === "en" ? s.partDurationAllow : [])],
      });
    });
  });

  test("06. admin-structure-science-matrix: Hóa học theo ma trận như Toán HSA", async () => {
    const s = getState();
    await runAdminMatrix("admin-structure-science-matrix", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/exams/${s.draftFullId}/structure?section=${s.draftFullHoaSectionId}`);
      await expect(page.locator('[data-form-kind="MATRIX"]')).toBeVisible({ timeout: 25_000 });
      await expect(page.getByTestId("mapid-mode-all")).toBeChecked();
      await expect(page.getByTestId("full-form-notice")).toHaveCount(0);
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-structure-science-matrix", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: [...s.scienceAllow, ...(cell.lang === "en" ? s.partDurationAllow : [])],
      });
    });
  });

  test("07. admin-step4-review: Bước 4 kiểm tra cấu hình đề DS-TSA-FULL", async () => {
    const s = getState();
    await runAdminMatrix("admin-step4-review", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/exams/${s.dsFullId}/review`);
      const tabName = cell.lang === "en" ? "Configuration check" : "Kiểm tra cấu hình";
      await expect(page.getByRole("tab", { name: tabName })).toBeVisible({ timeout: 25_000 });
      const activePanel = page.locator('[role="tabpanel"][data-state="active"]');
      await expect(activePanel.locator('[aria-busy="true"]')).toHaveCount(0, { timeout: 25_000 });
      const pathsSection = activePanel.locator('section[aria-labelledby="review-paths-title"]');
      const pathsView = cell.width < 640 ? pathsSection.locator('ul[role="list"]') : pathsSection.locator("table");
      await expect(pathsView).toBeVisible({ timeout: 25_000 });
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-step4-review", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("08. admin-preview-tsa: Đề xem trước tĩnh 3 phần TSA", async () => {
    const s = getState();
    await runAdminMatrix("admin-preview-tsa", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/exams/${s.dsFullId}/review`);
      await page.getByRole("tab", { name: cell.lang === "en" ? "Preview paper" : "Đề xem trước" }).click();
      const activePanel = page.locator('[role="tabpanel"][data-state="active"]');
      await expect(activePanel.locator('[aria-busy="true"]')).toHaveCount(0, { timeout: 25_000 });
      const partsLabel = cell.lang === "en" ? "Parts of the preview paper" : "Các phần của đề xem trước";
      const partsTablist = page.getByRole("tablist", { name: partsLabel });
      if (!(await partsTablist.isVisible())) {
        const genBtn = page.getByRole("button", {
          name: cell.lang === "en"
            ? /^(?:Generate preview paper|Generate a new trial paper)$/
            : /^(?:Sinh đề xem trước|Sinh đề thử mới)$/,
        });
        await expect(genBtn).toBeVisible({ timeout: 20_000 });
        await genBtn.click();
      }
      await expect(partsTablist).toBeVisible({ timeout: SOLVER_TIMEOUT_MS });
      await expect(page.locator("[data-matching-slot]")).toHaveCount(0);
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-preview-tsa", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("09. admin-trial-tsa-drag: Quản trị làm thử câu Kéo thả", async () => {
    const s = getState();
    await runAdminMatrix("admin-trial-tsa-drag", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/exams/${encodeURIComponent(s.dsFullId)}/preview/${encodeURIComponent(s.dsFullPreviewId)}/try`);
      await scrollFirstDragQuestionIntoView(page, cell.lang);
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-trial-tsa-drag", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("10. admin-trial-tsa-result: Kết quả chấm thử đề TSA", async () => {
    const s = getState();
    await runAdminMatrix("admin-trial-tsa-result", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/exams/${encodeURIComponent(s.dsFullId)}/preview/${encodeURIComponent(s.dsFullPreviewId)}/try`);
      const submitBtn = page.getByRole("button", { name: /^(?:Nộp bài & Chấm thử|Submit & Grade)$/ });
      await expect(submitBtn).toBeVisible({ timeout: 25_000 });
      await Promise.all([
        page.waitForResponse(
          (res) => res.url().includes(`/exams/${s.dsFullId}/preview/${s.dsFullPreviewId}/grade`) && res.status() === 200,
          { timeout: 25_000 },
        ),
        submitBtn.click(),
      ]);
      await expect(page.getByRole("heading", { level: 1, name: /Kết quả làm thử|Trial results/ })).toBeVisible({
        timeout: 25_000,
      });
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-trial-tsa-result", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("11. admin-question-preview-drag: Xem trước câu hỏi Kéo thả trong ngân hàng", async () => {
    const s = getState();
    await runAdminMatrix("admin-question-preview-drag", async (page, cell) => {
      await page.goto(`${ADMIN_URL}/questions/${encodeURIComponent(s.matchingQuestionId)}/preview`);
      await expect(page.locator("[data-matching-slot]").first()).toBeVisible({ timeout: 25_000 });
      await expect(page.locator("[data-matching-tray]").first()).toBeVisible({ timeout: 25_000 });
      await waitForSettled(page);
      await runTsaVisualAudit(page, "admin-question-preview-drag", cell, {
        elementOverflow: ADMIN_OVERFLOW,
        allowLanguage: s.questionPreviewAllow,
      });
    });
  });

  test("12. student-storefront-tsa: Cửa hàng học viên lọc theo TSA", async () => {
    const s = getState();
    await runStudentMatrix("student-storefront-tsa", s.studentPrepare, async (page, cell) => {
      await page.goto(`${WEB_URL}/?kind=TSA`);
      await expect(page.locator('main a[href*="/exams/DS-TSA-"]').first()).toBeVisible({ timeout: 25_000 });
      await waitForSettled(page);
      await runTsaVisualAudit(page, "student-storefront-tsa", cell, {
        elementOverflow: STUDENT_STRICT_OVERFLOW,
        allowLanguage: s.storefrontAllow,
      });
    });
  });

  test("13. student-prepare-tsa: Chuẩn bị thi TSA FULL", async () => {
    const s = getState();
    await runStudentMatrix("student-prepare-tsa", s.studentPrepare, async (page, cell) => {
      await page.goto(`${WEB_URL}/prepare/${encodeURIComponent(s.prepareFullEntitlementId)}`);
      await expect(page.getByRole("button", { name: cell.lang === "en" ? "Start exam" : "Bắt đầu bài thi" })).toBeVisible({
        timeout: 25_000,
      });
      await expect(page.locator("main").getByText(/Đúng\/Sai|True\/False/).first()).toBeVisible();
      await waitForSettled(page);
      await runTsaVisualAudit(page, "student-prepare-tsa", cell, {
        elementOverflow: STUDENT_STRICT_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("14. student-start-failure-tsa: Không đủ nguồn câu hỏi khi bắt đầu", async () => {
    const s = getState();
    await runStudentMatrix("student-start-failure-tsa", s.studentShortage, async (page, cell) => {
      await page.goto(`${WEB_URL}/prepare/${encodeURIComponent(s.shortageEntitlementId)}`);
      const startBtn = page.getByRole("button", { name: cell.lang === "en" ? "Start exam" : "Bắt đầu bài thi" });
      await expect(startBtn).toBeVisible({ timeout: 25_000 });
      await startBtn.click();
      const alertLabel = cell.lang === "en" ? "Reason exam could not be prepared" : "Lý do chưa chuẩn bị được đề";
      await expect(page.getByRole("alert", { name: alertLabel })).toBeVisible({ timeout: 25_000 });
      await waitForSettled(page);
      await runTsaVisualAudit(page, "student-start-failure-tsa", cell, {
        elementOverflow: STUDENT_STRICT_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("15. student-attempt-tsa-drag: Làm bài TSA Toán câu Kéo thả", async () => {
    const s = getState();
    await runStudentMatrix("student-attempt-tsa-drag", s.studentPlayer, async (page, cell) => {
      await ensurePlayerActiveSession(page, s.dragAttemptId);
      await waitForSettled(page);
      await scrollFirstDragQuestionIntoView(page, cell.lang);
      await waitForSettled(page);
      await runTsaVisualAudit(page, "student-attempt-tsa-drag", cell, {
        elementOverflow: PLAYER_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("16. student-attempt-tsa-set: Làm bài TSA Đọc hiểu câu chùm", async () => {
    const s = getState();
    await runStudentMatrix("student-attempt-tsa-set", s.studentPlayer, async (page, cell) => {
      await ensurePlayerActiveSession(page, s.setAttemptId);
      await waitForSettled(page);
      await runTsaVisualAudit(page, "student-attempt-tsa-set", cell, {
        elementOverflow: PLAYER_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("17. student-result-tsa: Kết quả bài thi TSA FULL", async () => {
    const s = getState();
    await runStudentMatrix("student-result-tsa", s.studentPlayer, async (page, cell) => {
      await page.goto(`${WEB_URL}/attempts/${encodeURIComponent(s.completedAttemptId)}/result`);
      await expect(page.locator('section[aria-labelledby="result-total-title"]')).toBeVisible({ timeout: 25_000 });
      await expect(page.locator('section[aria-labelledby="result-subjects-title"]')).toBeVisible();
      await waitForSettled(page);
      await runTsaVisualAudit(page, "student-result-tsa", cell, {
        elementOverflow: STUDENT_STRICT_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("18. student-review-tsa: Xem lại bài thi TSA FULL", async () => {
    const s = getState();
    await runStudentMatrix("student-review-tsa", s.studentPlayer, async (page, cell) => {
      await page.goto(`${WEB_URL}/attempts/${encodeURIComponent(s.completedAttemptId)}/review`);
      await expect(page.locator('[id^="review-item-"]').first()).toBeVisible({ timeout: 25_000 });
      await waitForSettled(page);
      await runTsaVisualAudit(page, "student-review-tsa", cell, {
        elementOverflow: STUDENT_REVIEW_OVERFLOW,
        allowLanguage: [],
      });
    });
  });

  test("19. student-review-choice-tags: Phương án có 0/1/2 huy hiệu không ép chữ (UNI-3040)", async () => {
    const s = getState();
    await runStudentMatrix("student-review-choice-tags", s.studentPlayer, async (page, cell) => {
      await page.route(/\/api\/v1\/me\/attempts\/[^/]+\/review(\?|$)/, async (route) => {
        const response = await route.fetch();
        const json: unknown = await response.json();
        pinChoiceTagStates(json);
        await route.fulfill({ response, json });
      });
      await page.goto(`${WEB_URL}/attempts/${encodeURIComponent(s.completedAttemptId)}/review`);
      await expect(page.locator('[id^="review-item-"]').first()).toBeVisible({ timeout: 25_000 });
      await waitForSettled(page);
      const rows = await measureChoiceRows(page);
      const tag = `student-review-choice-tags ${cellLabel(cell)}`;
      expect(rows.map((row) => row.tags), `${tag}: số huy hiệu A/B/C/D`).toEqual(CHOICE_TAG_OPTIONS.map((option) => option.tags));
      rows.forEach((row, index) => {
        const label = `${tag} phương án ${String.fromCharCode(65 + index)}: ${JSON.stringify(row)}`;
        if (row.tags > 1) {
          expect(row.textWidth, `${label}: chữ bị ép hẹp`).toBeGreaterThanOrEqual(120);
          expect(row.textLines, `${label}: chữ vỡ quá nhiều dòng`).toBeLessThanOrEqual(4);
          if (cell.width >= 1280) {
            expect(row.tagsBesideText, `${label}: màn rộng phải giữ huy hiệu cùng hàng với chữ`).toBe(row.tags);
          }
        } else {
          // Hàng 0/1 huy hiệu giữ bố cục của a7c3bf52: nhãn tiếng Anh dài làm "Option b" xuống hai dòng ở 390px
          // (đo được 55px trên cả base lẫn head), nên chỉ chặn trường hợp chữ bị ép còn vài ký tự mỗi dòng.
          expect(row.textWidth, `${label}: chữ bị ép hẹp`).toBeGreaterThanOrEqual(48);
          expect(row.tagsBesideText, `${label}: huy hiệu phải cùng hàng với chữ`).toBe(row.tags);
        }
      });
    });
  });
});
