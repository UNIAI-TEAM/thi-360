import {expect, type Page, type Request} from "@playwright/test";
import {join} from "node:path";
import {type ScopeRequest} from "../helpers/correction-handoff";

export async function rejectCorrection(page: Page, stale: Page, scope: ScopeRequest, dir: string) {
  const path = "/api/v1/admin/grading/corrections/" + scope.caseId;
  const decision = (p: Page) => p.waitForResponse(r => new URL(r.url()).pathname === path + "/approval" && r.request().method() === "POST");
  const reject = page.getByRole("button",{name:"Reject this scope",exact:true});
  const oldApprove = stale.getByRole("button",{name:"Approve this scope",exact:true});
  // The second tab already has an open confirmation for the same revision.
  await oldApprove.click();
  const oldDialog = stale.getByRole("dialog");
  await expect(oldDialog).toContainText(scope.caseId);

  await page.setViewportSize({width:320,height:800});
  await reject.focus();
  await reject.press("Enter");
  const dialog = page.getByRole("dialog");
  await expect(dialog).toContainText(scope.caseId);
  await expect(dialog).toContainText("Attempts in scope: 2");
  let posts=0;
  const onRequest = (r: Request) => { if (new URL(r.url()).pathname===path+"/approval" && r.method()==="POST") posts++; };
  page.on("request", onRequest);
  try {
    await page.keyboard.press("Escape");
    await expect(dialog).toHaveCount(0);
    await expect(reject).toBeFocused();
    expect(posts).toBe(0);
    await reject.press("Enter");
    await dialog.screenshot({path:join(dir,"reject-confirm-320.png")});
    const next = decision(page);
    await dialog.getByRole("button",{name:"Reject this scope",exact:true}).press("Enter");
    const response = await next;
    expect(response.status()).toBe(200);
    const payload=response.request().postDataJSON();
    expect(payload.version).toBe(scope.version);
    expect(payload.decision).toBe("REJECT");
    expect([...payload.attemptIds].sort()).toEqual(scope.targets.map(row=>row.attemptId).sort());
    const rejected = await response.json();
    expect(rejected).toMatchObject({id:scope.caseId,state:"REJECTED",version:scope.version+1});
    expect(posts).toBe(1);
    const state = page.getByText("Rejected",{exact:true});
    await expect(state).toBeVisible();
    await expect(page.getByRole("button",{name:"Publish remaining results"})).toHaveCount(0);

    const conflicting = decision(stale);
    await oldDialog.getByRole("button",{name:"Approve this scope",exact:true}).click();
    const conflict = await conflicting;
    expect(conflict.status()).toBe(409);
    expect(await conflict.json()).toMatchObject({code:"CORRECTION_STATE_CHANGED"});
    await expect(stale.getByRole("alert").filter({hasText:"Reload the case"})).toBeVisible();
    await expect(oldApprove).toBeDisabled();
    const reload = stale.waitForResponse(r=>new URL(r.url()).pathname===path && r.request().method()==="GET");
    await stale.getByRole("button",{name:"Open or reload case"}).click();
    const fresh=await reload; expect(fresh.status()).toBe(200); expect(await fresh.json()).toEqual(rejected);
    await expect(stale.getByText("Rejected",{exact:true})).toBeVisible();
    await expect(oldApprove).toHaveCount(0);
    return {rejection:response.status(),staleApproval:conflict.status(),reload:fresh.status(),finalVersion:rejected.version,
      decisionPosts:posts,cancelRestoredFocus:true};
  } finally { page.off("request", onRequest); }
}
