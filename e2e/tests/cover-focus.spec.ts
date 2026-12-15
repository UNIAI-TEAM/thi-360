import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { crc32, deflateSync } from "node:zlib";
import { expect, test, type Browser, type Locator, type Page } from "@playwright/test";
import { ADMIN_URL, adminApi, createKnowledgeTree, RUN_ID, WEB_URL, type AdminApi } from "./helpers/editor-qa";
import { ensureExamScoring } from "./helpers/exam-scoring";
import { createVerifiedAccount, type SessionCookies } from "./helpers/mail";
import { getStructure, publishApi, SOLVER_TIMEOUT_MS, type CheckResult } from "./helpers/wave-2b";

const HERE = dirname(fileURLToPath(import.meta.url));
const EXIF_FIXTURES_DIR = resolve(HERE, "../fixtures/images");

interface FocusPoint {
  x: number;
  y: number;
}

interface RGB {
  r: number;
  g: number;
  b: number;
}

type BandColor = "red" | "green" | "blue" | "yellow";

interface DedicatedExam {
  id: string;
  code: string;
  name: string;
  coverAssetId: string | null;
}

interface DedicatedBundle {
  id: string;
  code: string;
  name: string;
  examKindItemId: string;
  examIds: string[];
  coverAssetId: string | null;
}

interface AdminListingResponse {
  revision: number;
  minPriceVnd?: number | null;
}

interface PublicProductProbe {
  versionNo?: number;
  coverUrl?: string | null;
  coverFocus?: FocusPoint | null;
}

const BAND_COLORS: Record<BandColor, readonly [number, number, number]> = {
  red: [229, 57, 53],
  green: [46, 125, 50],
  blue: [21, 101, 192],
  yellow: [251, 192, 45],
};

function pngChunk(type: string, data: Buffer): Buffer {
  const length = Buffer.alloc(4);
  length.writeUInt32BE(data.length);
  const body = Buffer.concat([Buffer.from(type, "ascii"), data]);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(body) >>> 0);
  return Buffer.concat([length, body, crc]);
}

/**
 * Ảnh PNG 4:3 (640 × 480) gồm dải mép trên đỏ (0..51), giữa xanh lá (52..427) và mép dưới xanh dương (428..479).
 * Cả bốn khung web học viên (2.05:1, 16:6, 16:9, 80px 16:9) đều rộng hơn 4:3 nên ở y=0 chỉ thấy mép trên,
 * ở y=1 chỉ thấy mép dưới, còn mặc định giữa (0.5) cắt bỏ cả hai dải biên.
 */
function buildBanded4x3Png(): Buffer {
  const width = 640;
  const height = 480;
  const topEnd = 52;
  const bottomStart = height - 52;
  const stride = 1 + width * 3;
  const raw = Buffer.alloc(stride * height);

  const fillRow = (rowIndex: number, rgb: readonly [number, number, number]) => {
    const offset = rowIndex * stride;
    raw[offset] = 0;
    for (let x = 0; x < width; x++) {
      const px = offset + 1 + x * 3;
      raw[px] = rgb[0];
      raw[px + 1] = rgb[1];
      raw[px + 2] = rgb[2];
    }
  };

  for (let y = 0; y < height; y++) {
    if (y < topEnd) fillRow(y, BAND_COLORS.red);
    else if (y >= bottomStart) fillRow(y, BAND_COLORS.blue);
    else fillRow(y, BAND_COLORS.green);
  }

  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8;
  ihdr[9] = 2;

  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    pngChunk("IHDR", ihdr),
    pngChunk("IDAT", deflateSync(raw)),
    pngChunk("IEND", Buffer.alloc(0)),
  ]);
}

function classifyColor({ r, g, b }: RGB): BandColor | "other" {
  if (r > 170 && g < 110 && b < 110) return "red";
  if (g > 90 && g > r + 35 && g > b + 35) return "green";
  if (b > 140 && r < 90 && b > g + 40) return "blue";
  if (r > 190 && g > 140 && b < 110) return "yellow";
  return "other";
}

function makeShortTag(projectName: string, salt: string): string {
  const cleanRun = RUN_ID.replace(/[^a-z0-9]/gi, "").toUpperCase().slice(-5);
  const cleanProj = projectName.replace(/[^a-z]/gi, "").toUpperCase().slice(0, 2);
  const rand = Math.random().toString(36).slice(2, 5).toUpperCase();
  return `${cleanProj}${salt}${cleanRun}${rand}`;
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
      content: `<p>Câu hỏi kiểm thử ảnh bìa ${tag}.</p>`,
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
      sourceCode: `E2E-CF-Q-${tag}`.slice(0, 60),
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

async function findHsaExamKindId(admin: AdminApi): Promise<string> {
  const kindsRes = await admin.api.get(`${ADMIN_URL}/api/v1/catalog/options`, { params: { group: "EXAM" } });
  expect(kindsRes.status(), await kindsRes.text()).toBe(200);
  const kinds = (await kindsRes.json()) as Array<{ id: string; code: string }>;
  const hsa = kinds.find((kind) => kind.code === "HSA");
  expect(hsa, "Missing HSA exam kind in catalog options").toBeDefined();
  return hsa!.id;
}

async function uploadExamCover(
  admin: AdminApi,
  examId: string,
  file: { name: string; mimeType: string; buffer: Buffer },
): Promise<string> {
  const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/cover`, {
    headers: admin.headers,
    multipart: { file },
  });
  expect(res.status(), `POST /exams/${examId}/cover: ${await res.text()}`).toBe(201);
  const body = (await res.json()) as { assetId: string };
  return body.assetId;
}

async function uploadBundleCover(
  admin: AdminApi,
  file: { name: string; mimeType: string; buffer: Buffer },
): Promise<string> {
  const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/bundles/covers`, {
    headers: admin.headers,
    multipart: { file },
  });
  expect(res.status(), `POST /bundles/covers: ${await res.text()}`).toBe(201);
  const body = (await res.json()) as { assetId: string };
  return body.assetId;
}

async function pollStorefrontFocus(
  admin: AdminApi,
  code: string,
  minVersion: number,
  expectedFocus: FocusPoint | null,
): Promise<void> {
  await expect
    .poll(
      async () => {
        const res = await admin.api.get(
          `${WEB_URL}/api/v1/public/storefront/products/${encodeURIComponent(code)}`,
        );
        if (!res.ok()) return false;
        const body = (await res.json()) as PublicProductProbe;
        if ((body.versionNo ?? 0) < minVersion) return false;
        if (expectedFocus === null) return body.coverFocus == null;
        return (
          body.coverFocus != null &&
          Math.abs(body.coverFocus.x - expectedFocus.x) < 0.002 &&
          Math.abs(body.coverFocus.y - expectedFocus.y) < 0.002
        );
      },
      {
        message: `storefront sync for ${code} v>=${minVersion} focus=${JSON.stringify(expectedFocus)}`,
        timeout: 30_000,
        intervals: [250, 500, 1_000],
      },
    )
    .toBe(true);
}

async function saveListingAndPublishExam(
  admin: AdminApi,
  exam: DedicatedExam,
  coverAssetId: string | null,
  coverFocus: FocusPoint | null,
): Promise<void> {
  const { api, headers } = admin;
  const getListingRes = await api.get(`${ADMIN_URL}/api/v1/admin/exams/${exam.id}/listing`);
  expect(getListingRes.ok(), `GET listing (${exam.code}): ${getListingRes.status()}`).toBe(true);
  const listing = (await getListingRes.json()) as AdminListingResponse;

  const putListingRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${exam.id}/listing`, {
    headers,
    data: {
      expectedRevision: listing.revision,
      summary: `Đề kiểm thử ảnh bìa ${exam.code}`,
      description: `Đề 1 câu phục vụ kiểm thử vị trí ảnh bìa ${exam.code}`,
      listPriceVnd: Math.max(20_000, listing.minPriceVnd ?? 20_000),
      attemptsGranted: 2,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
      coverAssetId,
      coverFocus,
    },
  });
  expect(putListingRes.ok(), `PUT listing (${exam.code}): ${await putListingRes.text()}`).toBe(true);

  await ensureExamScoring(admin, exam.id);

  const checkRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams/${exam.id}/check`, {
    headers,
    data: {},
    timeout: SOLVER_TIMEOUT_MS,
  });
  expect(checkRes.ok(), `POST check (${exam.code}): ${await checkRes.text()}`).toBe(true);
  const checkBody = (await checkRes.json()) as CheckResult & { listingCheck?: { status?: string } };
  expect(checkBody.status, `Check status for ${exam.code}`).toBe("VALID");
  expect(checkBody.listingCheck?.status).not.toBe("FAIL");
  const pathIds = checkBody.paths.filter((p) => p.result === "VALID").map((p) => p.pathId);
  expect(pathIds.length, `No valid pathIds for ${exam.code}`).toBeGreaterThan(0);

  const pubRes = await publishApi(admin, exam.id, pathIds);
  expect(pubRes.ok(), `POST publish (${exam.code}): ${await pubRes.text()}`).toBe(true);
  const { version } = (await pubRes.json()) as { version: number };
  exam.coverAssetId = coverAssetId;

  const expectedNormalizedFocus =
    coverAssetId && coverFocus && !(Math.abs(coverFocus.x - 0.5) < 0.001 && Math.abs(coverFocus.y - 0.5) < 0.001)
      ? coverFocus
      : null;
  await pollStorefrontFocus(admin, exam.code, version, expectedNormalizedFocus);
}

async function createPublishedDedicatedExam(
  admin: AdminApi,
  leafId: string,
  opts: {
    code: string;
    name: string;
    coverFile?: { name: string; mimeType: string; buffer: Buffer };
    coverFocus?: FocusPoint | null;
    onCreated: (examId: string) => void;
  },
): Promise<DedicatedExam> {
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
      description: `Đề kiểm thử ảnh bìa ${opts.code}`,
    },
  });
  expect(createRes.status(), `POST /exams (${opts.code}): ${await createRes.text()}`).toBe(201);
  const created = (await createRes.json()) as { id: string; code: string };
  opts.onCreated(created.id);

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

  const coverAssetId = opts.coverFile ? await uploadExamCover(admin, created.id, opts.coverFile) : null;
  const exam: DedicatedExam = {
    id: created.id,
    code: created.code,
    name: opts.name,
    coverAssetId,
  };
  await saveListingAndPublishExam(admin, exam, coverAssetId, opts.coverFocus ?? null);
  return exam;
}

async function createPublishedDedicatedBundle(
  admin: AdminApi,
  opts: {
    code: string;
    name: string;
    examKindItemId: string;
    examIds: string[];
    coverFile?: { name: string; mimeType: string; buffer: Buffer };
    coverFocus?: FocusPoint | null;
    onCreated: (bundleId: string) => void;
  },
): Promise<DedicatedBundle> {
  const coverAssetId = opts.coverFile ? await uploadBundleCover(admin, opts.coverFile) : null;
  const createRes = await admin.api.post(`${ADMIN_URL}/api/v1/admin/bundles`, {
    headers: admin.headers,
    data: {
      code: opts.code,
      name: opts.name,
      summary: `Bộ đề kiểm thử ảnh bìa ${opts.code}`,
      description: `Bộ đề kiểm thử vị trí ảnh bìa ${opts.code}`,
      coverAssetId,
      coverFocus: opts.coverFocus ?? null,
      examKindItemId: opts.examKindItemId,
      listPriceVnd: 49_000,
      attemptsPerExam: 2,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
      examIds: opts.examIds,
    },
  });
  expect(createRes.status(), `POST /bundles (${opts.code}): ${await createRes.text()}`).toBe(201);
  const created = (await createRes.json()) as { id: string; revision: number };
  opts.onCreated(created.id);

  const pubRes = await admin.api.post(`${ADMIN_URL}/api/v1/admin/bundles/${created.id}/publish`, {
    headers: admin.headers,
    data: { expectedRevision: created.revision },
  });
  expect(pubRes.status(), `POST /bundles/${created.id}/publish: ${await pubRes.text()}`).toBe(200);
  const published = (await pubRes.json()) as { servingVersion?: number };

  const expectedNormalizedFocus =
    coverAssetId && opts.coverFocus && !(Math.abs(opts.coverFocus.x - 0.5) < 0.001 && Math.abs(opts.coverFocus.y - 0.5) < 0.001)
      ? opts.coverFocus
      : null;
  await pollStorefrontFocus(admin, opts.code, published.servingVersion ?? 1, expectedNormalizedFocus);

  return {
    id: created.id,
    code: opts.code,
    name: opts.name,
    examKindItemId: opts.examKindItemId,
    examIds: opts.examIds,
    coverAssetId,
  };
}

async function updateAndRepublishBundleFocus(
  admin: AdminApi,
  bundle: DedicatedBundle,
  coverFocus: FocusPoint | null,
): Promise<void> {
  const detailRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/bundles/${bundle.id}`);
  expect(detailRes.status(), await detailRes.text()).toBe(200);
  const current = (await detailRes.json()) as { revision: number; servingVersion?: number };

  const updateRes = await admin.api.put(`${ADMIN_URL}/api/v1/admin/bundles/${bundle.id}`, {
    headers: admin.headers,
    data: {
      expectedRevision: current.revision,
      code: bundle.code,
      name: bundle.name,
      summary: `Bộ đề kiểm thử ảnh bìa ${bundle.code}`,
      description: `Bộ đề kiểm thử vị trí ảnh bìa ${bundle.code}`,
      coverAssetId: bundle.coverAssetId,
      coverFocus,
      examKindItemId: bundle.examKindItemId,
      listPriceVnd: 49_000,
      attemptsPerExam: 2,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
      examIds: bundle.examIds,
    },
  });
  expect(updateRes.status(), `PUT /bundles/${bundle.id}: ${await updateRes.text()}`).toBe(200);
  const updated = (await updateRes.json()) as { revision: number };

  const pubRes = await admin.api.post(`${ADMIN_URL}/api/v1/admin/bundles/${bundle.id}/publish`, {
    headers: admin.headers,
    data: { expectedRevision: updated.revision },
  });
  expect(pubRes.status(), `POST /bundles/${bundle.id}/publish: ${await pubRes.text()}`).toBe(200);
  const published = (await pubRes.json()) as { servingVersion?: number };

  const expectedNormalizedFocus =
    bundle.coverAssetId && coverFocus && !(Math.abs(coverFocus.x - 0.5) < 0.001 && Math.abs(coverFocus.y - 0.5) < 0.001)
      ? coverFocus
      : null;
  await pollStorefrontFocus(admin, bundle.code, published.servingVersion ?? (current.servingVersion ?? 1) + 1, expectedNormalizedFocus);
}

async function discontinueBundle(admin: AdminApi, bundleId: string): Promise<void> {
  const detailRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/bundles/${bundleId}`);
  if (!detailRes.ok()) {
    throw new Error(`GET /bundles/${bundleId}: HTTP ${detailRes.status()} ${await detailRes.text()}`);
  }
  const detail = (await detailRes.json()) as { status: string; revision: number };
  if (detail.status !== "PUBLISHED") return;
  const discRes = await admin.api.post(`${ADMIN_URL}/api/v1/admin/bundles/${bundleId}/discontinue`, {
    headers: admin.headers,
    data: { expectedRevision: detail.revision },
  });
  if (!discRes.ok()) {
    throw new Error(`POST /bundles/${bundleId}/discontinue: HTTP ${discRes.status()} ${await discRes.text()}`);
  }
}

async function discontinueExam(admin: AdminApi, examId: string): Promise<void> {
  const detailRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}`);
  if (!detailRes.ok()) {
    throw new Error(`GET /exams/${examId}: HTTP ${detailRes.status()} ${await detailRes.text()}`);
  }
  const latest = (await detailRes.json()) as { status: string; revision: number };
  if (latest.status !== "PUBLISHED") return;
  const discRes = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/discontinue`, {
    headers: { ...admin.headers, "idempotency-key": randomUUID() },
    data: { expectedRevision: latest.revision },
  });
  if (!discRes.ok()) {
    throw new Error(`POST /exams/${examId}/discontinue: HTTP ${discRes.status()} ${await discRes.text()}`);
  }
}

async function cleanupCreatedProducts(
  admin: AdminApi,
  bundleIds: readonly string[],
  examIds: readonly string[],
): Promise<string[]> {
  const errors: string[] = [];
  for (const bundleId of bundleIds) {
    try {
      await discontinueBundle(admin, bundleId);
    } catch (err) {
      errors.push(err instanceof Error ? err.message : String(err));
    }
  }
  for (const examId of examIds) {
    try {
      await discontinueExam(admin, examId);
    } catch (err) {
      errors.push(err instanceof Error ? err.message : String(err));
    }
  }
  return errors;
}

async function withProductCleanup(
  fn: (ctx: {
    admin: AdminApi;
    trackExam: (id: string) => void;
    trackBundle: (id: string) => void;
  }) => Promise<void>,
): Promise<void> {
  const admin = await adminApi();
  const createdExamIds: string[] = [];
  const createdBundleIds: string[] = [];
  let primaryError: unknown;

  let cleanupErrors: string[] = [];
  try {
    await fn({
      admin,
      trackExam: (id) => createdExamIds.push(id),
      trackBundle: (id) => createdBundleIds.push(id),
    });
  } catch (err) {
    primaryError = err;
  } finally {
    try {
      cleanupErrors = await cleanupCreatedProducts(admin, createdBundleIds, createdExamIds);
    } finally {
      await admin.api.dispose();
    }
  }
  if (primaryError && cleanupErrors.length > 0) {
    const detail = cleanupErrors.join("; ");
    if (primaryError instanceof Error) {
      primaryError.message = `${primaryError.message}\n[Cleanup failed]: ${detail}`;
      throw primaryError;
    }
    throw new Error(`${String(primaryError)}\n[Cleanup failed]: ${detail}`);
  }
  if (primaryError) throw primaryError;
  if (cleanupErrors.length > 0) {
    throw new Error(`Cleanup failed: ${cleanupErrors.join("; ")}`);
  }
}

async function buyProductViaCheckout(
  browser: Browser,
  sessionCookies: SessionCookies,
  productCode: string,
): Promise<void> {
  const ctx = await browser.newContext();
  try {
    await ctx.addCookies([
      ...sessionCookies,
      { name: "thi360_locale", value: "vi", url: WEB_URL },
    ]);
    const page = await ctx.newPage();
    await page.goto(`${WEB_URL}/checkout/${encodeURIComponent(productCode)}`);
    await page.getByRole("button", { name: "Thanh toán qua VNPAY" }).click();
    await page.waitForURL(/\/mock-vnpay/);
    await page.locator('a[data-mock-action="success"]').click();
    await page.waitForURL(/\/checkout\/result/);
    await expect(page.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
  } finally {
    await ctx.close();
  }
}

async function waitForImageLoaded(img: Locator): Promise<void> {
  await expect(img).toBeVisible();
  await img.scrollIntoViewIfNeeded();
  await expect
    .poll(
      () =>
        img.evaluate((el) => {
          if (!(el instanceof HTMLImageElement)) return false;
          return el.complete && el.naturalWidth > 0 && el.naturalHeight > 0;
        }),
      { timeout: 15_000, intervals: [150, 300, 500] },
    )
    .toBe(true);
}

/**
 * Chụp PNG thật từ trình duyệt đang chạy (đã áp `object-fit: cover`, `object-position` và hướng EXIF)
 * rồi lấy mẫu trung bình vùng 3×3 quanh các tọa độ tỷ lệ `(fx, fy)` trên canvas nội bộ.
 */
async function sampleRenderedPixels(
  page: Page,
  img: Locator,
  points: ReadonlyArray<{ x: number; y: number }>,
): Promise<RGB[]> {
  await waitForImageLoaded(img);
  const pngBuffer = await img.screenshot({ type: "png" });
  const dataUrl = `data:image/png;base64,${pngBuffer.toString("base64")}`;

  return page.evaluate(
    async ({ src, coords }) => {
      const bitmap = await new Promise<HTMLImageElement>((resolveImg, rejectImg) => {
        const image = new Image();
        image.onload = () => resolveImg(image);
        image.onerror = () => rejectImg(new Error("Failed to decode element screenshot PNG"));
        image.src = src;
      });
      const canvas = document.createElement("canvas");
      canvas.width = bitmap.naturalWidth;
      canvas.height = bitmap.naturalHeight;
      const ctx = canvas.getContext("2d");
      if (!ctx) throw new Error("2D canvas context unavailable");
      ctx.drawImage(bitmap, 0, 0);

      return coords.map(({ x, y }) => {
        const cx = Math.min(canvas.width - 2, Math.max(1, Math.round(x * (canvas.width - 1))));
        const cy = Math.min(canvas.height - 2, Math.max(1, Math.round(y * (canvas.height - 1))));
        const data = ctx.getImageData(cx - 1, cy - 1, 3, 3).data;
        let r = 0;
        let g = 0;
        let b = 0;
        for (let i = 0; i < data.length; i += 4) {
          r += data[i]!;
          g += data[i + 1]!;
          b += data[i + 2]!;
        }
        const count = data.length / 4;
        return {
          r: Math.round(r / count),
          g: Math.round(g / count),
          b: Math.round(b / count),
        };
      });
    },
    { src: dataUrl, coords: points },
  );
}

async function assertBandedFrame(
  page: Page,
  img: Locator,
  frameLabel: string,
  expectedPosition: string,
  expectedTop: BandColor,
  expectedBottom: BandColor,
): Promise<void> {
  await waitForImageLoaded(img);
  const inlinePos = await img.evaluate((el) => (el as HTMLElement).style.objectPosition);
  expect(inlinePos, `${frameLabel}: inline object-position`).toBe(expectedPosition);

  // Lấy mẫu ở tâm dải biên (0.08 / 0.91) thay vì sát mép 0.94: trên WebKit, ảnh 80×45 của nhóm bộ đề
  // tràn 2 px dưới nội dung <span> có border nên 0.94 kéo viền khung vào cửa sổ 3×3.
  const [topPixel, bottomPixel] = await sampleRenderedPixels(page, img, [
    { x: 0.3, y: 0.08 },
    { x: 0.3, y: 0.91 },
  ]);
  expect(
    classifyColor(topPixel!),
    `${frameLabel}: mép trên phải là ${expectedTop}, nhận rgb(${topPixel!.r},${topPixel!.g},${topPixel!.b})`,
  ).toBe(expectedTop);
  expect(
    classifyColor(bottomPixel!),
    `${frameLabel}: mép dưới phải là ${expectedBottom}, nhận rgb(${bottomPixel!.r},${bottomPixel!.g},${bottomPixel!.b})`,
  ).toBe(expectedBottom);
}

async function assertExifFourCorners(page: Page, img: Locator, label: string): Promise<void> {
  // Chọn (0.65, 0.35) cho góc trên phải để tránh StatusChip ở góc trên-phải thẻ "Bài thi của tôi".
  const [tl, tr, bl, br] = await sampleRenderedPixels(page, img, [
    { x: 0.3, y: 0.35 },
    { x: 0.65, y: 0.35 },
    { x: 0.3, y: 0.7 },
    { x: 0.65, y: 0.7 },
  ]);
  expect(classifyColor(tl!), `${label} trên-trái: rgb(${tl!.r},${tl!.g},${tl!.b})`).toBe("red");
  expect(classifyColor(tr!), `${label} trên-phải: rgb(${tr!.r},${tr!.g},${tr!.b})`).toBe("green");
  expect(classifyColor(bl!), `${label} dưới-trái: rgb(${bl!.r},${bl!.g},${bl!.b})`).toBe("blue");
  expect(classifyColor(br!), `${label} dưới-phải: rgb(${br!.r},${br!.g},${br!.b})`).toBe("yellow");
}

test.describe("Web học viên · hiển thị ảnh bìa (UNI-3351 A6)", () => {
  test.setTimeout(300_000);

  test("AC-2: ảnh 4:3 hiển thị đúng mép trên (y = 0), mép dưới (y = 1) và giữa (null) ở cả bốn khung web học viên", async ({
    browser,
  }, testInfo) => {
    const tag = makeShortTag(testInfo.project.name, "F");
    await withProductCleanup(async ({ admin, trackExam, trackBundle }) => {
      const hsaKindId = await findHsaExamKindId(admin);
      const tree = await createKnowledgeTree(admin, "TOAN", tag);
      await createReadySingleChoiceQuestion(admin, tree.leafId, tag);

      const bandedFile = {
        name: "cover-4x3-bands.png",
        mimeType: "image/png",
        buffer: buildBanded4x3Png(),
      };

      const mainExam = await createPublishedDedicatedExam(admin, tree.leafId, {
        code: `CF-A-${tag}`.slice(0, 30),
        name: `Đề vị trí ảnh ${tag}`,
        coverFile: bandedFile,
        coverFocus: { x: 0.5, y: 0 },
        onCreated: trackExam,
      });

      const siblingExam = await createPublishedDedicatedExam(admin, tree.leafId, {
        code: `CF-B-${tag}`.slice(0, 30),
        name: `Đề phụ vị trí ảnh ${tag}`,
        onCreated: trackExam,
      });

      const createdBundle = await createPublishedDedicatedBundle(admin, {
        code: `BO-CF-${tag}`.slice(0, 30),
        name: `Bộ đề vị trí ảnh ${tag}`,
        examKindItemId: hsaKindId,
        examIds: [mainExam.id, siblingExam.id],
        coverFile: bandedFile,
        coverFocus: { x: 0.5, y: 0 },
        onCreated: trackBundle,
      });

      const { cookies: studentCookies } = await createVerifiedAccount("cf.focus");
      await buyProductViaCheckout(browser, studentCookies, createdBundle.code);

      const studentCtx = await browser.newContext();
      try {
        await studentCtx.addCookies([
          ...studentCookies,
          { name: "thi360_locale", value: "vi", url: WEB_URL },
        ]);
        const page = await studentCtx.newPage();

        const phases: ReadonlyArray<{
          name: string;
          focus: FocusPoint | null;
          expectedPosition: string;
          expectedTop: BandColor;
          expectedBottom: BandColor;
          republish: boolean;
        }> = [
          {
            name: "y=0 (mép trên)",
            focus: { x: 0.5, y: 0 },
            expectedPosition: "50% 0%",
            expectedTop: "red",
            expectedBottom: "green",
            republish: false,
          },
          {
            name: "y=1 (mép dưới)",
            focus: { x: 0.5, y: 1 },
            expectedPosition: "50% 100%",
            expectedTop: "green",
            expectedBottom: "blue",
            republish: true,
          },
          {
            name: "null (mặc định giữa)",
            focus: null,
            expectedPosition: "50% 50%",
            expectedTop: "green",
            expectedBottom: "green",
            republish: true,
          },
        ];

        for (const phase of phases) {
          if (phase.republish) {
            await saveListingAndPublishExam(admin, mainExam, mainExam.coverAssetId, phase.focus);
            await updateAndRepublishBundleFocus(admin, createdBundle, phase.focus);
          }

          await page.goto(`${WEB_URL}/exams?q=${encodeURIComponent(mainExam.code)}`);
          const catalogCard = page.getByRole("article").filter({
            has: page.getByRole("heading", { name: mainExam.name }),
          });
          await expect(catalogCard).toBeVisible();
          await assertBandedFrame(
            page,
            catalogCard.locator("img").first(),
            `Thẻ cửa hàng [${phase.name}]`,
            phase.expectedPosition,
            phase.expectedTop,
            phase.expectedBottom,
          );

          await page.goto(`${WEB_URL}/exams/${encodeURIComponent(mainExam.code)}`);
          const detailHero = page.locator('section[aria-labelledby="p-title"]');
          await expect(detailHero).toBeVisible();
          await assertBandedFrame(
            page,
            detailHero.locator("img").first(),
            `Đầu trang chi tiết [${phase.name}]`,
            phase.expectedPosition,
            phase.expectedTop,
            phase.expectedBottom,
          );

          await page.goto(`${WEB_URL}/home`);
          const bundleGroup = page.locator('section[aria-labelledby^="bundle-group-"]').filter({
            has: page.getByRole("heading", { level: 3, name: createdBundle.name }),
          });
          await expect(bundleGroup).toBeVisible();

          const myExamCard = bundleGroup.locator("article").filter({
            has: page.getByRole("heading", { level: 4, name: mainExam.name }),
          });
          await expect(myExamCard).toBeVisible();
          await assertBandedFrame(
            page,
            myExamCard.locator(".workspace-cover img"),
            `Thẻ Bài thi của tôi [${phase.name}]`,
            phase.expectedPosition,
            phase.expectedTop,
            phase.expectedBottom,
          );

          const bundleThumbImg = bundleGroup.locator("> div").first().locator("img").first();
          await assertBandedFrame(
            page,
            bundleThumbImg,
            `Ảnh nhỏ nhóm bộ đề [${phase.name}]`,
            phase.expectedPosition,
            phase.expectedTop,
            phase.expectedBottom,
          );
        }
      } finally {
        await studentCtx.close();
      }
    });
  });

  test("AC-3 exif: bốn ảnh EXIF 1, 6, 8, 2 hiện dấu màu đúng bốn góc trên thẻ cửa hàng và Bài thi của tôi", async ({
    browser,
  }, testInfo) => {
    const tag = makeShortTag(testInfo.project.name, "E");
    const exifFixtures = [
      { key: "1", fileName: "exif-1-normal.jpg" },
      { key: "6", fileName: "exif-6-rot-90cw.jpg" },
      { key: "8", fileName: "exif-8-rot-90ccw.jpg" },
      { key: "2", fileName: "exif-2-flip-h.jpg" },
    ] as const;

    await withProductCleanup(async ({ admin, trackExam, trackBundle }) => {
      const hsaKindId = await findHsaExamKindId(admin);
      const tree = await createKnowledgeTree(admin, "TOAN", tag);
      await createReadySingleChoiceQuestion(admin, tree.leafId, tag);

      const examPrefix = `EXIF-${tag}`.slice(0, 22);
      const examsByOrientation: Array<{ key: string; fileName: string; exam: DedicatedExam }> = [];

      for (const fixture of exifFixtures) {
        const buffer = readFileSync(resolve(EXIF_FIXTURES_DIR, fixture.fileName));
        const exam = await createPublishedDedicatedExam(admin, tree.leafId, {
          code: `${examPrefix}-${fixture.key}`.slice(0, 30),
          name: `Đề EXIF ${fixture.key} ${tag}`,
          coverFile: { name: fixture.fileName, mimeType: "image/jpeg", buffer },
          onCreated: trackExam,
        });
        examsByOrientation.push({ ...fixture, exam });
      }

      const createdBundle = await createPublishedDedicatedBundle(admin, {
        code: `BO-EX-${tag}`.slice(0, 30),
        name: `Bộ đề EXIF ${tag}`,
        examKindItemId: hsaKindId,
        examIds: examsByOrientation.map((item) => item.exam.id),
        onCreated: trackBundle,
      });

      const { cookies: studentCookies } = await createVerifiedAccount("cf.exif");
      await buyProductViaCheckout(browser, studentCookies, createdBundle.code);

      const studentCtx = await browser.newContext();
      try {
        await studentCtx.addCookies([
          ...studentCookies,
          { name: "thi360_locale", value: "vi", url: WEB_URL },
        ]);
        const page = await studentCtx.newPage();

        await page.goto(`${WEB_URL}/exams?q=${encodeURIComponent(examPrefix)}`);
        for (const entry of examsByOrientation) {
          const card = page.getByRole("article").filter({
            has: page.getByRole("heading", { name: entry.exam.name }),
          });
          await expect(card).toBeVisible();
          await assertExifFourCorners(page, card.locator("img").first(), `Thẻ cửa hàng ${entry.fileName}`);
        }

        await page.goto(`${WEB_URL}/home`);
        const bundleGroup = page.locator('section[aria-labelledby^="bundle-group-"]').filter({
          has: page.getByRole("heading", { level: 3, name: createdBundle.name }),
        });
        await expect(bundleGroup).toBeVisible();
        for (const entry of examsByOrientation) {
          const myCard = bundleGroup.locator("article").filter({
            has: page.getByRole("heading", { level: 4, name: entry.exam.name }),
          });
          await expect(myCard).toBeVisible();
          await assertExifFourCorners(
            page,
            myCard.locator(".workspace-cover img"),
            `Thẻ Bài thi của tôi ${entry.fileName}`,
          );
        }
      } finally {
        await studentCtx.close();
      }
    });
  });
});
