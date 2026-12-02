import { expect, test } from "@playwright/test";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { allExams, examByCode, miniOf, publishedExamSet, tsaExams, waitForPublishedExamSet } from "./helpers/published-exam-set";
import { adminApi, ADMIN_URL, loginAdmin, WEB_URL } from "./helpers/editor-qa";

const API_URL = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");
const EXPECTED_TEN_KINDS = ["HSA", "QDA", "BCA", "VACT", "SP2E", "SPT", "THPTQG", "HSCA", "VSAT", "TSA"] as const;

interface AdminExamListItem {
  code: string;
  name: string;
  kind: string;
  scope: string;
  status: string;
  questionCount: number;
  durationMinutes: number | null;
}

interface AdminExamListPage {
  items: AdminExamListItem[];
}

interface StorefrontIntRange {
  min: number;
  max: number;
}

interface StorefrontDecimalRange {
  min: number;
  max: number;
}

interface StorefrontCard {
  code: string;
  name: string;
  examKind: { code: string };
  format: string;
  questionCount: StorefrontIntRange | null;
  durationMinutes: StorefrontIntRange | null;
  maxPoints?: number | null;
  parts?: Array<{ name: string; questionCount: number | null; durationMinutes: number | null }>;
}

interface StorefrontDetail {
  code: string;
  name: string;
  examKind: { code: string };
  format: string;
  questionCount: StorefrontIntRange | null;
  durationMinutes: StorefrontIntRange | null;
  maxPoints: StorefrontDecimalRange | null;
  parts: Array<{
    order: number;
    name: string;
    questionCount: StorefrontIntRange | null;
    durationMinutes: StorefrontIntRange | null;
    maxPoints: StorefrontDecimalRange | null;
  }>;
}

interface StorefrontFiltersResponse {
  kinds: Array<{ code: string; count: number }>;
  catalogKinds: Array<{ code: string }>;
}

const MESSAGES_PATH = resolve(dirname(fileURLToPath(import.meta.url)), "../../apps/web-admin/src/messages/vi.json");
const messages = JSON.parse(readFileSync(MESSAGES_PATH, "utf8")) as {
  exams: { status: { PUBLISHED: string; DISCONTINUED: string }; list: { filters: { search: string } } };
};

const PUBLISHED_LABEL = messages.exams.status.PUBLISHED;
const DISCONTINUED_LABEL = messages.exams.status.DISCONTINUED;
const SEARCH_LABEL = messages.exams.list.filters.search;

test("mọi bài đã công bố", async ({ page, context }) => {
  test.setTimeout(300_000);
  await loginAdmin(context, "vi");
  await waitForPublishedExamSet(context.request, { timeoutMs: 240_000 });

  await page.goto(`${ADMIN_URL}/exams`);
  const search = page.getByRole("searchbox", { name: SEARCH_LABEL });
  const discontinuedCode = publishedExamSet().discontinuedExam;

  for (const exam of allExams()) {
    await search.fill(exam.code);
    const row = page.getByRole("row").filter({ has: page.getByText(exam.code, { exact: true }) });
    await expect(row, `exam ${exam.code} appears in the admin list`).toBeVisible({ timeout: 5_000 });
    await expect(row).toContainText(exam.code === discontinuedCode ? DISCONTINUED_LABEL : PUBLISHED_LABEL, {
      timeout: 5_000,
    });
  }

  for (const exam of allExams().filter((item) => item.miniCode !== null)) {
    const mini = miniOf(exam.code);
    expect(mini?.code, `mini copy linked to ${exam.code}`).toBe(exam.miniCode);
    if (!mini) throw new Error(`Missing mini copy for ${exam.code}`);
    await search.fill(mini.code);
    const row = page.getByRole("row").filter({ has: page.getByText(mini.code, { exact: true }) });
    await expect(row, `mini copy ${mini.code} exists in the admin list`).toBeVisible({ timeout: 5_000 });
    await expect(row).toContainText(PUBLISHED_LABEL, { timeout: 5_000 });
  }

  await search.fill("DS-VACT-FULL-MINI");
  await expect(
    page.getByRole("row").filter({ has: page.getByText("DS-VACT-FULL-MINI", { exact: true }) }),
  ).toHaveCount(0, { timeout: 5_000 });
});

test("mười kỳ thi và ba bài TSA đủ câu, phút, điểm ở quản trị và cửa hàng", async ({ page, context }) => {
  test.setTimeout(300_000);
  await loginAdmin(context, "vi");
  await waitForPublishedExamSet(context.request, { timeoutMs: 240_000 });

  const admin = await adminApi();
  try {
    const devSet = publishedExamSet();
    expect(devSet.tsa, "published-exam-set.json includes tsa block").toBeDefined();
    const tsa = tsaExams();

    // 1. All 10 exam kinds appear in admin exam list & public storefront filters
    const adminAllRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams?size=100`);
    expect(adminAllRes.status(), `GET /admin/exams?size=100: ${await adminAllRes.text()}`).toBe(200);
    const adminAllPayload = (await adminAllRes.json()) as AdminExamListPage;
    const adminKinds = new Set(adminAllPayload.items.map((item) => item.kind));
    for (const kind of EXPECTED_TEN_KINDS) {
      expect(adminKinds.has(kind), `admin exams cover kind ${kind}`).toBe(true);
    }
    expect(allExams().length, "dev set contains at least the 10-kind exams including TSA").toBeGreaterThanOrEqual(46);

    let filters: StorefrontFiltersResponse | undefined;
    await expect
      .poll(
        async () => {
          const res = await context.request.get(`${API_URL}/api/v1/public/storefront/filters`);
          if (res.status() !== 200) {
            return false;
          }
          const body = (await res.json()) as StorefrontFiltersResponse;
          filters = body;
          const counts = new Map(body.kinds.map((entry) => [entry.code, entry.count]));
          return (
            EXPECTED_TEN_KINDS.every((kind) => (counts.get(kind) ?? 0) >= 1) &&
            (counts.get("TSA") ?? 0) >= 3
          );
        },
        {
          timeout: 15_000,
          message: "waiting for OutboxRelay to project all 10 exam kinds and 3 TSA exams to storefront filters",
        },
      )
      .toBe(true);

    const storefrontKindCounts = new Map((filters?.kinds ?? []).map((entry) => [entry.code, entry.count]));
    for (const kind of EXPECTED_TEN_KINDS) {
      expect(storefrontKindCounts.get(kind) ?? 0, `storefront has at least 1 live exam for ${kind}`).toBeGreaterThanOrEqual(1);
    }

    // 2. Three TSA exams (FULL, PART-READING, SUBJECT-HOA) have zero mini copies and matching counts/duration/points
    const tsaExpectations = [
      {
        code: tsa.fullExam,
        scope: "FULL",
        questionCount: 100,
        durationMinutes: 150,
        maxPoints: 100,
        partCounts: [40, 20, 40],
        partDurations: [60, 30, 60],
      },
      {
        code: tsa.readingExam,
        scope: "PART",
        questionCount: 20,
        durationMinutes: 30,
        maxPoints: 20,
        partCounts: [20],
        partDurations: [30],
      },
      {
        code: tsa.hoaExam,
        scope: "SUBJECT",
        questionCount: 13,
        durationMinutes: 20,
        maxPoints: 13,
        partCounts: [13],
        partDurations: [20],
      },
    ] as const;

    for (const expected of tsaExpectations) {
      const devExam = examByCode(expected.code);
      expect(devExam.miniCode, `${expected.code} must not have a mini copy`).toBeNull();
      expect(miniOf(expected.code), `no miniOf entry for ${expected.code}`).toBeUndefined();

      const adminSearchRes = await admin.api.get(
        `${ADMIN_URL}/api/v1/admin/exams?q=${encodeURIComponent(expected.code)}&size=20`,
      );
      expect(adminSearchRes.status()).toBe(200);
      const adminItem = ((await adminSearchRes.json()) as AdminExamListPage).items.find(
        (item) => item.code === expected.code,
      );
      expect(adminItem, `admin list finds ${expected.code}`).toBeDefined();
      expect(adminItem?.status).toBe("PUBLISHED");
      expect(adminItem?.kind).toBe("TSA");
      expect(adminItem?.scope).toBe(expected.scope);
      expect(adminItem?.questionCount).toBe(expected.questionCount);

      const cardSearchRes = await context.request.get(
        `${API_URL}/api/v1/public/storefront/products?q=${encodeURIComponent(expected.code)}&size=20`,
      );
      expect(cardSearchRes.status()).toBe(200);
      const cards = ((await cardSearchRes.json()) as { items: StorefrontCard[] }).items;
      const card = cards.find((item) => item.code === expected.code);
      expect(card, `storefront card present for ${expected.code}`).toBeDefined();
      expect(card?.name).toBe(devExam.name);
      expect(card?.examKind.code).toBe("TSA");
      expect(card?.format).toBe(expected.scope);
      expect(card?.questionCount).toEqual({ min: expected.questionCount, max: expected.questionCount });
      expect(card?.durationMinutes).toEqual({ min: expected.durationMinutes, max: expected.durationMinutes });
      expect(card?.maxPoints).toBe(expected.maxPoints);
      expect(card?.parts?.map((part) => part.questionCount)).toEqual([...expected.partCounts]);
      expect(card?.parts?.map((part) => part.durationMinutes)).toEqual([...expected.partDurations]);

      const detailRes = await context.request.get(
        `${API_URL}/api/v1/public/storefront/products/${encodeURIComponent(expected.code)}`,
      );
      expect(detailRes.status()).toBe(200);
      const detail = (await detailRes.json()) as StorefrontDetail;
      expect(detail.code).toBe(expected.code);
      expect(detail.name).toBe(devExam.name);
      expect(detail.examKind.code).toBe("TSA");
      expect(detail.format).toBe(expected.scope);
      expect(detail.questionCount).toEqual({ min: expected.questionCount, max: expected.questionCount });
      expect(detail.durationMinutes).toEqual({ min: expected.durationMinutes, max: expected.durationMinutes });
      expect(detail.maxPoints).toEqual({ min: expected.maxPoints, max: expected.maxPoints });
      expect(detail.parts.map((part) => part.questionCount?.min)).toEqual([...expected.partCounts]);
      expect(detail.parts.map((part) => part.durationMinutes?.min)).toEqual([...expected.partDurations]);

      await page.goto(`${WEB_URL}/?q=${encodeURIComponent(expected.code)}`);
      await expect(
        page.getByRole("article").getByRole("heading", { name: devExam.name, exact: true }).first(),
        `storefront catalog card heading for ${expected.code}`,
      ).toBeVisible({ timeout: 15_000 });

      await page.goto(`${WEB_URL}/exams/${encodeURIComponent(expected.code)}`);
      await expect(
        page.getByRole("heading", { level: 1, name: devExam.name, exact: true }),
        `storefront detail h1 for ${expected.code}`,
      ).toBeVisible({ timeout: 15_000 });
    }

    // 3. No TSA mini copy exists in admin exam list
    await page.goto(`${ADMIN_URL}/exams`);
    const search = page.getByRole("searchbox", { name: SEARCH_LABEL });
    await search.fill(`${tsa.fullExam}-MINI`);
    await expect(
      page.getByRole("row").filter({ has: page.getByText(`${tsa.fullExam}-MINI`, { exact: true }) }),
    ).toHaveCount(0, { timeout: 5_000 });
  } finally {
    await admin.api.dispose();
  }
});
