import { test, expect, type Page } from "@playwright/test";
import { readFile, rename, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { createHash } from "node:crypto";
import { ADMIN_URL } from "../helpers/editor-qa";
import { captureFilterLayout } from "../helpers/filter-layout";

const start = "2019-04-08", end = "2019-04-10";
const headers = "people,paidOrders,primary,excess,gross,refund,reversed,netRefund,net";
const api = ADMIN_URL + "/api/v1/admin/reports";
const idOf = (url: string) => new URL(url).searchParams.get("snapshot");

async function signal(output: string, action: "reverse" | "expire", id: string) {
  const request = join(output, action + ".request");
  await writeFile(request + ".tmp", id, { flag: "wx" });
  await rename(request + ".tmp", request);
  await expect.poll(async () => {
    try { return await readFile(join(output, action + ".done"), "utf8"); }
    catch (error) { if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error; }
  }, {timeout: 30000}).toBe(id);
}

async function applyCut(page: Page, net: number) {
  const prior = idOf(page.url());
  const submit=page.getByRole("button", {name:"Apply at a new cut"});
  await expect(submit).toBeEnabled();
  const invalid=await submit.evaluate((button:HTMLButtonElement)=>Array.from(button.form!.elements)
    .filter((el):el is HTMLInputElement=>el instanceof HTMLInputElement && !el.validity.valid)
    .map(el=>({type:el.type,label:el.labels?.[0]?.textContent,reason:el.validationMessage})));
  expect(invalid,"The report form must allow the selected dates and optional dimensions").toEqual([]);
  const requested:string[]=[];
  const traceRequest=(r:import("@playwright/test").Request)=>{const path=new URL(r.url()).pathname;if(r.method()==="POST"&&path.startsWith("/api/v1/admin/reports/"))requested.push(path);};
  page.on("request",traceRequest);
  const response=page.waitForResponse(r=>new URL(r.url()).pathname==="/api/v1/admin/reports/snapshots" && r.request().method()==="POST",{timeout:30000});
  let applied:import("@playwright/test").Response;
  try { [applied]=await Promise.all([response,submit.click()]); }
  catch(error){
    await test.info().attach("report-apply-state",{contentType:"application/json",body:JSON.stringify({requested,invalid,buttonType:await submit.getAttribute("type"),alerts:await page.locator('main [role="alert"]').allTextContents()})});
    throw error;
  } finally {page.off("request",traceRequest);}
  expect(applied.status(),"Applying the report filter must create a snapshot").toBe(200);
  await expect(page).toHaveURL(url => !!idOf(url.href) && idOf(url.href) !== prior);
  const id = idOf(page.url())!;
  await expect(page.getByRole("row").filter({ has:page.locator("#metric-net") }).locator("strong"))
    .toContainText(net.toLocaleString("en"));
  return {id, url:page.url(), net};
}

async function inspectCut(page: Page, cut: {id:string, url:string, net:number}) {
  await page.goto(cut.url);
  await expect(page.getByRole("navigation",{name:"Report group"}).locator('a[aria-current="page"]')).toHaveText("Sales and grants");
  await expect(page.getByLabel("From date")).toHaveValue(start);
  await expect(page.getByLabel("Through date")).toHaveValue(end);
  await page.getByLabel("From date").fill("2000-01-01");
  // Reconciliation remounts the board and reads the saved cut again. Wait for that
  // particular response before checking the rendered amount.
  const [reconciled] = await Promise.all([
    page.waitForResponse(r => r.request().method() === "GET" && r.url() === api + "/snapshots/" + cut.id, {timeout: 30000}),
    page.locator("#metric-net").press("Enter"),
  ]);
  expect(reconciled.status()).toBe(200);
  await expect(page).toHaveURL(url => url.pathname === "/reports/reconcile" &&
    idOf(url.href) === cut.id && url.searchParams.get("metric") === "net");
  await expect(page.locator("#report-result table strong")).toContainText(cut.net.toLocaleString("en"), {timeout: 30000});
  const response = await page.request.get(api + "/snapshots/" + cut.id);
  expect(response.status()).toBe(200);
  const summary = await response.json();
  expect(summary.filter).toMatchObject({group:"COMMERCE",fromDate:start,toDate:end});
  const reversed = cut.net === 70000 ? 0 : 50000;
  const values = [1,1,120000,0,120000,50000,reversed,50000-reversed,cut.net];
  expect(headers.split(",").map(k => summary.totals[k].value)).toEqual(values);
  await page.getByRole("button", {name:"Export CSV"}).click();
  const modal = page.getByRole("dialog");
  await expect(modal).toContainText(start);
  await expect(modal).not.toContainText("2000-01-01");
  const post = page.waitForResponse(r => r.url().endsWith("/reports/exports") && r.request().method() === "POST");
  await modal.getByRole("button", {name:"Create private file"}).click();
  const created = await post;
  expect(created.status()).toBe(202);
  expect(created.request().postDataJSON()).toMatchObject({snapshotId:cut.id,detail:"TOTALS"});
  const download = modal.getByRole("button", {name:"Download CSV"});
  await expect(async () => {
    if (!await download.isVisible()) await modal.getByRole("button", {name:"Check status"}).click();
    await expect(download).toBeVisible({timeout:1000});
  }).toPass({timeout:30000});
  async function bytes(name: string) {
    const file = page.waitForEvent("download");
    await modal.getByRole("button", {name}).click();
    return readFile((await (await file).path())!);
  }
  const csv = await bytes("Download CSV");
  expect(csv.toString("utf8")).toBe(headers + "\r\n" + values.join(",") + "\r\n");
  const manifest = JSON.parse((await bytes("Download description")).toString("utf8"));
  expect(manifest).toMatchObject({snapshotId:cut.id,filter:summary.filter,watermarks:summary.watermarks,
    currency:"VND",rowCount:1,columns:headers.split(",")});
  expect(Date.parse(manifest.asOf)).toBe(Date.parse(summary.asOf));
  await page.keyboard.press("Escape");
  await page.getByRole("link",{name:"Back to report"}).press("Enter");
  await expect(page.locator("#metric-net")).toBeFocused();
  await expect(page.getByLabel("From date")).toHaveValue(start);
  await expect(page.getByLabel("Through date")).toHaveValue(end);
  await expect(page.getByRole("navigation",{name:"Report group"}).locator('a[aria-current="page"]')).toHaveText("Sales and grants");
  expect(idOf(page.url())).toBe(cut.id);
  return {snapshotId:cut.id,asOf:summary.asOf,watermarks:summary.watermarks,
    csvSha256:createHash("sha256").update(csv).digest("hex"), values, returnedFocus:"metric-net"};
}

if (process.env.BOARD_BROWSER_TURN === "registered") test("retains M1 across reversal, M2, draft edit, reconciliation, export and invalidation", async ({browser},info) => {
  const output = process.env.BOARD_HOST_OUTPUT!;
  const {owner} = JSON.parse(await readFile(process.env.BOARD_BROWSER_FIXTURE!, "utf8"));
  const ctx = await browser.newContext({storageState:owner,viewport:{width:1280,height:800}});
  try {
    await ctx.addCookies([{name:"thi360_locale",value:"en",url:ADMIN_URL}]);
    const page = await ctx.newPage();
    await page.goto(ADMIN_URL + "/reports");
    const [opened] = await Promise.all([
      page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/admin/reports/snapshots" && r.request().method() === "POST"),
      page.getByRole("navigation",{name:"Report group"}).getByRole("link",{name:"Sales and grants"}).click(),
    ]);
    expect(opened.status()).toBe(200);
    await expect(page).toHaveURL(url => url.searchParams.get("group") === "COMMERCE" && !!idOf(url.href));
    await page.getByLabel("From date").fill(start);
    await page.getByLabel("Through date").fill(end);
    await page.getByRole("combobox",{name:"Report detail"}).click();
    await page.getByRole("option",{name:"Totals",exact:true}).click();
    await captureFilterLayout(page,test.info(),"reports",[320,1280]);
    for (const width of [320, 1280]) {
      const name = "reports-header-" + width;
      await info.attach(name, {body: await readFile(info.outputPath(name + ".png")), contentType:"image/png"});
    }
    const first = await applyCut(page,70000);
    await signal(output,"reverse",first.id);
    const second = await applyCut(page,120000);
    const m1 = await inspectCut(page,first), m2 = await inspectCut(page,second);
    await signal(output,"expire",second.id);
    const read = page.waitForResponse(r => r.url() === api + "/snapshots/" + first.id);
    await page.goto(first.url);
    expect((await read).status()).toBe(410);
    await expect(page.locator("#report-result").getByRole("alert")).toContainText("Apply for a new cut");
    await expect(page.locator("#report-result table")).toHaveCount(0);
    await expect(page.getByRole("button", {name:"Export CSV"})).toHaveCount(0);
    expect(idOf(page.url())).toBe(first.id);
    await page.goto(second.url);
    await expect(page.getByRole("row").filter({has:page.locator("#metric-net")}).locator("strong")).toContainText("120,000");
    await info.attach("retained-cuts.json",{body:JSON.stringify({start,end,headers,m1,m2,expiredStatus:410}),contentType:"application/json"});
  } finally { await ctx.close(); }
});
