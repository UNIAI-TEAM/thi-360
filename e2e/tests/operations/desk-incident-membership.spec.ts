import { expect, test, type Page } from "@playwright/test";
import { verifyLastIncidentRemoval } from "./desk-last-incident-removal";

if (process.env.DESK_BROWSER_CASE) test("group two learners' tickets, then remove only the second at 320px", async ({ browser }, info) => {
  const fixture: {
    incident: {first:string; second:string; ownerA:string; ownerB:string};
    supervisor:{name:string; id:string}; first:{name:string; id:string}; second:{name:string; id:string}; password:string
  } = JSON.parse(process.env.DESK_BROWSER_CASE!);
  const origin = process.env.THI360_ADMIN_URL!;
  expect(new URL(origin).hostname).toBe("localhost");
  const {first,second,ownerA,ownerB} = fixture.incident;
  expect(first).not.toBe(second); expect(ownerA).not.toBe(ownerB);
  const context = await browser.newContext({baseURL:origin,viewport:{width:320,height:800}});
  const other = await browser.newContext({baseURL:origin,viewport:{width:320,height:800}});
  const title = "Hai hồ sơ độc lập " + first.slice(-8);
  const reasons = ["Cùng lần gián đoạn A", "Cùng lần gián đoạn B", "Đã đối chiếu: nguyên nhân B khác"];
  const api = "/api/v1/admin/support";
  const changed = (page: Page, path: string) => page.waitForResponse(r =>
    new URL(r.url()).pathname === api+path && r.request().method() === "POST");
  try {
    for (const [session,who] of [[context,fixture.supervisor],[other,fixture.second]] as const) {
      const login = await session.request.post("/api/v1/auth/login",{headers:{origin},data:{identifier:who.name,password:fixture.password}});
      expect(login.status()).toBe(200);
      expect((await (await session.request.get("/api/v1/me")).json()).id).toBe(who.id);
    }
    const page=await context.newPage(), dialog=page.getByRole("dialog");
    const action=async(ticket:string, label:"Liên kết sự cố"|"Gỡ liên kết sự cố", reason:string, incident:string, prefilled=false) => {
      if (!prefilled) {
        const incidentsReady = label === "Liên kết sự cố"
          ? page.waitForResponse(r => new URL(r.url()).pathname === api+"/incidents" && r.request().method() === "GET" && r.status() === 200)
          : null;
        await page.goto("/support/"+ticket);
        await incidentsReady;
        await page.getByRole("button",{name:"Thêm",exact:true}).click();
        await page.getByRole("menuitem",{name:label,exact:true}).click();
        if (label === "Liên kết sự cố") {
          await dialog.getByRole("combobox",{name:"Chọn sự cố",exact:true}).click();
          await page.getByRole("option",{name:title}).click();
        }
      }
      await expect(dialog.getByRole("combobox",{name:"Chọn sự cố",exact:true})).toContainText(title);
      const confirm=dialog.getByRole("button",{name:"Xác nhận",exact:true});
      await expect(confirm).toBeDisabled();
      await dialog.getByLabel("Lý do").fill(reason);
      const [response] = await Promise.all([changed(page,"/tickets/"+ticket+"/incident-links"),confirm.click()]);
      expect(response.status()).toBe(200);
      expect(response.request().postDataJSON()?.incidentId).toBe(incident);
      const {transitionId}=await response.json(); expect(transitionId).toMatch(/^[0-9a-f-]{36}$/i);
      await expect(dialog).toHaveCount(0);
      return transitionId as string;
    };
    await page.goto("/support/"+first);
    await page.getByRole("button",{name:"Thêm",exact:true}).click();
    await page.getByRole("menuitem",{name:"Tạo sự cố",exact:true}).click();
    await dialog.getByLabel("Tên sự cố").fill(title);
    const [created]=await Promise.all([changed(page,"/incidents"),dialog.getByRole("button",{name:"Xác nhận",exact:true}).click()]);
    expect(created.status()).toBe(200);
    const {incidentId}=await created.json(); expect(incidentId).toMatch(/^[0-9a-f-]{36}$/i);
    const firstLink=await action(first,"Liên kết sự cố",reasons[0]!,incidentId,true);
    const secondLink=await action(second,"Liên kết sự cố",reasons[1]!,incidentId);
    const path="/support/incidents/"+incidentId;
    const incidentLink=page.locator(`a[href="${path}"]`).first();
    await expect(incidentLink).toContainText(title);
    await incidentLink.click();
    await expect(page).toHaveURL(origin+path);
    await expect(page.getByRole("heading",{name:title})).toBeVisible();
    const linkedList=page.getByRole("list",{name:"Phiếu liên kết"});
    for (const id of [first,second]) await expect(linkedList.locator(`a[href="/support/${id}"]`)).toBeVisible();
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
    await page.screenshot({path:info.outputPath("incident-320.png")});
    const foreign=await other.newPage(); await foreign.goto(path);
    await expect(foreign.getByRole("alert").filter({hasText:"Không còn quyền đọc"})).toBeVisible();
    expect((await other.request.get(api+"/incidents/"+incidentId)).status()).toBe(404);
    for (const secret of [first,second,title]) await expect(foreign.locator("main")).not.toContainText(secret);
    const removed=await action(second,"Gỡ liên kết sự cố",reasons[2]!,incidentId);
    await page.goto(path); await expect(page.locator('header[data-slot="detail-header"]').getByRole("heading",{name:title})).toBeVisible();
    await expect(linkedList.locator(`a[href="/support/${first}"]`)).toBeVisible();
    await expect(page.locator(`a[href="/support/${second}"]`)).toHaveCount(0);
    const history=async(ticket:string)=>{
      const r=await context.request.get(api+"/tickets/"+ticket+"/history");expect(r.status()).toBe(200);
      return (await r.json()).items as {transitionId:string;reason?:string;incidentId?:string}[];
    };
    const a=(await history(first)).filter(x=>x.incidentId===incidentId);
    const b=(await history(second)).filter(x=>x.incidentId===incidentId);
    expect(a.map(x=>x.transitionId)).toEqual([firstLink]);
    expect(a[0]?.reason).toBe(reasons[0]);
    expect(b.map(x=>x.transitionId).sort()).toEqual([secondLink,removed].sort());
    expect(b.map(x=>x.reason).sort()).toEqual(reasons.slice(1).sort());
    for (const [id,owner] of [[first,ownerA],[second,ownerB]] as const) {
      const r=await context.request.get(api+"/tickets/"+id);expect(r.status()).toBe(200);
      expect((await r.json()).ownerId).toBe(owner);
    }
    await info.attach("incident-membership",{contentType:"application/json",
      body:Buffer.from(JSON.stringify({incidentId,first,second,ownerA,ownerB,firstLink,secondLink,removed,remaining:[first],width:320}))});
    await verifyLastIncidentRemoval({browser,context,info,origin,incidentId,first,second,title,
      colleague:fixture.first,password:fixture.password,creator:fixture.supervisor.id,
      remove:()=>action(first,"Gỡ liên kết sự cố","Đã đối chiếu xong hồ sơ cuối",incidentId)});
  } finally { await context.close(); await other.close(); }
});
