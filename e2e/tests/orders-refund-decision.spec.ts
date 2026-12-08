import { expect, test, type Browser, type Locator, type Page } from "@playwright/test";

type Payment = { order: string; payment: string };
type Follow = Payment & { original: string; decision: string; document: string; ticket: string; external: string; tt: string };
type Fixture = {
  supplement: Follow; reversed: Follow;
  admin: string; password: string; staffA: string; staffB: string; supportOnly: string;
  shared: Payment & { ticketA: string; ticketB: string; documentA: string; documentB: string };
  manual: Payment & { claim: string; decision: string; externalRef: string };
};

// The private Spring fixture supplies real ticket, order and decision identities at runtime.
function fixture(): Fixture {
  const raw = process.env.MONEY_BROWSER_FIXTURE;
  if (!raw) throw new Error("Run the private MONEY browser fixture to provision the test accounts and source records.");
  const f = JSON.parse(raw) as Fixture;
  if (!["localhost", "127.0.0.1"].includes(new URL(f.admin).hostname)) throw new Error("Private local fixture required");
  return f;
}

async function signedIn(browser: Browser, f: Fixture, username: string) {
  const context = await browser.newContext({locale: "en-US"});
  try {
    const result = await context.request.post(f.admin + "/api/v1/auth/login", {
      headers: { origin: f.admin }, data: { identifier: username, password: f.password },
    });
    expect(result.status()).toBe(200);
    await context.addCookies([{ name: "thi360_locale", value: "en", url: f.admin }]);
    return {context,page: await context.newPage()};
  } catch (err) { await context.close(); throw err; }
}

async function openRefund(page: Page, admin: string, target: Payment, ticket?: string) {
  await page.goto(admin + "/orders/" + encodeURIComponent(target.order) +
    (ticket ? "?ticketId=" + encodeURIComponent(ticket) : ""));
  return refundDialog(page);
}

// The dialog uses the shared Radix Select: open the combobox, then pick the option from its portal.
async function choose(dialog: Locator, label: string | RegExp, option: RegExp) {
  await dialog.getByRole("combobox", { name: label }).click();
  await dialog.page().getByRole("option", { name: option }).click();
}

async function refundDialog(page: Page) {
  await page.getByRole("button", { name: /refund/i }).first().click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  return dialog;
}

test("two staff link two real tickets to one decision and recover a lost gateway response", async ({ browser }) => {
  const f = fixture();
  // A cold Next dev login and Orders compile consumed 90 seconds before decision review.
  test.setTimeout(180_000);
  const first = await signedIn(browser,f,f.staffA);
  const second = await signedIn(browser,f,f.staffB);
  try {
    const prepare = async (page: Page, ticket: string, document: string) => {
      await page.goto(f.admin + "/support/" + ticket);
      await page.getByRole("link", {name: "Open the linked order", exact: true}).click();
      await expect(page).toHaveURL(url => url.pathname === "/orders/" + f.shared.order &&
        url.searchParams.get("supportTicket") === ticket);
      const d = await refundDialog(page);
      await d.getByLabel(/source document id/i).fill(document);
      await d.getByLabel(/refund amount/i).fill("30000");
      await d.getByRole("textbox", { name: "Refund reason", exact: true }).fill("Two reports of this verified collection");
      const pending = page.waitForResponse(r => r.request().method() === "POST" && r.url().endsWith("/refund-decisions"));
      await d.getByRole("button",{name:"Review decision"}).click();
      const response = await pending;
      expect(response.status()).toBe(200);
      expect(response.request().postDataJSON().ticketId, "refund review must carry the source ticket").toBe(ticket);
      const {id,amountVnd} = await response.json();
      expect(amountVnd).toBe(30000);
      await expect(d.getByText(id,{exact:false}).last()).toBeVisible();
      return {d,id};
    };
    const [a,b] = await Promise.all([
      prepare(first.page,f.shared.ticketA,f.shared.documentA),prepare(second.page,f.shared.ticketB,f.shared.documentB),
    ]);
    expect(a.id).toBe(b.id);
    let committed: {status:number; body:string} | undefined;
    await first.page.route("**/refunds",async route => {
      const reply = await route.fetch();
      committed = {status:reply.status(), body:await reply.text()};
      await route.abort("failed");
    },{times:1});
    await a.d.getByRole("button",{name:/submit refund request/i}).click();
    await expect.poll(() => committed).toBeTruthy();
    expect(committed!.status, committed!.body).toBe(201);
    const committedId = (JSON.parse(committed!.body) as {id:string}).id;
    expect(committedId).toBeTruthy();
    const replay = second.page.waitForResponse(r => r.request().method()==="POST" && r.url().endsWith("/refunds"));
    await b.d.getByRole("button",{name:/submit refund request/i}).click();
    const reply = await replay;
    expect(reply.status()).toBe(201);
    expect(await reply.json()).toMatchObject({id:committedId,decisionId:a.id,amountVnd:30000});
    const summary = await second.context.request.get(`${f.admin}/api/v1/admin/orders/${f.shared.order}/payments/${f.shared.payment}/refund-decisions`);
    expect(await summary.json()).toMatchObject({availableAmountVnd:90000, heldAmountVnd:0,decisions:[{id:a.id}]});
    await second.page.reload();
    await expect(second.page.getByRole("button",{name:"Continue fulfillment"})).toHaveCount(0);
    await test.info().attach("shared-refund", {contentType:"application/json", body:JSON.stringify({
      tickets:[f.shared.ticketA,f.shared.ticketB], payment:f.shared.payment, decision:a.id, refund:committedId,
      amountVnd:30000, availableAmountVnd:90000,
    })});
  } finally { await first.context.close(); await second.context.close(); }
});

test("manual settlement requires a verified decline on this decision; a missing flag stays closed", async ({browser}) => {
  const f=fixture(), staff=await signedIn(browser,f,f.staffA);
  try {
    const detailPath = "**/api/v1/admin/orders/" + f.manual.order;
    await staff.page.route(detailPath,async route => {
      const response = await route.fetch();
      const detail = await response.json();
      for (const p of detail.payments) for (const r of p.refunds) delete r.verifiedGatewayDecline;
      await route.fulfill({response,json:detail});
    });
    const summary=await staff.context.request.get(`${f.admin}/api/v1/admin/orders/${f.manual.order}/payments/${f.manual.payment}/refund-decisions`);
    expect(summary.status()).toBe(200);
    const claim=(await summary.json() as {claims:{id:string;sourceCaseId:string}[]}).claims.find(c=>c.id===f.manual.claim);
    expect(claim, "the fixture claim must be listed for this payment").toBeTruthy();
    const claimOption=new RegExp("^"+claim!.sourceCaseId);
    let d=await openRefund(staff.page,f.admin,f.manual);
    await choose(d,"Verified claim",claimOption);
    await expect(d.getByRole("radio",{name:/manual/i})).toBeDisabled();
    await staff.page.unroute(detailPath);
    await staff.page.goto("about:blank");
    d=await openRefund(staff.page,f.admin,f.manual);
    await choose(d,"Verified claim",claimOption);
    await d.getByRole("radio",{name:/manual/i}).click();
    await d.getByLabel(/reference/i).fill(f.manual.externalRef);
    await d.getByLabel(/reason/i).fill("Matched external settlement receipt");
    await d.getByRole("button",{name:"Review decision"}).click();
    await expect(d.getByText(f.manual.decision,{exact:false}).last()).toBeVisible();
    const result=staff.page.waitForResponse(r => r.request().method()==="POST" && r.url().endsWith("/refunds"));
    await d.getByRole("button",{name:/confirm.*manual/i}).click();
    const response=await result;
    expect(response.status()).toBe(201);
    expect(await response.json()).toMatchObject({kind:"MANUAL",state:"SUCCEEDED",decisionId:f.manual.decision});
  } finally { await staff.context.close(); }
});

test("support-only staff cannot enter the payment reader",async ({browser}) => {
  const f=fixture(), staff=await signedIn(browser,f,f.supportOnly);
  try {
    const response=await staff.context.request.get(f.admin+"/api/v1/admin/orders/"+f.shared.order);
    expect(response.status()).toBe(403);
    await staff.page.goto(f.admin+"/orders/"+f.shared.order);
    await expect(staff.page.getByRole("button",{name:/submit refund request/i})).toHaveCount(0);
  } finally {await staff.context.close();}
});

test("an independent finding uses the previous settled decision and only the remaining amount", async ({browser}) => {
  const f=fixture(), actor=await signedIn(browser,f,f.staffB), item=f.supplement;
  try {
    const d=await openRefund(actor.page,f.admin,item,item.ticket);
    await d.getByLabel(/source document id/i).fill(item.document);
    await choose(d,/previous decision/i,new RegExp("^"+item.decision));
    await d.getByLabel(/refund amount/i).fill("90000");
    await d.getByRole("textbox", { name: "Refund reason", exact: true }).fill("Separate verified finding after original settlement");
    const reviewed=actor.page.waitForResponse(r=>r.request().method()==="POST" && r.url().endsWith("/refund-decisions"));
    await d.getByRole("button",{name:"Review decision"}).click();
    const result=await reviewed; expect(result.status()).toBe(200);
    const decision=await result.json();
    expect(decision).toMatchObject({amountVnd:90000,previousId:item.decision});
    expect(decision.id).not.toBe(item.decision);
    await expect(d.getByRole("alert").getByText("A gateway result does not confirm credit to the original payment method.", {exact:true})).toBeVisible();
    const paid=actor.page.waitForResponse(r=>r.request().method()==="POST" && r.url().endsWith("/refunds"));
    await d.getByRole("button",{name:/submit refund request/i}).click();
    const receipt=await paid; expect(receipt.status()).toBe(201);
    expect(await receipt.json()).toMatchObject({decisionId:decision.id,amountVnd:90000,state:"SUCCEEDED"});
    const summary=await actor.context.request.get(`${f.admin}/api/v1/admin/orders/${item.order}/payments/${item.payment}/refund-decisions`);
    expect(await summary.json()).toMatchObject({availableAmountVnd:0,heldAmountVnd:0});
  } finally { await actor.context.close(); }
});

test("a second ticket cannot pay a reversed command again and the earlier refund remains readable", async ({browser}) => {
  const f=fixture(), actor=await signedIn(browser,f,f.staffB), item=f.reversed;
  try {
    await actor.page.goto(`${f.admin}/orders/${encodeURIComponent(item.order)}?ticketId=${item.ticket}`);
    await expect(actor.page.getByRole("heading",{name:new RegExp(item.order)})).toBeVisible();
    await expect(actor.page.getByText(item.tt,{exact:false}).first()).toBeVisible();
    await expect(actor.page.getByRole("button",{name:"Continue fulfillment"})).toHaveCount(0);
    await expect(actor.page.getByRole("button",{name:/^Refund payment #/i})).toHaveCount(0);
    const originalRead=actor.page.waitForResponse(r=>new URL(r.url()).pathname===`/api/v1/admin/refunds/${item.original}` && r.request().method()==="GET");
    await actor.page.getByText("Read original refund",{exact:true}).filter({visible:true}).click();
    expect((await originalRead).status()).toBe(200);
    await expect(actor.page.getByText(/This correction does not confirm bank credit/)).toContainText(item.decision);
    const original=await actor.context.request.get(`${f.admin}/api/v1/admin/refunds/${item.original}`);
    expect(original.status()).toBe(200);
    expect(await original.json()).toMatchObject({id:item.original,decisionId:item.decision,requiresReconciliation:true,
      reversal:{originalRefundId:item.original,amountVnd:50000}});
    const xsrf=(await actor.context.cookies(f.admin)).find(c=>c.name==="thi360_xsrf" || c.name==="XSRF-TOKEN");
    expect(xsrf?.value).toBeTruthy();
    const base=`${f.admin}/api/v1/admin/orders/${item.order}/payments/${item.payment}`;
    const summary=await actor.context.request.get(base+"/refund-decisions");
    expect(summary.status()).toBe(200);const facts=await summary.json();
    expect(facts).toMatchObject({requiresReconciliation:true,availableAmountVnd:0});
    const link=await actor.context.request.post(base+"/refund-decisions",{headers:{origin:f.admin,"x-xsrf-token":xsrf!.value},
      data:{verifiedClaimId:facts.decisions.find((d:{id:string})=>d.id===item.decision).verifiedClaimId,
        ticketId:item.ticket,amountVnd:50000,reason:"Second ticket refers to the original decision"}});
    expect(link.status()).toBe(200);expect((await link.json()).id).toBe(item.decision);
    const reply=await actor.context.request.post(base+"/refunds",{headers:{origin:f.admin,"x-xsrf-token":xsrf!.value,"Idempotency-Key":crypto.randomUUID()},
      data:{kind:"MANUAL",amountVnd:50000,decisionId:item.decision,externalRef:item.external,reason:"Previously recorded receipt",confirmManualSettlement:true}});
    expect(reply.status()).toBe(409);expect(await reply.json()).toMatchObject({code:"REFUND_RECONCILIATION_REQUIRED"});
  } finally { await actor.context.close(); }
});
