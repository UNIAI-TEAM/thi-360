import {test, expect} from "@playwright/test";
import type {BrowserContext} from "@playwright/test";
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
  await manager.getByRole("button",{name:"Nhận xử lý",exact:true}).click();
  const claim=manager.waitForResponse(r=>new URL(r.url()).pathname===pendingPath+"/assignments"&&r.request().method()==="POST");
  await manager.getByRole("dialog").getByRole("button",{name:"Xác nhận"}).click();expect((await claim).status()).toBe(200);
  await manager.reload();
  await manager.getByRole("button",{name:"Phản hồi công khai",exact:true}).click();
  const publicReply=manager.getByRole("dialog");
  await publicReply.getByRole("textbox").fill("Desk is checking the verified payment.");
  const sent=manager.waitForResponse(r=>new URL(r.url()).pathname===pendingPath+"/replies"&&r.request().method()==="POST");
  await publicReply.getByRole("button",{name:"Xác nhận"}).click();
  const ack=await sent;expect(ack.status()).toBe(200);expect((await ack.json()).result).toBe("RECORDED");
  await expect(manager.getByText("Desk is checking the verified payment.",{exact:true})).toBeVisible();
  const afterRead=await manager.request.get(pendingPath);expect(afterRead.status()).toBe(200);
  const after=(await afterRead.json()).destination.grantClock;
  expect(after).toEqual(before);
  await expect(manager.getByText("Hạn cấp bài",{exact:true}).locator("xpath=following-sibling::dd[1]/time")).toHaveAttribute("datetime",before.dueAt);
  await info.attach("reply-before-grant",{contentType:"application/json",body:JSON.stringify({ticket:f.grantTicket,
    receivedAt:before.receivedAt,dueAt:before.dueAt,afterReply:after.state,grantedAt:after.grantedAt,replyStatus:ack.status()})});
  await second.goto("/support?code="+f.ticket);await expect(second.getByText("0 phiếu khớp bộ lọc")).toBeVisible();
  await first.goto("/support?code="+f.ticket);await first.getByRole("link",{name:f.ticket,exact:true}).click();
  const ticketUrl = new URL(first.url());
  const clockPath="/api/v1/admin/support/tickets/"+f.ticket+"/refund-clock";
  const clockRead=await first.request.get(clockPath);
  expect(clockRead.status()).toBe(200);
  const clock=await clockRead.json();
  expect(clock.response).toBe("DUE_UNANSWERED");
  expect(clock.responseDueAt).toBe("2020-12-15T10:30:00Z");
  const stamp=(label:string)=>first.getByText(label,{exact:true}).locator("xpath=following-sibling::dd[1]/time");
  await expect(first.getByText("Đến hạn, chưa phản hồi email")).toBeVisible();
  await expect(stamp("Email đầu tiên")).toHaveAttribute("datetime","2020-12-10T02:30:00Z");
  await expect(stamp("Email hợp lệ")).toHaveAttribute("datetime","2020-12-10T03:00:00Z");
  await expect(stamp("Tiếp nhận kỹ thuật")).toHaveAttribute("datetime","2020-12-10T01:00:00Z");
  await expect(stamp("Hạn phản hồi")).toHaveAttribute("datetime",clock.responseDueAt);
  await expect(stamp("Hạn phản hồi")).toContainText("17:30");
  await expect(first.getByText("Phản hồi email của nhân viên",{exact:true}).locator("xpath=following-sibling::dd[1]")).toHaveText("Chưa xác định");
  await first.getByRole("link",{name:"Tra nhật ký của phiếu"}).click();
  await expect(first).toHaveURL(u => u.pathname === "/audit" &&
    u.searchParams.get("targetType") === "TICKET" && u.searchParams.get("targetId") === f.ticket);
  await expect(first.getByRole("textbox",{name:"Mã đối tượng",exact:true})).toHaveValue(f.ticket);
  await first.getByRole("link",{name:"Quay lại",exact:true}).click();
  await expect(first).toHaveURL(ticketUrl.href);
  await first.getByRole("link",{name:"Về hàng chờ",exact:true}).click();
  const row = first.getByRole("link",{name:f.ticket,exact:true});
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
  for(const page of [first,manager]){await page.getByRole("button",{name:"Nhận xử lý",exact:true}).click();}
  const requests=[first,manager].map(p=>p.waitForResponse(r=>r.url().endsWith("/assignments")&&r.request().method()==="POST"));
  await Promise.all([first,manager].map(p=>p.getByRole("button",{name:"Xác nhận",exact:true}).click()));
  expect((await Promise.all(requests)).map(r=>r.status()).sort()).toEqual([200,409]);
  await first.reload();await manager.reload();
  await first.getByRole("button",{name:"Phản hồi công khai",exact:true}).click();
  const reply=first.getByRole("dialog");await reply.getByRole("textbox").fill("Desk public draft");await first.keyboard.press("Escape");
  await expect(first.getByRole("button",{name:"Phản hồi công khai",exact:true})).toBeFocused();
  await first.getByRole("button",{name:"Viết ghi chú nội bộ"}).click();
  await expect(first.getByRole("dialog").getByRole("textbox")).toHaveValue("");
  await first.getByRole("dialog").getByRole("textbox").fill("Desk private investigation");
  await first.getByRole("dialog").getByRole("button",{name:"Xác nhận"}).click();
  await expect(first.getByText("Desk private investigation",{exact:true})).toBeVisible();
  await first.screenshot({path:info.outputPath("ticket-320.png")});
  await manager.reload();await manager.getByRole("button",{name:"Chuyển nhóm",exact:true}).click();
  const move=manager.getByRole("dialog");await move.getByLabel("Mã nhóm tiếp nhận").fill(f.destination);
  await expect(move.getByRole("button",{name:"Xác nhận"})).toBeDisabled();
  await move.getByLabel("Lý do").fill("Second queue will investigate");await move.getByRole("button",{name:"Xác nhận"}).click();
  await expect(second.getByRole("link",{name:f.ticket,exact:true})).toBeVisible();
  await expect(first.getByText("Không còn quyền đọc hoặc hồ sơ không tồn tại.")).toBeVisible();
  await expect(first.getByText("Desk private investigation")).toHaveCount(0);
  await expect(first.getByText("Đến hạn, chưa phản hồi email")).toHaveCount(0);
  const revoked=(await first.request.get(clockPath)).status();
  expect([403,404]).toContain(revoked);
  await info.attach("refund-clock",{contentType:"application/json",body:JSON.stringify({ticket:f.ticket,
    status:clock.response,dueAt:clock.responseDueAt,first:clock.firstEmail.effectiveAt,
    valid:clock.validEmail.effectiveAt,calendar:clock.calendars["2020"].version,browserZone:"UTC",shown:"17:30",revoked})});
  expect([403,404]).toContain((await first.request.get("/api/v1/admin/support/tickets/"+f.ticket+"/messages")).status());
  await second.getByRole("link",{name:f.ticket,exact:true}).click();
  await expect(second.getByText("Desk private investigation",{exact:true})).toBeVisible();
  await expect(second.getByRole("link",{name:"Tra nhật ký của phiếu"})).toHaveCount(0);
  await expect(second.getByRole("link",{name:"Mở đơn hàng liên quan"})).toHaveCount(0);
  await second.screenshot({path:info.outputPath("destination-1280.png")});
  for (const [width,theme,locale] of [[320,"dark","en"],[1280,"light","vi"]] as const) {
    await second.setViewportSize({width,height:800});
    await second.context().addCookies([{name:"thi360_locale",value:locale,url:origin},{name:"thi360_theme",value:theme,url:origin}]);
    await second.reload();
    await expect(second.locator("html")).toHaveAttribute("data-theme",theme);
    await expect(second.locator("html")).toHaveAttribute("lang",locale);
    await expect(second.getByRole("button",{name:locale==="vi"?"Phản hồi công khai":"Public reply",exact:true})).toBeVisible();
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
    const row=second.getByRole("link",{name:f.ticket,exact:true});
    const frame=second.getByRole("main").getByRole(width===320?"list":"table",{name:locale==="vi"?"Hàng chờ hỗ trợ":"Support queue"});
    const record=frame.getByRole(width===320?"listitem":"row").filter({has:row});
    await expect(record).toContainText(item.accountId);
    await expect(record).toContainText(item.assignee?.id??(locale==="vi"?"Chưa giao":"Unassigned"));
    await expect(record.locator("time")).toHaveAttribute("datetime",item.receivedAt);
    // "HH:mm:ss dd/MM/yyyy" theo giờ Việt Nam, không kèm GMT, giống nhau ở vi và en.
    const p=Object.fromEntries(new Intl.DateTimeFormat("en-GB",{
      timeZone:"Asia/Ho_Chi_Minh",year:"numeric",month:"2-digit",day:"2-digit",
      hourCycle:"h23",hour:"2-digit",minute:"2-digit",second:"2-digit",
    }).formatToParts(new Date(item.receivedAt)).map(x=>[x.type,x.value]));
    const localTime=`${p.hour==="24"?"00":p.hour}:${p.minute}:${p.second} ${p.day}/${p.month}/${p.year}`;
    await expect(record.locator("time")).toHaveText(localTime);
    const stateLabels=locale==="vi"?{NEW:"Mới",IN_PROGRESS:"Đang xử lý",RESOLVED:"Đã đóng"}:{NEW:"New",IN_PROGRESS:"In progress",RESOLVED:"Resolved"};
    expect(Object.keys(stateLabels)).toContain(item.state);
    const stateLabel=stateLabels[item.state as keyof typeof stateLabels];
    await expect(record.locator("[data-tone]")).toHaveText(stateLabel);
    expect(await second.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await expect(second.getByRole("status").filter({hasText:locale==="vi"?"Tiếp nhận cũ nhất trước":"Oldest received first"})).toBeVisible();
    await captureFilterLayout(second,info,"support-"+locale,[width]);
    await row.scrollIntoViewIfNeeded();
    await expect(row).toBeInViewport();
    await second.screenshot({path:info.outputPath("queue-"+locale+"-"+theme+"-"+width+".png")});
    await row.click();
    const header=second.locator('header[data-slot="detail-header"]');
    await expect(header).toContainText(f.ticket);
    await expect(header.locator('[data-tone]')).toHaveText(stateLabel);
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
      locale,width,returnTicket:f.ticket,focusRestored:true,clearedUrl:new URL(second.url()).pathname,
      query:Object.fromEntries(new URL(response.url()).searchParams),status:response.status(),
      layout:width===320?"cards":"table",ownerMatched:true,assigneeMatched:true,receivedAt:item.receivedAt,localTime,state:item.state,detailStateShown:true
    })});
    await second.goto("/support/"+f.ticket);
  }
 }finally{await Promise.all(contexts.map(c=>c.close()));}
});
