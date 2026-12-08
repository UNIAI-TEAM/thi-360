import { expect, test, type Page } from "@playwright/test";
import { writeFile } from "node:fs/promises";
import { join } from "node:path";
import { ADMIN_URL, WEB_URL } from "./helpers/editor-qa";
import { login } from "./helpers/prepare-login";
import { runExamFixture } from "./helpers/run-exam-fixture";
import { awaitIssuedReview, gradingPrincipal, submitPreview, type Preview } from "./helpers/correction-handoff";
import { rejectCorrection } from "./operations/reject-correction";

// A disposable owner-provisioned fixture; an absent input is a failed prerequisite.
function input(name: string) {
  const value = process.env["EXAM_CORRECTION_" + name];
  if (!value) throw new Error("Missing private correction fixture: " + name);
  return value;
}
for (const decision of ["approve", "reject"] as const) {
test(decision === "approve" ? "published correction requires independent approval and updates only the issued version" :
  "independent rejection preserves all official scores when a stale reviewer tab confirms", async ({ browser }, info) => {
  const disposable = info.config.metadata.examFixture === "score-correction";
  if (!disposable && (decision === "reject" || !process.env.EXAM_CORRECTION_HANDOFF_DIR)) {
    test.setTimeout(12 * 60_000);
    await runExamFixture(decision === "reject" ? "rejection" : "correction", info.outputPath("correction-provision.log"));
    return;
  }
  const context = (role: "MAKER"|"REVIEWER"|"LEARNER") => disposable ? login(browser, role) :
    browser.newContext({storageState:input(role + "_STATE")});
  const handoff = input("HANDOFF_DIR");
  const waitMs = Number(process.env.EXAM_CORRECTION_WAIT_MS ?? 90_000);
  if (!Number.isInteger(waitMs) || waitMs < 1 || waitMs > 300_000) throw new Error("Invalid issuer receipt timeout");
  test.setTimeout(waitMs + 120_000);
  for (const origin of [ADMIN_URL, WEB_URL]) {
    expect(["localhost", "127.0.0.1", "[::1]"]).toContain(new URL(origin).hostname);
  }
  const maker = await context("MAKER");
  try {
    const reviewer = await context("REVIEWER");
    try {
      const learner = await context("LEARNER");
      try {
        const affected = [input("ISSUED_ATTEMPT"), input("SECOND_ISSUED_ATTEMPT")].sort(), excluded = input("OTHER_VERSION_ATTEMPT");
        expect(new Set([...affected, excluded]).size).toBe(3);
        const makerId = await gradingPrincipal(maker), reviewerId = await gradingPrincipal(reviewer);
        const history = async (id: string) => {
          const response = await learner.request.get(WEB_URL + "/api/v1/me/attempts/" + id + "/result/revisions");
          expect(response.status()).toBe(200);
          const rows: unknown = await response.json();
          if (!Array.isArray(rows)) throw new Error("Expected learner history");
          return rows;
        };
        const score = async (id: string) => {
          const r = await learner.request.get(WEB_URL + "/api/v1/me/attempts/" + id + "/result");
          expect(r.status()).toBe(200);
          const result = await r.json();
          expect(result).toMatchObject({ attemptId:id, state:"SCORED", displayScore:expect.any(Number) });
          return result.displayScore as number;
        };
        const old = new Map<string, {history: unknown[]; score: number}>();
        for (const id of [...affected, excluded]) old.set(id, {history:await history(id), score:await score(id)});
        const unchanged = async (id: string) => {
          expect(await history(id)).toEqual(old.get(id)!.history);
          expect(await score(id)).toBe(old.get(id)!.score);
        };
        async function workspace(page: Page) {
          await page.context().addCookies([{ name: "thi360_locale", value: "en", url: ADMIN_URL }]);
          await page.goto(ADMIN_URL + "/grading");
          await page.getByText("Published score corrections", { exact: true }).click();
        }
        async function action(page: Page, label: string, suffix: string) {
          await page.getByRole("button", { name: label, exact: true }).click();
          const result = page.waitForResponse(r => r.request().method() === "POST" && new URL(r.url()).pathname.endsWith(suffix));
          await page.getByRole("dialog").getByRole("button", { name: label, exact: true }).click();
          const response = await result; expect(response.status()).toBe(200);
          return response.json();
        }
        const p = await maker.newPage(); await workspace(p);
        await p.locator("summary").filter({ hasText: "Create correction case" }).click();
        for (const [name,key] of [["questionId","QUESTION"],["evidenceId","EVIDENCE"],["issuedVersion","ISSUED_VERSION"],["ruleVersion","RULE_VERSION"]] as const) {
          await p.locator('input[name="' + name + '"]').fill(input(key));
        }
        const created = p.waitForResponse(r => r.request().method() === "POST" && new URL(r.url()).pathname.endsWith("/grading/corrections"));
        await p.getByRole("button", { name: "Create correction case" }).click();
        const response = await created; expect(response.ok()).toBe(true);
        const draft = await response.json();
        const preview: Preview = await action(p,"Preview and submit for review","/preview");
        expect(preview).toMatchObject({id:draft.id, questionId:input("QUESTION"), evidenceId:input("EVIDENCE"),
          issuedVersion:Number(input("ISSUED_VERSION")), ruleVersion:Number(input("RULE_VERSION"))});
        const scope = await submitPreview(handoff, preview, makerId, reviewerId, affected);
        await expect(p.getByRole("button", {name:"Approve this scope"})).toHaveCount(0);
        for (const id of [...affected, excluded]) await unchanged(id);
        const q = await reviewer.newPage(); await workspace(q);
        await q.getByLabel("Correction case ID").fill(draft.id);
        await q.getByRole("button", { name: "Open or reload case" }).click();
        for (const id of affected) await expect(q.getByRole("rowheader", {name:id, exact:true})).toBeVisible();
        await expect(q.getByRole("rowheader", {name:excluded, exact:true})).toHaveCount(0);
        const delegationId = await awaitIssuedReview(handoff, scope, waitMs);
        if (decision === "reject") {
          const stale = await reviewer.newPage();
          await workspace(stale);
          await stale.getByLabel("Correction case ID").fill(draft.id);
          await stale.getByRole("button", {name:"Open or reload case"}).click();
          const result = await rejectCorrection(q, stale, scope, handoff);
          for (const id of [...affected, excluded]) await unchanged(id);
          await writeFile(join(handoff,"rejection-observed.json"), JSON.stringify({
            ...result,caseId:scope.caseId,reviewVersion:scope.version,reviewerId,issuerReceiptId:delegationId,
            affected,excluded,unchangedLearnerScoresAndHistory:true,
          }), {flag:"wx",mode:0o600});
          return;
        }
        const approved = await action(q,"Approve this scope","/approval");
        expect(approved).toMatchObject({id:scope.caseId, state:"APPROVED", version:scope.version + 1});
        for (const id of [...affected, excluded]) await unchanged(id);
        const casePath = "/api/v1/admin/grading/corrections/" + scope.caseId;
        const publicationPath = casePath + "/publication";
        const repeat = await reviewer.newPage(); await workspace(repeat);
        await repeat.getByLabel("Correction case ID").fill(scope.caseId);
        await repeat.getByRole("button", { name:"Open or reload case" }).click();
        await expect(repeat.getByRole("button", { name:"Publish remaining results", exact:true })).toBeEnabled();
        const publish = q.getByRole("button", { name:"Publish remaining results", exact:true });
        // Forward the confirmed command to the server but drop its reply on the return trip.
        let committed: {id:string; version:number; targets:{attemptId:string; publicationId:string; resultVersion:number}[]} | undefined;
        await q.route(ADMIN_URL + publicationPath, async route => {
          expect(route.request().method()).toBe("POST");
          expect(route.request().postDataJSON()).toEqual({version:approved.version});
          const upstream = await route.fetch({maxRetries:0});
          expect(upstream.status()).toBe(200);
          committed = await upstream.json();
          await route.abort("failed");
        }, {times:1});
        await publish.click();
        await q.getByRole("dialog").getByRole("button", {name:"Publish remaining results", exact:true}).click();
        await expect(q.getByRole("alert").filter({hasText:"Reload the case"})).toBeVisible();
        await expect(publish).toBeDisabled();
        expect(committed?.targets).toHaveLength(2);
        const readBack = q.waitForResponse(r => r.request().method()==="GET" && new URL(r.url()).pathname===casePath);
        await q.getByRole("button", {name:"Open or reload case"}).click();
        const readResponse = await readBack;
        expect(readResponse.status()).toBe(200);
        const published = await readResponse.json();
        expect(published).toEqual(committed);
        await expect(publish).toHaveCount(0);
        // A second tab was already showing the approved scope when the first reply was lost.
        // Its normal confirmation must show the persisted result and offer no further publication.
        const retried = repeat.waitForRequest(r=>r.method()==="POST" && new URL(r.url()).pathname===publicationPath);
        const replayed = await action(repeat,"Publish remaining results","/publication");
        expect((await retried).postDataJSON()).toEqual({version:approved.version});
        expect(replayed).toEqual(published);
        await expect(repeat.getByRole("button",{name:"Publish remaining results",exact:true})).toHaveCount(0);
        expect(published.targets.map((t: {attemptId:string}) => t.attemptId).sort()).toEqual(affected);
        expect(new Set(published.targets.map((t: {publicationId:string}) => t.publicationId)).size).toBe(2);
        for (const row of published.targets) {
          expect(row.publicationId).toEqual(expect.any(String));
          expect(row.beforeScore).toBe(old.get(row.attemptId)!.score);
          const projected = preview.targets.find(t => t.attemptId === row.attemptId)!;
          expect(row.previewScore).toBe(projected.previewScore);
          expect(row.previewScore).not.toEqual(row.beforeScore);
          expect(await score(row.attemptId)).toBe(row.previewScore);
          expect(await history(row.attemptId)).toEqual([...old.get(row.attemptId)!.history, expect.objectContaining({
            publicationId:row.publicationId, previousScore:row.beforeScore,
            publishedScore:row.previewScore, publishedVersion:row.resultVersion,
          })]);
        }
        await unchanged(excluded);
        // The realm owner can now compare the observed publication IDs and the saved decision's ledger ID.
        await writeFile(join(handoff,"publication-observed.json"), JSON.stringify({
          caseId:scope.caseId, reviewVersion:scope.version, issuerReceiptId:delegationId,
          reviewerId, excluded, lostPublicationReply:{upstream:200,browser:"failed",reload:readResponse.status(),replay:200,
            replayedFrom:"open-reviewer-tab"},
          publications:published.targets.map((row: {attemptId:string;publicationId:string;resultVersion:number}) =>
            ({attemptId:row.attemptId, publicationId:row.publicationId, resultVersion:row.resultVersion})),
        }), {flag:"wx", mode:0o600});
      } finally { await learner.close(); }
    } finally { await reviewer.close(); }
  } finally { await maker.close(); }
});
}
