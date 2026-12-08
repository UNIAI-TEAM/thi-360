import assert from "node:assert/strict";
import {expect} from "@playwright/test";
import {readRecovery,tabTo} from "./learner-read-recovery.mjs";

export async function checkClosedIntake({page,labels,width,out,origin}) {
  const main=page.getByRole("main");
  const contact=main.getByRole("link",{name:labels.contact,exact:true});
  const retry=main.getByRole("button",{name:labels.retry,exact:true});
  let writes=0;
  const count=request=>{
    const url=new URL(request.url());
    if(url.origin===origin && url.pathname.startsWith("/api/v1/me/support/") &&
       !["GET","HEAD","OPTIONS"].includes(request.method())) writes++;
  };
  page.on("request",count);
  try {
    const result=await readRecovery({page,labels,width,out,screen:"HT-02",
      match:u=>u.origin===origin && u.pathname==="/api/v1/me/support/intake-state",
      open:()=>page.goto(origin+"/account/support/new"),
      observe:async state=>{
        await expect(main.getByRole("heading",{name:labels.newTitle,exact:true})).toBeVisible();
        await expect(main.locator("form,textarea,input[type=file]")).toHaveCount(0);
        await expect(main.getByRole("button",{name:labels.submit,exact:true})).toHaveCount(0);
        if(state==="error"){
          await expect(main.getByText(labels.closed,{exact:true})).toHaveCount(0);
          await expect(contact).toHaveAttribute("href","/#support");
          await page.keyboard.press("Tab"); await expect(contact).toBeFocused();
          await page.keyboard.press("Shift+Tab"); await expect(retry).toBeFocused();
        }
      },
      verify:async policy=>{
        assert.deepEqual(policy,{intakeAllowed:false});
        await expect(main.getByText(labels.closed,{exact:true})).toBeVisible();
        await expect(contact).toHaveAttribute("href","/#support");
        await expect(retry).toHaveCount(0);
        return {intakeAllowed:false};
      }});
    await tabTo(page,contact); await page.keyboard.press("Enter");
    await expect(page).toHaveURL(origin+"/#support");
    await expect(page.locator("#support #support-title")).toBeInViewport();
    assert.equal(writes,0,"the closed or unavailable channel must not submit a command");
    return {...result,supportWrites:writes,publicContactReached:true};
  } finally {page.off("request",count);}
}
