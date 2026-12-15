import { randomUUID } from "node:crypto";
import { chromium, expect, test, type Browser, type BrowserContext, type Page, type Request } from "@playwright/test";
import {
  evaluateCoalesceBurst,
  evaluateLatencyGroup,
  percentile,
} from "../../perf/realtime/matcher.mjs";
import { loadAndValidateScenarios } from "../../perf/realtime/validate-scenarios.mjs";
import {
  findEntitlementId,
  runWithConcurrency,
  saveAnswerAndSubmit,
  startAttemptToInProgress,
} from "./lib/attempt-helpers";
import {
  ADMIN_URL,
  API_URL,
  CookieSession,
  STUDENT_URL,
  clearPerfMarks,
  composeControl,
  loadPerfSecrets,
  readPerfMarks,
  waitUntil,
  writePerfReport,
  type OpenSseResult,
} from "./lib/perf-client";

const secrets = loadPerfSecrets();

const CHROMIUM_ARGS = [
  "--disable-gpu",
  "--disable-dev-shm-usage",
  "--disable-extensions",
  "--disable-background-networking",
  "--no-first-run",
];

async function launchBrowserPool(totalContexts: number, maxPerBrowser = 40): Promise<Browser[]> {
  if (totalContexts <= 0) return [];
  const count = Math.max(1, Math.ceil(totalContexts / maxPerBrowser));
  return Promise.all(Array.from({ length: count }, () => chromium.launch({ args: CHROMIUM_ARGS })));
}

/**
 * Giới hạn đã biết: `openTrackedPage` kiểm HTTP 200 của kết nối SSE (`/api/v1/{me,admin}/events`)
 * ở tầng mạng thay vì đọc khung `ready` bên trong trình duyệt, kết hợp nhịp chờ ổn định phía sau
 * trước khi kích hoạt thao tác ghi. Việc proxy không gom đệm khung `ready` được kiểm riêng ở `hops.spec.ts`.
 */
async function openTrackedPage(
  browser: Browser,
  session: CookieSession,
  baseUrl: string,
  path: string,
  ssePath: "/api/v1/me/events" | "/api/v1/admin/events",
): Promise<{ ctx: BrowserContext; page: Page }> {
  const ctx = await browser.newContext();
  await ctx.route(/\.(woff2?|ttf|otf)(\?|$)/i, (route) => route.abort());
  await session.injectIntoContext(ctx, baseUrl);
  const page = await ctx.newPage();
  let sseReady = false;
  page.on("response", (res) => {
    if (res.status() === 200 && res.url().includes(ssePath)) {
      sseReady = true;
    }
  });
  await page.goto(`${baseUrl}${path}`, { waitUntil: "domcontentloaded", timeout: 45_000 });
  const gotStream = await waitUntil(() => sseReady, 40_000, 100);
  if (!gotStream) {
    await ctx.close();
    throw new Error(`Tab ${baseUrl}${path} không mở được luồng ${ssePath} (HTTP 200) trong 40s`);
  }
  return { ctx, page };
}

function parseDisplayedInt(raw: string | null): number | null {
  if (!raw) return null;
  const digits = raw.replace(/[^0-9]/g, "");
  return digits ? Number(digits) : null;
}

type CompletedHttpRequest = { startAt: number; endAt: number };

function pickLatestRequestBefore(
  completed: CompletedHttpRequest[],
  uiAt: number | null,
  commitAt: number,
): CompletedHttpRequest | null {
  if (uiAt === null) return null;
  const eligible = completed.filter((c) => c.endAt <= uiAt);
  if (!eligible.length) return null;
  const afterCommit = eligible.filter((c) => c.startAt >= commitAt - 50);
  return (afterCommit.length ? afterCommit : eligible).at(-1) ?? null;
}

function summarizeDistribution(values: number[]) {
  if (!values.length) {
    return { count: 0, min: null, p50: null, p95: null, p99: null, max: null };
  }
  return {
    count: values.length,
    min: Math.min(...values),
    p50: percentile(values, 50),
    p95: percentile(values, 95),
    p99: percentile(values, 99),
    max: Math.max(...values),
  };
}

test.describe("AC-2 (ĐT 23): độ trễ đầu-cuối theo mốc commit cuối trong thi360:perf:marks", () => {
  test("đo đủ 5 nhóm mẫu cố định (1000, 200, 500, 100, 100) và 2 đợt gộp (dashboard, nhật ký)", async ({
    browser,
  }) => {
    test.setTimeout(45 * 60_000);

    const scenarios = loadAndValidateScenarios();
    const lat = scenarios.latency;
    const requestedGroupsRaw = (process.env.PERF_LATENCY_GROUPS ?? "").trim();
    const requestedGroups = requestedGroupsRaw
      ? new Set(requestedGroupsRaw.split(",").map((s) => s.trim()).filter(Boolean))
      : null;
    const shouldRun = (kind: string) => requestedGroups === null || requestedGroups.has(kind);
    const clockOffsetMs = Number(process.env.PERF_CLOCK_OFFSET_MS ?? "0");
    const toServerMs = (localMs: number) => Math.round(localMs + clockOffsetMs);
    const nowServerMs = () => toServerMs(Date.now());

    const admin = new CookieSession(API_URL, { autoRefresh: true });
    await admin.login("platform", secrets.platformPassword);

    const groupResults: Record<string, unknown> = {};
    const extraMeta: Record<string, unknown> = {
      clockOffsetMs,
      dockerHostSsh: process.env.PERF_DOCKER_HOST_SSH ?? null,
      selectedGroups: requestedGroups ? [...requestedGroups] : ["learner.bell", "attempt", "desk.tickets", "ops.queues", "audit.feed"],
      stageBreakdown: {} as Record<string, unknown>,
    };
    const stageBreakdown = extraMeta.stageBreakdown as Record<string, unknown>;

    let bellEval: ReturnType<typeof evaluateLatencyGroup> | null = null;
    let attemptEval: ReturnType<typeof evaluateLatencyGroup> | null = null;
    let deskEval: ReturnType<typeof evaluateLatencyGroup> | null = null;
    let opsEval: ReturnType<typeof evaluateLatencyGroup> | null = null;
    let opsBurstEval: ReturnType<typeof evaluateCoalesceBurst> | null = null;
    let auditEval: ReturnType<typeof evaluateLatencyGroup> | null = null;
    let auditBurstEval: ReturnType<typeof evaluateCoalesceBurst> | null = null;

    // =========================================================================
    // 1. Nhóm learner.bell: 1.000 tài khoản cố định trong lần gửi admin 10.000 người (UNI-3290).
    // =========================================================================
    if (shouldRun("learner.bell")) {
    const bellGroup = lat.groups.find((g) => g.kind === "learner.bell");
    if (!bellGroup) throw new Error("Thiếu nhóm learner.bell trong scenarios.json");

    const estRes = await admin.request<{ count?: number }>("POST", "/admin/announcements/estimate", {
      body: { audience: { type: "ALL_STUDENTS", product: null, userIds: null } },
    });
    const estimatedRecipients = estRes.json?.count ?? 0;
    expect(estimatedRecipients, "Điều kiện đầu ĐT 23 chuông cần >= 10.000 học viên hoạt động").toBeGreaterThanOrEqual(
      bellGroup.announcementAudience ?? 10_000,
    );

    const bellBrowserTabs = Math.min(
      bellGroup.count,
      Math.max(1, Number(process.env.PERF_BELL_BROWSER_TABS ?? "100")),
    );

    const bellUsers = await runWithConcurrency(
      Array.from({ length: bellGroup.count }, (_, i) => i + 1),
      24,
      async (seq) => {
        const session = new CookieSession(STUDENT_URL, { autoRefresh: true });
        await session.login(`perf-${seq}`, secrets.userPassword);
        const me = await session.me();
        const unreadRes = await session.request<{ count?: number }>(
          "GET",
          "/me/notifications/unread-count?supports=ANNOUNCEMENT",
        );
        const initialUnread = unreadRes.json?.count ?? 0;
        if (initialUnread >= 98) {
          throw new Error(`perf-${seq} có huy hiệu ${initialUnread} đã gần chạm 99+`);
        }
        return { seq, accountId: me.id, session, initialUnread };
      },
    );

    const bellBrowsers = await launchBrowserPool(bellBrowserTabs, 20);
    const bellOpenedPages: Array<{
      seq: number;
      accountId: string;
      initialUnread: number;
      ctx: BrowserContext;
      page: Page;
      completedRequests: CompletedHttpRequest[];
    }> = [];
    const bellSseClients: Array<{
      seq: number;
      accountId: string;
      initialUnread: number;
      session: CookieSession;
      sse: OpenSseResult;
      donePromise: Promise<{ sseAt: number | null; fetchStartAt: number | null; fetchEndAt: number | null }>;
    }> = [];

    clearPerfMarks();
    let bellStartedAt = 0;
    let bellCompletedAt = 0;
    const bellObservations: Array<{ operationId: string; tab: string; matchKey: string; uiAt: number | null }> = [];
    let announcementDetail: Record<string, unknown> | null = null;
    const adminListLatencies: number[] = [];
    const adminDetailLatencies: number[] = [];
    let sendingObserved = 0;
    let bellBrowserStageRecords: Array<{
      accountId: string;
      completedRequests: CompletedHttpRequest[];
      uiAt: number | null;
    }> = [];
    let bellSseStageRecords: Array<{
      accountId: string;
      sseAt: number | null;
      fetchStartAt: number | null;
      fetchEndAt: number | null;
    }> = [];

    try {
      // Mở tab Chromium thật cho nhóm 1..bellBrowserTabs.
      const browserUsers = bellUsers.slice(0, bellBrowserTabs);
      const opened = await runWithConcurrency(browserUsers, 8, async (u, idx) => {
        const targetBrowser = bellBrowsers[idx % bellBrowsers.length]!;
        const { ctx, page } = await openTrackedPage(targetBrowser, u.session, STUDENT_URL, "/home", "/api/v1/me/events");
        const rec = {
          seq: u.seq,
          accountId: u.accountId,
          initialUnread: u.initialUnread,
          ctx,
          page,
          completedRequests: [] as CompletedHttpRequest[],
        };
        const inFlight = new Map<Request, number>();
        page.on("request", (req) => {
          if (bellStartedAt > 0 && req.url().includes("/api/v1/me/notifications/unread-count")) {
            inFlight.set(req, nowServerMs());
          }
        });
        page.on("response", (res) => {
          const req = res.request();
          const startAt = inFlight.get(req);
          if (startAt !== undefined) {
            inFlight.delete(req);
            if (res.status() === 200) {
              rec.completedRequests.push({ startAt, endAt: nowServerMs() });
            }
          }
        });
        page.on("requestfailed", (req) => {
          inFlight.delete(req);
        });
        return rec;
      });
      bellOpenedPages.push(...opened);

      // Mở kết nối SSE + HTTP đủ 2 chặng proxy (18360 -> web-student -> 8081 -> api) cho phần còn lại tới đủ 1.000.
      const sseUsers = bellUsers.slice(bellBrowserTabs);
      const sseReadyList = await runWithConcurrency(sseUsers, 40, async (u) => {
        const sse = await u.session.openSse("/me/events");
        if (sse.status !== 200) {
          sse.close();
          throw new Error(`perf-${u.seq} mở /me/events thất bại: HTTP ${sse.status}`);
        }
        const iter = sse.frames[Symbol.asyncIterator]();
        const first = await Promise.race([
          iter.next(),
          new Promise<never>((_, reject) => setTimeout(() => reject(new Error(`perf-${u.seq} quá hạn chờ ready`)), 15_000)),
        ]);
        if (first.done || first.value.event !== "ready") {
          sse.close();
          throw new Error(`perf-${u.seq} không nhận ready đầu tiên`);
        }

        const donePromise = (async (): Promise<{
          sseAt: number | null;
          fetchStartAt: number | null;
          fetchEndAt: number | null;
        }> => {
          const deadline = Date.now() + 240_000;
          try {
            while (Date.now() < deadline) {
              const next = await Promise.race([
                iter.next(),
                new Promise<{ done: true; value: undefined }>((resolve) =>
                  setTimeout(() => resolve({ done: true, value: undefined }), Math.max(500, deadline - Date.now())),
                ),
              ]);
              if (next.done || !next.value) return { sseAt: null, fetchStartAt: null, fetchEndAt: null };
              if (next.value.event === "learner.bell") {
                const sseAt = toServerMs(next.value.receivedAt);
                const fetchStartAt = nowServerMs();
                const countRes = await u.session.request<{ count?: number }>(
                  "GET",
                  "/me/notifications/unread-count?supports=ANNOUNCEMENT",
                );
                const fetchEndAt = nowServerMs();
                if (countRes.status === 200 && (countRes.json?.count ?? 0) >= u.initialUnread + 1) {
                  return { sseAt, fetchStartAt, fetchEndAt };
                }
              }
            }
            return { sseAt: null, fetchStartAt: null, fetchEndAt: null };
          } catch {
            return { sseAt: null, fetchStartAt: null, fetchEndAt: null };
          }
        })();

        return {
          seq: u.seq,
          accountId: u.accountId,
          initialUnread: u.initialUnread,
          session: u.session,
          sse,
          donePromise,
        };
      });
      bellSseClients.push(...sseReadyList);

      // Chờ ngắn để mọi tab Chromium hoàn tất nhận khung ready và ổn định tải CPU trước khi ghi.
      await new Promise((r) => setTimeout(r, 8_000));

      // Khởi động bộ chờ DOM trên các tab Chromium thật trước khi bấm gửi thông báo.
      const browserWaitPromises = bellOpenedPages.map(async (tab) => {
        const expectedMin = tab.initialUnread + 1;
        try {
          await tab.page.waitForFunction(
            (minCount: number) => {
              const el = document.querySelector('[data-testid="notification-unread-badge"]');
              if (!el) return false;
              const digits = (el.textContent ?? "").replace(/[^0-9]/g, "");
              return digits.length > 0 && Number(digits) >= minCount;
            },
            expectedMin,
            { timeout: 240_000 },
          );
          return { tab, uiAt: nowServerMs() };
        } catch {
          return { tab, uiAt: null };
        }
      });

      bellStartedAt = nowServerMs();
      const createAnn = await admin.request<{ id: string; status?: string; createdAt?: string }>(
        "POST",
        "/admin/announcements",
        {
          headers: { "idempotency-key": randomUUID() },
          body: {
            title: `Thông báo đo độ trễ 10.000 học viên ${randomUUID().slice(0, 6)}`,
            body: "Nội dung kiểm tra p95 chuông thời gian thực ĐT 23.",
            link: null,
            audience: { type: "ALL_STUDENTS", product: null, userIds: null },
            timing: { mode: "NOW", scheduledAt: null },
          },
        },
      );
      expect([200, 201]).toContain(createAnn.status);
      const annId = createAnn.json?.id ?? "";
      expect(annId).toBeTruthy();

      // Theo dõi trạng thái gửi và đo p95 API admin trong cửa sổ SENDING (UNI-3290 AC-43).
      let adminProbesDone = 0;
      const annFinished = await waitUntil(async () => {
        const t0 = Date.now();
        const detail = await admin.request<Record<string, unknown>>("GET", `/admin/announcements/${annId}`);
        const dMs = Date.now() - t0;
        if (detail.status === 200 && detail.json) {
          announcementDetail = detail.json;
          const status = String(detail.json.status ?? "");
          if (status === "SENDING") {
            sendingObserved += 1;
            if (adminProbesDone < 30) {
              adminDetailLatencies.push(dMs);
              const l0 = Date.now();
              const listRes = await admin.request("GET", "/admin/announcements?page=0&size=20");
              if (listRes.status === 200) adminListLatencies.push(Date.now() - l0);
              adminProbesDone += 1;
            }
          }
          if (status === "SENT" && Number(detail.json.notificationsCreated ?? 0) >= 10_000) {
            return true;
          }
          if (status === "FAILED") {
            throw new Error(`Lần gửi thông báo ${annId} FAILED: ${JSON.stringify(detail.json)}`);
          }
        }
        return false;
      }, 300_000, 250);
      expect(annFinished, "Lần gửi 10.000 người phải về SENT trong 5 phút (UNI-3290 AC-43)").toBe(true);
      bellCompletedAt = nowServerMs();

      const [browserDone, sseDone] = await Promise.all([
        Promise.all(browserWaitPromises),
        Promise.all(bellSseClients.map(async (c) => ({ client: c, stages: await c.donePromise }))),
      ]);

      bellBrowserStageRecords = browserDone.map((item) => ({
        accountId: item.tab.accountId,
        completedRequests: [...item.tab.completedRequests],
        uiAt: item.uiAt,
      }));
      bellSseStageRecords = sseDone.map((item) => ({
        accountId: item.client.accountId,
        sseAt: item.stages.sseAt,
        fetchStartAt: item.stages.fetchStartAt,
        fetchEndAt: item.stages.fetchEndAt,
      }));

      for (const item of browserDone) {
        bellObservations.push({
          operationId: "ann-10k",
          tab: `bell-browser-${item.tab.seq}`,
          matchKey: item.tab.accountId,
          uiAt: item.uiAt,
        });
      }
      for (const item of sseDone) {
        bellObservations.push({
          operationId: "ann-10k",
          tab: `bell-sse-${item.client.seq}`,
          matchKey: item.client.accountId,
          uiAt: item.stages.fetchEndAt,
        });
      }
    } finally {
      for (const c of bellSseClients) c.sse.close();
      await Promise.all(bellOpenedPages.map((p) => p.ctx.close().catch(() => {})));
      await Promise.all(bellBrowsers.map((b) => b.close().catch(() => {})));
    }

    const bellMarks = readPerfMarks();
    const bellMarkByAccount = new Map<string, { commitAt: number; index: number }>();
    bellMarks.forEach((m, idx) => {
      if (m.topic === "learner.bell" && m.commitAt >= bellStartedAt && m.commitAt <= bellCompletedAt) {
        const prev = bellMarkByAccount.get(m.matchKey);
        if (!prev || m.commitAt >= prev.commitAt) {
          bellMarkByAccount.set(m.matchKey, { commitAt: m.commitAt, index: idx });
        }
      }
    });

    bellEval = evaluateLatencyGroup({
      group: "learner.bell",
      operations: [
        {
          id: "ann-10k",
          topic: "learner.bell",
          action: "announcement.send",
          startedAt: bellStartedAt,
          completedAt: bellCompletedAt,
        },
      ],
      marks: bellMarks,
      observations: bellObservations,
      expectedCount: bellGroup.expectedSamples,
      p95LimitMs: bellGroup.p95LimitMs,
    });
    const browserSamples = bellEval.samples.filter((s) => s.tab.startsWith("bell-browser-"));
    const browserLatencies = browserSamples.map((s) => s.latencyMs);
    groupResults["learner.bell"] = {
      ...bellEval,
      samples: undefined,
      latencies: bellEval.samples.map((s) => s.latencyMs),
      browserTabCount: bellBrowserTabs,
      browserSubset: {
        count: browserSamples.length,
        p50: percentile(browserLatencies, 50),
        p95: percentile(browserLatencies, 95),
        max: browserLatencies.length ? Math.max(...browserLatencies) : null,
        latencies: browserLatencies,
      },
    };
    const sseCommitToSse: number[] = [];
    const sseHttpUnread: number[] = [];
    const bellCommitIndices: number[] = [];
    const bellDispatchOffsets: number[] = [];
    for (const r of bellSseStageRecords) {
      const mk = bellMarkByAccount.get(r.accountId);
      if (!mk) continue;
      bellCommitIndices.push(mk.index);
      bellDispatchOffsets.push(mk.commitAt - bellStartedAt);
      if (r.sseAt !== null) sseCommitToSse.push(r.sseAt - mk.commitAt);
      if (r.fetchStartAt !== null && r.fetchEndAt !== null) sseHttpUnread.push(r.fetchEndAt - r.fetchStartAt);
    }
    const browserCommitToFetchStart: number[] = [];
    const browserHttpUnread: number[] = [];
    const browserDomRender: number[] = [];
    for (const r of bellBrowserStageRecords) {
      const mk = bellMarkByAccount.get(r.accountId);
      if (!mk) continue;
      bellCommitIndices.push(mk.index);
      bellDispatchOffsets.push(mk.commitAt - bellStartedAt);
      const reqPair = pickLatestRequestBefore(r.completedRequests, r.uiAt, mk.commitAt);
      if (reqPair) {
        browserCommitToFetchStart.push(reqPair.startAt - mk.commitAt);
        browserHttpUnread.push(reqPair.endAt - reqPair.startAt);
        if (r.uiAt !== null) browserDomRender.push(r.uiAt - reqPair.endAt);
      }
    }
    stageBreakdown["learner.bell"] = {
      totalMarksInRedis: bellMarks.length,
      sampleMarkIndexRange: bellCommitIndices.length
        ? { min: Math.min(...bellCommitIndices), max: Math.max(...bellCommitIndices) }
        : null,
      dispatchCommitFromStartMs: summarizeDistribution(bellDispatchOffsets),
      sseClients: {
        commitToSseFrameMs: summarizeDistribution(sseCommitToSse),
        httpUnreadCountMs: summarizeDistribution(sseHttpUnread),
      },
      browserTabs: {
        commitToFetchStartMs: summarizeDistribution(browserCommitToFetchStart),
        httpUnreadCountMs: summarizeDistribution(browserHttpUnread),
        domRenderMs: summarizeDistribution(browserDomRender),
      },
    };
    extraMeta.announcement = {
      estimatedRecipients,
      dispatchElapsedMs: bellCompletedAt - bellStartedAt,
      sendingObserved,
      adminListP95Ms: percentile(adminListLatencies, 95),
      adminDetailP95Ms: percentile(adminDetailLatencies, 95),
      detail: announcementDetail,
    };
    console.log(
      `[latency] learner.bell: ok=${bellEval.ok} matched=${bellEval.matchedCount}/${bellEval.expectedCount} p50=${bellEval.p50} p95=${bellEval.p95} max=${bellEval.max} browserP95=${percentile(browserLatencies, 95)} dispatchMs=${bellCompletedAt - bellStartedAt}`,
    );
    }

    // =========================================================================
    // 2. Nhóm attempt: 200 học viên cố định; tạm dừng worker tới khi cả 200 trang hiện GRADING rồi chấm.
    // =========================================================================
    if (shouldRun("attempt")) {
    const attemptGroup = lat.groups.find((g) => g.kind === "attempt");
    if (!attemptGroup) throw new Error("Thiếu nhóm attempt trong scenarios.json");

    const attemptBrowserTabs = Math.min(
      attemptGroup.count,
      Math.max(1, Number(process.env.PERF_ATTEMPT_BROWSER_TABS ?? "200")),
    );

    // 200 học viên bắt đầu bài thi PERF-RT-MCQ khi worker đang chạy.
    const attemptPrepared = await runWithConcurrency(
      Array.from({ length: attemptGroup.count }, (_, i) => i + 1),
      16,
      async (seq) => {
        const session = new CookieSession(STUDENT_URL, { autoRefresh: true });
        await session.login(`perf-${seq}`, secrets.userPassword);
        const me = await session.me();
        const entitlementId = await findEntitlementId(session, "PERF-RT-MCQ");
        const started = await startAttemptToInProgress(session, entitlementId);
        return { seq, accountId: me.id, session, started };
      },
    );

    const attemptBrowsers = await launchBrowserPool(attemptBrowserTabs, 25);
    const attemptOpenedPages: Array<{
      seq: number;
      accountId: string;
      attemptId: string;
      ctx: BrowserContext;
      page: Page;
      completedRequests: CompletedHttpRequest[];
    }> = [];
    const attemptSseClients: Array<{
      seq: number;
      accountId: string;
      attemptId: string;
      session: CookieSession;
      sse: OpenSseResult;
      donePromise: Promise<number | null>;
    }> = [];
    const attemptSseProbes: Array<{
      accountId: string;
      attemptId: string;
      sse: OpenSseResult;
      sseAtPromise: Promise<number | null>;
    }> = [];

    let attemptStartedAt = 0;
    let attemptCompletedAt = 0;
    const attemptObservations: Array<{ operationId: string; tab: string; matchKey: string; uiAt: number | null }> = [];
    let workerPaused = false;
    let attemptBrowserStageRecords: Array<{
      accountId: string;
      completedRequests: CompletedHttpRequest[];
      uiAt: number | null;
    }> = [];
    const attemptProbeSseByAccount = new Map<string, number | null>();

    try {
      // Tạm dừng worker chấm trước khi nộp 200 bài.
      composeControl(["pause", "worker"]);
      workerPaused = true;

      await runWithConcurrency(attemptPrepared, 24, async (item) => {
        const answer = item.started.firstOptionId
          ? { type: "SINGLE_CHOICE", optionId: item.started.firstOptionId }
          : { type: "SINGLE_CHOICE", optionId: "" };
        await saveAnswerAndSubmit(item.session, item.started, answer);
      });

      // Mở trang kết quả trên Chromium thật cho nhóm 1..attemptBrowserTabs và kiểm hiện GRADING.
      const browserAttempts = attemptPrepared.slice(0, attemptBrowserTabs);
      const openedAttemptPages = await runWithConcurrency(browserAttempts, 14, async (item, idx) => {
        const targetBrowser = attemptBrowsers[idx % attemptBrowsers.length]!;
        const { ctx, page } = await openTrackedPage(
          targetBrowser,
          item.session,
          STUDENT_URL,
          `/attempts/${item.started.attemptId}/result`,
          "/api/v1/me/events",
        );
        await page.locator("#result-grading-title").waitFor({ state: "visible", timeout: 20_000 });
        const rec = {
          seq: item.seq,
          accountId: item.accountId,
          attemptId: item.started.attemptId,
          ctx,
          page,
          completedRequests: [] as CompletedHttpRequest[],
        };
        const resultPath = `/api/v1/me/attempts/${item.started.attemptId}/result`;
        const inFlight = new Map<Request, number>();
        page.on("request", (req) => {
          if (attemptStartedAt > 0 && req.url().includes(resultPath)) {
            inFlight.set(req, nowServerMs());
          }
        });
        page.on("response", (res) => {
          const req = res.request();
          const startAt = inFlight.get(req);
          if (startAt !== undefined) {
            inFlight.delete(req);
            if (res.status() === 200) {
              rec.completedRequests.push({ startAt, endAt: nowServerMs() });
            }
          }
        });
        page.on("requestfailed", (req) => {
          inFlight.delete(req);
        });
        return rec;
      });
      attemptOpenedPages.push(...openedAttemptPages);

      // Mở 20 đầu dò SSE phụ (2/10 suất AC-13) trên nhóm perf-1..20 để tách riêng chặng commit -> khung SSE.
      const probeCount = Math.min(20, browserAttempts.length);
      const openedProbes = await runWithConcurrency(browserAttempts.slice(0, probeCount), 10, async (item) => {
        const sse = await item.session.openSse("/me/events");
        if (sse.status !== 200) {
          sse.close();
          return null;
        }
        const iter = sse.frames[Symbol.asyncIterator]();
        const first = await Promise.race([
          iter.next(),
          new Promise<{ done: true; value: undefined }>((resolve) =>
            setTimeout(() => resolve({ done: true, value: undefined }), 15_000),
          ),
        ]);
        if (first.done || first.value?.event !== "ready") {
          sse.close();
          return null;
        }
        const sseAtPromise = (async (): Promise<number | null> => {
          const deadline = Date.now() + 120_000;
          try {
            while (Date.now() < deadline) {
              const next = await Promise.race([
                iter.next(),
                new Promise<{ done: true; value: undefined }>((resolve) =>
                  setTimeout(() => resolve({ done: true, value: undefined }), Math.max(500, deadline - Date.now())),
                ),
              ]);
              if (next.done || !next.value) return null;
              if (
                next.value.event === "attempt" &&
                (next.value.key === null || next.value.key === item.started.attemptId)
              ) {
                return toServerMs(next.value.receivedAt);
              }
            }
            return null;
          } catch {
            return null;
          }
        })();
        return { accountId: item.accountId, attemptId: item.started.attemptId, sse, sseAtPromise };
      });
      for (const p of openedProbes) {
        if (p) attemptSseProbes.push(p);
      }

      // Mở SSE + xác nhận GRADING cho phần còn lại (nếu attemptBrowserTabs < 200).
      const sseAttempts = attemptPrepared.slice(attemptBrowserTabs);
      const openedAttemptSse = await runWithConcurrency(sseAttempts, 24, async (item) => {
        const resCheck = await item.session.request<{ state?: string }>(
          "GET",
          `/me/attempts/${item.started.attemptId}/result`,
        );
        if (resCheck.status !== 200 || resCheck.json?.state !== "GRADING") {
          throw new Error(`perf-${item.seq} không ở trạng thái GRADING (${resCheck.json?.state})`);
        }
        const sse = await item.session.openSse("/me/events");
        if (sse.status !== 200) {
          sse.close();
          throw new Error(`perf-${item.seq} mở /me/events thất bại: HTTP ${sse.status}`);
        }
        const iter = sse.frames[Symbol.asyncIterator]();
        const first = await Promise.race([
          iter.next(),
          new Promise<never>((_, reject) => setTimeout(() => reject(new Error(`perf-${item.seq} quá hạn ready`)), 15_000)),
        ]);
        if (first.done || first.value.event !== "ready") {
          sse.close();
          throw new Error(`perf-${item.seq} thiếu khung ready`);
        }

        const donePromise = (async (): Promise<number | null> => {
          const deadline = Date.now() + 120_000;
          try {
            while (Date.now() < deadline) {
              const next = await Promise.race([
                iter.next(),
                new Promise<{ done: true; value: undefined }>((resolve) =>
                  setTimeout(() => resolve({ done: true, value: undefined }), Math.max(500, deadline - Date.now())),
                ),
              ]);
              if (next.done || !next.value) return null;
              if (
                next.value.event === "attempt" &&
                (next.value.key === null || next.value.key === item.started.attemptId)
              ) {
                const r = await item.session.request<{ state?: string }>(
                  "GET",
                  `/me/attempts/${item.started.attemptId}/result`,
                );
                if (r.status === 200 && r.json?.state === "SCORED") {
                  return nowServerMs();
                }
              }
            }
            return null;
          } catch {
            return null;
          }
        })();

        return {
          seq: item.seq,
          accountId: item.accountId,
          attemptId: item.started.attemptId,
          session: item.session,
          sse,
          donePromise,
        };
      });
      attemptSseClients.push(...openedAttemptSse);

      await new Promise((r) => setTimeout(r, 5_000));

      const browserResultPromises = attemptOpenedPages.map(async (tab) => {
        try {
          await tab.page.waitForFunction(
            () => {
              if (document.getElementById("result-grading-title")) return false;
              const txt = document.body.textContent ?? "";
              return txt.includes("Đã chấm") || txt.includes("Scored");
            },
            undefined,
            { timeout: 120_000 },
          );
          return { tab, uiAt: nowServerMs() };
        } catch {
          return { tab, uiAt: null };
        }
      });

      clearPerfMarks();
      attemptStartedAt = nowServerMs();
      composeControl(["unpause", "worker"]);
      workerPaused = false;

      const [browserDone, sseDone, probeDone] = await Promise.all([
        Promise.all(browserResultPromises),
        Promise.all(attemptSseClients.map(async (c) => ({ client: c, uiAt: await c.donePromise }))),
        Promise.all(attemptSseProbes.map(async (p) => ({ accountId: p.accountId, sseAt: await p.sseAtPromise }))),
      ]);
      for (const p of probeDone) attemptProbeSseByAccount.set(p.accountId, p.sseAt);

      // Xác nhận toàn bộ 200 lượt đã SCORED qua API (QC-5 b).
      const allScored = await waitUntil(async () => {
        const statuses = await runWithConcurrency(attemptPrepared, 24, async (item) => {
          const r = await item.session.request<{ state?: string }>("GET", `/me/attempts/${item.started.attemptId}/result`);
          return r.status === 200 && r.json?.state === "SCORED";
        });
        return statuses.every(Boolean);
      }, 60_000, 500);
      expect(allScored, "Toàn bộ 200 lượt MCQ phải chuyển sang SCORED").toBe(true);
      attemptCompletedAt = nowServerMs();

      attemptBrowserStageRecords = browserDone.map((item) => ({
        accountId: item.tab.accountId,
        completedRequests: [...item.tab.completedRequests],
        uiAt: item.uiAt,
      }));

      for (const item of browserDone) {
        attemptObservations.push({
          operationId: "attempt-grade-200",
          tab: `attempt-browser-${item.tab.seq}`,
          matchKey: item.tab.accountId,
          uiAt: item.uiAt,
        });
      }
      for (const item of sseDone) {
        attemptObservations.push({
          operationId: "attempt-grade-200",
          tab: `attempt-sse-${item.client.seq}`,
          matchKey: item.client.accountId,
          uiAt: item.uiAt,
        });
      }
    } finally {
      if (workerPaused) {
        composeControl(["unpause", "worker"]);
      }
      for (const p of attemptSseProbes) p.sse.close();
      for (const c of attemptSseClients) c.sse.close();
      await Promise.all(attemptOpenedPages.map((p) => p.ctx.close().catch(() => {})));
      await Promise.all(attemptBrowsers.map((b) => b.close().catch(() => {})));
    }

    const attemptMarks = readPerfMarks();
    const attemptMarkByAccount = new Map<string, number>();
    for (const m of attemptMarks) {
      if (m.topic === "attempt" && m.commitAt >= attemptStartedAt && m.commitAt <= attemptCompletedAt) {
        const prev = attemptMarkByAccount.get(m.matchKey);
        if (prev === undefined || m.commitAt > prev) attemptMarkByAccount.set(m.matchKey, m.commitAt);
      }
    }

    attemptEval = evaluateLatencyGroup({
      group: "attempt",
      operations: [
        {
          id: "attempt-grade-200",
          topic: "attempt",
          action: "attempt.grade.resume",
          startedAt: attemptStartedAt,
          completedAt: attemptCompletedAt,
        },
      ],
      marks: attemptMarks,
      observations: attemptObservations,
      expectedCount: attemptGroup.expectedSamples,
      p95LimitMs: attemptGroup.p95LimitMs,
    });
    const attemptBrowserSamples = attemptEval.samples.filter((s) => s.tab.startsWith("attempt-browser-"));
    const attemptBrowserLat = attemptBrowserSamples.map((s) => s.latencyMs);
    groupResults["attempt"] = {
      ...attemptEval,
      samples: undefined,
      latencies: attemptEval.samples.map((s) => s.latencyMs),
      browserTabCount: attemptBrowserTabs,
      browserSubset: {
        count: attemptBrowserSamples.length,
        p50: percentile(attemptBrowserLat, 50),
        p95: percentile(attemptBrowserLat, 95),
        max: attemptBrowserLat.length ? Math.max(...attemptBrowserLat) : null,
        latencies: attemptBrowserLat,
      },
    };
    const attWorkerCommit: number[] = [];
    const attCommitToFetchStart: number[] = [];
    const attHttpResult: number[] = [];
    const attDomRender: number[] = [];
    const attCommitToSseProbe: number[] = [];
    const attSseToFetchStartProbe: number[] = [];
    for (const r of attemptBrowserStageRecords) {
      const commitAt = attemptMarkByAccount.get(r.accountId);
      if (commitAt === undefined) continue;
      attWorkerCommit.push(commitAt - attemptStartedAt);
      const reqPair = pickLatestRequestBefore(r.completedRequests, r.uiAt, commitAt);
      if (reqPair) {
        attCommitToFetchStart.push(reqPair.startAt - commitAt);
        attHttpResult.push(reqPair.endAt - reqPair.startAt);
        if (r.uiAt !== null) attDomRender.push(r.uiAt - reqPair.endAt);
      }
      const sseAt = attemptProbeSseByAccount.get(r.accountId);
      if (sseAt !== null && sseAt !== undefined) {
        attCommitToSseProbe.push(sseAt - commitAt);
        if (reqPair) attSseToFetchStartProbe.push(reqPair.startAt - sseAt);
      }
    }
    stageBreakdown["attempt"] = {
      workerCommitFromUnpauseMs: summarizeDistribution(attWorkerCommit),
      probeCommitToSseFrameMs: summarizeDistribution(attCommitToSseProbe),
      probeSseToFetchStartMs: summarizeDistribution(attSseToFetchStartProbe),
      browserCommitToFetchStartMs: summarizeDistribution(attCommitToFetchStart),
      browserHttpResultMs: summarizeDistribution(attHttpResult),
      browserDomRenderMs: summarizeDistribution(attDomRender),
    };
    console.log(
      `[latency] attempt: ok=${attemptEval.ok} matched=${attemptEval.matchedCount}/${attemptEval.expectedCount} p50=${attemptEval.p50} p95=${attemptEval.p95} max=${attemptEval.max}`,
    );
    }

    const needStaff = shouldRun("desk.tickets") || shouldRun("ops.queues") || shouldRun("audit.feed");
    // Đăng nhập 20 tài khoản nhân viên riêng (tránh đụng trần 10 suất SSE/tài khoản của AC-13).
    const staffSessions = needStaff
      ? await runWithConcurrency(
          Array.from({ length: 20 }, (_, i) => i + 1),
          10,
          async (seq) => {
            const s = new CookieSession(ADMIN_URL, { autoRefresh: true });
            await s.login(`perf-staff-${seq}`, secrets.userPassword);
            return s;
          },
        )
      : [];

    // =========================================================================
    // 3. Nhóm desk.tickets: 10 tab hàng phiếu trang đầu 20 dòng × 50 phiếu cách 6s = 500 mẫu.
    // =========================================================================
    if (shouldRun("desk.tickets")) {
    clearPerfMarks();
    const deskGroup = lat.groups.find((g) => g.kind === "desk.tickets");
    if (!deskGroup) throw new Error("Thiếu nhóm desk.tickets trong scenarios.json");
    const deskOps = lat.operations.filter((o) => o.topic === "desk.tickets");
    const deskContexts = await Promise.all(
      Array.from({ length: deskGroup.count }, (_, idx) =>
        openTrackedPage(browser, staffSessions[idx]!, ADMIN_URL, "/support", "/api/v1/admin/events"),
      ),
    );

    const ticketSender = new CookieSession(STUDENT_URL, { autoRefresh: true });
    await ticketSender.login("perf-1", secrets.userPassword);

    const recordedDeskOps: Array<{
      id: string;
      topic: string;
      action: string;
      matchKey: string;
      startedAt: number;
      completedAt: number;
    }> = [];
    const deskObservations: Array<{ operationId: string; tab: string; uiAt: number | null }> = [];

    try {
      await new Promise((r) => setTimeout(r, 1_500));
      const startEpoch = Date.now();
      for (const specOp of deskOps) {
        const waitMs = startEpoch + specOp.at * 1000 - Date.now();
        if (waitMs > 0) await new Promise((r) => setTimeout(r, waitMs));

        const opId = `desk-ticket-${specOp.seq}`;
        const marker = `PERF-DT23-T${String(specOp.seq).padStart(2, "0")}-${randomUUID().slice(0, 6)}`;
        const startedAt = nowServerMs();
        const created = await ticketSender.request<{ ticketId: string }>("POST", "/me/support/tickets", {
          body: {
            requestKey: `rt-lat-${specOp.seq}-${randomUUID().slice(0, 8)}`,
            category: "OTHER",
            description: marker,
          },
        });
        expect([200, 201]).toContain(created.status);
        const ticketId = created.json?.ticketId ?? "";
        expect(ticketId).toBeTruthy();

        const visibleInApi = await waitUntil(async () => {
          const check = await staffSessions[0]!.request<{
            items?: Array<{ ticketId?: string; ticket?: { ticketId?: string } }>;
          }>("GET", "/admin/support/tickets?size=20");
          return (
            check.status === 200 &&
            Boolean(check.json?.items?.some((it) => (it.ticket?.ticketId ?? it.ticketId) === ticketId))
          );
        }, 10_000, 100);
        expect(visibleInApi).toBe(true);
        const completedAt = nowServerMs();

        recordedDeskOps.push({
          id: opId,
          topic: "desk.tickets",
          action: "support.ticket.create",
          matchKey: "",
          startedAt,
          completedAt,
        });

        await Promise.all(
          deskContexts.map(async ({ page }, idx) => {
            try {
              await page.getByText(marker).first().waitFor({ state: "visible", timeout: deskGroup.p95LimitMs + 4_000 });
              deskObservations.push({ operationId: opId, tab: `desk-${idx + 1}`, uiAt: nowServerMs() });
            } catch {
              deskObservations.push({ operationId: opId, tab: `desk-${idx + 1}`, uiAt: null });
            }
          }),
        );
      }
    } finally {
      await Promise.all(deskContexts.map(({ ctx }) => ctx.close()));
    }

    deskEval = evaluateLatencyGroup({
      group: "desk.tickets",
      operations: recordedDeskOps,
      marks: readPerfMarks(),
      observations: deskObservations,
      expectedCount: deskGroup.expectedSamples,
      p95LimitMs: deskGroup.p95LimitMs,
    });
    groupResults["desk.tickets"] = {
      ...deskEval,
      samples: undefined,
      latencies: deskEval.samples.map((s) => s.latencyMs),
    };
    console.log(
      `[latency] desk.tickets: ok=${deskEval.ok} matched=${deskEval.matchedCount}/${deskEval.expectedCount} p50=${deskEval.p50} p95=${deskEval.p95} max=${deskEval.max}`,
    );
    }

    // =========================================================================
    // 4. Nhóm ops.queues: 5 tab dashboard × 20 lần ghi cách > 15s + 1 đợt gộp 5/5 tab <= 18s.
    // =========================================================================
    if (shouldRun("ops.queues")) {
    const opsGroup = lat.groups.find((g) => g.kind === "ops.queues");
    const opsBurstCfg = lat.coalesceBursts.find((b) => b.topic === "ops.queues");
    if (!opsGroup || !opsBurstCfg) throw new Error("Thiếu nhóm hoặc đợt gộp ops.queues trong scenarios.json");
    const opsOps = lat.operations.filter((o) => o.topic === "ops.queues");
    const neededEssayItems = opsOps.length + opsBurstCfg.writes + 2;

    // Dựng sẵn các câu tự luận ở trạng thái WAITING để mỗi lần claim giảm bộ đếm hiển thị đúng 1 đơn vị.
    await runWithConcurrency(
      Array.from({ length: neededEssayItems }, (_, i) => i + 1),
      8,
      async (seq) => {
        const st = new CookieSession(STUDENT_URL, { autoRefresh: true });
        await st.login(`perf-${seq}`, secrets.userPassword);
        const entId = await findEntitlementId(st, "PERF-RT-ESSAY");
        const started = await startAttemptToInProgress(st, entId);
        await saveAnswerAndSubmit(st, started, {
          type: "ESSAY",
          html: `<p>Bài làm tự luận đo ops.queues #${seq}</p>`,
          wordCount: 7,
        });
      },
    );

    let waitingItems: Array<{ itemId: string }> = [];
    const hasWaitingItems = await waitUntil(async () => {
      const list = await admin.request<{ items?: Array<{ itemId: string }> }>(
        "GET",
        `/admin/grading/items?state=WAITING&size=${neededEssayItems + 10}`,
      );
      if (list.status === 200 && (list.json?.items?.length ?? 0) >= neededEssayItems) {
        waitingItems = list.json!.items!;
        return true;
      }
      return false;
    }, 60_000, 500);
    expect(hasWaitingItems, `Phải có >= ${neededEssayItems} câu tự luận WAITING cho nhóm ops.queues`).toBe(true);

    const countsBefore = await admin.request<{ waiting?: number }>("GET", "/admin/grading/items/counts");
    let currentWaiting = countsBefore.json?.waiting ?? 0;
    expect(currentWaiting).toBeGreaterThanOrEqual(neededEssayItems);

    clearPerfMarks();
    const opsContexts = await Promise.all(
      Array.from({ length: opsGroup.count }, (_, idx) =>
        openTrackedPage(browser, staffSessions[10 + idx]!, ADMIN_URL, "/", "/api/v1/admin/events"),
      ),
    );

    const recordedOpsOps: Array<{
      id: string;
      topic: string;
      action: string;
      matchKey: string;
      startedAt: number;
      completedAt: number;
    }> = [];
    const opsObservations: Array<{ operationId: string; tab: string; uiAt: number | null }> = [];

    const waitDashboardCount = async (page: Page, expected: number, timeoutMs: number): Promise<number | null> => {
      try {
        await page.waitForFunction(
          (target: number) => {
            const el = document.querySelector('a[href="/grading?state=WAITING"] b');
            if (!el) return false;
            const digits = (el.textContent ?? "").replace(/[^0-9]/g, "");
            return digits.length > 0 && Number(digits) === target;
          },
          expected,
          { timeout: timeoutMs },
        );
        return nowServerMs();
      } catch {
        return null;
      }
    };

    try {
      // Đợi cả 5 tab dashboard hiện đúng số waiting ban đầu trước khi ghi.
      await Promise.all(
        opsContexts.map(async ({ page }) => {
          const got = await waitDashboardCount(page, currentWaiting, 20_000);
          expect(got, `Dashboard phải hiển thị số chờ chấm ban đầu = ${currentWaiting}`).not.toBeNull();
        }),
      );
      await new Promise((r) => setTimeout(r, 1_500));

      let itemCursor = 0;
      const startEpoch = Date.now();
      for (const specOp of opsOps) {
        const waitMs = startEpoch + specOp.at * 1000 - Date.now();
        if (waitMs > 0) await new Promise((r) => setTimeout(r, waitMs));

        const opId = `ops-queue-${specOp.seq}`;
        const itemId = waitingItems[itemCursor++]!.itemId;
        const expectedNext = currentWaiting - 1;
        const startedAt = nowServerMs();
        const claimed = await admin.request("POST", `/admin/grading/items/${itemId}/claim`);
        expect(claimed.status).toBe(200);

        const countChanged = await waitUntil(async () => {
          const c = await admin.request<{ waiting?: number }>("GET", "/admin/grading/items/counts");
          return c.status === 200 && c.json?.waiting === expectedNext;
        }, 10_000, 100);
        expect(countChanged).toBe(true);
        const completedAt = nowServerMs();
        currentWaiting = expectedNext;

        recordedOpsOps.push({
          id: opId,
          topic: "ops.queues",
          action: "grading.queue.write",
          matchKey: "",
          startedAt,
          completedAt,
        });

        await Promise.all(
          opsContexts.map(async ({ page }, idx) => {
            const uiAt = await waitDashboardCount(page, expectedNext, opsGroup.p95LimitMs + 4_000);
            opsObservations.push({ operationId: opId, tab: `ops-${idx + 1}`, uiAt });
          }),
        );
      }

      // Chờ thoát cửa sổ gộp 15s trước khi chạy đợt gộp ops.queues.
      await new Promise((r) => setTimeout(r, 16_000));
      const burstStartedAt = nowServerMs();
      const burstTargetWaiting = currentWaiting - opsBurstCfg.writes;
      for (let i = 0; i < opsBurstCfg.writes; i += 1) {
        const itemId = waitingItems[itemCursor++]!.itemId;
        const claimed = await admin.request("POST", `/admin/grading/items/${itemId}/claim`);
        expect(claimed.status).toBe(200);
        if (i + 1 < opsBurstCfg.writes) await new Promise((r) => setTimeout(r, 1_500));
      }
      const burstApiOk = await waitUntil(async () => {
        const c = await admin.request<{ waiting?: number }>("GET", "/admin/grading/items/counts");
        return c.status === 200 && c.json?.waiting === burstTargetWaiting;
      }, 10_000, 100);
      expect(burstApiOk).toBe(true);
      const burstCompletedAt = nowServerMs();

      const burstObs = await Promise.all(
        opsContexts.map(async ({ page }, idx) => {
          const uiAt = await waitDashboardCount(page, burstTargetWaiting, opsBurstCfg.maxLatencyMs + 6_000);
          return {
            operationId: "ops-burst",
            tab: `ops-${idx + 1}`,
            uiAt,
            reachedFinalValue: uiAt !== null && parseDisplayedInt(await page.locator('a[href="/grading?state=WAITING"] b').textContent()) === burstTargetWaiting,
          };
        }),
      );
      opsBurstEval = evaluateCoalesceBurst({
        burstOp: {
          id: "ops-burst",
          topic: "ops.queues",
          action: "ops.burst",
          matchKey: "",
          startedAt: burstStartedAt,
          completedAt: burstCompletedAt,
        },
        marks: readPerfMarks(),
        observations: burstObs,
        expectedTabs: opsBurstCfg.tabs,
        maxLatencyMs: opsBurstCfg.maxLatencyMs,
      });
    } finally {
      await Promise.all(opsContexts.map(({ ctx }) => ctx.close()));
    }

    opsEval = evaluateLatencyGroup({
      group: "ops.queues",
      operations: recordedOpsOps,
      marks: readPerfMarks(),
      observations: opsObservations,
      expectedCount: opsGroup.expectedSamples,
      p95LimitMs: opsGroup.p95LimitMs,
    });
    groupResults["ops.queues"] = {
      ...opsEval,
      samples: undefined,
      latencies: opsEval.samples.map((s) => s.latencyMs),
    };
    groupResults["ops.queues:burst"] = opsBurstEval;
    console.log(
      `[latency] ops.queues: ok=${opsEval.ok} matched=${opsEval.matchedCount}/${opsEval.expectedCount} p50=${opsEval.p50} p95=${opsEval.p95} burstOk=${opsBurstEval?.ok} burstMax=${opsBurstEval?.maxObservedMs}`,
    );
    }

    // =========================================================================
    // 5. Nhóm audit.feed: 5 tab nhật ký × 20 lần ghi cách > 15s + 1 đợt gộp 5/5 tab <= 18s.
    // =========================================================================
    if (shouldRun("audit.feed")) {
    clearPerfMarks();
    const auditGroup = lat.groups.find((g) => g.kind === "audit.feed");
    const auditBurstCfg = lat.coalesceBursts.find((b) => b.topic === "audit.feed");
    if (!auditGroup || !auditBurstCfg) throw new Error("Thiếu nhóm hoặc đợt gộp audit.feed trong scenarios.json");
    const auditOps = lat.operations.filter((o) => o.topic === "audit.feed");
    const auditContexts = await Promise.all(
      Array.from({ length: auditGroup.count }, (_, idx) =>
        openTrackedPage(browser, staffSessions[15 + idx]!, ADMIN_URL, "/audit", "/api/v1/admin/events"),
      ),
    );

    const recordedAuditOps: Array<{
      id: string;
      topic: string;
      action: string;
      matchKey: string;
      startedAt: number;
      completedAt: number;
    }> = [];
    const auditObservations: Array<{ operationId: string; tab: string; uiAt: number | null }> = [];

    const triggerAuditedClass = async (code: string) => {
      const created = await admin.request<{ id: string }>("POST", "/admin/classes", {
        body: { code, name: `Nhật ký đo ${code}`, status: "ACTIVE" },
      });
      expect([200, 201]).toContain(created.status);
      return created.json?.id ?? "";
    };

    try {
      await new Promise((r) => setTimeout(r, 1_500));
      const startEpoch = Date.now();
      for (const specOp of auditOps) {
        const waitMs = startEpoch + specOp.at * 1000 - Date.now();
        if (waitMs > 0) await new Promise((r) => setTimeout(r, waitMs));

        const opId = `audit-${specOp.seq}`;
        const code = `AUDIT-${String(specOp.seq).padStart(2, "0")}-${randomUUID().slice(0, 6).toUpperCase()}`;
        const startedAt = nowServerMs();
        const targetId = await triggerAuditedClass(code);

        const auditVisible = await waitUntil(async () => {
          const check = await admin.request<{ items?: Array<{ targetId?: string }> }>(
            "GET",
            `/admin/audit-events?targetId=${encodeURIComponent(targetId)}&size=5`,
          );
          return check.status === 200 && Boolean(check.json?.items?.some((it) => it.targetId === targetId));
        }, 12_000, 150);
        expect(auditVisible).toBe(true);
        const completedAt = nowServerMs();

        recordedAuditOps.push({
          id: opId,
          topic: "audit.feed",
          action: "audit.event.write",
          matchKey: "",
          startedAt,
          completedAt,
        });

        await Promise.all(
          auditContexts.map(async ({ page }, idx) => {
            try {
              await page.getByText(code).first().waitFor({ state: "visible", timeout: auditGroup.p95LimitMs + 4_000 });
              auditObservations.push({ operationId: opId, tab: `audit-${idx + 1}`, uiAt: nowServerMs() });
            } catch {
              auditObservations.push({ operationId: opId, tab: `audit-${idx + 1}`, uiAt: null });
            }
          }),
        );
      }

      // Chờ thoát cửa sổ gộp 15s trước khi chạy đợt gộp audit.feed.
      await new Promise((r) => setTimeout(r, 16_000));
      const burstStartedAt = nowServerMs();
      let finalBurstCode = "";
      let finalBurstTargetId = "";
      for (let i = 1; i <= auditBurstCfg.writes; i += 1) {
        finalBurstCode = `AUDIT-BURST-${i}-${randomUUID().slice(0, 6).toUpperCase()}`;
        finalBurstTargetId = await triggerAuditedClass(finalBurstCode);
        if (i < auditBurstCfg.writes) await new Promise((r) => setTimeout(r, 1_500));
      }
      const burstVisible = await waitUntil(async () => {
        const check = await admin.request<{ items?: Array<{ targetId?: string }> }>(
          "GET",
          `/admin/audit-events?targetId=${encodeURIComponent(finalBurstTargetId)}&size=5`,
        );
        return check.status === 200 && Boolean(check.json?.items?.some((it) => it.targetId === finalBurstTargetId));
      }, 12_000, 150);
      expect(burstVisible).toBe(true);
      const burstCompletedAt = nowServerMs();

      const burstObs = await Promise.all(
        auditContexts.map(async ({ page }, idx) => {
          try {
            await page
              .getByText(finalBurstCode)
              .first()
              .waitFor({ state: "visible", timeout: auditBurstCfg.maxLatencyMs + 6_000 });
            return { operationId: "audit-burst", tab: `audit-${idx + 1}`, uiAt: nowServerMs(), reachedFinalValue: true };
          } catch {
            return { operationId: "audit-burst", tab: `audit-${idx + 1}`, uiAt: null, reachedFinalValue: false };
          }
        }),
      );
      auditBurstEval = evaluateCoalesceBurst({
        burstOp: {
          id: "audit-burst",
          topic: "audit.feed",
          action: "audit.burst",
          matchKey: "",
          startedAt: burstStartedAt,
          completedAt: burstCompletedAt,
        },
        marks: readPerfMarks(),
        observations: burstObs,
        expectedTabs: auditBurstCfg.tabs,
        maxLatencyMs: auditBurstCfg.maxLatencyMs,
      });
    } finally {
      await Promise.all(auditContexts.map(({ ctx }) => ctx.close()));
    }

    auditEval = evaluateLatencyGroup({
      group: "audit.feed",
      operations: recordedAuditOps,
      marks: readPerfMarks(),
      observations: auditObservations,
      expectedCount: auditGroup.expectedSamples,
      p95LimitMs: auditGroup.p95LimitMs,
    });
    groupResults["audit.feed"] = {
      ...auditEval,
      samples: undefined,
      latencies: auditEval.samples.map((s) => s.latencyMs),
    };
    groupResults["audit.feed:burst"] = auditBurstEval;
    console.log(
      `[latency] audit.feed: ok=${auditEval.ok} matched=${auditEval.matchedCount}/${auditEval.expectedCount} p50=${auditEval.p50} p95=${auditEval.p95} burstOk=${auditBurstEval?.ok} burstMax=${auditBurstEval?.maxObservedMs}`,
    );
    }

    writePerfReport({
      sha: process.env.PERF_PRODUCT_SHA ?? "unknown",
      case: "latency",
      groups: groupResults,
      meta: extraMeta,
    });

    if (bellEval) expect(bellEval.ok, `learner.bell trượt: ${JSON.stringify(bellEval.failures.slice(0, 5))}`).toBe(true);
    if (attemptEval) expect(attemptEval.ok, `attempt trượt: ${JSON.stringify(attemptEval.failures.slice(0, 5))}`).toBe(true);
    if (deskEval) expect(deskEval.ok, `desk.tickets trượt: ${JSON.stringify(deskEval.failures.slice(0, 5))}`).toBe(true);
    if (opsEval) expect(opsEval.ok, `ops.queues trượt: ${JSON.stringify(opsEval.failures.slice(0, 5))}`).toBe(true);
    if (opsBurstEval) expect(opsBurstEval.ok, `ops.queues đợt gộp trượt: ${JSON.stringify(opsBurstEval.failures)}`).toBe(true);
    if (auditEval) expect(auditEval.ok, `audit.feed trượt: ${JSON.stringify(auditEval.failures.slice(0, 5))}`).toBe(true);
    if (auditBurstEval) expect(auditBurstEval.ok, `audit.feed đợt gộp trượt: ${JSON.stringify(auditBurstEval.failures)}`).toBe(true);
  });
});
