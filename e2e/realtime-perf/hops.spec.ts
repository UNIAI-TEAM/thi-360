import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import {
  ADMIN_URL,
  CookieSession,
  STUDENT_URL,
  clearPerfMarks,
  countNginxAccessLogs,
  createBufferingProxy,
  loadPerfSecrets,
  mergePerfReport,
  readPerfMarks,
  readSlotCount,
  waitUntil,
} from "./lib/perf-client";

const secrets = loadPerfSecrets();

test.describe("AC-1 (ĐT 26): đủ chặng proxy và nginx cho hai web", () => {
  test("@hops-proxy web-student (80 → web-student → 8081 → backend): ready, không gom khung, header/cookie, read-all 409/204, đóng hủy upstream", async () => {
    const student = new CookieSession(STUDENT_URL);
    await student.login("perf-1", secrets.userPassword);
    const me = await student.me();
    expect(me.principal).toBeTruthy();

    clearPerfMarks();
    const upstreamLogsBefore = countNginxAccessLogs(8081, "/api/v1/me/events");
    const openStartedAt = Date.now();
    const sse = await student.openSse("/me/events");
    try {
      expect(sse.status).toBe(200);
      expect(sse.headers.get("content-type")).toContain("text/event-stream");
      expect(sse.headers.get("cache-control")).toContain("no-store");
      expect(sse.principal).toBe(me.principal);

      const iter = sse.frames[Symbol.asyncIterator]();
      const first = await Promise.race([
        iter.next(),
        new Promise<never>((_, reject) => setTimeout(() => reject(new Error("Quá hạn 10s chờ khung ready (web-student)")), 10_000)),
      ]);
      expect(first.done).toBe(false);
      expect(first.value.event).toBe("ready");
      const readyObservedMs = first.value.receivedAt - openStartedAt;
      expect(readyObservedMs).toBeLessThanOrEqual(10_000);

      // Tạo hai phiếu cách nhau 2,2 giây (cửa sổ support.thread = 1 giây): hai khung phải đến cách nhau >= 1,5 giây.
      const createTicket = async (tag: string) => {
        const res = await student.request<{ ticketId: string }>("POST", "/me/support/tickets", {
          body: {
            requestKey: `perf-hops-${tag}-${randomUUID().slice(0, 8)}`,
            category: "OTHER",
            description: `Kiểm tra luồng SSE không gom đệm (${tag})`,
          },
        });
        expect([200, 201]).toContain(res.status);
        expect(res.principal).toBe(me.principal);
        return res.json?.ticketId ?? "";
      };

      const nextSupportFrame = async (timeoutMs: number) => {
        const deadline = Date.now() + timeoutMs;
        while (Date.now() < deadline) {
          const item = await Promise.race([
            iter.next(),
            new Promise<never>((_, reject) =>
              setTimeout(() => reject(new Error("Quá hạn chờ khung support.thread")), Math.max(100, deadline - Date.now())),
            ),
          ]);
          if (item.done) throw new Error("Luồng web-student đóng sớm trước khi nhận khung");
          if (item.value.event === "support.thread") return item.value;
        }
        throw new Error("Không nhận được khung support.thread trong hạn");
      };

      const t1Id = await createTicket("frame1");
      const f1 = await nextSupportFrame(5_000);
      expect(f1.key).toBe(t1Id);

      await new Promise((r) => setTimeout(r, 2_200));

      const t2Id = await createTicket("frame2");
      const f2 = await nextSupportFrame(5_000);
      expect(f2.key).toBe(t2Id);

      const frameGapMs = f2.receivedAt - f1.receivedAt;
      expect(frameGapMs).toBeGreaterThanOrEqual(1_500);

      // Kiểm perf-marks đã ghi vào Redis cho thao tác thật (xác nhận thi360.realtime.perf-marks.enabled=true).
      const marks = readPerfMarks();
      expect(marks.some((m) => m.topic === "support.thread" && m.matchKey === me.id)).toBe(true);

      // Read-all qua hai chặng proxy: supports + chủ sai -> 409 PRINCIPAL_MISMATCH, khớp -> 204.
      const wrongPrincipalRes = await student.request<{ code?: string }>(
        "POST",
        "/me/notifications/read-all?supports=ANNOUNCEMENT&expectedPrincipal=wrong-principal-value",
      );
      expect(wrongPrincipalRes.status).toBe(409);
      expect(wrongPrincipalRes.json?.code).toBe("PRINCIPAL_MISMATCH");
      expect(wrongPrincipalRes.principal).toBe(me.principal);

      const okPrincipalRes = await student.request(
        "POST",
        `/me/notifications/read-all?supports=ANNOUNCEMENT&expectedPrincipal=${encodeURIComponent(me.principal ?? "")}`,
      );
      expect(okPrincipalRes.status).toBe(204);
      expect(okPrincipalRes.principal).toBe(me.principal);

      expect(readSlotCount("APP", me.id)).toBeGreaterThanOrEqual(1);
      mergePerfReport("hopsStudent", {
        readyObservedMs,
        frameGapMs,
        readAllWrongStatus: wrongPrincipalRes.status,
        readAllMatchStatus: okPrincipalRes.status,
      });
    } finally {
      sse.close();
    }

    // Đóng phía client phải hủy chặng upstream (nginx :8081 kết thúc request) và giải phóng suất Redis (khi ghi/ping kế).
    const upstreamClosed = await waitUntil(
      () => countNginxAccessLogs(8081, "/api/v1/me/events") > upstreamLogsBefore,
      10_000,
      250,
    );
    expect(upstreamClosed, "đóng kết nối phía client phải hủy upstream tới :8081").toBe(true);
    const released = await waitUntil(() => readSlotCount("APP", me.id) === 0, 32_000, 500);
    expect(released, "backend phải thu hồi suất Redis sau khi upstream đóng").toBe(true);
  });

  test("@hops-proxy web-admin (82 → web-admin → 8081 → backend): ready, không gom khung, header/cookie, đóng hủy upstream", async () => {
    const admin = new CookieSession(ADMIN_URL);
    await admin.login("platform", secrets.platformPassword);
    const me = await admin.me();
    expect(me.principal).toBeTruthy();

    const student = new CookieSession(STUDENT_URL);
    await student.login("perf-2", secrets.userPassword);

    const upstreamLogsBefore = countNginxAccessLogs(8081, "/api/v1/admin/events");
    const openStartedAt = Date.now();
    const sse = await admin.openSse("/admin/events");
    try {
      expect(sse.status).toBe(200);
      expect(sse.headers.get("content-type")).toContain("text/event-stream");
      expect(sse.headers.get("cache-control")).toContain("no-store");
      expect(sse.principal).toBe(me.principal);

      const iter = sse.frames[Symbol.asyncIterator]();
      const first = await Promise.race([
        iter.next(),
        new Promise<never>((_, reject) => setTimeout(() => reject(new Error("Quá hạn 10s chờ khung ready (web-admin)")), 10_000)),
      ]);
      expect(first.done).toBe(false);
      expect(first.value.event).toBe("ready");
      const readyObservedMs = first.value.receivedAt - openStartedAt;
      expect(readyObservedMs).toBeLessThanOrEqual(10_000);

      // Hai phiếu tạo cách nhau 5,6 giây (ngoài cửa sổ gộp 5 giây của desk.tickets) -> hai khung đến tách biệt.
      const nextDeskFrame = async (timeoutMs: number) => {
        const deadline = Date.now() + timeoutMs;
        while (Date.now() < deadline) {
          const item = await Promise.race([
            iter.next(),
            new Promise<never>((_, reject) =>
              setTimeout(() => reject(new Error("Quá hạn chờ khung desk.tickets")), Math.max(100, deadline - Date.now())),
            ),
          ]);
          if (item.done) throw new Error("Luồng web-admin đóng sớm trước khi nhận khung");
          if (item.value.event === "desk.tickets") return item.value;
        }
        throw new Error("Không nhận được khung desk.tickets trong hạn");
      };

      const sendTicket = async (tag: string) => {
        const res = await student.request("POST", "/me/support/tickets", {
          body: {
            requestKey: `perf-admin-hops-${tag}-${randomUUID().slice(0, 8)}`,
            category: "OTHER",
            description: `Kiểm tra luồng admin SSE (${tag})`,
          },
        });
        expect([200, 201]).toContain(res.status);
      };

      await sendTicket("a1");
      const f1 = await nextDeskFrame(6_000);

      await new Promise((r) => setTimeout(r, 5_600));

      await sendTicket("a2");
      const f2 = await nextDeskFrame(6_000);
      const adminFrameGapMs = f2.receivedAt - f1.receivedAt;
      expect(adminFrameGapMs).toBeGreaterThanOrEqual(1_500);

      expect(readSlotCount("MASTER", me.id)).toBeGreaterThanOrEqual(1);
      mergePerfReport("hopsAdmin", {
        readyObservedMs,
        frameGapMs: adminFrameGapMs,
      });
    } finally {
      sse.close();
    }

    const upstreamClosed = await waitUntil(
      () => countNginxAccessLogs(8081, "/api/v1/admin/events") > upstreamLogsBefore,
      10_000,
      250,
    );
    expect(upstreamClosed, "đóng kết nối phía admin phải hủy upstream tới :8081").toBe(true);
    const released = await waitUntil(() => readSlotCount("MASTER", me.id) === 0, 32_000, 500);
    expect(released, "backend phải thu hồi suất Redis admin sau khi upstream đóng").toBe(true);
  });

  test("@hops-proxy giữ kênh khỏe qua >= 3 nhịp ping (> 60 giây) trên cả hai web", async () => {
    test.setTimeout(150_000);

    const student = new CookieSession(STUDENT_URL);
    await student.login("perf-3", secrets.userPassword);
    const studentMe = await student.me();

    const admin = new CookieSession(ADMIN_URL);
    await admin.login("platform", secrets.platformPassword);
    const adminMe = await admin.me();

    const startedAt = Date.now();
    const studentSse = await student.openSse("/me/events");
    const adminSse = await admin.openSse("/admin/events");

    const collectThreePings = async (sse: typeof studentSse, label: string) => {
      let sawReady = false;
      const pings: number[] = [];
      for await (const frame of sse.frames) {
        if (frame.event === "ready") sawReady = true;
        if (frame.event === "ping") {
          pings.push(frame.receivedAt);
          if (pings.length >= 3) break;
        }
      }
      expect(sawReady, `${label} phải nhận ready`).toBe(true);
      expect(pings.length, `${label} phải nhận >= 3 nhịp ping`).toBeGreaterThanOrEqual(3);
      return pings;
    };

    try {
      expect(studentSse.status).toBe(200);
      expect(adminSse.status).toBe(200);
      const [studentPings, adminPings] = await Promise.all([
        collectThreePings(studentSse, "web-student"),
        collectThreePings(adminSse, "web-admin"),
      ]);
      const lastStudentPing = studentPings.at(-1) ?? 0;
      const lastAdminPing = adminPings.at(-1) ?? 0;
      const studentElapsed = lastStudentPing - startedAt;
      const adminElapsed = lastAdminPing - startedAt;
      expect(studentElapsed).toBeGreaterThan(60_000);
      expect(adminElapsed).toBeGreaterThan(60_000);
      expect(readSlotCount("APP", studentMe.id)).toBeGreaterThanOrEqual(1);
      expect(readSlotCount("MASTER", adminMe.id)).toBeGreaterThanOrEqual(1);
      mergePerfReport("hopsKeepalive", {
        studentPings: studentPings.length,
        studentElapsedMs: studentElapsed,
        adminPings: adminPings.length,
        adminElapsedMs: adminElapsed,
      });
    } finally {
      studentSse.close();
      adminSse.close();
    }

    expect(await waitUntil(() => readSlotCount("APP", studentMe.id) === 0, 32_000, 500)).toBe(true);
    expect(await waitUntil(() => readSlotCount("MASTER", adminMe.id) === 0, 32_000, 500)).toBe(true);
  });

  test("@hops-buffer chèn bộ gom đệm trước ready (dự phòng sau 10s) và sau ready (dự phòng sau 60s)", async ({ browser }) => {
    test.setTimeout(180_000);

    const student = new CookieSession(STUDENT_URL);
    await student.login("perf-4", secrets.userPassword);

    const ticketRes = await student.request<{ ticketId: string }>("POST", "/me/support/tickets", {
      body: {
        requestKey: `perf-buffer-${randomUUID().slice(0, 8)}`,
        category: "OTHER",
        description: "Phiếu kiểm tra bộ gom đệm SSE trước và sau ready",
      },
    });
    expect([200, 201]).toContain(ticketRes.status);
    const ticketId = ticketRes.json?.ticketId ?? "";
    expect(ticketId).toBeTruthy();

    let readyTimeoutObservedMs = 0;
    let beforeReadyReads = 0;
    let beforeReadyReconnects = 0;

    // 1. Gom đệm trước ready: không gửi byte nào sau header 200 -> sau ~10s hub đóng luồng (ready-timeout),
    // màn /account/support/:id giữ poll dự phòng 5s (không giãn 60s) và thử nối lại sau 5s.
    const beforeProxy = await createBufferingProxy(STUDENT_URL, "before-ready");
    try {
      const ctx = await browser.newContext();
      await student.injectIntoContext(ctx, beforeProxy.url);
      const page = await ctx.newPage();
      const readTimes: number[] = [];
      page.on("request", (req) => {
        if (req.method() === "GET" && req.url().endsWith(`/api/v1/me/support/tickets/${ticketId}`)) {
          readTimes.push(Date.now());
        }
      });
      await page.goto(`${beforeProxy.url}/account/support/${ticketId}`, { waitUntil: "domcontentloaded" });
      await page.waitForTimeout(18_000);

      const firstOpen = beforeProxy.sseOpens[0];
      expect(firstOpen, "trang phải mở luồng /api/v1/me/events qua proxy gom đệm").toBeTruthy();
      expect(firstOpen?.closedAt, "hub phải hủy luồng khi quá hạn 10s chưa có ready").not.toBeNull();
      readyTimeoutObservedMs = (firstOpen?.closedAt ?? 0) - (firstOpen?.openedAt ?? 0);
      expect(readyTimeoutObservedMs).toBeGreaterThanOrEqual(8_500);
      expect(readyTimeoutObservedMs).toBeLessThanOrEqual(13_500);
      beforeReadyReads = readTimes.length;
      beforeReadyReconnects = beforeProxy.sseOpens.length;
      expect(beforeReadyReads, "trước ready màn hỗ trợ phải giữ chu kỳ poll 5s").toBeGreaterThanOrEqual(3);
      expect(beforeReadyReconnects, "sau ready-timeout hub phải thử nối lại sau 5s").toBeGreaterThanOrEqual(2);
      await ctx.close();
    } finally {
      await beforeProxy.close();
    }

    let silenceTimeoutObservedMs = 0;
    let healthyWindowReads = 0;
    let afterSilenceReads = 0;

    // 2. Gom đệm sau ready: nhả khung ready rồi im hẳn -> trong cửa sổ khỏe giãn 60s (không poll 5s),
    // tới ~60s không khung nào thì hub hủy luồng (silent) và gọi dự phòng ngay + về chu kỳ 5s.
    const afterProxy = await createBufferingProxy(STUDENT_URL, "after-ready");
    try {
      const ctx = await browser.newContext();
      await student.injectIntoContext(ctx, afterProxy.url);
      const page = await ctx.newPage();
      const readTimes: number[] = [];
      page.on("request", (req) => {
        if (req.method() === "GET" && req.url().endsWith(`/api/v1/me/support/tickets/${ticketId}`)) {
          readTimes.push(Date.now());
        }
      });
      await page.goto(`${afterProxy.url}/account/support/${ticketId}`, { waitUntil: "domcontentloaded" });
      const gotReady = await waitUntil(() => Boolean(afterProxy.sseOpens[0]?.readySentAt), 15_000, 100);
      expect(gotReady, "proxy phải nhận và chuyển khung ready đầu tiên").toBe(true);
      const readySentAt = afterProxy.sseOpens[0]?.readySentAt ?? Date.now();

      await page.waitForTimeout(72_000);

      const firstOpen = afterProxy.sseOpens[0];
      expect(firstOpen?.closedAt, "hub phải hủy luồng sau 60s im lặng").not.toBeNull();
      silenceTimeoutObservedMs = (firstOpen?.closedAt ?? 0) - readySentAt;
      expect(silenceTimeoutObservedMs).toBeGreaterThanOrEqual(58_000);
      expect(silenceTimeoutObservedMs).toBeLessThanOrEqual(64_000);

      healthyWindowReads = readTimes.filter((t) => t >= readySentAt + 4_000 && t <= readySentAt + 55_000).length;
      afterSilenceReads = readTimes.filter((t) => t >= readySentAt + 58_000).length;
      expect(healthyWindowReads, "khi khỏe poll phải giãn 60s, không còn poll 5s").toBeLessThanOrEqual(1);
      expect(afterSilenceReads, "sau 60s im lặng phải gọi dự phòng ngay và về nhịp 5s").toBeGreaterThanOrEqual(2);
      await ctx.close();
    } finally {
      await afterProxy.close();
    }

    mergePerfReport("hopsBuffer", {
      readyTimeoutObservedMs,
      beforeReadyReads,
      beforeReadyReconnects,
      silenceTimeoutObservedMs,
      healthyWindowReads,
      afterSilenceReads,
    });
  });
});
