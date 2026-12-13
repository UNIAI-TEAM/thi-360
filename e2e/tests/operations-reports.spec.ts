import { test, expect } from "@playwright/test";
import { readFile } from "node:fs/promises";
import { createHash } from "node:crypto";
import { ADMIN_URL } from "./helpers/editor-qa";
import { runBoardHost } from "./helpers/board-browser/host";

// Supplied by the isolated host turn: authenticated owner and foreign sessions,
// covered business dates and the independent expected CSV for each selection.
type Fixture = {
  owner: string;
  foreign: string;
  cases: {
    name: string;
    group: string;
    mode: "cash" | "received" | "resolved";
    day: string;
    csv: string;
  }[];
};
const caseNames = ["payment", "refund", "reversal", "ticket", "resolved"] as const;
const detailLabels = {
  vi: { cash: "Các khoản tiền gốc", received: "Yêu cầu đã nhận", resolved: "Yêu cầu đã xử lý" },
  en: { cash: "Original cash fields", received: "Received tickets", resolved: "Resolved tickets" },
} as const;
const toDisplayDate = (iso: string) => {
  const [y, m, d] = iso.split("-");
  return y && m && d ? `${d}/${m}/${y}` : iso;
};
async function fixture(): Promise<Fixture> {
  const path = process.env.BOARD_BROWSER_FIXTURE;
  if (!path)
    throw new Error(
      "BOARD_BROWSER_FIXTURE is required for the isolated report journeys",
    );
  const data: Fixture = JSON.parse(await readFile(path, "utf8"));
  expect(data.cases.map(c => c.name).sort()).toEqual([...caseNames].sort());
  return data;
}
if (process.env.BOARD_BROWSER_TURN !== "registered") {
  test.describe.configure({retries: 0});
  test("provision the retained reports and verify their exports", async ({}, info) => {
    await runBoardHost(info);
  });
} else {
  for (const [width, locale] of [
    [320, "vi"],
    [1280, "en"],
  ] as const) {
    test("AI confirmed-zero coverage stays with its cut when switching groups at " + width, async ({browser}, info) => {
      const f = await fixture();
      const day = f.cases.find(c => c.name === "ticket")!.day;
      const ctx = await browser.newContext({storageState:f.owner, viewport:{width,height:800},
        colorScheme:width === 320 ? "dark" : "light"});
      try {
        await ctx.addCookies([{name:"thi360_locale",value:locale,url:ADMIN_URL}]);
        const page = await ctx.newPage();
        const initial = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/admin/reports/snapshots" && r.request().method() === "POST");
        await page.goto(ADMIN_URL + "/reports");
        expect((await initial).status()).toBe(200);
        await expect(page).toHaveURL(url => !!url.searchParams.get("snapshot"));
        const tabs = page.getByRole("navigation",{name:/Report group|Nhóm báo cáo/});
        const result = page.locator("#report-result");
        const metric = (name: string) => result.getByRole("row")
          .filter({has:page.locator("#metric-" + name)});
        const tabOf = (group: "AI" | "SUPPORT" | "EXAM_LEARNING") =>
          tabs.locator('a[href*="group=' + group + '&"], a[href$="group=' + group + '"]');
        const verifySnapshot = async (
          response: import("@playwright/test").Response,
          group: "AI" | "SUPPORT" | "EXAM_LEARNING",
          expectedDay?: string,
        ) => {
          expect(response.status()).toBe(200);
          const sentFilter = response.request().postDataJSON().filter;
          expect(sentFilter).toMatchObject(
            expectedDay ? { group, fromDate: expectedDay, toDate: expectedDay } : { group },
          );
          const { snapshotId } = await response.json();
          expect(snapshotId).toMatch(/^[0-9a-f-]{36}$/i);
          await expect(page).toHaveURL(url => url.searchParams.get("snapshot") === snapshotId);
          if (expectedDay) await expect(result).toContainText(toDisplayDate(expectedDay));
          await expect(result).not.toContainText(snapshotId);
          const saved = await ctx.request.get(ADMIN_URL + "/api/v1/admin/reports/snapshots/" + snapshotId);
          expect(saved.status()).toBe(200);
          const summary = await saved.json();
          expect(summary).toMatchObject({
            snapshotId,
            filter: expectedDay ? { group, fromDate: expectedDay, toDate: expectedDay } : { group },
          });
          return summary;
        };
        const select = async (group: "AI" | "SUPPORT" | "EXAM_LEARNING", expectedDay?: string) => {
          const tab = tabOf(group);
          const [response] = await Promise.all([
            page.waitForResponse(r =>
              new URL(r.url()).pathname === "/api/v1/admin/reports/snapshots" &&
              r.request().method() === "POST" &&
              r.request().postDataJSON()?.filter?.group === group),
            tab.press("Enter"),
          ]);
          await expect(tab).toHaveAttribute("aria-current", "page");
          return verifySnapshot(response, group, expectedDay);
        };
        const apply = async (group: "AI" | "SUPPORT" | "EXAM_LEARNING") => {
          const submit = page.getByRole("button", { name: /Apply at a new cut|Xem báo cáo/ });
          await expect(submit).toBeEnabled();
          const [response] = await Promise.all([
            page.waitForResponse(r =>
              new URL(r.url()).pathname === "/api/v1/admin/reports/snapshots" &&
              r.request().method() === "POST" &&
              r.request().postDataJSON()?.filter?.group === group),
            submit.press("Enter"),
          ]);
          return verifySnapshot(response, group, day);
        };
        await select("AI");
        await page.getByLabel(/From date|Từ ngày/).fill(toDisplayDate(day));
        await page.getByLabel(/Through date|Đến ngày/).fill(toDisplayDate(day));
        const ai = await apply("AI");
        expect(ai.totals.tasks).toMatchObject({availability:"CONFIRMED_ZERO",value:0});
        await expect(metric("tasks").locator("strong")).toHaveText("0");
        await expect(metric("aiUsers")).toContainText(locale === "vi" ? "Người dùng AI" : "AI users");
        await expect(metric("chargedUnits")).toContainText(locale === "vi" ? "Đơn vị hạn mức đã dùng" : "Quota units used");
        const support = await select("SUPPORT", day);
        expect(support.snapshotId).not.toBe(ai.snapshotId);
        expect(support.totals.received).toMatchObject({availability:"DATA",value:1});
        expect(support.totals.resolved).toMatchObject({availability:"CONFIRMED_ZERO",value:0});
        await expect(metric("received").locator("strong")).toHaveText("1");
        await expect(metric("resolved").locator("strong")).toHaveText("0");
        await expect(metric("tasks")).toHaveCount(0);
        await page.goBack();
        await expect(page).toHaveURL(url => url.searchParams.get("snapshot") === ai.snapshotId);
        await expect(metric("tasks").locator("strong")).toHaveText("0");
        await expect(metric("received")).toHaveCount(0);
        const returned = new URL(page.url()).searchParams.get("snapshot");
        expect(returned).toBe(ai.snapshotId);
        const exam = await select("EXAM_LEARNING", day);
        expect(exam.snapshotId).not.toBe(ai.snapshotId);
        await expect(metric("started")).toBeVisible();
        await expect(metric("tasks")).toHaveCount(0);
        await info.attach("ai-source-switch-" + width, {contentType:"application/json",
          body:JSON.stringify({width,locale,day,ai:ai.snapshotId,missing:ai.totals.tasks.availability,
            support:support.snapshotId,received:support.totals.received.value,resolved:support.totals.resolved.value,
            back:returned,exam:exam.snapshotId})});
      } finally { await ctx.close(); }
    });

    for (const name of caseNames) test(
      name + ": retained report, owner export and foreign denial at " + width,
      async ({ browser }, info) => {
        test.setTimeout(120000);
        const f = await fixture();
        const ctx = await browser.newContext({
          storageState: f.owner,
          viewport: { width, height: 800 },
          colorScheme: width === 320 ? "dark" : "light",
        });
        const other = await browser.newContext({ storageState: f.foreign });
        try {
          await ctx.addCookies([
            { name: "thi360_locale", value: locale, url: ADMIN_URL },
          ]);
          const page = await ctx.newPage();
          const c = f.cases.find(c => c.name === name)!;
          const initial = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/admin/reports/snapshots" && r.request().method() === "POST");
          await page.goto(ADMIN_URL + "/reports");
          expect((await initial).status()).toBe(200);
          await expect(page).toHaveURL(url => !!url.searchParams.get("snapshot"));
          const tabs=page.getByRole("navigation",{name:/Report group|Nhóm báo cáo/});
          const encodedGroup=encodeURIComponent(c.group);
          const groupLink=tabs.locator('a[href*="group='+encodedGroup+'&"], a[href$="group='+encodedGroup+'"]');
          if (new URL(page.url()).searchParams.get("group") !== c.group) {
            await groupLink.focus();
            const [tabLoaded]=await Promise.all([
              page.waitForResponse(r =>
                new URL(r.url()).pathname === "/api/v1/admin/reports/snapshots" &&
                r.request().method() === "POST" &&
                r.request().postDataJSON()?.filter?.group === c.group),
              page.keyboard.press("Enter"),
            ]);
            expect(tabLoaded.status()).toBe(200);
          }
          await expect(groupLink).toHaveAttribute("aria-current","page");
          await expect(page).toHaveURL(url => url.searchParams.get("group") === c.group && !!url.searchParams.get("snapshot"));
          await page.getByLabel(/From date|Từ ngày/).fill(toDisplayDate(c.day));
          await page.getByLabel(/Through date|Đến ngày/).fill(toDisplayDate(c.day));
          const detail = page.getByRole("combobox", { name: /Report detail|Kiểu báo cáo/ });
          const option = detailLabels[locale][c.mode];
          await detail.click();
          await page.getByRole("option", { name: option, exact: true }).click();
          await expect(detail).toHaveText(option);
          const route = "/api/v1/admin/reports/snapshots/" +
            (c.mode === "cash" ? "cash-source-fields" : "tickets");
          const [issued] = await Promise.all([
            page.waitForResponse(r => new URL(r.url()).pathname === route &&
              r.request().method() === "POST"),
            page.getByRole("button", {
              name: /Apply at a new cut|Xem báo cáo/,
            }).click(),
          ]);
          expect(issued.status()).toBe(200);
          const { snapshotId: id } = await issued.json();
          expect(id).toMatch(/^[a-f0-9-]{36}$/i);
          await expect(page).toHaveURL(url => url.searchParams.get("snapshot") === id);
          const empty = c.mode === "resolved";
          const emptyLabel = /No matching rows|Không có dòng phù hợp/;
          if (empty) await expect(page.locator("#report-result").getByRole("status"))
            .toHaveText(emptyLabel, {timeout: 30000});
          else {
            const result=page.locator("#report-result").getByRole(width===320?"list":"table");
            await expect(result.first()).toBeVisible({timeout:30000});
            expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
          }
          const summaryRead = await ctx.request.get(
            ADMIN_URL + "/api/v1/admin/reports/snapshots/" + id,
          );
          expect(summaryRead.status()).toBe(200);
          const summary = await summaryRead.json();
          if (name === "payment") {
            await page.screenshot({path:info.outputPath("BC-01-" + width + ".png")});
          }
          await page.getByLabel(/From date|Từ ngày/).fill("01/01/2000");
          await expect(page.locator("#report-result")).toContainText(toDisplayDate(c.day), {timeout: 30000});
          if(!empty)await expect(page.locator("#report-result").getByRole(width===320?"list":"table").first()).toBeVisible();
          const trigger = page.getByRole("button", {
            name: /Export CSV|Xuất CSV/,
          });
          await trigger.focus();
          await page.keyboard.press("Enter");
          await expect(page.getByRole("dialog")).toBeVisible();
          await page.keyboard.press("Escape");
          await expect(trigger).toBeFocused();
          await trigger.click();
          const modal = page.getByRole("dialog");
          const status=modal.getByRole("status");
          await expect(status).toBeEmpty();
          await expect(modal).toContainText(toDisplayDate(c.day));
          if (name === "payment") {
            await page.screenshot({path:info.outputPath("BC-03-" + width + ".png")});
          }
          if (empty) await expect(modal).toContainText(emptyLabel);
          const posted = page.waitForResponse(
            (r) =>
              r.url().endsWith("/reports/exports") &&
              r.request().method() === "POST",
          );
          await modal
            .getByRole("button", {
              name: /Create private file|Tạo tệp CSV/,
            })
            .click();
          const created = await posted;
          expect(created.status()).toBe(202);
          expect(created.request().postDataJSON().snapshotId).toBe(id);
          const { jobId } = await created.json();
          const download = modal.getByRole("button", {
            name: /Download CSV|Tải CSV/,
          });
          await expect(async () => {
            if (!(await download.isVisible()))
              await modal
                .getByRole("button", {
                  name: /Check status|Kiểm tra trạng thái/,
                })
                .click();
            await expect(download).toBeVisible({ timeout: 1000 });
          }).toPass({ timeout: 30000 });
          await expect(status).toHaveText(locale==="vi"?"Sẵn sàng":"Ready");
          for (const format of ["csv", "description"] as const) {
            const file = page.waitForEvent("download");
            await (
              format === "csv"
                ? download
                : modal.getByRole("button", {
                    name: /Download description|Tải mô tả/,
                  })
            ).click();
            const bytes = await readFile((await (await file).path())!);
            if (format === "csv")
              expect(bytes).toEqual(await readFile(c.csv));
            else {
              const meta = JSON.parse(bytes.toString("utf8"));
              expect(meta).toMatchObject({
                snapshotId: id, asOf: summary.asOf, filter: summary.filter,
                zone: "Asia/Ho_Chi_Minh", rowCount: empty ? 0 : 1,
                level: c.mode === "cash" ? "ORDER_DETAILS" : "TICKET_DETAILS",
              });
              expect(meta.filter).toMatchObject({ group: c.group, fromDate: c.day, toDate: c.day });
              const marks = Object.fromEntries(Object.entries(summary.watermarks)
                .filter(([key]) => c.mode === "cash" ? key === "commerce" :
                  key.split(":")[0] === (empty ? "TICKET_RESOLVED" : "TICKET_RECEIVED")));
              expect(Object.keys(marks)).toHaveLength(1);
              expect(meta.watermarks).toEqual(marks);
              await modal.locator("summary").filter({hasText:locale==="vi"?"Mốc dữ liệu từng nguồn":"Source checkpoints"}).click();
              const checkpoints = modal.getByRole("region",{name:locale==="vi"?"Mốc dữ liệu từng nguồn":"Source checkpoints"});
              const labels = c.mode === "cash" ? ["Cash ledger","Sổ giao dịch"] : c.mode === "received"
                ? ["Ticket intake","Tiếp nhận phiếu"] : ["Ticket closures","Xử lý phiếu"];
              const terms = checkpoints.getByRole("term");
              await expect(terms).toHaveCount(Object.keys(marks).length);
              for (const key of Object.keys(marks)) {
                const ordinal=key.split(":")[1];
                const label=labels[locale==="vi"?1:0]!+(ordinal?" · "+ordinal:"");
                const term=checkpoints.getByText(label,{exact:true});
                const value=term.locator("..").getByRole("definition");
                const cut=meta.watermarks[key];
                if (cut.watermark!=null) await expect(value.getByText((locale==="vi"?"Phiên bản: ":"Version: ")+cut.watermark,{exact:true})).toBeVisible();
                if (cut.asOf) await expect(value.locator("time")).toHaveAttribute("datetime",cut.asOf);
                else await expect(value.locator("time")).toHaveCount(0);
              }
              await info.attach(c.name + "-description-" + width, {
                contentType: "application/json",
                body: JSON.stringify({ snapshotId: id, filter: meta.filter,
                  asOf: meta.asOf, watermarks: marks, level: meta.level, columns: meta.columns,
                  rowCount: meta.rowCount, sha256: createHash("sha256").update(bytes).digest("hex") }),
              });
            }
            const denied = await other.request.get(
              ADMIN_URL +
                "/api/v1/admin/reports/exports/" +
                jobId +
                "/download?format=" +
                format,
            );
            expect([403, 404]).toContain(denied.status());
            expect(denied.headers()["content-disposition"]).toBeUndefined();
          }
          await info.attach(c.name + "-" + width, {
            body: await page.screenshot(),
            contentType: "image/png",
          });
        } finally {
          await ctx.close();
          await other.close();
        }
      },
    );
  }
}
