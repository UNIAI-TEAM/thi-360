import {expect,type Browser,type BrowserContext,type TestInfo} from "@playwright/test";
import {tabTo} from "../helpers/learner-read-recovery.mjs";

// Both staff members may read the original queue. Only the creator can still
// read an empty incident. A previously open page must drop its old links.
export async function verifyLastIncidentRemoval(f:{
  browser:Browser;context:BrowserContext;info:TestInfo;origin:string;incidentId:string;
  first:string;second:string;title:string;colleague:{name:string;id:string};password:string;creator:string;
  remove:()=>Promise<string>;
}) {
  const route="/support/incidents/"+f.incidentId, api="/api/v1/admin"+route;
  expect(f.colleague.id).not.toBe(f.creator);
  const peer=await f.browser.newContext({baseURL:f.origin,viewport:{width:1280,height:800},locale:"en"});
  try {
    await peer.addCookies([{name:"thi360_locale",value:"en",url:f.origin}]);
    expect((await peer.request.post("/api/v1/auth/login",{headers:{origin:f.origin},data:{identifier:f.colleague.name,password:f.password}})).status()).toBe(200);
    expect((await (await peer.request.get("/api/v1/me")).json()).id).toBe(f.colleague.id);
    const open=await peer.newPage(), url=f.origin+api;
    const before=open.waitForResponse(r=>r.url()===url && r.status()===200);
    await open.goto(route);
    expect((await (await before).json()).ticketIds).toEqual([f.first]);
    await expect(open.getByRole("heading",{name:f.title})).toBeVisible();
    await expect(open.getByRole("list",{name:"Linked tickets"}).locator(`a[href="/support/${f.first}"]`)).toBeVisible();
    const after=open.waitForResponse(r=>r.url()===url && r.status()===404,{timeout:30000});
    const [unlinked,denied]=await Promise.all([f.remove().then(async id=>{await open.bringToFront();return id;}),after]);
    const main=open.getByRole("main");
    await expect(main.getByRole("alert")).toContainText("Access is unavailable or the record no longer exists.");
    for (const text of [f.title,f.first,f.second,"No results."]) await expect(main).not.toContainText(text);
    await main.screenshot({path:f.info.outputPath("last-link-denied-1280.png")});
    // Losing incident membership does not remove the colleague's right to the ticket itself.
    const original=await peer.request.get("/api/v1/admin/support/tickets/"+f.first);
    expect(original.status()).toBe(200);expect((await original.json()).ticket.ticketId).toBe(f.first);

    const fresh=await f.context.newPage();
    try {
      let entered=false,release!:()=>void;
      const gate=new Promise<void>(resolve=>{release=resolve;});
      await fresh.route(url,async request=>{entered=true;await gate;await request.continue();},{times:1});
      const response=fresh.waitForResponse(r=>r.url()===url && r.request().method()==="GET");
      const area=fresh.getByRole("main");
      try {
        await fresh.goto(route,{waitUntil:"domcontentloaded"});
        await expect.poll(()=>entered).toBe(true);
        await expect(area.getByRole("status").filter({hasText:"Đang tải"})).toBeVisible();
        await expect(area.getByText("Không có kết quả.",{exact:true})).toHaveCount(0);
        await area.screenshot({path:f.info.outputPath("last-link-loading-320.png")});
      } finally { release(); }
      const allowed=await response;expect(allowed.status()).toBe(200);
      expect(await allowed.json()).toMatchObject({incident:{incidentId:f.incidentId,title:f.title},ticketIds:[]});
      await expect(area.getByRole("heading",{name:f.title})).toBeVisible();
      await expect(area.getByText("Không có kết quả.",{exact:true})).toBeVisible();
      await expect(area.locator('a[href^="/support/"]')).toHaveCount(0);
      expect(await fresh.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
      const back=area.getByRole("link",{name:"Về hàng chờ",exact:true});
      await tabTo(fresh,back,60);
      await area.screenshot({path:f.info.outputPath("last-link-empty-320.png")});
      await fresh.keyboard.press("Enter");await expect(fresh).toHaveURL(f.origin+"/support");
      await expect(fresh.getByRole("main").getByRole("heading",{name:"Hàng chờ hỗ trợ"})).toBeVisible();
      await f.info.attach("last-incident-removal",{contentType:"application/json",body:JSON.stringify({
        incidentId:f.incidentId,remainingBefore:[f.first],unlinkTransition:unlinked,creatorStatus:allowed.status(),
        creatorTickets:[],colleagueBefore:200,colleagueAfter:denied.status(),ticketStillReadable:original.status(),
        staleLinksRemoved:true,keyboardReturnedToQueue:true,viewports:[{width:320,locale:"vi"},{width:1280,locale:"en"}]})});
    } finally {await fresh.close();}
  } finally {await peer.close();}
}
