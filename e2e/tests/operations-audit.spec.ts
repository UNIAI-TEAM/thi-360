import { readFileSync } from "node:fs";
import { expect, test, request, type Page } from "@playwright/test";
import viMessages from "../../apps/web-admin/src/messages/vi.json" with { type: "json" };
import enMessages from "../../apps/web-admin/src/messages/en.json" with { type: "json" };
import { createPlatformApiContext } from "./helpers/platform";
import {checkSpokenReturn} from "./helpers/journal-reader/run";
import {inspectReceipt} from "./operations/journal-receipt";
import type { components } from "../../packages/api-client/src/schema";

const admin = process.env.THI360_ADMIN_URL ?? "http://localhost:3001";
type Cases = {
  payments: [
    { code: string; paymentId: string; eventId: string; from: string; to: string },
    { code: string; paymentId: string; eventId: string },
  ];
  question: { id: string; eventId: string; before: string; after: string };
  chain: Array<{
    eventId: string;
    direction: "FORWARD" | "REVERSE";
    relation: string;
    target: string;
    evidenceOccurredAt?:string;
    steps?:Array<{target:string;relation:string;evidenceOccurredAt?:string}>;
  }>;
  terminal: Array<{
    eventId: string;
    direction: "FORWARD" | "REVERSE";
    label: string;
    concealed: string;
    storageState: string;
  }>;
  revoke: {
    userId: string;
    storageState: string;
    eventId: string;
    traceId: string;
    restoreDirectPermissions: string[];
  };
};
function cases(): Cases {
  if(process.env.JOURNAL_OWNER_PID && process.env.JOURNAL_INLINE_CASES)return JSON.parse(process.env.JOURNAL_INLINE_CASES);
  const file = process.env.THI360_AUDIT_CASES;
  if (!file)
    throw new Error(
      "Provision isolated JOURNAL fixtures and set THI360_AUDIT_CASES.",
    );
  return JSON.parse(readFileSync(file, "utf8"));
}
async function authenticated(){
  if(!process.env.JOURNAL_OWNER_PID)return createPlatformApiContext();
  const state=JSON.parse(process.env.JOURNAL_VIEWER_STATE!);
  const api=await request.newContext({baseURL:admin,storageState:state});
  const cookie=(await api.storageState()).cookies.find(v=>v.name==="thi360_xsrf");
  if(!cookie)throw Error("Missing ordinary XSRF cookie");
  return {api,xsrf:decodeURIComponent(cookie.value)};
}
async function platform(page: Page) {
  const { api } = await authenticated();
  try {
    await page.context().addCookies((await api.storageState()).cookies);
  } finally {
    await api.dispose();
  }
}
test("invalid page size leaves the direct filters editable", async ({
  page,
}) => {
  await platform(page);
  await page.goto(admin + "/audit?size=101");
  await expect(
    page.getByText("Bộ lọc không hợp lệ", { exact: true }),
  ).toBeVisible();
  await expect(page.getByRole("button", { name: "Tra cứu" })).toBeEnabled();
});

// These scenarios consume the private service fixture batch registered by its owner.
if (process.env.THI360_JOURNAL_SUITE === "provisioned") {
  if (process.env.JOURNAL_PHASE==="detail") for (const width of [320,1280] as const)
    test("historical receipt survives retry at "+width, async ({page},info)=>{
      await platform(page);
      await inspectReceipt(page,info,admin,cases().question,width);
    });
  for (const width of [320, 1280])
    test(
      "direct archive lookup, keyboard detail and return at " + width,
      async ({ page }, info) => {
        await platform(page);
        await page.setViewportSize({ width, height: 800 });
        const fixtures = cases().payments;
        const archived = fixtures[0];
        expect(archived.from).toBeTruthy();
        expect(archived.to).toBeTruthy();
        const hot = await page.request.get(
          admin +
            "/api/v1/admin/audit-events?" +
            new URLSearchParams({
              targetType: "PAYMENT",
              targetId: archived.code,
            }),
        );
        expect(hot.status()).toBe(200);
        expect((await hot.json()).totalItems).toBe(0);
        const requests: string[] = [];
        page.on("request", (r) => requests.push(r.url()));
        for (const fixture of fixtures) {
          const { code, eventId } = fixture;
          const search = new URLSearchParams({
            targetType: "PAYMENT",
            targetId: code,
            ...(fixture === archived
              ? { from: archived.from, to: archived.to }
              : {}),
          });
          const wire = await page.request.get(
            admin + "/api/v1/admin/audit-events?" + search,
          );
          expect(wire.status()).toBe(200);
          const payload: components["schemas"]["PageResponseAuditEventResponse"] =
            await wire.json();
          expect(payload.items.map((r) => r.id)).toEqual([eventId]);
          expect(payload.totalItems).toBe(1);
          requests.length = 0;
          await page.goto(admin + "/audit?" + search);
          const link = page.locator('a[id="event-' + eventId + '"]');
          await expect(link).toBeVisible();
          const frame=page.getByRole(width===320?"list":"table",{name:"Nhật ký",exact:true});
          const direct=frame.getByRole(width===320?"listitem":"row").filter({has:link});
          await expect(page.getByLabel("Mã đối tượng", { exact: true })).toHaveValue(code);
          expect(payload.items[0]?.targetId).toBe(fixture.paymentId);
          await expect(direct).toContainText(code);
          await expect(direct).not.toContainText(fixture.paymentId);
          await expect(direct.locator("time")).toHaveAttribute("datetime",payload.items[0]!.occurredAt);
          expect(
            await page.evaluate(() => document.documentElement.scrollWidth),
          ).toBeLessThanOrEqual(width);
          await page.screenshot({
            path: info.outputPath(code + "-" + width + ".png"),
          });
          await link.focus();
          await link.press("Enter");
          await expect(page).toHaveURL(new RegExp("/audit/events/" + eventId));
          await expect(
            page.getByRole("heading", { level: 2, name: "Thông tin sự kiện" }),
          ).toBeVisible();
          const detail=await page.request.get(admin+"/api/v1/admin/audit-events/"+eventId);
          expect(detail.status()).toBe(200);
          const {traceId}=await detail.json();
          if(traceId){
            await page.context().grantPermissions(["clipboard-read","clipboard-write"],{origin:admin});
            await page.getByRole("button",{name:"Sao chép mã liên kết",exact:true}).click();
            expect(await page.evaluate(()=>navigator.clipboard.readText())).toBe(traceId);
          }
          expect(requests.some((url) => url.includes("/chain"))).toBe(false);
          await page.keyboard.press("Escape");
          await expect(link).toBeFocused();
          await expect(
            page.getByLabel("Mã đối tượng", { exact: true }),
          ).toHaveValue(code);
          if(width===320 && fixture===archived && process.env.JOURNAL_SPEECH==="1"){
            await checkSpokenReturn(page.context(),new URL(admin),search.toString(),eventId);
          }
        }
      },
    );
  test("six legacy filter boundaries match the server", async ({ page }) => {
    await platform(page);
    const id = cases().question.eventId;
    const resp = await page.request.get(
      admin + "/api/v1/admin/audit-events/" + id,
    );
    expect(resp.status()).toBe(200);
    const row: components["schemas"]["AuditEventSummary"] = await resp.json();
    for (const val of [
      row.targetId,
      row.targetType,
      row.actorId,
      row.action,
      row.occurredAt,
    ])
      expect(val).toBeTruthy();
    const filters = new URLSearchParams({
      targetType: row.targetType!,
      targetId: row.targetId!,
      actorId: row.actorId!,
      action: row.action!,
      from: row.occurredAt!,
      to: row.occurredAt!,
    });
    const res = await page.request.get(
      admin + "/api/v1/admin/audit-events?" + filters,
    );
    expect(res.status()).toBe(200);
    const direct: components["schemas"]["PageResponseAuditEventResponse"] =
      await res.json();
    expect(direct.items.map((v) => v.id)).toContain(id);
    await page.goto(admin + "/audit?" + filters);
    await expect(page.locator('a[id^="event-"]')).toHaveCount(
      direct.items.length,
    );
    for (const v of direct.items)
      await expect(page.locator('[id="event-' + v.id + '"]')).toBeVisible();
  });
  test("question versions open the historical event", async ({ page }) => {
    await platform(page);
    const q = cases().question;
    await page.goto(admin + "/questions/" + q.id + "/versions");
    await page.locator('a[href^="/audit?"]').click();
    await page.locator('[id="event-' + q.eventId + '"]').click();
    for (const [name, v] of [
      ["Phiên bản trước", q.before],
      ["Phiên bản sau", q.after],
    ] as const)
      await expect(
        page.locator("dt").filter({ hasText: name }).locator("+ dd code"),
      ).toHaveText(String(v));
  });
  test("both directions show the provisioned receipt and compensation edges", async ({
    page,
  }, info) => {
    await platform(page);
    const rows = cases().chain;
    expect(new Set(rows.map((v) => v.direction)).size).toBe(2);
    const observed = [];
    for (const [i,r] of rows.entries()) {
      const width = i % 2 === 0 ? 320 : 1280;
      const locale = width === 320 ? "vi" : "en";
      await page.setViewportSize({width,height:800});
      await page.context().addCookies([{name:"thi360_locale",value:locale,url:admin},
        {name:"thi360_theme",value:width===320?"dark":"light",url:admin}]);
      await page.goto(
        admin +
          "/audit/trace?" +
          new URLSearchParams({ eventId: r.eventId, direction: r.direction }),
      );
      const steps=r.steps??[r];
      const traceMessages=(locale==="vi"?viMessages:enMessages).journal;
      const relationTitles=traceMessages.traceRelationTitles as Record<string,string>;
      const actionTitles=traceMessages.actions as Record<string,unknown>;
      for(const [index,step] of steps.entries()){
        const actionLabel=actionTitles[step.relation];
        const expectedTitle=relationTitles[step.relation] ?? (typeof actionLabel==="string" ? actionLabel : step.relation);
        const edge=page.locator("li").filter({has:page.getByRole("heading",{name:expectedTitle,exact:true})}).filter({has:page.getByText(step.target,{exact:false})}).last();
        await expect(edge).toBeVisible();
        await expect(page.locator("html")).toHaveAttribute("lang",locale);
        await expect(edge.getByText(locale==="vi"?"Liên kết đã ghi nhận":"Recorded link",{exact:true})).toBeVisible();
        if(step.evidenceOccurredAt){
          await expect(edge.locator("time")).toHaveAttribute("datetime",step.evidenceOccurredAt);
          await expect(edge.locator("time")).toHaveText(/^\d{2}:\d{2}:\d{2} \d{2}\/\d{2}\/\d{4}$/);
        }else await expect(edge.locator("time")).toHaveCount(0);
        expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
        if(index+1<steps.length){
          const next=edge.getByRole("button",{name:locale==="vi"?"Xem tiếp":"Continue trace",exact:true});
          await next.focus(); await expect(next).toBeFocused(); await page.keyboard.press("Enter");
        }
      }
      observed.push({width,locale,direction:r.direction,event:r.eventId,steps:steps.length,
        receipts:steps.filter(v=>v.evidenceOccurredAt).map(v=>({relation:v.relation,time:v.evidenceOccurredAt}))});
      if(i<2)await page.screenshot({path:info.outputPath("NK-03-path-"+width+".png")});
    }
    await info.attach("trace-card-paths",{contentType:"application/json",body:JSON.stringify(observed)});
  });
  test("unavailable branches have no concealed identifiers", async ({
    browser,
  }, info) => {
    const rows = cases().terminal;
    expect(new Set(rows.map((v) => v.label)).size).toBe(4);
    const checked = [];
    const enLabels:Record<string,string>={"Không áp dụng":"Not applicable","Chưa phát sinh":"Not yet available",
      "Thiếu nguồn liên kết":"Missing source","Bị giới hạn":"Restricted"};
    for (const [i,r] of rows.entries()) {
      const width=i%2===0?320:1280, locale=width===320?"vi":"en";
      const visibleLabel=locale==="vi"?r.label:enLabels[r.label];
      expect(visibleLabel).toBeTruthy();
      const context = await browser.newContext({
        storageState: r.storageState, viewport:{width,height:800},
      });
      try {
        await context.addCookies([{name:"thi360_locale",value:locale,url:admin},
          {name:"thi360_theme",value:width===320?"dark":"light",url:admin}]);
        const page = await context.newPage();
        const wire = page.waitForResponse((res) =>
          res.url().includes("/chain?"),
        );
        await page.goto(
          admin +
            "/audit/trace?" +
            new URLSearchParams({ eventId: r.eventId, direction: r.direction }),
        );
        const res = await wire;
        expect(res.status()).toBe(200);
        expect(await res.text()).not.toContain(r.concealed);
        await expect(
          page.getByText(visibleLabel!, { exact: true }).first(),
        ).toBeVisible();
        await expect(page.locator("html")).toHaveAttribute("lang",locale);
        expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
        expect(await page.content()).not.toContain(r.concealed);
        expect(page.url()).not.toContain(r.concealed);
        if(i<2)await page.screenshot({path:info.outputPath("NK-03-terminal-"+width+".png")});
        checked.push({eventId:r.eventId,direction:r.direction,label:r.label,visibleLabel,width,locale,concealed:r.concealed,status:res.status()});
      } finally {
        await context.close();
      }
    }
    await info.attach("journal-terminal-cases",{contentType:"application/json",body:JSON.stringify(checked)});
  });
  test("revoking audit access while detail is open removes the receipt", async ({
    browser,
  }) => {
    const f = cases().revoke;
    const { api, xsrf } = await authenticated();
    const context = await browser.newContext({ storageState: f.storageState });
    const update = (permissionCodes: string[]) =>
      api.put("/api/v1/admin/users/" + f.userId + "/permissions", {
        headers: { origin: admin, "x-xsrf-token": xsrf },
        data: { permissionCodes, reason: "Restore isolated journal test permissions" },
      });
    try {
      const page = await context.newPage();
      await page.goto(admin + "/audit/events/" + f.eventId);
      await expect(page.getByText(f.traceId, { exact: true })).toBeVisible();
      await context.grantPermissions(["clipboard-read","clipboard-write"],{origin:admin});
      await page.getByRole("button",{name:"Sao chép mã liên kết",exact:true}).click();
      expect(await page.evaluate(()=>navigator.clipboard.readText())).toBe(f.traceId);
      expect(
        (
          await update(
            f.restoreDirectPermissions.filter((p) => p !== "AUDIT.VIEW"),
          )
        ).ok(),
      ).toBe(true);
      await expect(page.getByText(f.traceId, { exact: true })).toHaveCount(0, {
        timeout: 35000,
      });
      expect(await page.content()).not.toContain(f.traceId);
      await expect(page.getByRole("button",{name:"Sao chép mã liên kết",exact:true})).toHaveCount(0);
      for (const suffix of ["", "/" + f.eventId, "/" + f.eventId + "/chain"])
        expect(
          (
            await page.request.get(
              admin + "/api/v1/admin/audit-events" + suffix,
            )
          ).status(),
        ).toBe(403);
    } finally {
      try {
        expect((await update(f.restoreDirectPermissions)).ok()).toBe(true);
      } finally {
        await context.close();
        await api.dispose();
      }
    }
  });
}
