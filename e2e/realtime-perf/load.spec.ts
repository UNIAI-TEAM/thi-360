import { randomUUID } from "node:crypto";
import { chromium, expect, test, type Browser, type BrowserContext, type Page } from "@playwright/test";
import { loadAndValidateScenarios } from "../../perf/realtime/validate-scenarios.mjs";
import {
  createPendingOrder,
  findEntitlementId,
  runWithConcurrency,
  saveAnswerAndSubmit,
  startAttemptToInProgress,
} from "./lib/attempt-helpers";
import {
  ADMIN_URL,
  API_URL,
  CookieSession,
  ReadCounter,
  STUDENT_URL,
  loadPerfSecrets,
  waitUntil,
  writePerfReport,
} from "./lib/perf-client";

const secrets = loadPerfSecrets();

const CHROMIUM_ARGS = [
  "--disable-gpu",
  "--disable-dev-shm-usage",
  "--disable-extensions",
  "--disable-background-networking",
  "--no-first-run",
];

interface FiniteJobMark {
  group: string;
  actor: string;
  resourceId: string;
  enteredAt: string;
  exitedAt: string | null;
}

interface OpenedTab {
  group: string;
  actor: string;
  baseUrl: string;
  initialPath: string;
  ctx: BrowserContext;
  page: Page;
}

async function launchBrowserPool(totalContexts: number, maxPerBrowser = 30): Promise<Browser[]> {
  if (totalContexts <= 0) return [];
  const count = Math.max(1, Math.ceil(totalContexts / maxPerBrowser));
  return Promise.all(Array.from({ length: count }, () => chromium.launch({ args: CHROMIUM_ARGS })));
}

async function claimAndFinalizeEssay(admin: CookieSession, itemId: string): Promise<boolean> {
  const claimed = await admin.request<{ version?: number }>("POST", `/admin/grading/items/${itemId}/claim`);
  if (claimed.status !== 200) return false;
  const version = claimed.json?.version ?? 0;
  const detail = await admin.request<{ pointsMax?: number; item?: { pointsMax?: number } }>(
    "GET",
    `/admin/grading/items/${itemId}`,
  );
  const rawMax = Number(detail.json?.pointsMax ?? detail.json?.item?.pointsMax ?? 1);
  const points = Number.isFinite(rawMax) && rawMax > 0 ? Math.min(1, rawMax) : 1;
  const finalized = await admin.request("POST", `/admin/grading/items/${itemId}/finalize`, {
    body: {
      expectedVersion: version,
      points,
      comment: "Chấm tự luận đo tải realtime",
    },
  });
  return finalized.status === 200;
}

async function replyTicket(admin: CookieSession, ticketId: string, text: string): Promise<boolean> {
  const detail = await admin.request<{ version?: number }>("GET", `/admin/support/tickets/${ticketId}`);
  if (detail.status !== 200 || detail.json?.version === undefined) return false;
  const res = await admin.request("POST", `/admin/support/tickets/${ticketId}/replies`, {
    body: {
      expectedVersion: detail.json.version,
      fileIds: [],
      messageKey: randomUUID(),
      text,
    },
  });
  return res.status === 200 || res.status === 201;
}

test.describe("AC-3 (ĐT 24): đo tổng lượt đọc hai ca it-doi và don-ghi", () => {
  test("đếm mọi lượt đọc từ trước khi mở tab và ghi mốc ra/vào + số kết nối riêng", async () => {
    const loadCase = (process.env.PERF_LOAD_CASE ?? "it-doi") as "it-doi" | "don-ghi";
    const scenarios = loadAndValidateScenarios();
    const cfg = scenarios.load[loadCase];
    expect(cfg, `Không tìm thấy cấu hình load.${loadCase}`).toBeTruthy();

    const durationSec = process.env.PERF_DURATION_OVERRIDE_SEC
      ? Number(process.env.PERF_DURATION_OVERRIDE_SEC)
      : cfg.durationMin * 60;
    const validForAc3 = !process.env.PERF_DURATION_OVERRIDE_SEC && cfg.durationMin === 30;
    test.setTimeout((durationSec + 900) * 1000);

    const admin = new CookieSession(API_URL, { autoRefresh: true });
    await admin.login("platform", secrets.platformPassword);

    // 1. Đăng nhập trước 250 học viên và 20 nhân viên (chưa mở tab, chưa gắn bộ đếm).
    const studentSessions = await runWithConcurrency(
      Array.from({ length: 250 }, (_, i) => i + 1),
      20,
      async (seq) => {
        const session = new CookieSession(STUDENT_URL, { autoRefresh: true });
        await session.login(`perf-${seq}`, secrets.userPassword);
        return { seq, username: `perf-${seq}`, session };
      },
    );
    const staffSessions = await runWithConcurrency(
      Array.from({ length: 20 }, (_, i) => i + 1),
      10,
      async (seq) => {
        const session = new CookieSession(ADMIN_URL, { autoRefresh: true });
        await session.login(`perf-staff-${seq}`, secrets.userPassword);
        return { seq, username: `perf-staff-${seq}`, session };
      },
    );

    // 2. Dựng dữ liệu đầu cho các màn thật của từng nhóm (trước khi gắn bộ đếm và mở tab).
    // - 29 bài tự luận cho perf-1..29 để mỗi phút 1 lần ghi tạo tín hiệu attempt + ops.queues + learner.bell.
    const minuteEssayAttempts = await runWithConcurrency(studentSessions.slice(0, 29), 10, async (st) => {
      const entId = await findEntitlementId(st.session, "PERF-RT-ESSAY");
      const started = await startAttemptToInProgress(st.session, entId);
      await saveAnswerAndSubmit(st.session, started, {
        type: "ESSAY",
        html: `<p>Bài tự luận nhịp nền phút ${st.seq}</p>`,
        wordCount: 6,
      });
      return { seq: st.seq, attemptId: started.attemptId };
    });

    // - 50 bài tự luận chờ chấm cho nhóm student-grading (perf-111..160).
    const gradingStudents = studentSessions.slice(110, 160);
    const gradingAttempts = await runWithConcurrency(gradingStudents, 10, async (st) => {
      const entId = await findEntitlementId(st.session, "PERF-RT-ESSAY");
      const started = await startAttemptToInProgress(st.session, entId);
      await saveAnswerAndSubmit(st.session, started, {
        type: "ESSAY",
        html: `<p>Bài tự luận nhóm student-grading ${st.username}</p>`,
        wordCount: 6,
      });
      return { st, attemptId: started.attemptId };
    });

    // Chờ worker đưa toàn bộ 79 câu tự luận vào hàng WAITING và ánh xạ attemptId -> itemId.
    const itemByAttempt = new Map<string, string>();
    const allEssayReady = await waitUntil(async () => {
      const res = await admin.request<{ items?: Array<{ itemId: string; attemptId: string }> }>(
        "GET",
        "/admin/grading/items?state=WAITING&size=100",
      );
      if (res.status !== 200 || !res.json?.items) return false;
      for (const it of res.json.items) {
        itemByAttempt.set(it.attemptId, it.itemId);
      }
      return (
        minuteEssayAttempts.every((a) => itemByAttempt.has(a.attemptId)) &&
        gradingAttempts.every((a) => itemByAttempt.has(a.attemptId))
      );
    }, 90_000, 500);
    expect(allEssayReady, "Phải dựng đủ 79 câu tự luận WAITING trước khi mở tab").toBe(true);

    // - 30 quyền dùng cho student-prepare (perf-161..190).
    const prepareStudents = studentSessions.slice(160, 190);
    const prepareEntitlements = await runWithConcurrency(prepareStudents, 15, async (st) => ({
      st,
      entitlementId: await findEntitlementId(st.session, "PERF-RT-MCQ"),
    }));

    // - 20 đơn chờ thanh toán cho student-checkout (perf-191..210).
    const checkoutStudents = studentSessions.slice(190, 210);
    const checkoutOrders = await runWithConcurrency(checkoutStudents, 10, async (st) => ({
      st,
      orderCode: await createPendingOrder(st.session, "PERF-RT-MCQ"),
    }));

    // - 20 phiếu hỗ trợ cho student-support-thread (perf-211..230).
    const supportStudents = studentSessions.slice(210, 230);
    const supportTickets = await runWithConcurrency(supportStudents, 10, async (st) => {
      const created = await st.session.request<{ ticketId?: string }>("POST", "/me/support/tickets", {
        body: {
          requestKey: `load-sup-${st.seq}-${randomUUID().slice(0, 8)}`,
          category: "OTHER",
          description: `Phiếu hỗ trợ đo tải ${st.username}`,
        },
      });
      expect([200, 201]).toContain(created.status);
      const ticketId = created.json?.ticketId ?? "";
      expect(ticketId).toBeTruthy();
      return { st, ticketId };
    });

    // - 20 lượt MCQ đã chấm cho student-ai-review (perf-231..250).
    const reviewStudents = studentSessions.slice(230, 250);
    const reviewAttempts = await runWithConcurrency(reviewStudents, 10, async (st) => {
      const entId = await findEntitlementId(st.session, "PERF-RT-MCQ");
      const started = await startAttemptToInProgress(st.session, entId);
      const answer = started.firstOptionId
        ? { type: "SINGLE_CHOICE", optionId: started.firstOptionId }
        : { type: "SINGLE_CHOICE", optionId: "" };
      await saveAnswerAndSubmit(st.session, started, answer);
      const scored = await waitUntil(async () => {
        const r = await st.session.request<{ state?: string }>("GET", `/me/attempts/${started.attemptId}/result`);
        return r.status === 200 && r.json?.state === "SCORED";
      }, 60_000, 300);
      expect(scored, `Lượt review ${started.attemptId} phải SCORED`).toBe(true);
      return { st, attemptId: started.attemptId };
    });

    // 3. Khởi tạo bộ đếm TRƯỚC khi mở bất kỳ tab nào (AC-3).
    const counter = new ReadCounter();
    const finiteJobs: FiniteJobMark[] = [];
    const checkoutLastReadAt = new Map<string, number>();
    const tabsByGroup = new Map<string, OpenedTab[]>();

    const totalTabs = (cfg.groups as Array<{ count: number }>).reduce((acc, g) => acc + g.count, 0);
    const browsers = await launchBrowserPool(totalTabs, 30);
    let browserCursor = 0;

    const openTab = async (
      group: string,
      actor: string,
      session: CookieSession,
      baseUrl: string,
      path: string,
      opts: { clickBell?: boolean; trackOrderCode?: string } = {},
    ): Promise<OpenedTab> => {
      const targetBrowser = browsers[browserCursor++ % browsers.length]!;
      const ctx = await targetBrowser.newContext();
      await ctx.route(/\.(woff2?|ttf|otf)(\?|$)/i, (route) => route.abort());
      counter.attachContext(group, ctx);
      if (opts.trackOrderCode) {
        const orderCode = opts.trackOrderCode;
        ctx.on("request", (req) => {
          if (req.method() === "GET" && req.url().includes(`/api/v1/me/orders/${orderCode}`)) {
            checkoutLastReadAt.set(orderCode, Date.now());
          }
        });
      }
      await session.injectIntoContext(ctx, baseUrl);
      const page = await ctx.newPage();
      await page.goto(`${baseUrl}${path}`, { waitUntil: "domcontentloaded", timeout: 45_000 });
      if (opts.clickBell) {
        const bellBtn = page.locator('button[aria-label*="Thông báo"], button[aria-label*="Notification"]').first();
        await bellBtn.waitFor({ state: "visible", timeout: 20_000 }).catch(() => {});
        await bellBtn.click().catch(() => {});
      }
      const tab: OpenedTab = { group, actor, baseUrl, initialPath: path, ctx, page };
      const list = tabsByGroup.get(group) ?? [];
      list.push(tab);
      tabsByGroup.set(group, list);
      return tab;
    };

    const allOpenedTabs: OpenedTab[] = [];
    const writeCounts = {
      minuteTicks: 0,
      supportTicketsCreated: 0,
      supportRepliesSent: 0,
      essaysFinalized: 0,
      auditClassesCreated: 0,
      transitionsExecuted: 0,
    };

    try {
      // Mở đồng bộ đủ 10 nhóm (270 tab).
      const openTasks: Array<() => Promise<OpenedTab>> = [];

      for (const st of studentSessions.slice(0, 100)) {
        openTasks.push(() => openTab("student-home-bell-closed", st.username, st.session, STUDENT_URL, "/home"));
      }
      for (const st of studentSessions.slice(100, 110)) {
        openTasks.push(() =>
          openTab("student-home-bell-open", st.username, st.session, STUDENT_URL, "/home", { clickBell: true }),
        );
      }
      for (const item of gradingAttempts) {
        openTasks.push(async () => {
          const enteredAt = new Date().toISOString();
          const tab = await openTab(
            "student-grading",
            item.st.username,
            item.st.session,
            STUDENT_URL,
            `/attempts/${item.attemptId}/result`,
          );
          finiteJobs.push({
            group: "student-grading",
            actor: item.st.username,
            resourceId: item.attemptId,
            enteredAt,
            exitedAt: null,
          });
          return tab;
        });
      }
      for (const item of prepareEntitlements) {
        openTasks.push(() =>
          openTab(
            "student-prepare",
            item.st.username,
            item.st.session,
            STUDENT_URL,
            `/prepare/${item.entitlementId}`,
          ),
        );
      }
      for (const item of checkoutOrders) {
        openTasks.push(async () => {
          const enteredAt = new Date().toISOString();
          const tab = await openTab(
            "student-checkout",
            item.st.username,
            item.st.session,
            STUDENT_URL,
            `/checkout/result?orderCode=${encodeURIComponent(item.orderCode)}`,
            { trackOrderCode: item.orderCode },
          );
          finiteJobs.push({
            group: "student-checkout",
            actor: item.st.username,
            resourceId: item.orderCode,
            enteredAt,
            exitedAt: null,
          });
          return tab;
        });
      }
      for (const item of supportTickets) {
        openTasks.push(() =>
          openTab(
            "student-support-thread",
            item.st.username,
            item.st.session,
            STUDENT_URL,
            `/account/support/${item.ticketId}`,
          ),
        );
      }
      for (const item of reviewAttempts) {
        openTasks.push(() =>
          openTab(
            "student-ai-review",
            item.st.username,
            item.st.session,
            STUDENT_URL,
            `/attempts/${item.attemptId}/review`,
          ),
        );
      }
      for (const st of staffSessions.slice(0, 10)) {
        openTasks.push(() => openTab("staff-desk-tickets", st.username, st.session, ADMIN_URL, "/support"));
      }
      for (const st of staffSessions.slice(10, 15)) {
        openTasks.push(() => openTab("staff-ops-queues", st.username, st.session, ADMIN_URL, "/"));
      }
      for (const st of staffSessions.slice(15, 20)) {
        openTasks.push(() => openTab("staff-audit-feed", st.username, st.session, ADMIN_URL, "/audit"));
      }

      const opened = await runWithConcurrency(openTasks, 12, (fn) => fn());
      allOpenedTabs.push(...opened);

      const startedAt = Date.now();
      const endAt = startedAt + durationSec * 1000;
      const sampleTicketId = supportTickets[0]!.ticketId;

      type TransitionCfg = {
        atSec: number;
        group: string;
        count: number;
        from: string;
        to: string;
        backAtSec: number;
      };
      const transitions = (cfg.transitions as TransitionCfg[]).map((tr, idx) => ({
        ...tr,
        idx,
        forwardDone: false,
        backDone: false,
      }));

      let minuteTick = 0;
      let ticketBurstDone = false;
      let essayBurstDone = false;

      const executeTransition = async (tr: (typeof transitions)[number], direction: "forward" | "back") => {
        const tabs = (tabsByGroup.get(tr.group) ?? []).slice(0, tr.count);
        await runWithConcurrency(tabs, 5, async (tab) => {
          if (tr.group === "student-home-bell-open") {
            if (direction === "forward") {
              await tab.page.keyboard.press("Escape").catch(() => {});
            } else {
              const bellBtn = tab.page
                .locator('button[aria-label*="Thông báo"], button[aria-label*="Notification"]')
                .first();
              await bellBtn.click().catch(() => {});
            }
            return;
          }
          const rawTarget = direction === "forward" ? tr.to : tr.from;
          const resolved = rawTarget.replace(":id", sampleTicketId);
          await tab.page.goto(`${tab.baseUrl}${resolved}`, { waitUntil: "domcontentloaded", timeout: 30_000 }).catch(() => {});
        });
        writeCounts.transitionsExecuted += 1;
      };

      while (Date.now() < endAt) {
        const elapsedSec = Math.floor((Date.now() - startedAt) / 1000);

        // Chuyển màn cố định theo scenarios.json (giống hệt nhau giữa 2 SHA).
        for (const tr of transitions) {
          if (!tr.forwardDone && elapsedSec >= tr.atSec) {
            tr.forwardDone = true;
            await executeTransition(tr, "forward");
          }
          if (!tr.backDone && elapsedSec >= tr.backAtSec) {
            tr.backDone = true;
            await executeTransition(tr, "back");
          }
        }

        // Nhịp nền: mỗi phút 1 lần ghi mỗi nhóm với khóa khác nhau.
        if (elapsedSec >= (minuteTick + 1) * 60) {
          minuteTick += 1;
          writeCounts.minuteTicks = minuteTick;

          const ticketAuthor = studentSessions[(minuteTick - 1) % 100]!;
          const tRes = await ticketAuthor.session.request("POST", "/me/support/tickets", {
            body: {
              requestKey: `load-${loadCase}-m${minuteTick}-${randomUUID().slice(0, 8)}`,
              category: "OTHER",
              description: `Ghi nền phút ${minuteTick} (${loadCase})`,
            },
          });
          if (tRes.status === 200 || tRes.status === 201) writeCounts.supportTicketsCreated += 1;

          const supTarget = supportTickets[(minuteTick - 1) % supportTickets.length]!;
          if (await replyTicket(admin, supTarget.ticketId, `Phản hồi phút ${minuteTick} (${loadCase})`)) {
            writeCounts.supportRepliesSent += 1;
          }

          const minuteAttempt = minuteEssayAttempts[minuteTick - 1];
          if (minuteAttempt) {
            const itemId = itemByAttempt.get(minuteAttempt.attemptId);
            if (itemId && (await claimAndFinalizeEssay(admin, itemId))) {
              writeCounts.essaysFinalized += 1;
            }
          }

          const clsRes = await admin.request("POST", "/admin/classes", {
            body: {
              code: `LD-${loadCase === "don-ghi" ? "DG" : "ID"}-M${minuteTick}-${randomUUID().slice(0, 4).toUpperCase()}`,
              name: `Lớp ghi nền phút ${minuteTick}`,
              status: "ACTIVE",
            },
          });
          if (clsRes.status === 200 || clsRes.status === 201) writeCounts.auditClassesCreated += 1;
        }

        // Ca dồn ghi: +100 phiếu mới trong 60 giây tại t=600s và +50 câu chấm xong trong 60 giây tại t=900s.
        if (loadCase === "don-ghi" && !ticketBurstDone && elapsedSec >= Math.min(600, Math.floor(durationSec / 3))) {
          ticketBurstDone = true;
          const total = cfg.burstTicketsIn60s as number;
          const windowMs = (cfg.burstWindowSec as number) * 1000;
          const burstStart = Date.now();
          for (let i = 0; i < total && Date.now() < endAt; i += 1) {
            const targetAt = burstStart + Math.floor((i * windowMs) / total);
            const wait = targetAt - Date.now();
            if (wait > 0) await new Promise((r) => setTimeout(r, wait));
            const author = studentSessions[i % 100]!;
            const res = await author.session.request("POST", "/me/support/tickets", {
              body: {
                requestKey: `load-burst-t-${i + 1}-${randomUUID().slice(0, 8)}`,
                category: "OTHER",
                description: `Đợt dồn phiếu ${i + 1}/${total}`,
              },
            });
            if (res.status === 200 || res.status === 201) writeCounts.supportTicketsCreated += 1;
          }
        }

        if (loadCase === "don-ghi" && !essayBurstDone && elapsedSec >= Math.min(900, Math.floor(durationSec / 2))) {
          essayBurstDone = true;
          const total = Math.min(cfg.burstEssaysIn60s as number, gradingAttempts.length);
          const windowMs = (cfg.burstWindowSec as number) * 1000;
          const burstStart = Date.now();
          for (let i = 0; i < total && Date.now() < endAt; i += 1) {
            const targetAt = burstStart + Math.floor((i * windowMs) / total);
            const wait = targetAt - Date.now();
            if (wait > 0) await new Promise((r) => setTimeout(r, wait));
            const target = gradingAttempts[i]!;
            const itemId = itemByAttempt.get(target.attemptId);
            if (itemId && (await claimAndFinalizeEssay(admin, itemId))) {
              writeCounts.essaysFinalized += 1;
              const mark = finiteJobs.find(
                (j) => j.group === "student-grading" && j.resourceId === target.attemptId,
              );
              if (mark) mark.exitedAt = new Date().toISOString();
            }
          }
        }

        await new Promise((r) => setTimeout(r, Math.min(2_000, Math.max(200, endAt - Date.now()))));
      }

      // Cập nhật mốc ra thật của các công việc thanh toán hữu hạn (dừng sau ~60 giây).
      for (const job of finiteJobs) {
        if (job.group === "student-checkout") {
          const lastAt = checkoutLastReadAt.get(job.resourceId);
          if (lastAt) job.exitedAt = new Date(lastAt).toISOString();
        }
      }
    } finally {
      await Promise.all(allOpenedTabs.map((t) => t.ctx.close().catch(() => {})));
      await Promise.all(browsers.map((b) => b.close().catch(() => {})));
    }

    const summary = counter.snapshot();
    writePerfReport({
      sha: process.env.PERF_PRODUCT_SHA ?? "unknown",
      case: `load-${loadCase}`,
      validForAc3,
      durationSec,
      openedTabs: allOpenedTabs.length,
      totalReads: summary.totalReads,
      sseConnections: summary.sseConnections,
      byGroup: summary.byGroup,
      writeCounts,
      finiteJobs,
    });

    expect(allOpenedTabs.length).toBe(totalTabs);
    expect(summary.totalReads).toBeGreaterThan(0);
  });
});
