import assert from "node:assert/strict";
import {join} from "node:path";
import {expect} from "@playwright/test";

export async function tabTo(page, target, limit=32) {
  await expect(target).toBeVisible();
  for (let i=0;i<limit;i++) {
    if (await target.evaluate(el=>el===document.activeElement)) return;
    await page.keyboard.press("Tab");
  }
  throw new Error("Target was not reachable using Tab");
}

// Hold only the first GET. Retrying goes through the student proxy and Spring.
export async function readRecovery({page, match, open, labels, width, screen, out, verify, observe}) {
  const main=page.getByRole("main");
  const alert=main.getByRole("alert").filter({hasText:labels.failed});
  const retry=main.getByRole("button",{name:labels.retry,exact:true});
  let held=false, release;
  const gate=new Promise(resolve=>{release=resolve;});
  const capture=async state=>{
    if (observe) await observe(state);
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),"horizontal overflow: "+screen+" "+state);
    // Only capture the learner's workspace; keep account details out of evidence.
    await main.screenshot({path:join(out,screen+"-"+state+"-"+width+".png")});
  };
  await page.route(match,async route=>{
    assert.equal(route.request().method(),"GET");
    held=true;
    await gate;
    await route.fulfill({status:503,contentType:"application/json",headers:{"x-qa-fixture":"learner-read-recovery"},
      body:JSON.stringify({code:"QA_TRANSIENT",message:"Fixture: transient read failure"})});
  },{times:1});
  try {
    await open();
    await expect.poll(()=>held).toBe(true);
    await expect(main.getByRole("status").filter({hasText:labels.loading}).first()).toBeVisible();
    await capture("loading");
  } finally { release(); }
  await expect(alert).toBeVisible();
  await tabTo(page,retry);
  await capture("error");
  const [r]=await Promise.all([page.waitForResponse(r=>match(new URL(r.url())) && r.request().method()==="GET"),page.keyboard.press("Enter")]);
  assert.equal(r.status(),200); assert.equal(r.headers()["x-qa-fixture"],undefined);
  const outcome=await verify(await r.json());
  await expect(alert).toHaveCount(0);
  await capture("recovered");
  return {screen,firstRead:"held, then fixture 503",retry:"Tab + Enter",retryStatus:r.status(),...outcome};
}
