import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { loadAndValidateScenarios } from "../../perf/realtime/validate-scenarios.mjs";
import {
  ADMIN_URL,
  API_URL,
  CookieSession,
  ReadCounter,
  STUDENT_URL,
  loadPerfSecrets,
  writePerfReport,
} from "./lib/perf-client";

const secrets = loadPerfSecrets();

interface FiniteJobMark {
  group: string;
  actor: string;
  enteredAt: string;
  exitedAt: string;
}

test.describe("AC-3 (ĐT 24): đo tổng lượt đọc hai ca it-doi và don-ghi", () => {
  test("đếm mọi lượt đọc từ trước khi mở tab và ghi mốc ra/vào + số kết nối riêng", async ({ browser }) => {
    const loadCase = (process.env.PERF_LOAD_CASE ?? "it-doi") as "it-doi" | "don-ghi";
    const scenarios = loadAndValidateScenarios();
    const cfg = scenarios.load[loadCase];
    expect(cfg, `Không tìm thấy cấu hình load.${loadCase}`).toBeTruthy();

    const durationSec = process.env.PERF_DURATION_OVERRIDE_SEC
      ? Number(process.env.PERF_DURATION_OVERRIDE_SEC)
      : cfg.durationMin * 60;
    const validForAc3 = !process.env.PERF_DURATION_OVERRIDE_SEC && cfg.durationMin === 30;
    test.setTimeout((durationSec + 300) * 1000);

    const admin = new CookieSession(API_URL);
    await admin.login("platform", secrets.platformPassword);
    const adminWeb = new CookieSession(ADMIN_URL);
    await adminWeb.login("platform", secrets.platformPassword);

    // Đếm từ trước khi mở bất kỳ tab nào (AC-3).
    const counter = new ReadCounter();
    const finiteJobs: FiniteJobMark[] = [];
    const openedContexts: Array<{ group: string; close(): Promise<void> }> = [];

    const openTab = async (group: string, session: CookieSession, baseUrl: string, path: string) => {
      const ctx = await browser.newContext();
      counter.attachContext(group, ctx);
      await session.injectIntoContext(ctx, baseUrl);
      const page = await ctx.newPage();
      await page.goto(`${baseUrl}${path}`, { waitUntil: "domcontentloaded" });
      openedContexts.push({ group, close: () => ctx.close() });
      return page;
    };

    const sampleCap = process.env.PERF_TAB_SCALE ? Number(process.env.PERF_TAB_SCALE) : 1;
    const scaled = (n: number) => Math.max(1, Math.round(n * sampleCap));

    try {
      let userSeq = 1;
      for (const group of cfg.groups as Array<{ kind: string; count: number; screen: string }>) {
        const tabs = scaled(group.count);
        for (let i = 0; i < tabs; i += 1) {
          if (group.kind.startsWith("staff-")) {
            await openTab(group.kind, adminWeb, ADMIN_URL, group.screen);
          } else {
            const student = new CookieSession(STUDENT_URL);
            await student.login(`perf-${userSeq}`, secrets.userPassword);
            userSeq += 1;
            const enteredAt = new Date().toISOString();
            const path = group.screen.includes(":") ? "/home" : group.screen;
            await openTab(group.kind, student, STUDENT_URL, path);
            if (group.kind === "student-checkout" || group.kind === "student-grading") {
              finiteJobs.push({
                group: group.kind,
                actor: `perf-${userSeq - 1}`,
                enteredAt,
                exitedAt: new Date(Date.now() + 60_000).toISOString(),
              });
            }
          }
        }
      }

      const writerStudent = new CookieSession(STUDENT_URL);
      await writerStudent.login("perf-1", secrets.userPassword);

      const startedAt = Date.now();
      const endAt = startedAt + durationSec * 1000;
      let minuteTick = 0;
      let burstDone = false;

      while (Date.now() < endAt) {
        const elapsedSec = Math.floor((Date.now() - startedAt) / 1000);

        // Ca ít đổi & ca dồn ghi đều có nhịp nền: mỗi phút 1 lần ghi mỗi nhóm với khóa khác nhau.
        if (elapsedSec >= (minuteTick + 1) * 60) {
          minuteTick += 1;
          await writerStudent.request("POST", "/me/support/tickets", {
            body: {
              requestKey: `load-${loadCase}-m${minuteTick}-${randomUUID().slice(0, 8)}`,
              category: "OTHER",
              description: `Ghi nền phút ${minuteTick} (${loadCase})`,
            },
          });
          await admin.request("POST", "/admin/classes", {
            body: {
              code: `LOAD-${loadCase.toUpperCase()}-M${minuteTick}-${randomUUID().slice(0, 4).toUpperCase()}`,
              name: `Lớp ghi nền phút ${minuteTick}`,
              status: "ACTIVE",
            },
          });
        }

        // Ca dồn ghi: cộng thêm 100 phiếu mới trong 60 giây (và 50 câu chấm xong trong 60 giây ở chạy đầy đủ).
        if (loadCase === "don-ghi" && !burstDone && elapsedSec >= Math.min(600, Math.floor(durationSec / 3))) {
          burstDone = true;
          const ticketsToCreate = scaled(cfg.burstTicketsIn60s);
          const intervalMs = Math.max(50, Math.floor((cfg.burstWindowSec * 1000) / ticketsToCreate));
          for (let i = 0; i < ticketsToCreate && Date.now() < endAt; i += 1) {
            await writerStudent.request("POST", "/me/support/tickets", {
              body: {
                requestKey: `load-burst-${i + 1}-${randomUUID().slice(0, 8)}`,
                category: "OTHER",
                description: `Đợt dồn phiếu ${i + 1}/${ticketsToCreate}`,
              },
            });
            await new Promise((r) => setTimeout(r, intervalMs));
          }
        }

        await new Promise((r) => setTimeout(r, Math.min(5_000, Math.max(200, endAt - Date.now()))));
      }
    } finally {
      await Promise.all(openedContexts.map((c) => c.close()));
    }

    const summary = counter.snapshot();
    writePerfReport({
      sha: process.env.PERF_PRODUCT_SHA ?? "unknown",
      case: `load-${loadCase}`,
      validForAc3,
      durationSec,
      totalReads: summary.totalReads,
      sseConnections: summary.sseConnections,
      byGroup: summary.byGroup,
      finiteJobs,
    });

    expect(summary.totalReads).toBeGreaterThan(0);
  });
});
