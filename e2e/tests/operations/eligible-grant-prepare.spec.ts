import {login} from "../helpers/prepare-login";
import {runExamFixture} from "../helpers/run-exam-fixture";
import { expect, test } from "@playwright/test";
import { ADMIN_URL, WEB_URL } from "../helpers/editor-qa";
import {checkDepletedCard} from "./purchase-card";

test("learner starts with the eligible option returned by preparation", async ({ browser }, info) => {
  if (info.config.metadata.examFixture !== "eligible-grant") {
    test.setTimeout(12 * 60_000);
    await runExamFixture("prepare", info.outputPath("prepare-provision.log"));
    return;
  }
  const id = process.env.EXAM_PREPARE_ENTITLEMENT;
  test.setTimeout(180_000);
  if (!id) throw new Error("Missing bound learner and entitlement fixture");
  for (const url of [WEB_URL,ADMIN_URL]) expect(["localhost","127.0.0.1","[::1]"]).toContain(new URL(url).hostname);
  const grant = process.env.EXAM_PREPARE_ELIGIBLE_GRANT;
  if (!grant) throw new Error("Missing owner-provisioned attempt reader and eligible grant");
  const context = await login(browser,"BUYER");
  try {
    await context.addCookies([{ name:"thi360_locale", value:"en", url:WEB_URL }]);
    const page = await context.newPage();
    const observed = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/me/entitlements/"+id+"/prepare" && r.request().method()==="GET");
    await page.goto(WEB_URL+"/prepare/"+id);
    const response = await observed; expect(response.status()).toBe(200);
    const prep = await response.json();
    expect(typeof prep.preparationToken).toBe("string");
    expect(prep.preChoice.options).toHaveLength(1);
    const code = prep.preChoice.options[0].code;
    const radio = page.getByRole("radio");
    await expect(radio).toHaveValue(code); await radio.check();
    const pending = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/me/attempts" && r.request().method()==="POST");
    await page.getByRole("button",{name:"Start exam",exact:true}).click();
    const started = await pending; expect(started.status()).toBe(202);
    const request = started.request().postDataJSON(), result = await started.json();
    expect(request.preparationToken).toBe(prep.preparationToken);
    expect(request.preChoice.optionCode).toBe(code);
    expect(result.attemptId).toMatch(/^[0-9a-f-]{36}$/i);
    const reader = await login(browser,"READER");
    try {
      const detail = await reader.request.get(ADMIN_URL+"/api/v1/admin/attempts/"+result.attemptId);
      expect(detail.status()).toBe(200);
      const actual = await detail.json(); expect(actual.grantId).toBe(grant);
      await info.attach("ordinary-prepare-start",{contentType:"application/json",body:JSON.stringify({entitlement:id,option:code,attempt:result.attemptId,grant:actual.grantId,prepareStatus:response.status(),startStatus:started.status()})});
    } finally {await reader.close();}
    await checkDepletedCard(context);
  } finally {await context.close();}
});
