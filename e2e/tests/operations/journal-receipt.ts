import { expect, type Page, type Request, type TestInfo } from "@playwright/test";
import {randomUUID} from "node:crypto";
import viMessages from "../../../apps/web-admin/src/messages/vi.json" with {type:"json"};
import enMessages from "../../../apps/web-admin/src/messages/en.json" with {type:"json"};

type Sample={id:string;eventId:string;before:string;after:string};

export async function inspectReceipt(page:Page,info:TestInfo,admin:string,q:Sample,width:320|1280) {
  const lang=width===320?"vi":"en", theme=width===320?"dark":"light", t=(lang==="vi"?viMessages:enMessages).journal;
  await page.setViewportSize({width,height:800});
  await page.context().addCookies([{name:"thi360_locale",value:lang,url:admin},{name:"thi360_theme",value:theme,url:admin}]);
  const api="/api/v1/admin/audit-events", url=admin+api+"/"+q.eventId;
  const original=await page.request.get(url);
  expect(original.status()).toBe(200);
  const row=await original.json();
  expect(row).toMatchObject({id:q.eventId,targetId:q.id,action:"QUESTION.UPDATE",actorType:"USER",outcome:"SUCCESS"});
  const query=new URLSearchParams({targetType:"QUESTION",targetId:q.id,action:row.action,
    from:row.occurredAt,to:row.occurredAt,size:"100",sort:"occurredAt,asc",page:"1"});
  const wire=await page.request.get(admin+api+"?"+query);expect(wire.status()).toBe(200);
  const list=await wire.json();expect(list).toMatchObject({totalItems:104,totalPages:2,page:1});
  expect(list.items.map((r:{id:string})=>r.id)).toContain(q.eventId);
  const png=async (state:string)=>{
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await page.screenshot({path:info.outputPath("journal-"+state+"-"+width+".png")});
  };
  await page.goto(admin+"/audit?"+query);
  await expect(page.locator("html")).toHaveAttribute("lang",lang);
  await expect(page.locator("html")).toHaveAttribute("data-theme",theme);
  const focus=page.locator('[id="event-'+q.eventId+'"]');
  await expect(focus).toBeVisible();
  // "HH:mm:ss dd/MM/yyyy" theo giờ Việt Nam, không kèm GMT, giống nhau ở vi và en.
  const clock=await page.evaluate((stamp)=>{const p=Object.fromEntries(new Intl.DateTimeFormat("en-GB",{
    timeZone:"Asia/Ho_Chi_Minh",year:"numeric",month:"2-digit",day:"2-digit",
    hourCycle:"h23",hour:"2-digit",minute:"2-digit",second:"2-digit",
  }).formatToParts(new Date(stamp)).map(x=>[x.type,x.value]));
    return `${p.hour==="24"?"00":p.hour}:${p.minute}:${p.second} ${p.day}/${p.month}/${p.year}`;},row.occurredAt as string);
  const layout=width===320?"list":"table";
  const results=page.getByRole(layout,{name:t.title,exact:true});
  const item=results.getByRole(width===320?"listitem":"row").filter({has:focus});
  await expect(item).toHaveCount(1);
  await expect(item).not.toContainText(q.id);
  const onList=item.locator("time");
  await expect(onList).toHaveAttribute("datetime",row.occurredAt);
  await expect(onList).toHaveText(clock);
  let release!:()=>void;
  const hold=new Promise<void>(done=>{release=done;});
  await page.route(url,async route=>{
    await hold;await route.fulfill({status:503,contentType:"application/json",body:JSON.stringify({code:"TEMPORARILY_UNAVAILABLE"})});
  },{times:1});
  const firstRequest=page.waitForRequest(r=>r.method()==="GET"&&r.url()===url);
  await focus.focus();await focus.press("Enter");await firstRequest;
  try{
    await expect(page.getByRole("status").filter({hasText:t.loading})).toBeVisible();
    await expect(page.getByText(t.empty,{exact:true})).toHaveCount(0);
    await png("loading");
  }finally{release();}
  await expect(page.getByRole("alert").filter({hasText:t.error})).toBeVisible();
  await expect(page.getByText(t.empty,{exact:true})).toHaveCount(0);await png("error");
  const pages:number[]=[];
  const onRequest=(r:Request)=>{const u=new URL(r.url());if(u.pathname===api && u.searchParams.get("targetId")===q.id)
    pages.push(Number(u.searchParams.get("page")));};
  page.on("request",onRequest);
  try {
    const readback=page.waitForResponse(r=>r.request().method()==="GET"&&r.url()===url);
    const retry=page.getByRole("button",{name:t.retry,exact:true});
    await retry.focus();await retry.press("Enter");expect((await readback).status()).toBe(200);
    const panel=page.getByRole("article").filter({has:page.getByRole("heading",{level:2,name:t.summarySection,exact:true})});
    for(const [name,expected] of [[t.before,q.before],[t.after,q.after],[t.id,q.eventId],[t.actor,t.USER],[t.outcome,t.SUCCESS]] as const)
      await expect(panel.locator("dt").filter({hasText:new RegExp("^"+name+"$")}).locator("+ dd")).toHaveText(new RegExp(expected));
    const detailClock=panel.locator("dl time").first();
    await expect(detailClock).toHaveAttribute("datetime",row.occurredAt);
    await expect(detailClock).toHaveText(clock);
    await expect(panel.getByText("Adjacent fixture receipt",{exact:true})).toHaveCount(0);
    expect(pages.slice(0,2)).toEqual([0,1]);await png("detail");
    await page.keyboard.press("Escape");await expect(focus).toBeFocused();
    await expect(page.getByLabel(t.targetId,{exact:true})).toHaveValue(q.id);
    expect(new URL(page.url()).searchParams.get("page")).toBe("1");
    const unused=randomUUID();const empty=page.waitForResponse(r=>new URL(r.url()).pathname===api&&new URL(r.url()).searchParams.get("targetId")===unused);
    await page.goto(admin+"/audit?"+new URLSearchParams({targetType:"QUESTION",targetId:unused}));
    const response=await empty;expect(response.status()).toBe(200);
    expect(await response.json()).toMatchObject({items:[],totalItems:0});
    const emptyMessage=page.getByRole("status").filter({hasText:t.empty});
    await emptyMessage.scrollIntoViewIfNeeded();
    await expect(emptyMessage).toBeInViewport();
    await expect(page.getByText(t.error,{exact:true})).toHaveCount(0);await png("empty");
    await info.attach("historical-receipt",{contentType:"application/json",body:JSON.stringify({
      event:q.eventId,question:q.id,before:q.before,after:q.after,serverTime:row.occurredAt,display:clock,
      totalItems:list.totalItems,receiptPage:list.page,fieldPages:pages.slice(0,2),lang,theme,width,layout,
      statuses:{injectedRead:503,realRetry:200,emptySearch:200},escapeFocus:true,
    })});
  } finally { page.off("request",onRequest); }
}
