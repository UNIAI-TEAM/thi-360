import assert from "node:assert/strict";
import {spawn} from "node:child_process";
import {once} from "node:events";
import {open, readFile, writeFile} from "node:fs/promises";
import {createServer} from "node:net";
import {resolve, join} from "node:path";
import {chromium, expect} from "@playwright/test";
import {readRecovery, tabTo} from "./learner-read-recovery.mjs";
import {waitForNext} from "./next-ready.mjs";
import {checkClosedIntake} from "./learner-intake-recovery.mjs";

const backend = new URL(process.env.SUPPORT_FILTER_BACKEND);
assert.ok(backend.protocol === "http:" && backend.hostname === "127.0.0.1" && backend.port);
const {owner, peer, password, ticket, other} = JSON.parse(process.env.SUPPORT_FILTER_ACCOUNTS);
assert.notEqual(owner, peer); assert.notEqual(ticket, other);
const out = process.env.SUPPORT_FILTER_BROWSER_OUTPUT;
const app = resolve("apps/web-student");
const port = 39362, origin = "http://localhost:" + port;
const buildId = (await readFile(join(app,".next/BUILD_ID"),"utf8")).trim();
const socket = createServer(); socket.listen(port,"localhost"); await once(socket,"listening");
await new Promise(r=>socket.close(r));
const log = await open(join(out,"student.log"),"wx");
const env = {...process.env, THI360_WEB_URL:origin, THI360_API_URL:backend.origin, NEXT_TELEMETRY_DISABLED:"1"};
delete env.SUPPORT_FILTER_ACCOUNTS;
const server = spawn(process.execPath, ["node_modules/next/dist/bin/next","start","-H","localhost","-p",String(port)],
  {cwd:app,env,stdio:["ignore",log.fd,log.fd],windowsHide:true});
let browser;
const viewports=[];
try {
  await waitForNext(server,origin);
  browser=await chromium.launch();
  async function login(ctx, name) {
    const auth=await ctx.request.post(origin+"/api/v1/auth/login",{headers:{origin},data:{identifier:name,password},maxRedirects:0});
    assert.equal(auth.status(),200,"learner login");
    const me=await ctx.request.get(origin+"/api/v1/me");assert.equal(me.status(),200);
    const who=await me.json();assert.equal(who.access,"EXAM");assert.equal(who.username,name);
    return who.id;
  }
  let ownerId;
  for (const [width,locale] of [[320,"vi"],[1280,"en"]]) {
    const ctx=await browser.newContext({viewport:{width,height:800},timezoneId:"UTC",locale});
    try {
      await ctx.addCookies([{name:"thi360_locale",value:locale,url:origin}]);
      ownerId=await login(ctx,owner);
      const page=await ctx.newPage(); page.setDefaultTimeout(30000);
      const rows=page.locator('li[id^="request-"]');
      const list="/api/v1/me/support/tickets";
      const responseFor=(state)=>page.waitForResponse(r=>{
        const u=new URL(r.url());
        return u.origin===origin && u.pathname===list && u.searchParams.get("state")===state && !u.searchParams.has("cursor");
      });
      await page.goto(origin+"/account/support");
      await expect(rows).toHaveCount(30,{timeout:30000});
      assert.equal(await page.locator("#request-"+ticket).count(),0);
      const labels=JSON.parse(await readFile(join(app,"src/messages",locale+".json"),"utf8")).supportFlow;
      const filter=page.getByRole("group",{name:labels.filter,exact:true});
      const option=state=>filter.getByRole("button",{name:labels[state],exact:true});
      const selected=async state=>{
        await expect(filter.getByRole("button",{pressed:true})).toHaveCount(1);
        await expect(option(state)).toHaveAttribute("aria-pressed","true");
      };
      const select=async(state,key)=>{
        await tabTo(page,option(state));
        await page.keyboard.press(key);
        await selected(state);
      };
      await selected("all");
      const link=page.getByRole("link",{name:"Fixture description · "+ticket,exact:true});
      const common={page,labels,width,out};
      const listRecovery=await readRecovery({...common,screen:"HT-01",
        match:u=>u.origin===origin && u.pathname===list && u.searchParams.get("state")==="RESOLVED" && !u.searchParams.has("cursor"),
        open:()=>select("RESOLVED","Space"),
        verify:async payload=>{
          assert.deepEqual(payload.items.map(x=>x.ticketId),[ticket]);assert.equal(payload.nextCursor,null);
          assert.equal(payload.items[0].shortTitle,"Fixture description");
          await expect(link).toBeVisible();await expect(rows).toHaveCount(1);
          return {ticketMatched:true,openingTitleMatched:true};
        }});
      await tabTo(page,link);
      const detailRecovery=await readRecovery({...common,screen:"HT-03",
        match:u=>u.origin===origin && u.pathname===list+"/"+ticket,
        open:()=>page.keyboard.press("Enter"),
        verify:async payload=>{
          assert.equal(payload.ticketId,ticket);
          await expect(page.getByRole("heading",{name:new RegExp(ticket)})).toBeVisible();
          return {ticketMatched:true};
        }});
      const back=page.locator('a[href^="/account/support?state=RESOLVED#request-"]');
      await tabTo(page,back);await page.keyboard.press("Enter");await expect(link).toBeFocused({timeout:30000});
      await selected("RESOLVED");
      const [empty]=await Promise.all([responseFor("IN_PROGRESS"),select("IN_PROGRESS","Enter")]);
      assert.equal(empty.status(),200);assert.deepEqual((await empty.json()).items,[]);
      const clear=page.getByRole("link",{name:labels.clearFilter,exact:true});
      await expect(clear).toBeVisible();await expect(rows).toHaveCount(0);
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),"horizontal overflow");
      await tabTo(page,clear);await page.screenshot({path:join(out,"empty-"+width+".png")});await page.keyboard.press("Enter");
      await expect(rows).toHaveCount(30,{timeout:30000});await selected("all");
      const intake=await checkClosedIntake({...common,origin});
      viewports.push({width,locale,firstPage:30,filtered:1,empty:0,cleared:30,focusRestored:true,
        keyboardFilter:{resolved:"Tab + Space",inProgress:"Tab + Enter",clear:"Tab + Enter",exclusiveSelection:true},
        recovery:[listRecovery,detailRecovery],intake});
    } finally {await ctx.close();}
  }
  const peerCtx=await browser.newContext();
  try {
    assert.notEqual(await login(peerCtx,peer),ownerId);
    const r=await peerCtx.request.get(origin+"/api/v1/me/support/tickets?state=RESOLVED");
    assert.equal(r.status(),200);assert.deepEqual((await r.json()).items.map(x=>x.ticketId),[other]);
  } finally {await peerCtx.close();}
  await writeFile(join(out,"learner-browser.json"),JSON.stringify({buildId,browser:browser.version(),ticket,other,viewports},null,2),{flag:"wx"});
} finally {
  try {if(browser) await browser.close();} finally {server.kill();await log.close();}
}
