import { randomUUID } from "node:crypto";
import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
import { ADMIN_URL, adminApi, createKnowledgeTree, loginAdmin, WEB_URL, type AdminApi } from "./helpers/editor-qa";
import { ensureExamScoring } from "./helpers/exam-scoring";
import { waitForPublishedExamSet } from "./helpers/published-exam-set";
import { createVerifiedAccount } from "./helpers/mail";
import { getExam, getStructure, publishApi, SOLVER_TIMEOUT_MS, type CheckResult } from "./helpers/wave-2b";

interface CommerceSnapshotSummary {
  snapshotId: string;
  totals: Record<string, { availability: string; value: number | null; reason?: string }>;
}

interface AdminListingResponse {
  revision: number;
  minPriceVnd?: number | null;
}

interface DedicatedPaidExam {
  id: string;
  code: string;
  name: string;
  attemptsGranted: number;
}

interface AdminOrderDetail {
  code: string;
  state: string;
  lines: Array<{
    id: string;
    productCode: string;
    quantity: number;
    lineTotalVnd: number;
    returnedUnits: number;
    returns: Array<{ amountVnd: number; state: string }>;
  }>;
  items: Array<{ examId: string; examCode: string }>;
  grants: Array<{ examId: string; attempts: number; attemptsRevoked: number; attemptsLeft: number }>;
}

function vietnamTodayIso(): string {
  return new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Ho_Chi_Minh",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date());
}

function toDisplayDate(iso: string): string {
  const [y, m, d] = iso.split("-");
  return y && m && d ? `${d}/${m}/${y}` : iso;
}

async function createReadySingleChoiceQuestion(admin: AdminApi, leafId: string, tag: string): Promise<void> {
  const { api, headers } = admin;
  const createRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    data: {
      type: "SINGLE_CHOICE",
      subjectCode: "TOAN",
      gradeCode: "G12",
      difficultyCode: "TH",
      knowledge: [{ nodeId: leafId, primary: true }],
      tagCodes: [],
      content: `<p>Câu hỏi kiểm thử giỏ hàng ${tag}.</p>`,
      solution: `<p>Lời giải mẫu ${tag}.</p>`,
      commonMistakes: [],
      attachmentIds: [],
      body: {
        type: "SINGLE_CHOICE",
        options: [
          { id: randomUUID(), content: "<p>Đáp án A</p>", correct: true },
          { id: randomUUID(), content: "<p>Đáp án B</p>", correct: false },
          { id: randomUUID(), content: "<p>Đáp án C</p>", correct: false },
          { id: randomUUID(), content: "<p>Đáp án D</p>", correct: false },
        ],
        shuffleOptions: false,
      },
      sourceCode: `E2E-CJ-Q-${tag}`.slice(0, 60),
    },
  });
  expect(createRes.status(), `POST /questions: ${await createRes.text()}`).toBe(201);
  const created = (await createRes.json()) as { summary: { id: string; revision: number } };

  const readyRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions/${created.summary.id}/ready`, {
    headers,
    data: { expectedRevision: created.summary.revision },
  });
  expect(readyRes.status(), `POST /questions/${created.summary.id}/ready: ${await readyRes.text()}`).toBe(200);
}

async function createAndPublishDedicatedPaidExam(
  admin: AdminApi,
  leafId: string,
  opts: { code: string; name: string; minListPriceVnd: number; attemptsGranted: number },
): Promise<DedicatedPaidExam> {
  const { api, headers } = admin;
  const createRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    data: {
      kind: "HSA",
      scope: "SUBJECT",
      subjectCode: "TOAN",
      buildMode: "REVIEW",
      code: opts.code,
      name: opts.name,
      description: `Đề ôn kiểm thử cô lập giỏ hàng ${opts.code}`,
    },
  });
  expect(createRes.status(), `POST /exams (${opts.code}): ${await createRes.text()}`).toBe(201);
  const created = (await createRes.json()) as { id: string; code: string };

  const structure = await getStructure(admin, created.id);
  const part = structure.parts[0];
  expect(part, `Missing part in ${opts.code}`).toBeDefined();
  part!.durationMinutes = 10;
  part!.questionCount = 1;
  const section = part!.sections?.[0];
  expect(section, `Missing section in ${opts.code}`).toBeDefined();
  section!.questionCount = 1;
  const block = section!.blocks?.[0];
  expect(block, `Missing block in ${opts.code}`).toBeDefined();
  block!.questionType = "SINGLE_CHOICE";
  block!.questionCount = 1;
  block!.knowledgeScope = { nodeIds: [leafId], competencyCodes: [] };

  const structRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${created.id}/structure`, {
    headers,
    data: {
      parts: structure.parts,
      examQuotas: structure.examQuotas ?? [],
      expectedRevision: structure.revision,
    },
  });
  expect(structRes.status(), `PUT structure (${opts.code}): ${await structRes.text()}`).toBe(200);

  const getListingRes = await api.get(`${ADMIN_URL}/api/v1/admin/exams/${created.id}/listing`);
  expect(getListingRes.ok(), `GET listing (${opts.code}): ${getListingRes.status()}`).toBe(true);
  const listing = (await getListingRes.json()) as AdminListingResponse;

  const putListingRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${created.id}/listing`, {
    headers,
    data: {
      expectedRevision: listing.revision,
      summary: `Đề ôn kiểm thử cô lập giỏ hàng ${opts.code}`,
      description: `Đề ôn 1 câu cô lập báo cáo giỏ hàng ${opts.code}`,
      listPriceVnd: Math.max(opts.minListPriceVnd, listing.minPriceVnd ?? opts.minListPriceVnd),
      attemptsGranted: opts.attemptsGranted,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
    },
  });
  expect(putListingRes.ok(), `PUT listing (${opts.code}): ${await putListingRes.text()}`).toBe(true);

  await ensureExamScoring(admin, created.id);

  const checkRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams/${created.id}/check`, {
    headers,
    data: {},
    timeout: SOLVER_TIMEOUT_MS,
  });
  expect(checkRes.ok(), `POST check (${opts.code}): ${await checkRes.text()}`).toBe(true);
  const checkBody = (await checkRes.json()) as CheckResult & { listingCheck?: { status?: string } };
  expect(checkBody.status, `Check status for ${opts.code}`).toBe("VALID");
  expect(checkBody.listingCheck?.status).not.toBe("FAIL");
  const pathIds = checkBody.paths.filter((p) => p.result === "VALID").map((p) => p.pathId);
  expect(pathIds.length, `No valid pathIds for ${opts.code}`).toBeGreaterThan(0);

  const pubRes = await publishApi(admin, created.id, pathIds);
  expect(pubRes.ok(), `POST publish (${opts.code}): ${await pubRes.text()}`).toBe(true);
  const { version } = (await pubRes.json()) as { version: number };

  await expect
    .poll(
      async () => {
        const res = await api.get(
          `${WEB_URL}/api/v1/public/storefront/products/${encodeURIComponent(created.code)}`,
        );
        if (!res.ok()) return false;
        const body = (await res.json()) as { versionNo?: number };
        return (body.versionNo ?? 0) >= version;
      },
      { message: `storefront sync for ${created.code} v${version}`, timeout: 30_000, intervals: [250, 500, 1_000] },
    )
    .toBe(true);

  return {
    id: created.id,
    code: created.code,
    name: opts.name,
    attemptsGranted: opts.attemptsGranted,
  };
}

async function discontinueDedicatedExam(admin: AdminApi, exam: DedicatedPaidExam): Promise<void> {
  try {
    const latest = await getExam(admin, exam.id);
    if (latest.status === "PUBLISHED") {
      await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${exam.id}/discontinue`, {
        headers: { ...admin.headers, "idempotency-key": randomUUID() },
        data: { expectedRevision: latest.revision },
      });
    }
    // Wait until the storefront projection drops the temporary exam so later storefront specs never pick it.
    await expect
      .poll(
        async () =>
          (
            await admin.api.get(
              `${WEB_URL}/api/v1/public/storefront/products/${encodeURIComponent(exam.code)}`,
            )
          ).status(),
        { timeout: 15_000, intervals: [250, 500, 1_000] },
      )
      .toBe(410);
  } catch {
    // Best-effort cleanup of temporary E2E exam.
  }
}

async function applyCommerceProductSnapshot(
  api: APIRequestContext,
  xsrf: string,
  day: string,
  examId: string,
): Promise<CommerceSnapshotSummary> {
  const res = await api.post(`${ADMIN_URL}/api/v1/admin/reports/snapshots`, {
    headers: { origin: ADMIN_URL, "x-xsrf-token": xsrf },
    data: {
      filterVersion: 1,
      filter: {
        group: "COMMERCE",
        fromDate: day,
        toDate: day,
        zone: "Asia/Ho_Chi_Minh",
        product: { type: "EXAM", id: examId },
      },
    },
  });
  expect(res.status(), `POST /admin/reports/snapshots: ${await res.text()}`).toBe(200);
  return (await res.json()) as CommerceSnapshotSummary;
}

function metricNumber(summary: CommerceSnapshotSummary, key: string): number {
  const m = summary.totals[key];
  if (!m || m.availability !== "DATA" || m.value == null) return 0;
  return m.value;
}

async function applyProductFilterOnReportsPage(
  page: Page,
  day: string,
  exam: Pick<DedicatedPaidExam, "id" | "code" | "name">,
): Promise<CommerceSnapshotSummary> {
  await page.goto(`${ADMIN_URL}/reports?group=COMMERCE&from=${day}&to=${day}`);
  await expect(page.getByRole("heading", { level: 1, name: "Báo cáo vận hành" })).toBeVisible();

  await page.getByLabel("Từ ngày").fill(toDisplayDate(day));
  await page.getByLabel("Đến ngày").fill(toDisplayDate(day));

  const advancedBtn = page.getByRole("button", { name: /Bộ lọc khác/ });
  if ((await advancedBtn.getAttribute("aria-expanded")) !== "true") {
    await advancedBtn.click();
  }
  const productCombobox = page.getByRole("combobox", { name: "Mã sản phẩm" });
  await productCombobox.click();
  await page.getByRole("combobox", { name: "Lọc danh sách" }).fill(exam.code);
  const productOption = page.getByRole("option").filter({ hasText: exam.code }).filter({ hasText: exam.name });
  await expect(productOption).toHaveCount(1);
  await productOption.click();
  await expect(productCombobox).toContainText(exam.code);

  const applyButton = page.getByRole("button", { name: "Xem báo cáo" });
  await expect(applyButton).toBeEnabled();

  // Match the exact productId so waitForResponse cannot capture the tab's automatic unfiltered open POST.
  const [response] = await Promise.all([
    page.waitForResponse((r) => {
      if (new URL(r.url()).pathname !== "/api/v1/admin/reports/snapshots" || r.request().method() !== "POST") {
        return false;
      }
      const body = r.request().postDataJSON() as { filter?: { product?: { id?: string } } } | null;
      return body?.filter?.product?.id === exam.id;
    }),
    applyButton.click(),
  ]);
  expect(response.status()).toBe(200);
  const summary = (await response.json()) as CommerceSnapshotSummary;
  await expect(page.locator("#report-result")).toBeVisible();
  return summary;
}

test.describe("QA AC-6 · Hành trình giỏ hàng xuyên suốt", () => {
  test.beforeAll(async () => {
    test.setTimeout(300_000);
    const admin = await adminApi();
    try {
      await waitForPublishedExamSet(admin.api, { timeoutMs: 240_000 });
    } finally {
      await admin.api.dispose();
    }
  });

  test("thêm >= 2 sản phẩm vào giỏ (1 có SL 2) -> VNPAY giả -> cấp lượt -> admin trả 1 đơn vị -> báo cáo theo sản phẩm phản ánh", async ({
    browser,
  }) => {
    // Allow up to 7 minutes so setup + default 5-minute CashLedgerWorker interval still complete on unmodified stacks.
    test.setTimeout(420_000);
    const today = vietnamTodayIso();

    const admin = await adminApi();
    const createdExams: DedicatedPaidExam[] = [];
    try {
      const uniqueTag = randomUUID().slice(0, 6).toUpperCase();
      const tree = await createKnowledgeTree(admin, "TOAN", `cj${uniqueTag}`);
      await createReadySingleChoiceQuestion(admin, tree.leafId, uniqueTag);

      // Dedicated per-run exams isolate report assertions from shared-stack orders flushed by CashLedgerWorker.
      const exam1 = await createAndPublishDedicatedPaidExam(admin, tree.leafId, {
        code: `CJ1-${uniqueTag}`,
        name: `Đề giỏ hàng 1 (${uniqueTag})`,
        minListPriceVnd: 50_000,
        attemptsGranted: 3,
      });
      createdExams.push(exam1);

      const exam2 = await createAndPublishDedicatedPaidExam(admin, tree.leafId, {
        code: `CJ2-${uniqueTag}`,
        name: `Đề giỏ hàng 2 (${uniqueTag})`,
        minListPriceVnd: 70_000,
        attemptsGranted: 2,
      });
      createdExams.push(exam2);

      const adminInitXsrf = admin.headers["x-xsrf-token"] ?? "";
      for (const exam of [exam1, exam2]) {
        const snap = await applyCommerceProductSnapshot(admin.api, adminInitXsrf, today, exam.id);
        expect(metricNumber(snap, "quantity")).toBe(0);
        expect(metricNumber(snap, "primary")).toBe(0);
        expect(metricNumber(snap, "refund")).toBe(0);
        expect(metricNumber(snap, "net")).toBe(0);
      }

      const { cookies: studentCookies } = await createVerifiedAccount("qa.cart");
      const studentCtx = await browser.newContext();
      let orderCode = "";
      try {
        await studentCtx.addCookies(studentCookies);
        const page = await studentCtx.newPage();

        const meRes = await studentCtx.request.get(`${WEB_URL}/api/v1/me`);
        expect(meRes.status()).toBe(200);
        const { id: accountId } = (await meRes.json()) as { id: string };

        await page.goto(`${WEB_URL}/exams/${encodeURIComponent(exam1.code)}`);
        const addExam1 = page.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
        await expect(addExam1).toBeVisible();
        await addExam1.click();
        await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng (1 sản phẩm)" })).toBeVisible();
        await addExam1.click();

        await expect
          .poll(async () =>
            page.evaluate((key) => {
              const raw = window.localStorage.getItem(key);
              if (!raw) return 0;
              const parsed = JSON.parse(raw) as { lines?: Array<{ quantity: number }> };
              return parsed.lines?.[0]?.quantity ?? 0;
            }, `thi360:cart:${accountId}`),
          )
          .toBe(2);

        await page.goto(`${WEB_URL}/exams/${encodeURIComponent(exam2.code)}`);
        const addExam2 = page.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
        await expect(addExam2).toBeVisible();
        await addExam2.click();
        await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng (2 sản phẩm)" })).toBeVisible();

        await page.getByRole("link", { name: "Xem giỏ" }).click();
        await expect(page).toHaveURL(`${WEB_URL}/cart`);
        await expect(page.getByRole("heading", { level: 1, name: "Giỏ hàng" })).toBeVisible();
        await expect(page.getByText("2 bài thi · số lượng 3")).toBeVisible();

        await page.getByRole("link", { name: "Thanh toán" }).click();
        await expect(page).toHaveURL(/\/checkout\?from=cart/);
        await expect(page.getByText("Sản phẩm trong đơn (2 bài thi · số lượng 3)")).toBeVisible();

        await page.getByRole("button", { name: "Thanh toán qua VNPAY" }).click();
        await page.waitForURL(/\/mock-vnpay/);
        await page.locator('a[data-mock-action="success"]').click();

        await page.waitForURL(/\/checkout\/result/);
        await expect(page.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();

        const detailHref = await page.getByRole("link", { name: "Xem chi tiết đơn" }).getAttribute("href");
        orderCode = decodeURIComponent((detailHref ?? "").split("/").pop() ?? "");
        expect(orderCode).toMatch(/^DH/i);

        await page.getByRole("link", { name: "Vào Bài thi của tôi" }).click();
        await expect(page).toHaveURL(`${WEB_URL}/home`);
        await expect(page.getByRole("heading", { name: exam1.name })).toBeVisible();
        await expect(page.getByRole("heading", { name: exam2.name })).toBeVisible();

        await expect
          .poll(async () =>
            page.evaluate((key) => {
              const raw = window.localStorage.getItem(key);
              if (!raw) return 0;
              const parsed = JSON.parse(raw) as { lines?: unknown[] };
              return parsed.lines?.length ?? 0;
            }, `thi360:cart:${accountId}`),
          )
          .toBe(0);
      } finally {
        await studentCtx.close();
      }

      const adminCtx = await browser.newContext();
      let line1TotalVnd = 0;
      let line2TotalVnd = 0;
      let returnedAmountVnd = 0;
      try {
        await loginAdmin(adminCtx, "vi");
        const page = await adminCtx.newPage();

        await page.goto(`${ADMIN_URL}/orders/${encodeURIComponent(orderCode)}`);
        await expect(page.getByRole("heading", { name: new RegExp(orderCode) })).toBeVisible();

        const linesTable = page.getByRole("table", { name: "Bảng dòng sản phẩm trong đơn" });
        await expect(linesTable).toBeVisible();
        await expect(linesTable.getByText(exam1.code)).toBeVisible();
        await expect(linesTable.getByText(exam2.code)).toBeVisible();

        const line1Row = linesTable.getByRole("row").filter({ hasText: exam1.code });
        await line1Row.getByRole("button", { name: /Trả lại theo số lượng/ }).click();

        const dialog = page.getByRole("dialog");
        await expect(dialog).toBeVisible();
        await expect(dialog.getByText("Có thể trả tối đa 2")).toBeVisible();

        await dialog.getByLabel(/Lý do trả lại/).fill("QA-B E2E tra lai 1 don vi dong 1");
        await dialog.getByRole("button", { name: "Xác nhận trả lại" }).click();
        await expect(dialog).toHaveCount(0);

        await expect(line1Row.getByText("Đã trả 1/2")).toBeVisible();
        const returnsTable = page.getByRole("table", { name: "Bảng yêu cầu trả lại theo số lượng" });
        await expect(returnsTable.getByText("Hoàn tất")).toBeVisible();

        const detailRes = await adminCtx.request.get(
          `${ADMIN_URL}/api/v1/admin/orders/${encodeURIComponent(orderCode)}`,
        );
        expect(detailRes.status()).toBe(200);
        const detail = (await detailRes.json()) as AdminOrderDetail;
        const line1 = detail.lines.find((l) => l.productCode === exam1.code);
        const line2 = detail.lines.find((l) => l.productCode === exam2.code);
        expect(line1).toBeDefined();
        expect(line2).toBeDefined();
        expect(line1!.returnedUnits).toBe(1);
        expect(line2!.returnedUnits).toBe(0);
        line1TotalVnd = line1!.lineTotalVnd;
        line2TotalVnd = line2!.lineTotalVnd;
        returnedAmountVnd = line1!.returns.find((r) => r.state === "COMPLETED")?.amountVnd ?? 0;
        expect(returnedAmountVnd).toBeGreaterThan(0);

        const exam1Grant = detail.grants.find((g) => g.examId === exam1.id);
        const exam2Grant = detail.grants.find((g) => g.examId === exam2.id);
        expect(exam1Grant).toMatchObject({
          attempts: exam1.attemptsGranted * 2,
          attemptsRevoked: exam1.attemptsGranted,
          attemptsLeft: exam1.attemptsGranted,
        });
        expect(exam2Grant).toMatchObject({
          attempts: exam2.attemptsGranted,
          attemptsRevoked: 0,
          attemptsLeft: exam2.attemptsGranted,
        });

        const adminXsrf =
          (await adminCtx.cookies()).find((c) => c.name === "thi360_xsrf")?.value ?? "";
        expect(adminXsrf).toBeTruthy();

        await expect
          .poll(
            async () => {
              const snap = await applyCommerceProductSnapshot(adminCtx.request, adminXsrf, today, exam1.id);
              return {
                primary: metricNumber(snap, "primary"),
                refund: metricNumber(snap, "refund"),
                quantity: metricNumber(snap, "quantity"),
              };
            },
            { timeout: 330_000, intervals: [2_000, 3_000, 5_000] },
          )
          .toEqual({
            quantity: 2,
            primary: line1TotalVnd,
            refund: returnedAmountVnd,
          });

        const uiSnap1 = await applyProductFilterOnReportsPage(page, today, exam1);
        expect(metricNumber(uiSnap1, "quantity")).toBe(2);
        expect(metricNumber(uiSnap1, "primary")).toBe(line1TotalVnd);
        expect(metricNumber(uiSnap1, "refund")).toBe(returnedAmountVnd);
        expect(metricNumber(uiSnap1, "net")).toBe(line1TotalVnd - returnedAmountVnd);
        await expect(page.locator("#metric-quantity")).toBeVisible();
        await expect(page.locator("#metric-refund")).toBeVisible();
        await expect(page.locator("#metric-net")).toBeVisible();

        const uiSnap2 = await applyProductFilterOnReportsPage(page, today, exam2);
        expect(metricNumber(uiSnap2, "quantity")).toBe(1);
        expect(metricNumber(uiSnap2, "primary")).toBe(line2TotalVnd);
        expect(metricNumber(uiSnap2, "refund")).toBe(0);
        expect(metricNumber(uiSnap2, "net")).toBe(line2TotalVnd);
        await expect(page.locator("#metric-quantity")).toBeVisible();
        await expect(page.locator("#metric-refund")).toBeVisible();
        await expect(page.locator("#metric-net")).toBeVisible();
      } finally {
        await adminCtx.close();
      }
    } finally {
      for (const exam of createdExams) {
        await discontinueDedicatedExam(admin, exam);
      }
      await admin.api.dispose();
    }
  });
});
