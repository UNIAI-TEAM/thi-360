import { randomUUID } from "node:crypto";
import { CookieSession, waitUntil } from "./perf-client";

export interface StartedAttempt {
  attemptId: string;
  sessionId: string;
  partId: string;
  itemId: string;
  firstOptionId: string | null;
}

export async function runWithConcurrency<T, R>(
  items: readonly T[],
  concurrency: number,
  fn: (item: T, index: number) => Promise<R>,
): Promise<R[]> {
  const out = new Array<R>(items.length);
  let next = 0;
  await Promise.all(
    Array.from({ length: Math.min(Math.max(1, concurrency), items.length) }, async () => {
      while (next < items.length) {
        const idx = next++;
        out[idx] = await fn(items[idx]!, idx);
      }
    }),
  );
  return out;
}

export async function findEntitlementId(session: CookieSession, examCode: string): Promise<string> {
  const res = await session.request<{
    items?: Array<{ code?: string; entitlementId?: string | null }>;
  }>("GET", "/me/exams");
  if (res.status !== 200) {
    throw new Error(`GET /me/exams thất bại: HTTP ${res.status} ${res.text.slice(0, 200)}`);
  }
  const hit = res.json?.items?.find((it) => it.code === examCode);
  if (!hit?.entitlementId) {
    throw new Error(`Không tìm thấy quyền dùng cho đề ${examCode}`);
  }
  return hit.entitlementId;
}

export async function startAttemptToInProgress(
  session: CookieSession,
  entitlementId: string,
): Promise<StartedAttempt> {
  const prep = await session.request<{ preparationToken?: string }>(
    "GET",
    `/me/entitlements/${encodeURIComponent(entitlementId)}/prepare`,
  );
  if (prep.status !== 200 || !prep.json?.preparationToken) {
    throw new Error(`GET /prepare thất bại: HTTP ${prep.status} ${prep.text.slice(0, 200)}`);
  }

  let attemptId = "";
  for (let retry = 0; retry < 4; retry += 1) {
    const started = await session.request<{ attemptId?: string }>("POST", "/me/attempts", {
      headers: { "idempotency-key": randomUUID() },
      body: { entitlementId, preparationToken: prep.json.preparationToken },
    });
    if (started.status !== 200 && started.status !== 201 && started.status !== 202) {
      throw new Error(`POST /me/attempts thất bại: HTTP ${started.status} ${started.text.slice(0, 200)}`);
    }
    attemptId = started.json?.attemptId ?? "";
    if (!attemptId) throw new Error("POST /me/attempts không trả attemptId");

    let finalState = "";
    let abortReason = "";
    const reached = await waitUntil(async () => {
      const st = await session.request<{ state?: string; abortReason?: string }>("GET", `/me/attempts/${attemptId}`);
      if (st.status !== 200) return false;
      finalState = st.json?.state ?? "";
      abortReason = st.json?.abortReason ?? "";
      return finalState === "IN_PROGRESS" || finalState === "ABORTED";
    }, 60_000, 300);

    if (reached && finalState === "IN_PROGRESS") break;
    if (finalState === "ABORTED" && abortReason === "GENERATION_BUSY" && retry < 3) {
      await new Promise((r) => setTimeout(r, 1_500 * (retry + 1)));
      continue;
    }
    throw new Error(`Lượt ${attemptId} không vào IN_PROGRESS (state=${finalState}, reason=${abortReason})`);
  }

  const sessRes = await session.request<{ sessionId?: string }>("POST", `/me/attempts/${attemptId}/session`, {
    body: { takeover: true },
  });
  if (sessRes.status !== 200 || !sessRes.json?.sessionId) {
    throw new Error(`POST /session thất bại: HTTP ${sessRes.status} ${sessRes.text.slice(0, 200)}`);
  }
  const sessionId = sessRes.json.sessionId;

  const stateRes = await session.request<{
    parts?: Array<{
      partId: string;
      state: string;
      items?: Array<{
        itemId: string;
        questionBody?: { options?: Array<{ id: string }> };
      }>;
    }>;
  }>("GET", `/me/attempts/${attemptId}`);
  const openPart = stateRes.json?.parts?.find((p) => p.state === "OPEN") ?? stateRes.json?.parts?.[0];
  const firstItem = openPart?.items?.[0];
  if (!openPart || !firstItem) {
    throw new Error(`Lượt ${attemptId} không có câu hỏi mở`);
  }

  return {
    attemptId,
    sessionId,
    partId: openPart.partId,
    itemId: firstItem.itemId,
    firstOptionId: firstItem.questionBody?.options?.[0]?.id ?? null,
  };
}

export async function saveAnswerAndSubmit(
  session: CookieSession,
  attempt: StartedAttempt,
  answer: Record<string, unknown>,
): Promise<void> {
  const sessionHeaders = { "x-attempt-session": attempt.sessionId };
  const saveRes = await session.request("PUT", `/me/attempts/${attempt.attemptId}/answers`, {
    headers: sessionHeaders,
    body: {
      changes: [{ itemId: attempt.itemId, seq: 1, answer }],
      position: { partId: attempt.partId, itemId: attempt.itemId },
    },
  });
  if (saveRes.status !== 200 && saveRes.status !== 204) {
    throw new Error(`PUT /answers thất bại: HTTP ${saveRes.status} ${saveRes.text.slice(0, 200)}`);
  }

  const submitRes = await session.request("POST", `/me/attempts/${attempt.attemptId}/submit`, {
    headers: { ...sessionHeaders, "idempotency-key": randomUUID() },
    body: {},
  });
  if (submitRes.status !== 200 && submitRes.status !== 201 && submitRes.status !== 202) {
    throw new Error(`POST /submit thất bại: HTTP ${submitRes.status} ${submitRes.text.slice(0, 200)}`);
  }
}

export async function createPendingOrder(session: CookieSession, examCode: string): Promise<string> {
  const me = await session.me();
  const quoteRes = await session.request<{
    purchasable?: boolean;
    quoteFingerprint?: string;
    totals?: { amountDueVnd?: number };
  }>("POST", "/me/cart-quote", {
    body: { lines: [{ code: examCode, quantity: 1 }] },
  });
  if (quoteRes.status !== 200 || !quoteRes.json?.purchasable || !quoteRes.json.quoteFingerprint) {
    throw new Error(`POST /me/cart-quote thất bại: HTTP ${quoteRes.status} ${quoteRes.text.slice(0, 200)}`);
  }

  const orderRes = await session.request<{ order?: { code?: string } }>("POST", "/me/orders", {
    headers: { "idempotency-key": randomUUID() },
    body: {
      lines: [{ code: examCode, quantity: 1 }],
      quoteFingerprint: quoteRes.json.quoteFingerprint,
      expectedAmountDue: quoteRes.json.totals?.amountDueVnd ?? 10_000,
      expectedAccountId: me.id,
    },
  });
  if (orderRes.status !== 200 && orderRes.status !== 201) {
    throw new Error(`POST /me/orders thất bại: HTTP ${orderRes.status} ${orderRes.text.slice(0, 200)}`);
  }
  const code = orderRes.json?.order?.code ?? "";
  if (!code) throw new Error("POST /me/orders không trả order.code");
  return code;
}
