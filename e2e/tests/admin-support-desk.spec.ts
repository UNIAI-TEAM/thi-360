import {createHmac} from "node:crypto";
import {test, expect} from "@playwright/test";
import type {BrowserContext, Page} from "@playwright/test";
import viMessages from "../../apps/web-admin/src/messages/vi.json" with { type: "json" };
import enMessages from "../../apps/web-admin/src/messages/en.json" with { type: "json" };
import {captureFilterLayout} from "./helpers/filter-layout";

if(process.env.DESK_BROWSER_CASE) test("transfer removes the open ticket from the old queue and preserves its history for the destination",async({browser},info)=>{
 const f: {first:{name:string;id:string};second:{name:string;id:string};supervisor:{name:string;id:string};ticket:string;grantTicket:string;destination:string;orderCode:string;password:string}=JSON.parse(process.env.DESK_BROWSER_CASE!);
 const origin=process.env.THI360_ADMIN_URL!;
 const contexts:BrowserContext[]=[];
 async function actor(who:{name:string;id:string},width:number){
   const c=await browser.newContext({baseURL:origin,timezoneId:"UTC",viewport:{width,height:800}});contexts.push(c);
   const login=await c.request.post("/api/v1/auth/login",{headers:{origin},data:{identifier:who.name,password:f.password}});
   expect(login.status()).toBe(200);expect((await (await c.request.get("/api/v1/me")).json()).id).toBe(who.id);
   return c.newPage();
 }
 try{
  const first=await actor(f.first,320),second=await actor(f.second,1280),manager=await actor(f.supervisor,1280);
  await manager.goto("/support/"+f.grantTicket);
  const pendingPath="/api/v1/admin/support/tickets/"+f.grantTicket;
  const beforeRead=await manager.request.get(pendingPath);expect(beforeRead.status()).toBe(200);
  const before=(await beforeRead.json()).destination.grantClock;
  expect(before.state).toBe("PENDING_GRANT");expect(before.grantedAt).toBeNull();
  await expect(manager.getByText("Đang chờ cấp bài",{exact:true})).toBeVisible();
  const claim=manager.waitForResponse(r=>new URL(r.url()).pathname===pendingPath+"/assignments"&&r.request().method()==="POST");
  await manager.getByRole("button",{name:"Nhận xử lý",exact:true}).click();
  expect((await claim).status()).toBe(200);
  await manager.reload();
  await manager.getByRole("textbox",{name:"Phản hồi công khai",exact:true}).fill("Desk is checking the verified payment.");
  const sent=manager.waitForResponse(r=>new URL(r.url()).pathname===pendingPath+"/replies"&&r.request().method()==="POST");
  await manager.getByRole("button",{name:viMessages.desk.sendReply,exact:true}).click();
  const ack=await sent;expect(ack.status()).toBe(200);expect((await ack.json()).result).toBe("RECORDED");
  await expect(manager.getByText("Desk is checking the verified payment.",{exact:true})).toBeVisible();
  const afterRead=await manager.request.get(pendingPath);expect(afterRead.status()).toBe(200);
  const after=(await afterRead.json()).destination.grantClock;
  expect(after).toEqual(before);
  await expect(manager.getByText("Hạn cấp bài",{exact:true}).locator("xpath=following-sibling::dd[1]/time")).toHaveAttribute("datetime",before.dueAt);
  await info.attach("reply-before-grant",{contentType:"application/json",body:JSON.stringify({ticket:f.grantTicket,
    receivedAt:before.receivedAt,dueAt:before.dueAt,afterReply:after.state,grantedAt:after.grantedAt,replyStatus:ack.status()})});
  await second.goto("/support?code="+f.ticket);await expect(second.getByText("0 phiếu khớp bộ lọc")).toBeVisible();
  await first.goto("/support?code="+f.ticket);await first.locator("#ticket-"+f.ticket).click();
  await expect(first).toHaveURL(url=>url.pathname==="/support/"+f.ticket);
  const ticketUrl = new URL(first.url());
  const clockPath="/api/v1/admin/support/tickets/"+f.ticket+"/refund-clock";
  const clockRead=await first.request.get(clockPath);
  expect(clockRead.status()).toBe(200);
  const clock=await clockRead.json();
  expect(clock.response).toBe("DUE_UNANSWERED");
  expect(clock.responseDueAt).toBe("2020-12-15T10:30:00Z");
  const refundClock=first.locator("section").filter({has:first.getByRole("heading",{name:"Email yêu cầu hoàn tiền",exact:true})});
  const stamp=(label:string)=>refundClock.getByText(label,{exact:true}).locator("xpath=following-sibling::dd[1]/time");
  await expect(refundClock.getByText("Đến hạn, chưa phản hồi email")).toBeVisible();
  await expect(stamp("Email đầu tiên")).toHaveAttribute("datetime","2020-12-10T02:30:00Z");
  await expect(stamp("Email hợp lệ")).toHaveAttribute("datetime","2020-12-10T03:00:00Z");
  await expect(first.getByText("Tiếp nhận kỹ thuật",{exact:true}).locator("xpath=following-sibling::dd[1]/time")).toHaveAttribute("datetime","2020-12-10T01:00:00Z");
  await expect(stamp("Hạn phản hồi")).toHaveAttribute("datetime",clock.responseDueAt);
  await expect(stamp("Hạn phản hồi")).toContainText("17:30");
  await expect(refundClock.getByText("Phản hồi email của nhân viên",{exact:true}).locator("xpath=following-sibling::dd[1]")).toHaveText("Chưa xác định");
  await first.getByRole("link",{name:"Tra nhật ký của phiếu"}).click();
  await expect(first).toHaveURL(u => u.pathname === "/audit" &&
    u.searchParams.get("targetType") === "TICKET" && u.searchParams.get("targetId") === f.ticket);
  await expect(first.getByRole("textbox",{name:"Mã đối tượng",exact:true})).toHaveValue(f.ticket);
  await first.getByRole("link",{name:"Quay lại",exact:true}).click();
  await expect(first).toHaveURL(ticketUrl.href);
  await first.getByRole("link",{name:"Về hàng chờ",exact:true}).click();
  const row = first.locator("#ticket-"+f.ticket);
  await expect(row).toBeFocused();
  await expect(first).toHaveURL(u => u.searchParams.get("code") === f.ticket && u.hash === "#ticket-"+f.ticket);
  await row.click();
  await manager.goto("/support/"+f.ticket);
  const ticketPath="/api/v1/admin/support/tickets/"+f.ticket;
  const hidden=await first.request.get(ticketPath);expect(hidden.status()).toBe(200);
  expect((await hidden.json()).destination).toBeUndefined();
  await expect(first.getByRole("heading",{name:"Thời hạn cấp bài"})).toHaveCount(0);
  const orderRead=await manager.request.get(ticketPath);expect(orderRead.status()).toBe(200);
  const purchase=(await orderRead.json()).destination.grantClock;
  expect(purchase).toMatchObject({receivedAt:"2020-12-31T09:30:00Z",dueAt:"2021-01-08T10:00:00Z",state:"GRANTED_LATE",
    calendars:{"2020":{version:"desk-clock-v1"},"2021":{version:"desk-clock-v2"}}});
  const grantDue=manager.getByText("Hạn cấp bài",{exact:true}).locator("xpath=following-sibling::dd[1]/time");
  await expect(grantDue).toHaveAttribute("datetime",purchase.dueAt);
  await expect(grantDue).toContainText("17:00");
  await expect(manager.getByText("Đã cấp bài sau hạn",{exact:true})).toBeVisible();
  await expect(manager.getByText("Đã cấp đủ quyền mua lúc",{exact:true}).locator("xpath=following-sibling::dd[1]/time")).toHaveAttribute("datetime",purchase.grantedAt);
  await info.attach("purchase-grant-clock",{contentType:"application/json",body:JSON.stringify({ticket:f.ticket,purchase,hiddenForFirst:true,localDue:"17:00"})});
  await expect(first.getByRole("link",{name:"Mở đơn hàng liên quan"})).toHaveCount(0);
  await manager.getByRole("link",{name:"Mở đơn hàng liên quan"}).click();
  await expect(manager).toHaveURL(url=>url.pathname==="/orders/"+f.orderCode&&url.searchParams.get("supportTicket")===f.ticket);
  await manager.getByRole("link",{name:"Hồ sơ hỗ trợ",exact:true}).click();
  await expect(manager).toHaveURL(url=>url.pathname==="/support/"+f.ticket);
  for(const page of [first,manager]){await expect(page.getByRole("button",{name:"Nhận xử lý",exact:true})).toBeVisible();}
  const requests=[first,manager].map(p=>p.waitForResponse(r=>r.url().endsWith("/assignments")&&r.request().method()==="POST"));
  await Promise.all([first,manager].map(p=>p.getByRole("button",{name:"Nhận xử lý",exact:true}).click()));
  expect((await Promise.all(requests)).map(r=>r.status()).sort()).toEqual([200,409]);
  await first.reload();await manager.reload();
  const assignBtn=first.getByRole("button",{name:"Giao cho nhân viên",exact:true});
  await assignBtn.click();
  await expect(first.getByRole("dialog")).toBeVisible();
  await first.keyboard.press("Escape");
  await expect(assignBtn).toBeFocused();
  await first.getByRole("textbox",{name:"Phản hồi công khai",exact:true}).fill("Desk public draft");
  const noteBox=first.getByRole("textbox",{name:"Viết ghi chú nội bộ",exact:true});
  await expect(noteBox).toHaveValue("");
  await noteBox.fill("Desk private investigation");
  await first.getByRole("button",{name:"Lưu ghi chú",exact:true}).click();
  await expect(first.getByText("Desk private investigation",{exact:true})).toBeVisible();
  await first.screenshot({path:info.outputPath("ticket-320.png")});
  const queuesReady=manager.waitForResponse(r=>new URL(r.url()).pathname===ticketPath+"/transfer-queues"&&r.status()===200);
  await manager.reload();await queuesReady;
  await manager.getByRole("button",{name:"Thêm",exact:true}).click();
  await manager.getByRole("menuitem",{name:"Chuyển nhóm",exact:true}).click();
  const move=manager.getByRole("dialog");
  await move.getByRole("combobox",{name:"Chọn nhóm tiếp nhận",exact:true}).click();
  await manager.getByRole("option",{name:new RegExp("NH-"+f.destination.slice(0,6),"i")}).click();
  await expect(move.getByRole("button",{name:"Xác nhận"})).toBeDisabled();
  await move.getByLabel("Lý do").fill("Second queue will investigate");await move.getByRole("button",{name:"Xác nhận"}).click();
  await expect(second.locator("#ticket-"+f.ticket)).toBeVisible();
  await expect(first.getByRole("heading",{name:"Không tìm thấy trang"})).toBeVisible();
  await expect(first.getByText("Desk private investigation")).toHaveCount(0);
  await expect(first.getByText("Đến hạn, chưa phản hồi email")).toHaveCount(0);
  const revoked=(await first.request.get(clockPath)).status();
  expect([403,404]).toContain(revoked);
  await info.attach("refund-clock",{contentType:"application/json",body:JSON.stringify({ticket:f.ticket,
    status:clock.response,dueAt:clock.responseDueAt,first:clock.firstEmail.effectiveAt,
    valid:clock.validEmail.effectiveAt,calendar:clock.calendars["2020"].version,browserZone:"UTC",shown:"17:30",revoked})});
  expect([403,404]).toContain((await first.request.get("/api/v1/admin/support/tickets/"+f.ticket+"/messages")).status());
  await second.locator("#ticket-"+f.ticket).click();
  await expect(second.getByText("Desk private investigation",{exact:true})).toBeVisible();
  await expect(second.getByText("Desk public draft")).toHaveCount(0);
  await expect(second.getByRole("link",{name:"Tra nhật ký của phiếu"})).toHaveCount(0);
  await expect(second.getByRole("link",{name:"Mở đơn hàng liên quan"})).toHaveCount(0);
  await second.screenshot({path:info.outputPath("destination-1280.png")});
  for (const [width,theme,locale] of [[320,"dark","en"],[1280,"light","vi"]] as const) {
    await second.setViewportSize({width,height:800});
    await second.context().addCookies([{name:"thi360_locale",value:locale,url:origin},{name:"thi360_theme",value:theme,url:origin}]);
    await second.reload();
    await expect(second.locator("html")).toHaveAttribute("data-theme",theme);
    await expect(second.locator("html")).toHaveAttribute("lang",locale);
    await expect(second.getByRole("textbox",{name:locale==="vi"?"Phản hồi công khai":"Public reply",exact:true})).toBeVisible();
    await expect(second.getByRole("button",{name:locale==="vi"?viMessages.desk.sendReply:enMessages.desk.sendReply,exact:true})).toBeVisible();
    expect(await second.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await second.screenshot({path:info.outputPath("desk-"+locale+"-"+theme+"-"+width+".png")});
    const history=second.getByRole("region",{name:locale==="vi"?"Lịch sử xử lý":"Workflow history",exact:true});
    const transfer=history.getByRole("listitem").filter({hasText:locale==="vi"?"Đã chuyển nhóm phụ trách":"Ticket transferred to another team"});
    await expect(transfer).toContainText("Second queue will investigate");
    await expect(history).toContainText(locale==="vi"?"Đã giao người xử lý":"Handler assigned");
    await expect(history).toContainText(locale==="vi"?"Đã ghi nhận mốc thời gian xử lý hoàn tiền":"Refund processing milestone recorded");
    await expect(history).not.toContainText(/\b(?:ASSIGN|TRANSFER|REFUND_CLOCK|CHANNEL_RECEIPT|TECHNICAL_24_WEEKDAY_V1)\b/);
    await history.screenshot({path:info.outputPath("history-"+locale+"-"+theme+"-"+width+".png")});
    const result=second.waitForResponse(res=>{
      const u=new URL(res.url());
      return u.pathname==="/api/v1/admin/support/tickets/search"&&u.searchParams.get("code")===f.ticket&&u.searchParams.get("oldestFirst")==="true";
    });
    await second.goto("/support?code="+f.ticket+"&oldestFirst=1");
    const responsePage=await result;expect(responsePage.status()).toBe(200);
    const pageData=await responsePage.json();expect(pageData.total).toBe(1);
    const item=pageData.items[0];expect(item.ticketId).toBe(f.ticket);expect(item.accountId).toMatch(/^[\da-f-]{36}$/i);
    const ticketCode=item.code?.trim()||"#"+f.ticket.slice(0,8);
    const senderPrimary=item.ownerName?.trim()||item.ownerUsername?.trim()||item.ownerEmailMasked?.trim();
    expect(senderPrimary).toBeTruthy();
    const expectedAssignee=item.assignee
      ?(item.assigneeName?.trim()||item.assigneeUsername?.trim()||(locale==="vi"?"Đã giao":"Assigned"))
      :(locale==="vi"?"Chưa giao":"Unassigned");
    const row=second.locator("#ticket-"+f.ticket);
    const frame=second.getByRole("main").getByRole(width===320?"list":"table",{name:locale==="vi"?"Hàng chờ hỗ trợ":"Support queue"});
    const record=frame.getByRole(width===320?"listitem":"row").filter({has:row});
    if(item.code?.trim()) await expect(record).toContainText(item.code.trim());
    await expect(record).toContainText(senderPrimary);
    await expect(record).toContainText(expectedAssignee);
    // "dd/MM/yyyy HH:mm" theo giờ Việt Nam, không kèm GMT, giống nhau ở vi và en (UNI-3227).
    const p=Object.fromEntries(new Intl.DateTimeFormat("en-GB",{
      timeZone:"Asia/Ho_Chi_Minh",year:"numeric",month:"2-digit",day:"2-digit",
      hourCycle:"h23",hour:"2-digit",minute:"2-digit",
    }).formatToParts(new Date(item.receivedAt)).map(x=>[x.type,x.value]));
    const localTime=`${p.day}/${p.month}/${p.year} ${p.hour==="24"?"00":p.hour}:${p.minute}`;
    await expect(record).toContainText(localTime);
    if(width!==320) await expect(record.locator("time")).toHaveAttribute("datetime",item.lastActivityAt??item.receivedAt);
    const stateLabels=locale==="vi"?{NEW:"Mới",IN_PROGRESS:"Đang xử lý",RESOLVED:"Đã đóng"}:{NEW:"New",IN_PROGRESS:"In progress",RESOLVED:"Resolved"};
    expect(Object.keys(stateLabels)).toContain(item.state);
    const stateLabel=stateLabels[item.state as keyof typeof stateLabels];
    const stateTone=item.state==="RESOLVED"?"success":item.state==="IN_PROGRESS"?"info":"neutral";
    await expect(record.locator(`[data-tone="${stateTone}"]`)).toHaveText(stateLabel);
    expect(await second.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await expect(second.getByRole("status").filter({hasText:locale==="vi"?"Tiếp nhận cũ nhất trước":"Oldest received first"})).toBeVisible();
    await captureFilterLayout(second,info,"support-"+locale,[width]);
    await row.scrollIntoViewIfNeeded();
    await expect(row).toBeInViewport();
    await second.screenshot({path:info.outputPath("queue-"+locale+"-"+theme+"-"+width+".png")});
    await row.click();
    const header=second.locator('header[data-slot="detail-header"]');
    await expect(header).toContainText(ticketCode);
    await expect(header.locator(`[data-tone="${stateTone}"]`)).toHaveText(stateLabel);
    await second.locator('a[href*="#ticket-"]').click();
    await expect(row).toBeFocused();
    const clear=second.getByRole("link",{name:locale==="vi"?"Xóa lọc":"Clear filters"});
    await clear.focus();
    const reset=second.waitForResponse(r=>{
      const u=new URL(r.url());
      return u.pathname==="/api/v1/admin/support/tickets/search"&&
        !["code","oldestFirst","cursor"].some(key=>u.searchParams.has(key));
    });
    await second.keyboard.press("Enter");
    const response=await reset;
    expect(response.status()).toBe(200);
    await expect(second).toHaveURL(origin+"/support");
    await expect(second.getByRole("status").filter({hasText:locale==="vi"?"Mới cập nhật trước":"Recently updated first"})).toBeVisible();
    await info.attach("queue-clear-"+width,{contentType:"application/json",body:JSON.stringify({
      locale,width,returnTicket:f.ticket,ticketCode,focusRestored:true,clearedUrl:new URL(second.url()).pathname,
      query:Object.fromEntries(new URL(response.url()).searchParams),status:response.status(),
      layout:width===320?"cards":"table",ownerMatched:true,assigneeMatched:true,receivedAt:item.receivedAt,localTime,state:item.state,detailStateShown:true
    })});
    await second.goto("/support/"+f.ticket);
  }
 }finally{await Promise.all(contexts.map(c=>c.close()));}
});

function signDevCtx(userId: string) {
  const secret = process.env.THI360_CTX_SECRET ?? "ctx-dev-only-change-me-32-bytes!!";
  const expiresAt = Math.floor(Date.now() / 1000) + 3600;
  const payload = `${userId}.APP.MANAGE.1.${expiresAt}`;
  const sig = createHmac("sha256", secret)
    .update(payload)
    .digest("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
  return `${payload}.${sig}`;
}

async function stubAiDeskRoutes(
  page: Page,
  ids: {
    staffId: string;
    queueId: string;
    studentId: string;
    questionTicketId: string;
    aiTicketId: string;
    missingTicketId: string;
    forbiddenTicketId: string;
    questionId: string;
    questionOutputId: string;
    aiOutputId: string;
  },
) {
  await page.route("**/api/v1/me", (route) =>
    route.fulfill({
      json: {
        id: ids.staffId,
        realm: "APP",
        username: "desk-staff",
        fullName: "Support Staff",
        access: "MANAGE",
        permissions: ["SUPPORT.VIEW", "SUPPORT.MODIFY", "AUDIT.VIEW"],
        homeUrl: "/",
      },
    }),
  );
  await page.route("**/api/v1/admin/operations/entries**", (route) =>
    route.fulfill({ json: { desk: true, reports: true, journal: true } }),
  );
  await page.route("**/api/v1/appearance", (route) =>
    route.fulfill({ json: { palette: "ocean-balanced", theme: "light" } }),
  );
  await page.route("**/api/v1/admin/support/incidents**", (route) =>
    route.fulfill({ json: { items: [] } }),
  );
  await page.route("**/api/v1/admin/support/tickets**", (route) => {
    const { pathname } = new URL(route.request().url());
    if (pathname === "/api/v1/admin/support/tickets/search") {
      return route.fulfill({
        json: {
          total: 2,
          items: [
            {
              ticketId: ids.questionTicketId,
              category: "QUESTION",
              channel: "SYSTEM",
              queueId: ids.queueId,
              state: "NEW",
              receivedAt: "2026-12-09T02:15:00Z",
              version: 1,
              scopeVersion: 1,
            },
            {
              ticketId: ids.aiTicketId,
              category: "AI",
              channel: "IOS",
              queueId: ids.queueId,
              accountId: ids.studentId,
              state: "IN_PROGRESS",
              receivedAt: "2026-12-09T01:15:00Z",
              version: 2,
              scopeVersion: 1,
            },
          ],
        },
      });
    }
    if (pathname === `/api/v1/admin/support/tickets/${ids.questionTicketId}`) {
      return route.fulfill({
        json: {
          version: 1,
          queueId: ids.queueId,
          channel: "SYSTEM",
          destination: { kind: "AI_OUTPUT", key: ids.questionOutputId },
          questionConflict: {
            questionId: ids.questionId,
            versionNo: 3,
            description: "Stem mentions four terms while note mentions five.",
            reportCount: 2,
            outputId: ids.questionOutputId,
          },
          ticket: {
            ticketId: ids.questionTicketId,
            category: "QUESTION",
            state: "NEW",
            receivedAt: "2026-12-09T02:15:00Z",
          },
        },
      });
    }
    if (pathname === `/api/v1/admin/support/tickets/${ids.aiTicketId}`) {
      return route.fulfill({
        json: {
          version: 2,
          queueId: ids.queueId,
          ownerId: ids.studentId,
          channel: "IOS",
          destination: { kind: "AI_OUTPUT", key: ids.aiOutputId },
          ticket: {
            ticketId: ids.aiTicketId,
            category: "AI",
            state: "IN_PROGRESS",
            receivedAt: "2026-12-09T01:15:00Z",
          },
        },
      });
    }
    if (pathname === `/api/v1/admin/support/tickets/${ids.missingTicketId}`) {
      return route.fulfill({ status: 404, json: { code: "NOT_FOUND", message: "Not found" } });
    }
    if (pathname === `/api/v1/admin/support/tickets/${ids.forbiddenTicketId}`) {
      return route.fulfill({ status: 403, json: { code: "FORBIDDEN", message: "Forbidden" } });
    }
    if (pathname === `/api/v1/admin/support/tickets/${ids.questionTicketId}/ai-source`) {
      return route.fulfill({
        json: {
          outputId: ids.questionOutputId,
          feature: "EXPLANATION",
          locale: "vi",
          schemaVersion: 1,
          promptVersion: 1,
          createdAt: "2026-12-09T02:14:00Z",
          publishedAt: "2026-12-09T02:14:05Z",
          content: {
            whyCorrect: "Sum of four terms is 26.",
            contentConflict: {
              present: true,
              description: "Stem mentions four terms while note mentions five.",
            },
          },
          question: {
            questionId: ids.questionId,
            versionNo: 3,
            questionCode: "HSA-Q104",
            stem: "Find the sum of the first four terms with \\(u_1 = 2\\), \\(d = 3\\).",
            outcome: "CORRECT",
            options: [
              { label: "A", text: "20", correct: false, chosen: false },
              { label: "B", text: "26", correct: true, chosen: true },
            ],
          },
        },
      });
    }
    if (pathname === `/api/v1/admin/support/tickets/${ids.aiTicketId}/ai-source`) {
      return route.fulfill({
        json: {
          outputId: ids.aiOutputId,
          feature: "EXPLANATION",
          locale: "vi",
          schemaVersion: 1,
          promptVersion: 1,
          createdAt: "2026-12-09T01:10:00Z",
          publishedAt: "2026-12-09T01:10:05Z",
          content: {
            whyCorrect: "From \\(u_1\\) to \\(u_5\\) there are four steps of 3, so B = 14.",
            whyChosenWrong: "17 equals \\(u_6\\). <script>alert(1)</script> https://example.com",
          },
          question: {
            questionId: ids.questionId,
            versionNo: 3,
            questionCode: "HSA-Q104",
            stem: "Sequence has \\(u_1 = 2\\), \\(d = 3\\). What is the fifth term?",
            outcome: "WRONG",
            learnerAnswer: "C",
            correctAnswer: "B",
            options: [
              { label: "A", text: "11", correct: false, chosen: false },
              { label: "B", text: "14", correct: true, chosen: false },
              { label: "C", text: "17", correct: false, chosen: true },
              { label: "D", text: "20", correct: false, chosen: false },
            ],
          },
        },
      });
    }
    if (/^\/api\/v1\/admin\/support\/tickets\/[^/]+\/messages$/.test(pathname)) {
      return route.fulfill({ json: { items: [] } });
    }
    if (/^\/api\/v1\/admin\/support\/tickets\/[^/]+\/history$/.test(pathname)) {
      return route.fulfill({ json: { items: [] } });
    }
    return route.fulfill({ status: 404, json: { code: "NOT_FOUND", message: "Not found" } });
  });
}

if (!process.env.DESK_BROWSER_CASE) {
  test("support desk: internal SYSTEM question ticket, IOS AI source drawer, and 404/403 status pages", async ({ browser }) => {
    const adminUrl = (process.env.THI360_ADMIN_URL ?? "http://localhost:3001").replace(/\/+$/, "");
    const ids = {
      staffId: "00000000-0000-4000-8000-000000000010",
      queueId: "00000000-0000-4000-8000-000000000020",
      studentId: "00000000-0000-4000-8000-000000000030",
      questionTicketId: "00000000-0000-4000-8000-000000000216",
      aiTicketId: "00000000-0000-4000-8000-000000000215",
      missingTicketId: "00000000-0000-4000-8000-000000000404",
      forbiddenTicketId: "00000000-0000-4000-8000-000000000403",
      questionId: "00000000-0000-4000-8000-000000000104",
      questionOutputId: "00000000-0000-4000-8000-000000001104",
      aiOutputId: "00000000-0000-4000-8000-000000001101",
    };
    const context = await browser.newContext({
      baseURL: adminUrl,
      viewport: { width: 1280, height: 900 },
    });
    try {
      await context.addCookies([
        { name: "thi360_ctx", value: signDevCtx(ids.staffId), url: adminUrl },
        { name: "thi360_locale", value: "vi", url: adminUrl },
        { name: "thi360_theme", value: "light", url: adminUrl },
      ]);
      const page = await context.newPage();
      await stubAiDeskRoutes(page, ids);

      await page.goto("/support");
      const queueTable = page.getByRole("table", { name: "Hàng chờ hỗ trợ" });
      const systemLink = page.locator(`#ticket-${ids.questionTicketId}`);
      const systemRow = queueTable.getByRole("row").filter({ has: systemLink });
      await expect(systemRow).toContainText(`#${ids.questionTicketId.slice(0, 8)}`);
      await expect(systemRow).toContainText("Lỗi câu hỏi");
      await expect(systemRow).toContainText("SYSTEM");
      await expect(systemRow).toContainText("—");

      await systemLink.click();
      await expect(page).toHaveURL(new RegExp(`/support/${ids.questionTicketId}`));
      await expect(page.getByText("Thông tin lỗi câu hỏi")).toBeVisible();
      await expect(page.getByText("Stem mentions four terms while note mentions five.")).toBeVisible();
      await expect(page.getByText("Phiên bản 3")).toBeVisible();
      await expect(page.getByText("2 lần báo")).toBeVisible();

      await page.getByRole("button", { name: "Mở bản AI" }).first().click();
      const qDrawer = page.getByRole("dialog");
      await expect(qDrawer.getByText("Bản AI đã công bố")).toBeVisible();
      await expect(qDrawer.getByText("HSA-Q104")).toBeVisible();
      await expect(qDrawer.getByText("Sum of four terms is 26.")).toBeVisible();
      await qDrawer.getByRole("button", { name: "Đóng" }).first().click();

      await page.goto(`/support/${ids.aiTicketId}`);
      await expect(page.getByText("IOS")).toBeVisible();
      await page.getByRole("button", { name: "Mở nguồn" }).click();
      const aiDrawer = page.getByRole("dialog");
      await expect(aiDrawer.getByText("Nguồn nội dung AI")).toBeVisible();
      await expect(aiDrawer.locator(".katex").first()).toBeVisible();
      await expect(aiDrawer.getByText("Đáp án đúng", { exact: true }).first()).toBeVisible();
      await expect(aiDrawer.getByText("Học viên chọn", { exact: true })).toBeVisible();
      await expect(aiDrawer.getByText("Sai", { exact: true })).toBeVisible();
      await expect(aiDrawer.getByText("Vì sao đáp án đúng")).toBeVisible();
      await expect(aiDrawer.getByText("Phương án đã chọn sai ở đâu")).toBeVisible();
      await expect(aiDrawer.locator("script")).toHaveCount(0);
      await expect(aiDrawer.locator("a")).toHaveCount(0);

      await page.goto(`/support/${ids.missingTicketId}`);
      await expect(page.getByRole("heading", { name: "Không tìm thấy trang" })).toBeVisible();

      await page.goto(`/support/${ids.forbiddenTicketId}`);
      await expect(page.getByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeVisible();

      await context.addCookies([
        { name: "thi360_locale", value: "en", url: adminUrl },
        { name: "thi360_theme", value: "dark", url: adminUrl },
      ]);
      await page.goto(`/support/${ids.questionTicketId}`);
      await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
      await expect(page.locator("html")).toHaveAttribute("lang", "en");
      await expect(page.getByText("Question issue details")).toBeVisible();
      await expect(page.getByRole("button", { name: "Open AI output" }).first()).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(1280);
    } finally {
      await context.close();
    }
  });
}
