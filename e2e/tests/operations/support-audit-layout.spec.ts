import {expect,test} from "@playwright/test";
import {captureFilterLayout} from "../helpers/filter-layout";

if(process.env.DESK_FILTER_LAYOUT_CASE) test("support and audit keep the selected filters in the shared header",async({page},info)=>{
  const f=JSON.parse(process.env.DESK_FILTER_LAYOUT_CASE!);
  const origin=process.env.THI360_ADMIN_URL!;
  const login=await page.request.post("/api/v1/auth/login",{headers:{origin},data:{identifier:f.operator.name,password:f.password}});
  expect(login.status()).toBe(200);
  expect((await (await page.request.get("/api/v1/me")).json()).id).toBe(f.operator.id);
  for(const [locale,theme,width] of [["en","dark",320],["vi","light",1280]] as const){
    await page.context().addCookies([{name:"thi360_locale",value:locale,url:origin},{name:"thi360_theme",value:theme,url:origin}]);
    await page.goto("/support?code="+f.ticket+"&oldestFirst=1");
    await expect(page.getByRole("heading",{name:locale==="vi"?"Hàng chờ hỗ trợ":"Support queue",exact:true})).toBeVisible();
    // UNI-3178: nút "Thêm bộ lọc" trỏ tới khung lọc nâng cao qua id sinh tự động; oldestFirst=1 mở sẵn khung.
    const more=page.locator('main form button[aria-controls][aria-expanded]');
    await expect(more).toHaveAttribute("aria-expanded","true");
    await expect(page.locator(`[id="${await more.getAttribute("aria-controls")}"]`)).toBeVisible();
    await captureFilterLayout(page,info,"support-"+locale,[width]);
    const state=page.locator('main input[type="radio"][value="IN_PROGRESS"]');
    await state.locator("..").click();
    await expect(page).toHaveURL(url=>url.searchParams.get("code")===f.ticket && url.searchParams.get("state")==="IN_PROGRESS" && url.searchParams.get("oldestFirst")==="1");
    await page.goto("/support/"+f.ticket);const history=page.locator('section[aria-labelledby="ticket-history-title"]');
    await expect(history).toContainText(locale==="en"?"Handler assigned":"Đã giao người xử lý");
    await page.setViewportSize({width,height:800});await history.scrollIntoViewIfNeeded();await page.screenshot({path:info.outputPath('history-'+locale+'-'+width+'.png')});
  }
  await page.context().addCookies([{name:"thi360_locale",value:"en",url:origin}]);
  await page.goto("/audit?actorId="+f.operator.id);
  await expect(page.getByRole("heading",{name:"Audit log",exact:true})).toBeVisible();
  await expect(page.locator('main form button[aria-controls="audit-filter-options"]')).toHaveAttribute("aria-expanded","true");
  await expect(page.locator("#audit-filter-options")).toBeVisible();
  await page.locator('main input[type="radio"][value="SUCCESS"]').locator("..").click();
  await expect(page).toHaveURL(url=>url.searchParams.get("actorId")===f.operator.id && url.searchParams.get("outcome")==="SUCCESS");
  await captureFilterLayout(page,info,"audit",[320,800,801,1280]);
});
