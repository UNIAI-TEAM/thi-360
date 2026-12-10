import {expect, test} from "@playwright/test";
import {mkdir, readFile} from "node:fs/promises";
import {resolve} from "node:path";
import {fileURLToPath} from "node:url";
import {createPlatformApiContext} from "../helpers/platform";
import {captureFilterLayout} from "../helpers/filter-layout";
import {runMaven} from "../helpers/maven-run";

const title = "return from order and attempt journals to their own support tickets and filtered rows";

test(title, async ({page}, info) => {
  if (!process.env.DESK_BROWSER_CASE) {
    // The outer suite has no ticket or queue roles. Let the isolated Java fixture create both.
    test.setTimeout(12 * 60_000);
    const root = fileURLToPath(new URL("../../../", import.meta.url));
    const out = info.outputPath("desk-fixture");
    await mkdir(out, {recursive:true});
    const args = ["-B","-ntp","-Dit.test=DeskBrowserIT#journalReturnsToFilteredSource",
      "test-compile","failsafe:integration-test","failsafe:verify"];
    expect(await runMaven(args, {log:resolve(out,"fixture.log"), limitMs:11 * 60_000,
      env:{...process.env, DESK_BROWSER_STAGE:root, DESK_BROWSER_RESULTS:out, DESK_BROWSER_SCOPE:"journal"}})).toBe(0);
    // Also reject an absent, skipped or undiscovered browser test.
    type Spec = {title:string; tests:{results:{status:string;attachments:{name:string}[]}[]}[]};
    const report:{suites:{specs:Spec[]}[]} = JSON.parse(await readFile(resolve(out,"browser.json"),"utf8"));
    const observed = report.suites.flatMap(s => s.specs).filter(s => s.title === title);
    expect(observed.flatMap(s => s.tests.flatMap(t => t.results.map(r => r.status)))).toEqual(["passed"]);
    const attachments = observed.flatMap(s => s.tests.flatMap(t => t.results.flatMap(r => r.attachments.map(a => a.name))));
    expect(attachments).toEqual(expect.arrayContaining(["order-roundtrip","attempt-roundtrip","order-chain","attempt-chain","attempt-access-change"]));
    return;
  }

  const f:{ticket:string; orderCode:string; attempt:{id:string;grant:string;ticket:string;orderId:string;paymentId:string;paymentEvent:string;grantEvent:string;essay:string}; supervisor:{name:string;id:string}; password:string} =
    JSON.parse(process.env.DESK_BROWSER_CASE);
  const origin = process.env.THI360_ADMIN_URL!;
  expect(new URL(origin).hostname).toBe("localhost");
  const login = await page.request.post("/api/v1/auth/login", {
    headers:{origin}, data:{identifier:f.supervisor.name,password:f.password},
  });
  expect(login.status()).toBe(200);
  expect((await (await page.request.get("/api/v1/me")).json()).id).toBe(f.supervisor.id);
  expect(f.attempt.ticket).not.toBe(f.ticket);
  for (const source of [
    {kind:"order",ticket:f.ticket, key:f.orderCode, path:"/orders/"+f.orderCode, link:"Mở đơn hàng liên quan",filter:"Mã đơn"},
    {kind:"attempt",ticket:f.attempt.ticket, key:f.attempt.id, path:"/attempts/"+f.attempt.id, link:"Mở lượt thi liên quan",filter:"Mã đối tượng"},
  ]) {
    await page.goto("/support?code="+source.ticket);
    const row = page.locator("#ticket-"+source.ticket);
    await row.click();
    await expect(page).toHaveURL(u => u.pathname === "/support/"+source.ticket && u.searchParams.get("code") === source.ticket);
    const ticketUrl = page.url();
    const detail = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/admin"+source.path);
    await page.getByRole("link",{name:source.link}).click();
    const response = await detail;
    expect(response.status()).toBe(200);
    if (source.kind === "attempt") {
      expect(await response.json()).toMatchObject({attemptId:f.attempt.id,grantId:f.attempt.grant});
    }
    await expect(page).toHaveURL(u => u.pathname === source.path && u.searchParams.get("supportTicket") === source.ticket);
    const business = new URL(page.url());
    expect(business.pathname).toBe(source.path);
    expect(business.searchParams.get("supportTicket")).toBe(source.ticket);
    if(source.kind==="attempt"){
      for(const width of [320,1280]){
        await page.setViewportSize({width,height:800});
        const essay=page.getByRole("link",{name:/Mở mục chấm câu/});
        await expect(essay).toHaveCount(1);
        const path="/grading/"+f.attempt.essay;
        await expect(essay).toHaveAttribute("href",path+"?from=attempt");
        const next=page.waitForResponse(r=>new URL(r.url()).pathname==="/api/v1/admin/grading/items/"+f.attempt.essay);
        await essay.focus();await essay.press("Enter");
        const result=await next;expect(result.status()).toBe(200);
        const item=await result.json();expect(item).toMatchObject({itemId:f.attempt.essay,attemptId:f.attempt.id,state:"WAITING"});
        expect(item.answerHtml).toContain("Desk essay receipt");
        for(const key of ["userId","username","userFullName","userEmail","supportTicket"]) expect(item).not.toHaveProperty(key);
        const back=page.getByRole("link",{name:"Quay lại chi tiết lượt thi",exact:true});
        await expect(back).toHaveAttribute("href",source.path+"#essay-"+f.attempt.essay);
        await expect(page.getByText("Chế độ chỉ xem",{exact:true})).toBeVisible();
        expect(await page.evaluate(()=>document.referrer)).not.toContain(source.ticket);
        expect(page.url()).not.toContain(source.ticket);
        await back.scrollIntoViewIfNeeded();
        await page.screenshot({path:info.outputPath("essay-grading-"+width+".png")});
        if(width===320) await back.press("Enter"); else await page.goBack();
        await expect(essay).toBeFocused();
        await expect(page).toHaveURL(u=>u.pathname===business.pathname && u.search===business.search);
        await expect(page.getByRole("link",{name:"Hồ sơ hỗ trợ",exact:true})).toBeVisible();
        await info.attach("essay-return-"+width,{contentType:"application/json",body:JSON.stringify({
          width,attempt:f.attempt.id,item:item.itemId,ticket:source.ticket,queue:business.searchParams.get("queue"),
          readStatus:result.status(),state:item.state,readOnly:true,returnMode:width===320?"link":"browserBack",focus:true,
        })});
      }
    }
    await page.locator('a[href^="/audit?"]').click();
    await expect(page.getByRole("textbox",{name:source.filter,exact:true})).toHaveValue(source.key);
    const journal = new URL(page.url());
    if(source.kind==="order")await captureFilterLayout(page,info,"audit",[320,800,801,1280]);
    if (source.kind === "attempt") expect(journal.searchParams.get("targetType")).toBe("ATTEMPT");
    await page.getByRole("link",{name:"Quay lại",exact:true}).click({timeout:10_000});
    await expect(page).toHaveURL(business.href);
    await page.getByRole("link",{name:"Hồ sơ hỗ trợ",exact:true}).click();
    await expect(page).toHaveURL(ticketUrl);
    await page.getByRole("link",{name:"Về hàng chờ",exact:true}).click();
    await expect(row).toBeFocused();
    expect(new URL(page.url()).searchParams.get("code")).toBe(source.ticket);
    expect(new URL(page.url()).hash).toBe("#ticket-"+source.ticket);
    await info.attach(source.kind+"-roundtrip", {contentType:"application/json",body:JSON.stringify({
      ticket:source.ticket, key:source.key, path:business.pathname+business.search, journal:journal.search,
      returnedRow:new URL(page.url()).hash, ...(source.kind==="attempt" ? {grant:f.attempt.grant} : {}),
    })});
  }

  for (const branch of [
    {kind:"order",type:"PAYMENT",source:f.attempt.paymentId,event:f.attempt.paymentEvent,path:"/orders/"+f.orderCode,id:f.attempt.orderId},
    {kind:"attempt",type:"GRANT",source:f.attempt.grant,event:f.attempt.grantEvent,path:"/attempts/"+f.attempt.id,id:f.attempt.id},
  ]) {
    const filter = new URLSearchParams({targetType:branch.type,targetId:branch.source});
    await page.goto("/audit?"+filter);
    const eventRow = page.locator("#event-"+branch.event);
    await eventRow.click();
    await page.getByRole("link",{name:"Chuỗi truy vết",exact:true}).click();
    await expect(page).toHaveURL(u => u.pathname === "/audit/trace" && u.searchParams.get("eventId") === branch.event);
    const trace = page.url();
    const dest = page.locator('li').filter({has:page.locator('a[href="'+branch.path+'"]')}).filter({hasText:branch.id})
      .locator('a[href="'+branch.path+'"]').first();
    await expect(dest).toHaveAccessibleName("Mở đối tượng");
    const detail = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/admin"+branch.path);
    await dest.click();
    const read = await detail;
    expect(read.status()).toBe(200);
    expect(await read.json()).toMatchObject(branch.kind==="order" ? {orderId:branch.id,code:f.orderCode} : {attemptId:branch.id,grantId:f.attempt.grant});
    await page.goBack();
    await expect(page).toHaveURL(trace);
    await expect(dest).toBeFocused();
    await page.getByRole("link",{name:"Chi tiết sự kiện",exact:true}).click();
    await expect(page).toHaveURL(u => u.pathname === "/audit/events/"+branch.event);
    await page.getByRole("link",{name:"Danh sách nhật ký",exact:true}).click();
    await expect(eventRow).toBeFocused();
    const list=new URL(page.url());
    expect(list.hash).toBe("#event-"+branch.event);
    expect(list.searchParams.get("targetId")).toBe(branch.source);
    expect(list.searchParams.get("targetType")).toBe(branch.type);
    await info.attach(branch.kind+"-chain",{contentType:"application/json",body:JSON.stringify({
      eventId:branch.event, targetId:branch.id, path:branch.path, returnedRow:list.hash, filters:filter.toString(),
    })});
  }

  // Use the same viewer and committed grant as the visible attempt journey above.
  const tracePath="/audit/trace?"+new URLSearchParams({eventId:f.attempt.grantEvent,direction:"FORWARD"});
  const chainPath="/api/v1/admin/audit-events/"+f.attempt.grantEvent+"/chain?direction=FORWARD";
  const attemptPath="/attempts/"+f.attempt.id;
  const attemptLink=page.locator('a[href="'+attemptPath+'"]').first();
  await page.goto(tracePath);
  await expect(attemptLink).toBeVisible();
  const initial=await page.request.get(chainPath);
  expect(initial.status()).toBe(200);
  expect(await initial.text()).toContain(f.attempt.id);
  const {api:manager,xsrf}=await createPlatformApiContext();
  const grants="/api/v1/admin/users/"+f.supervisor.id+"/permissions";
  const setDirect=(permissionCodes:string[])=>manager.put(grants,{headers:{origin,"x-xsrf-token":xsrf},
    data:{permissionCodes,reason:"Desk journal fixture: verify the scope of an open grant"}});
  try {
    const prior=await manager.get(grants);
    expect(prior.status()).toBe(200);
    expect((await prior.json()).permissions.map((p:{permissionCode:string})=>p.permissionCode)).toEqual(["ATTEMPT.VIEW"]);
    try {
      expect((await setDirect([])).ok()).toBe(true);
      const session=await page.request.get("/api/v1/me");
      expect(session.status()).toBe(200);
      const me=await session.json();
      expect(me.id).toBe(f.supervisor.id);
      expect(me.permissions).toEqual(expect.arrayContaining(["AUDIT.VIEW","ORDER.VIEW"]));
      expect(me.permissions).not.toContain("ATTEMPT.VIEW");
      await expect(attemptLink).toHaveCount(0,{timeout:35_000});
      await expect(page.getByText("Bị giới hạn",{exact:true}).first()).toBeVisible();
      expect(await page.content()).not.toContain(f.attempt.id);

      const fresh=await page.context().newPage();
      try {
        await fresh.goto(tracePath);
        await expect(fresh.getByText("Bị giới hạn",{exact:true}).first()).toBeVisible();
        await expect(fresh.locator('a[href="'+attemptPath+'"]')).toHaveCount(0);
        expect(await fresh.content()).not.toContain(f.attempt.id);
        expect(new URL(fresh.url()).searchParams.get("eventId")).toBe(f.attempt.grantEvent);
      } finally { await fresh.close(); }
      const chain=await page.request.get(chainPath);
      expect(chain.status()).toBe(200);
      const payload=await chain.text();
      expect(payload).toContain('"RESTRICTED"');
      expect(payload).not.toContain(f.attempt.id);
      const attempt=await page.request.get("/api/v1/admin"+attemptPath);
      expect(attempt.status()).toBe(403);
      const order=await page.request.get("/api/v1/admin/orders/"+f.orderCode);
      expect(order.status()).toBe(200);
      expect(await order.json()).toMatchObject({orderId:f.attempt.orderId});
      await info.attach("attempt-access-change",{contentType:"application/json",body:JSON.stringify({
        viewer:f.supervisor.id,event:f.attempt.grantEvent,attempt:f.attempt.id,order:f.attempt.orderId,
        beforeChain:initial.status(),afterChain:chain.status(),afterAttempt:attempt.status(),afterOrder:order.status(),
        removed:"ATTEMPT.VIEW",retained:["AUDIT.VIEW","ORDER.VIEW"],liveAndReopenedRestricted:true,
      })});
    } finally { expect((await setDirect(["ATTEMPT.VIEW"])).ok()).toBe(true); }
  } finally { await manager.dispose(); }
});
