import { link, readFile, unlink, writeFile } from "node:fs/promises";
import { randomUUID } from "node:crypto";
import { join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { expect, type BrowserContext } from "@playwright/test";
import { ADMIN_URL } from "./editor-qa";

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export type Preview = {
  id: string; version: number; state: string; questionId: string; evidenceId: string;
  makerId: string; issuedVersion: number; ruleVersion: number;
  targets: {attemptId: string; baseVersion: number; beforeScore: number; previewScore: number}[];
};

export async function gradingPrincipal(ctx: BrowserContext) {
  const r = await ctx.request.get(ADMIN_URL + "/api/v1/me");
  expect(r.status()).toBe(200);
  const me = await r.json();
  expect(me).toMatchObject({realm:"APP", permissions:expect.arrayContaining(["GRADING.MODIFY"])});
  expect(me.id).toMatch(uuid);
  return me.id as string;
}

// Publish only the immutable coordinates needed by the independent issuer. Never pass browser sessions.
export async function submitPreview(dir: string, p: Preview, makerId: string, reviewerId: string, attempts: string[]) {
  expect(p.state).toBe("IN_REVIEW");
  expect(p.makerId).toBe(makerId);
  expect(reviewerId).not.toBe(makerId);
  for (const id of [p.id,p.questionId,p.evidenceId,makerId,reviewerId,...attempts]) expect(id).toMatch(uuid);
  expect(attempts).toHaveLength(2);
  expect(new Set(attempts).size).toBe(2);
  const targets = p.targets.map(t => ({attemptId:t.attemptId, baseVersion:t.baseVersion})).sort((a,b) => a.attemptId.localeCompare(b.attemptId));
  expect(targets.map(t => t.attemptId)).toEqual([...attempts].sort());
  const scope = { action:"APPROVE_SCORE_CORRECTION", caseId:p.id, version:p.version,
    questionId:p.questionId, issuedVersion:p.issuedVersion, ruleVersion:p.ruleVersion,
    evidenceId:p.evidenceId, maker:{realm:"APP", id:makerId}, reviewer:{realm:"APP", id:reviewerId}, targets };
  const tmp = join(dir,"preview-" + randomUUID() + ".tmp");
  await writeFile(tmp, JSON.stringify(scope), {flag:"wx", mode:0o600});
  try {
    // Atomic create without replacement: a reused handoff directory is an error.
    await link(tmp, join(dir,"preview.json"));
  } finally { await unlink(tmp); }
  return scope;
}

export type ScopeRequest = Awaited<ReturnType<typeof submitPreview>>;

// The receipt is only a signal to try the application's normal approval route; it grants no permission.
export async function awaitIssuedReview(dir: string, scope: ScopeRequest, timeoutMs: number) {
  const deadline = performance.now() + timeoutMs;
  do {
    let bytes: string | undefined;
    try { bytes = await readFile(join(dir,"scope-ready.json"), "utf8"); }
    catch (error) { if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error; }
    if (bytes !== undefined) {
      const receipt = JSON.parse(bytes);
      expect(receipt.scope).toEqual(scope);
      expect(receipt.delegationId).toMatch(uuid);
      return receipt.delegationId as string;
    }
    await delay(Math.min(250, Math.max(0, deadline - performance.now())));
  } while (performance.now() < deadline);
  throw new Error("No issuer receipt for correction " + scope.caseId + "; no approval or publication attempted");
}
