import type { APIRequestContext } from "@playwright/test";
import { setTimeout as delay } from "node:timers/promises";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

export interface PublishedExam {
  code: string;
  productCode: string;
  name: string;
  kind: string;
  scope: string;
  partCode: string | null;
  subjectCode: string | null;
  template: string;
  buildMode: string;
  durationMinutes: number | null;
  size: string;
  purpose: string;
  miniCode: string | null;
  miniOf?: string;
  listing: {
    priceVnd: number;
    attemptsGranted: number;
  };
}

export interface PublishedBundle {
  code: string;
  name: string;
  summary: string;
  description: string;
  kind: string;
  examCodes: string[];
  priceVnd: number;
  attemptsPerExam: number;
}

export interface TsaPublishedExams {
  fullExam: string;
  readingExam: string;
  hoaExam: string;
  functionBranch: string;
  questionPrefix: string;
}

export interface PublishedExamSet {
  version: number;
  note: string;
  actor: string;
  accounts: Array<{ username: string; role: string }>;
  discontinuedExam: string;
  voucherExam: string;
  scoreOnlyExam: string;
  reviewExam: string;
  imageQuestion: {
    examCode: string;
    questionCode: string;
    assets: Array<{ role: string; fileName: string }>;
  };
  exams: PublishedExam[];
  sp2eBundle?: PublishedBundle;
  tsa?: TsaPublishedExams;
}

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = resolve(HERE, "../../..");
const EXAM_SET_PATH = resolve(REPO_ROOT, "backend/src/main/resources/devdata/published-exam-set.json");

export function publishedExamSet(): PublishedExamSet {
  return JSON.parse(readFileSync(EXAM_SET_PATH, "utf8")) as PublishedExamSet;
}

export function allExams(): PublishedExam[] {
  return publishedExamSet().exams;
}

export function examByCode(code: string): PublishedExam {
  const exam = allExams().find((item) => item.code === code);
  if (!exam) throw new Error(`Published exam not found in data set: ${code}`);
  return exam;
}

export function miniOf(code: string): PublishedExam | undefined {
  return allExams().find((item) => item.miniOf === code);
}

export function discontinuedExam(): PublishedExam {
  return examByCode(publishedExamSet().discontinuedExam);
}

export function voucherExam(): PublishedExam {
  return examByCode(publishedExamSet().voucherExam);
}

export function scoreOnlyExam(): PublishedExam {
  return examByCode(publishedExamSet().scoreOnlyExam);
}

export function reviewExam(): PublishedExam {
  return examByCode(publishedExamSet().reviewExam);
}

export function imageQuestion(): PublishedExamSet["imageQuestion"] {
  return publishedExamSet().imageQuestion;
}

export function accounts(): PublishedExamSet["accounts"] {
  return publishedExamSet().accounts;
}

export function sp2eBundle(): PublishedBundle {
  const bundle = publishedExamSet().sp2eBundle;
  if (!bundle) {
    throw new Error("Missing sp2eBundle in published-exam-set.json");
  }
  return bundle;
}

export function tsaExams(): TsaPublishedExams {
  const tsa = publishedExamSet().tsa;
  if (!tsa) {
    throw new Error("Missing tsa block in published-exam-set.json");
  }
  return tsa;
}

export interface WaitForPublishedExamSetOptions {
  timeoutMs?: number;
  pollIntervalMs?: number;
}

interface ExamListResponse {
  items: Array<{ code: string; status: string }>;
  totalPages?: number;
}

interface StorefrontProductListResponse {
  items: Array<{ code: string }>;
  totalPages?: number;
}

const STOREFRONT_PAGE_SIZE = 48;

async function unresolvedAdminExams(
  request: APIRequestContext,
  adminUrl: string,
  expected: Map<string, string>,
): Promise<{ unresolved: string[]; apiError?: string }> {
  const found = new Map<string, string>();
  let page = 0;
  let totalPages = 1;
  while (page < totalPages) {
    const params = new URLSearchParams({ page: String(page), size: "100" });
    const response = await request.get(`${adminUrl}/api/v1/admin/exams?${params}`);
    if (!response.ok()) {
      return {
        unresolved: [],
        apiError: `GET /api/v1/admin/exams: ${response.status()} ${await response.text()}`,
      };
    }
    const result = (await response.json()) as ExamListResponse;
    for (const exam of result.items) found.set(exam.code, exam.status);
    totalPages = result.totalPages ?? 1;
    page += 1;
  }
  const unresolved = [...expected]
    .filter(([code, status]) => found.get(code) !== status)
    .map(
      ([code, status]) =>
        `${code} (${found.has(code) ? `status ${found.get(code)}, expected ${status}` : "missing"})`,
    );
  return { unresolved };
}

async function unresolvedStorefrontProducts(
  request: APIRequestContext,
  apiUrl: string,
  expectedOnSale: string[],
  expectedDiscontinued: string[],
  expectedNotOnSale: string[],
): Promise<{ unresolved: string[]; apiError?: string }> {
  const onSale = new Set<string>();
  let page = 0;
  let totalPages = 1;
  while (page < totalPages) {
    const params = new URLSearchParams({ page: String(page), size: String(STOREFRONT_PAGE_SIZE) });
    const response = await request.get(`${apiUrl}/api/v1/public/storefront/products?${params}`);
    if (!response.ok()) {
      return {
        unresolved: [],
        apiError: `GET /api/v1/public/storefront/products: ${response.status()} ${await response.text()}`,
      };
    }
    const result = (await response.json()) as StorefrontProductListResponse;
    for (const item of result.items) onSale.add(item.code);
    totalPages = result.totalPages ?? 1;
    page += 1;
  }

  const unresolved: string[] = [];
  for (const code of expectedOnSale) {
    if (!onSale.has(code)) {
      unresolved.push(`${code} (storefront missing, expected ON_SALE)`);
    }
  }
  for (const code of expectedDiscontinued) {
    if (onSale.has(code)) {
      unresolved.push(`${code} (storefront ON_SALE, expected DISCONTINUED)`);
      continue;
    }
    const detail = await request.get(`${apiUrl}/api/v1/public/storefront/products/${encodeURIComponent(code)}`);
    if (detail.status() !== 410) {
      unresolved.push(`${code} (storefront detail HTTP ${detail.status()}, expected 410 DISCONTINUED)`);
    }
  }
  for (const code of expectedNotOnSale) {
    if (onSale.has(code)) {
      unresolved.push(`${code} (storefront ON_SALE, expected unavailable)`);
      continue;
    }
    const detail = await request.get(`${apiUrl}/api/v1/public/storefront/products/${encodeURIComponent(code)}`);
    if (detail.status() !== 404 && detail.status() !== 410) {
      unresolved.push(`${code} (storefront detail HTTP ${detail.status()}, expected 404 or 410)`);
    }
  }
  return { unresolved };
}

/** Wait until admin exams and the public storefront projection match the fixed fixture set. */
export async function waitForPublishedExamSet(
  request: APIRequestContext,
  options: WaitForPublishedExamSetOptions = {},
): Promise<void> {
  const timeoutMs = options.timeoutMs ?? 240_000;
  const pollIntervalMs = options.pollIntervalMs ?? 1_000;
  const set = publishedExamSet();
  const expectedAdmin = new Map<string, string>(
    set.exams.map(
      (exam) => [exam.code, exam.code === set.discontinuedExam ? "DISCONTINUED" : "PUBLISHED"] as const,
    ),
  );
  const expectedOnSale = set.exams
    .filter((exam) => exam.code !== set.discontinuedExam)
    .map((exam) => exam.productCode);
  const discontinued = set.exams.find((exam) => exam.code === set.discontinuedExam);
  const expectedDiscontinued = discontinued ? [discontinued.productCode] : [];
  const expectedNotOnSale: string[] = [];
  if (set.sp2eBundle) {
    if (set.sp2eBundle.examCodes.includes(set.discontinuedExam)) {
      expectedNotOnSale.push(set.sp2eBundle.code);
    } else {
      expectedOnSale.push(set.sp2eBundle.code);
    }
  }

  const adminUrl = (process.env.THI360_ADMIN_URL ?? "http://localhost:3001").replace(/\/+$/, "");
  const apiUrl = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");
  const deadline = Date.now() + timeoutMs;
  let adminReady = false;
  let lastStage = "admin exams";
  let lastUnresolved: string[] = [];
  let lastApiError: string | undefined;

  while (true) {
    lastApiError = undefined;
    try {
      if (!adminReady) {
        lastStage = "admin exams";
        const adminCheck = await unresolvedAdminExams(request, adminUrl, expectedAdmin);
        if (adminCheck.apiError) {
          lastApiError = adminCheck.apiError;
        } else if (adminCheck.unresolved.length === 0) {
          adminReady = true;
          lastUnresolved = [];
        } else {
          lastUnresolved = adminCheck.unresolved;
        }
      }
      if (adminReady) {
        lastStage = "storefront projection";
        const storefrontCheck = await unresolvedStorefrontProducts(
          request,
          apiUrl,
          expectedOnSale,
          expectedDiscontinued,
          expectedNotOnSale,
        );
        if (storefrontCheck.apiError) {
          lastApiError = storefrontCheck.apiError;
        } else if (storefrontCheck.unresolved.length === 0) {
          return;
        } else {
          lastUnresolved = storefrontCheck.unresolved;
        }
      }
    } catch (error) {
      lastApiError = error instanceof Error ? error.message : String(error);
    }

    if (Date.now() >= deadline) {
      const details = lastUnresolved.length > 0 ? `: ${lastUnresolved.join(", ")}` : "";
      const apiError = lastApiError ? ` Last API error: ${lastApiError}.` : "";
      throw new Error(`Timed out waiting for published exam set (${lastStage})${details}.${apiError}`);
    }
    await delay(Math.min(pollIntervalMs, deadline - Date.now()));
  }
}
