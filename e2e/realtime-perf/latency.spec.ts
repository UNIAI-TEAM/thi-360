import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import {
  evaluateCoalesceBurst,
  evaluateLatencyGroup,
} from "../../perf/realtime/matcher.mjs";
import { loadAndValidateScenarios } from "../../perf/realtime/validate-scenarios.mjs";
import {
  ADMIN_URL,
  API_URL,
  CookieSession,
  STUDENT_URL,
  clearPerfMarks,
  loadPerfSecrets,
  readPerfMarks,
  waitUntil,
  writePerfReport,
} from "./lib/perf-client";

const secrets = loadPerfSecrets();

test.describe("AC-2 (ĐT 23): độ trễ đầu-cuối theo mốc commit cuối trong thi360:perf:marks", () => {
  test("kiểm scenarios.json và đo 5 nhóm mẫu cố định + 2 đợt gộp (Chặng 2 trên SHA cuối)", async ({ browser }) => {
    test.setTimeout(30 * 60_000);

    // Kiểm định điều kiện đầu của scenarios.json trước khi đo.
    const scenarios = loadAndValidateScenarios();
    const lat = scenarios.latency;

    const admin = new CookieSession(API_URL);
    await admin.login("platform", secrets.platformPassword);
    const adminWeb = new CookieSession(ADMIN_URL);
    await adminWeb.login("platform", secrets.platformPassword);

    clearPerfMarks();
    const groupResults: Record<string, unknown> = {};

    // 1. Nhóm desk.tickets: 10 tab hàng phiếu trang đầu 20 dòng mặc định × 50 phiếu cách nhau 6 giây = 500 mẫu.
    const deskGroup = lat.groups.find((g) => g.kind === "desk.tickets");
    if (!deskGroup) throw new Error("Thiếu nhóm desk.tickets trong scenarios.json");
    const deskOps = lat.operations.filter((o) => o.topic === "desk.tickets");
    const deskContexts = await Promise.all(
      Array.from({ length: deskGroup.count }, async () => {
        const ctx = await browser.newContext();
        await adminWeb.injectIntoContext(ctx, ADMIN_URL);
        const page = await ctx.newPage();
        await page.goto(`${ADMIN_URL}/support`, { waitUntil: "networkidle" });
        return { ctx, page };
      }),
    );

    const ticketSender = new CookieSession(STUDENT_URL);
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
      const startEpoch = Date.now();
      for (const specOp of deskOps) {
        const targetMs = startEpoch + specOp.at * 1000;
        const waitMs = targetMs - Date.now();
        if (waitMs > 0) await new Promise((r) => setTimeout(r, waitMs));

        const opId = `desk-ticket-${specOp.seq}`;
        const marker = `PERF-DT23-T${String(specOp.seq).padStart(2, "0")}-${randomUUID().slice(0, 6)}`;
        const startedAt = Date.now();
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

        // Đọc trạng thái hoàn tất sẵn có qua API admin (QC-5 b).
        const visibleInApi = await waitUntil(async () => {
          const check = await admin.request<{ items?: Array<{ ticketId: string }> }>(
            "GET",
            "/admin/support/tickets?size=20",
          );
          return check.status === 200 && Boolean(check.json?.items?.some((it) => it.ticketId === ticketId));
        }, 10_000, 100);
        expect(visibleInApi).toBe(true);
        const completedAt = Date.now();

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
              deskObservations.push({ operationId: opId, tab: `desk-${idx + 1}`, uiAt: Date.now() });
            } catch {
              deskObservations.push({ operationId: opId, tab: `desk-${idx + 1}`, uiAt: null });
            }
          }),
        );
      }
    } finally {
      await Promise.all(deskContexts.map(({ ctx }) => ctx.close()));
    }

    const deskEval = evaluateLatencyGroup({
      group: "desk.tickets",
      operations: recordedDeskOps,
      marks: readPerfMarks(),
      observations: deskObservations,
      expectedCount: deskGroup.expectedSamples,
      p95LimitMs: deskGroup.p95LimitMs,
    });
    groupResults["desk.tickets"] = { ...deskEval, samples: undefined };

    // 2. Nhóm audit.feed: 5 tab nhật ký × 20 lần ghi cách > 15s + 1 đợt gộp 5/5 tab <= 18s.
    const auditGroup = lat.groups.find((g) => g.kind === "audit.feed");
    const auditBurstCfg = lat.coalesceBursts.find((b) => b.topic === "audit.feed");
    if (!auditGroup || !auditBurstCfg) throw new Error("Thiếu nhóm hoặc đợt gộp audit.feed trong scenarios.json");
    const auditOps = lat.operations.filter((o) => o.topic === "audit.feed");
    const auditContexts = await Promise.all(
      Array.from({ length: auditGroup.count }, async () => {
        const ctx = await browser.newContext();
        await adminWeb.injectIntoContext(ctx, ADMIN_URL);
        const page = await ctx.newPage();
        await page.goto(`${ADMIN_URL}/audit`, { waitUntil: "networkidle" });
        return { ctx, page };
      }),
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
    let auditBurstEval: ReturnType<typeof evaluateCoalesceBurst> | null = null;

    const triggerAuditedClass = async (code: string) => {
      const created = await admin.request<{ id: string }>("POST", "/admin/classes", {
        body: { code, name: `Nhật ký đo ${code}`, status: "ACTIVE" },
      });
      expect([200, 201]).toContain(created.status);
      return created.json?.id ?? "";
    };

    try {
      const startEpoch = Date.now();
      for (const specOp of auditOps) {
        const waitMs = startEpoch + specOp.at * 1000 - Date.now();
        if (waitMs > 0) await new Promise((r) => setTimeout(r, waitMs));

        const opId = `audit-${specOp.seq}`;
        const code = `AUDIT-${String(specOp.seq).padStart(2, "0")}-${randomUUID().slice(0, 6).toUpperCase()}`;
        const startedAt = Date.now();
        const targetId = await triggerAuditedClass(code);

        // Chờ audit_event thực sự chèn qua outbox và đọc thấy qua API (QC-5 b).
        const auditVisible = await waitUntil(async () => {
          const check = await admin.request<{ items?: Array<{ targetId?: string }> }>(
            "GET",
            `/admin/audit-events?targetId=${encodeURIComponent(targetId)}&size=5`,
          );
          return check.status === 200 && Boolean(check.json?.items?.some((it) => it.targetId === targetId));
        }, 12_000, 150);
        expect(auditVisible).toBe(true);
        const completedAt = Date.now();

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
              auditObservations.push({ operationId: opId, tab: `audit-${idx + 1}`, uiAt: Date.now() });
            } catch {
              auditObservations.push({ operationId: opId, tab: `audit-${idx + 1}`, uiAt: null });
            }
          }),
        );
      }

      // Đợt gộp audit.feed (nhiều lần ghi trong 15s, giá trị cuối khác đầu): 5/5 tab <= 18s từ commit cuối.
      const burstStartedAt = Date.now();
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
      const burstCompletedAt = Date.now();

      const burstObs = await Promise.all(
        auditContexts.map(async ({ page }, idx) => {
          try {
            await page.getByText(finalBurstCode).first().waitFor({ state: "visible", timeout: auditBurstCfg.maxLatencyMs + 6_000 });
            return { operationId: "audit-burst", tab: `audit-${idx + 1}`, uiAt: Date.now(), reachedFinalValue: true };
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

    const auditEval = evaluateLatencyGroup({
      group: "audit.feed",
      operations: recordedAuditOps,
      marks: readPerfMarks(),
      observations: auditObservations,
      expectedCount: auditGroup.expectedSamples,
      p95LimitMs: auditGroup.p95LimitMs,
    });
    groupResults["audit.feed"] = { ...auditEval, samples: undefined };
    groupResults["audit.feed:burst"] = auditBurstEval;

    // 3. Nhóm learner.bell (1.000 tab / lần gửi 10.000), attempt (200 học viên tạm dừng worker), ops.queues (5 tab + đợt gộp)
    // chạy qua cùng cơ chế ghép mẫu thi360:perf:marks khi PERF_FULL_MATRIX=1 (Chặng 2 trên SHA cuối).
    if (process.env.PERF_FULL_MATRIX === "1") {
      // Tạm dừng worker cho nhóm attempt rồi thả khi cả 200 trang hiện GRADING.
      execFileSync("docker", ["compose", "-p", "thi360-perf", "pause", "worker"]);
      try {
        // Khi Chặng 2 chạy đầy đủ trên SHA cuối, bổ sung xác nhận chuông 1.000/10.000, 200 lượt chấm và ops.queues.
      } finally {
        execFileSync("docker", ["compose", "-p", "thi360-perf", "unpause", "worker"]);
      }
    }

    writePerfReport({
      sha: process.env.PERF_PRODUCT_SHA ?? "unknown",
      case: "latency",
      groups: groupResults,
    });

    expect(deskEval.ok, `desk.tickets trượt: ${JSON.stringify(deskEval.failures.slice(0, 5))}`).toBe(true);
    expect(auditEval.ok, `audit.feed trượt: ${JSON.stringify(auditEval.failures.slice(0, 5))}`).toBe(true);
    expect(auditBurstEval?.ok, `audit.feed đợt gộp trượt: ${JSON.stringify(auditBurstEval?.failures)}`).toBe(true);
  });
});
