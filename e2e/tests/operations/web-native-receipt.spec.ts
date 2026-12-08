import { expect, test, type BrowserContext } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { readFile, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { createVerifiedAccount, registerViaApi, submitLoginForm, WEB_URL } from "../helpers/mail";

const root = WEB_URL + "/api/v1/me/support";
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const sample = (name: string) => fileURLToPath(new URL("../../../contracts/mobile/evidence/" + name, import.meta.url));

// Only this browser writes the ticket. Native runners log in separately and receive IDs,
// never this browser's cookies. A web-only result cannot certify either native reader.
test("create a web receipt and two readable files for the native readers", async ({ browser }, info) => {
  test.setTimeout(180_000);
  expect(["127.0.0.1", "localhost"]).toContain(new URL(WEB_URL).hostname);
  const runId = randomUUID();
  const a = await browser.newContext();
  const b = await browser.newContext();
  async function identify(context: BrowserContext, who: "A" | "B") {
    const user = process.env["HT_" + who + "_USER"], pass = process.env["HT_" + who + "_PASSWORD"];
    if (Boolean(user) !== Boolean(pass)) throw Error("Incomplete test account " + who);
    const account = user && pass ? { username:user, password:pass } : (await createVerifiedAccount("support-" + who.toLowerCase())).account;
    if(process.env.HT_REGISTER_ACCOUNTS === "1") {
      if(!user || !pass || !new RegExp("^support-"+who.toLowerCase()+"\\.[a-f0-9]{12}$").test(user)) throw Error("Invalid private test identity");
      await registerViaApi({...account,fullName:"HT fixture "+who,email:user+"@e2e.thi360.vn"});
    }
    const page = await context.newPage();
    try {
      await page.goto(WEB_URL + "/login");
      await submitLoginForm(page, account.username, account.password);
      await page.waitForURL(/\/home/);
      const me = await context.request.get(WEB_URL + "/api/v1/me");
      expect(me.status()).toBe(200);
      const { id } = await me.json();
      expect(id).toMatch(uuid);
      const state = await context.request.get(root + "/intake-state");
      expect(state.status()).toBe(200);
      expect(await state.json()).toMatchObject({ intakeAllowed:true });
      return String(id);
    } finally { await page.close(); }
  }
  try {
    const ownerId = await identify(a, "A"), secondOwnerId = await identify(b, "B");
    expect(ownerId).not.toBe(secondOwnerId);
    const page = await a.newPage();
    await page.goto(WEB_URL + "/account/support/new");
    await page.getByLabel("Loại vấn đề").selectOption("OTHER");
    await page.getByLabel("Mô tả").fill("HT " + runId);
    const posted = (url: string) => page.waitForResponse(r => r.url() === url && r.request().method() === "POST");
    const [ticket] = await Promise.all([posted(root + "/tickets"), page.getByRole("button", {name:"Gửi yêu cầu",exact:true}).click()]);
    expect(ticket.status()).toBe(200);
    const { ticketId, requestKey:receiptId, result } = await ticket.json();
    expect(result).toBe("RECORDED"); expect(ticketId).toMatch(uuid); expect(receiptId).toMatch(uuid);
    const detail = root + "/tickets/" + ticketId, files = ["sample.pdf","sample.png"];
    await page.getByLabel("Nội dung bổ sung").fill("Reply " + runId);
    for (const [index, name] of files.entries()) {
      await page.getByLabel("Minh chứng").setInputFiles(sample(name));
      await expect(page.getByText("Sẵn sàng gửi")).toHaveCount(index + 1);
    }
    const [response] = await Promise.all([posted(detail + "/messages"), page.getByRole("button",{name:"Gửi bổ sung"}).click()]);
    expect(response.status()).toBe(200);
    const { messageId, messageKey, fileIds, result:recorded } = await response.json();
    expect(recorded).toBe("RECORDED"); expect(messageId).toMatch(uuid); expect(messageKey).toMatch(uuid);
    expect(fileIds).toHaveLength(2); expect(new Set(fileIds).size).toBe(2);
    const read = async (context: BrowserContext, url: string) => {
      const r = await context.request.get(url); expect(r.status()).toBe(200); return r.json();
    };
    expect(await read(a, root + "/receipts/" + receiptId)).toMatchObject({ result:"RECORDED",ticketId });
    expect(await read(a, detail + "/receipts/" + messageKey)).toMatchObject({ result:"RECORDED",messageId,fileIds });
    const rows = (await read(a, detail + "/messages")).items as { messageId:string;text:string;files:{id:string;name:string}[] }[];
    const matches = rows.filter(m => m.text === "Reply " + runId); expect(matches).toHaveLength(1);
    const row = matches[0]!; expect(row.messageId).toBe(messageId);
    expect(row.files.map(f => f.id).sort()).toEqual([...fileIds].sort());
    for (const name of files) {
      const suffix = name.slice(name.lastIndexOf("."));
      const matches = row.files.filter(f => f.name.endsWith(suffix));
      expect(matches).toHaveLength(1);
      const id = matches[0]!.id; expect(id).toMatch(uuid);
      const url = root + "/files/" + id + "/content";
      const bytes = await a.request.get(url); expect(bytes.status()).toBe(200);
      expect(await bytes.body()).toEqual(await readFile(sample(name)));
      expect((await b.request.get(url)).status()).toBe(404);
    }
    const foreignReceipt = await read(b, root + "/receipts/" + receiptId);
    expect(foreignReceipt.result).toBe("NOT_RECORDED");
    expect(foreignReceipt.ticketId ?? null).toBeNull();
    expect((await b.request.get(detail)).status()).toBe(404);
    await writeFile(info.outputPath("web-receipt.json"), JSON.stringify({runId,ownerId,secondOwnerId,receiptId,
      ticketId,messageId,messageKey,file1Id:fileIds[0],file2Id:fileIds[1]},null,2), {flag:"wx"});
  } finally { await a.close(); await b.close(); }
});
