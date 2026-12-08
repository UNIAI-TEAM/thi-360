import { expect, type APIRequestContext } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { WEB_URL, type SessionCookies } from "./mail";

interface AttemptStatePayload {
  state: string;
  navigationMode?: string | null;
  parts?: Array<{ partId: string; partCode: string; ord: number; state: string }>;
}

function xsrfFromCookies(cookies: SessionCookies): string {
  return cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";
}

export async function findEntitlementId(
  request: APIRequestContext,
  examCode: string,
): Promise<{ entitlementId: string; attemptsLeft: number }> {
  const res = await request.get(`${WEB_URL}/api/v1/me/exams`);
  expect(res.ok(), `GET /api/v1/me/exams: ${res.status()}`).toBe(true);
  const body = (await res.json()) as {
    items: Array<{
      entitlementId?: string | null;
      code: string;
      attemptsLeft: number;
    }>;
  };
  const match = body.items.find((item) => item.code === examCode);
  expect(match, `Missing entitlement for ${examCode}`).toBeDefined();
  expect(match?.entitlementId, `Missing entitlementId for ${examCode}`).toBeTruthy();
  return {
    entitlementId: match!.entitlementId!,
    attemptsLeft: match!.attemptsLeft,
  };
}

export async function startAttemptToInProgress(
  request: APIRequestContext,
  cookies: SessionCookies,
  entitlementId: string,
): Promise<{ attemptId: string; sessionId: string }> {
  const xsrf = xsrfFromCookies(cookies);
  const prepare = await request.get(WEB_URL + "/api/v1/me/entitlements/" + entitlementId + "/prepare");
  expect(prepare.status()).toBe(200);
  const { preparationToken } = await prepare.json();
  expect(typeof preparationToken).toBe("string");
  const startRes = await request.post(`${WEB_URL}/api/v1/me/attempts`, {
    headers: {
      origin: WEB_URL,
      "x-xsrf-token": xsrf,
      "Idempotency-Key": randomUUID(),
    },
    data: { entitlementId, preparationToken },
  });
  expect(startRes.ok(), `POST /api/v1/me/attempts: ${startRes.status()} ${await startRes.text()}`).toBe(true);
  const { attemptId } = (await startRes.json()) as { attemptId: string };

  let started = "";
  await expect.poll(async () => {
    const stateRes = await request.get(`${WEB_URL}/api/v1/me/attempts/${attemptId}`);
    expect(stateRes.ok(), `GET /attempts/${attemptId}: ${stateRes.status()}`).toBe(true);
    started = ((await stateRes.json()) as { state: string }).state;
    return started === "IN_PROGRESS" || started === "ABORTED";
  }, { message: `Attempt ${attemptId} did not enter IN_PROGRESS`, timeout: 60_000 }).toBe(true);
  expect(started, `Attempt ${attemptId} aborted while starting`).toBe("IN_PROGRESS");

  const sessionRes = await request.post(`${WEB_URL}/api/v1/me/attempts/${attemptId}/session`, {
    headers: {
      origin: WEB_URL,
      "x-xsrf-token": xsrf,
    },
    data: { takeover: true },
  });
  expect(sessionRes.ok(), `POST /session: ${sessionRes.status()} ${await sessionRes.text()}`).toBe(true);
  const { sessionId } = (await sessionRes.json()) as { sessionId: string };

  return { attemptId, sessionId };
}

async function advanceSequentialPartsToLast(
  request: APIRequestContext,
  cookies: SessionCookies,
  attemptId: string,
  sessionId: string,
  afterStartOptionCode = "ANH",
): Promise<void> {
  const xsrf = xsrfFromCookies(cookies);
  const apiHeaders = {
    origin: WEB_URL,
    "x-xsrf-token": xsrf,
    "X-Attempt-Session": sessionId,
  };

  // Each pass reads the server state and takes at most one step; expect.poll paces the reads.
  await expect.poll(async () => {
    const stateRes = await request.get(`${WEB_URL}/api/v1/me/attempts/${attemptId}`);
    expect(stateRes.ok(), `GET /attempts/${attemptId}: ${stateRes.status()}`).toBe(true);
    const stateBody = (await stateRes.json()) as AttemptStatePayload;
    if (stateBody.navigationMode !== "SEQUENTIAL") {
      return true;
    }
    const parts = [...(stateBody.parts ?? [])].sort((a, b) => a.ord - b.ord);
    if (parts.length <= 1 || parts[parts.length - 1]?.state === "OPEN") {
      return true;
    }

    const openNonLast = parts.slice(0, -1).find((p) => p.state === "OPEN");
    if (openNonLast) {
      const finishRes = await request.post(
        `${WEB_URL}/api/v1/me/attempts/${attemptId}/parts/${openNonLast.partId}/finish`,
        { headers: apiHeaders, data: {} },
      );
      expect(
        finishRes.ok(),
        `POST /parts/${openNonLast.partId}/finish: ${finishRes.status()} ${await finishRes.text()}`,
      ).toBe(true);
      return false;
    }

    const awaitingPart = parts.find((p) => p.state === "AWAITING_CHOICE");
    if (awaitingPart) {
      const choiceRes = await request.post(
        `${WEB_URL}/api/v1/me/attempts/${attemptId}/parts/${awaitingPart.partId}/choice`,
        {
          headers: { ...apiHeaders, "Idempotency-Key": randomUUID() },
          data: { optionCode: afterStartOptionCode },
        },
      );
      expect(
        choiceRes.ok(),
        `POST /parts/${awaitingPart.partId}/choice: ${choiceRes.status()} ${await choiceRes.text()}`,
      ).toBe(true);
    }
    return false;
  }, { message: `Sequential attempt ${attemptId} did not reach last OPEN part in time`, timeout: 30_000 }).toBe(true);
}

export async function submitAndWaitScored(
  request: APIRequestContext,
  cookies: SessionCookies,
  attemptId: string,
  sessionId: string,
): Promise<{ examId: string }> {
  await advanceSequentialPartsToLast(request, cookies, attemptId, sessionId);

  const xsrf = xsrfFromCookies(cookies);
  const submitRes = await request.post(`${WEB_URL}/api/v1/me/attempts/${attemptId}/submit`, {
    headers: {
      origin: WEB_URL,
      "x-xsrf-token": xsrf,
      "Idempotency-Key": randomUUID(),
      "X-Attempt-Session": sessionId,
    },
    data: {},
  });
  expect(submitRes.ok(), `POST /submit: ${submitRes.status()} ${await submitRes.text()}`).toBe(true);

  let examId = "";
  await expect.poll(async () => {
    const res = await request.get(`${WEB_URL}/api/v1/me/attempts/${attemptId}/result`);
    if (!res.ok()) return false;
    const data = (await res.json()) as { state: string; examId: string };
    examId = data.examId;
    return data.state === "SCORED" || data.state === "PENDING_REVIEW";
  }, { message: `Attempt ${attemptId} did not finish grading`, timeout: 45_000 }).toBe(true);
  return { examId };
}
