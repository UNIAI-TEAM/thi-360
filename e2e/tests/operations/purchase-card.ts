import { expect, type BrowserContext } from "@playwright/test";
import { access, rename, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { randomUUID } from "node:crypto";
import { WEB_URL } from "../helpers/editor-qa";

// The owning Java fixture consumes the same buyer's two grants only after the first card is visible.
export async function checkDepletedCard(context: BrowserContext) {
  const entitlement = process.env.EXAM_CARD_ENTITLEMENT, box = process.env.EXAM_BOX;
  if (!entitlement || !box) throw new Error("Missing P3-1 purchase fixture");
  const page = await context.newPage();
  await page.setViewportSize({width:320,height:800});
  try {
    async function card(count:number, minutes:number, left:number) {
      const data = page.waitForResponse(r=>r.request().method()==="GET" && new URL(r.url()).pathname==="/api/v1/me/exams");
      await page.goto(WEB_URL+"/home");
      const reply=await data; expect(reply.status()).toBe(200);
      const item=(await reply.json()).items.find((i:{entitlementId:string})=>i.entitlementId===entitlement);
      expect(item).toMatchObject({attemptsLeft:left,questionCount:{min:count,max:count},durationMinutes:{min:minutes,max:minutes}});
      const tile=page.getByRole("article").filter({has:page.getByRole("heading",{name:item.name,exact:true})});
      // MyExamCard (UNI-3078) merges format, optional scope, question count, and duration into one `·`-separated line.
      await expect(tile.getByText(new RegExp("(?:^|·\\s)"+count+" questions · "+minutes+" minutes per attempt$"))).toBeVisible();
      await expect(tile.getByText("Remaining attempts",{exact:false})).toHaveText(new RegExp("Remaining attempts\\s*"+left+"$"));
      const start=tile.locator('a[href="/prepare/'+entitlement+'"]');
      if(left) await expect(start).toBeVisible();
      else { await expect(tile.getByText("No attempts left",{exact:true})).toBeVisible(); await expect(start).toHaveCount(0); }
      return {questions:count,minutes,left,state:item.state};
    }
    const before=await card(48,60,2);
    await writeFile(join(box,"available-card.tmp"),JSON.stringify({entitlement,before}),{flag:"wx"});
    await rename(join(box,"available-card.tmp"),join(box,"available-card.json"));
    await expect.poll(async()=>access(join(box,"both-used")).then(()=>true,()=>false),{timeout:20_000}).toBe(true);
    const after=await card(50,75,0);
    const url="/api/v1/me/entitlements/"+entitlement+"/prepare";
    const data=page.waitForResponse(r=>r.request().method()==="GET" && new URL(r.url()).pathname===url);
    await page.goto(WEB_URL+"/prepare/"+entitlement);
    const reply=await data; expect(reply.status()).toBe(200);
    const prep=await reply.json();
    expect(prep.attemptsLeft).toBe(0);
    expect(prep.preparationToken??null).toBeNull();
    expect(prep.afterStartChoices?.[0]?.options??[]).toEqual([]);
    await expect(page.getByRole("alert").filter({hasText:"You have used all attempts for this exam."})).toBeVisible();
    await expect(page.getByRole("button",{name:"Start exam",exact:true})).toBeDisabled();
    await expect(page.getByRole("radio")).toHaveCount(0);
    const xsrf=(await context.cookies(WEB_URL)).find(c=>["thi360_xsrf","XSRF-TOKEN"].includes(c.name));
    expect(xsrf?.value).toBeTruthy();
    const denied=await context.request.post(WEB_URL+"/api/v1/me/attempts",{
      headers:{origin:WEB_URL,"X-XSRF-TOKEN":xsrf!.value,"Idempotency-Key":randomUUID()},data:{entitlementId:entitlement},
    });
    expect(denied.status()).toBe(409);
    const {code}=await denied.json();expect(code).toBe("NO_ATTEMPTS_LEFT");
    await writeFile(join(box,"depleted-card.json"),JSON.stringify({entitlement,before,after,prepare:reply.status(),start:denied.status(),code,width:320}),{flag:"wx"});
  } finally {await page.close();}
}
