import { expect, type Page, type TestInfo } from "@playwright/test";

/** Capture the top of the real page, including the shell and the controls, at the mobile menu boundary. */
export async function captureFilterLayout(page:Page,info:TestInfo,screen:string,widths:readonly number[]) {
  const prior=page.viewportSize();
  try {
    for(const width of widths){
      await page.setViewportSize({width,height:800});
      const main=page.getByRole("main");
      await main.getByRole("heading",{level:1}).scrollIntoViewIfNeeded();
      await expect(main.getByRole("heading",{level:1})).toBeInViewport();
      const form=main.locator("form").first();
      await expect(form).toBeVisible();
      await expect.poll(()=>page.evaluate(()=>{
        const root=document.documentElement,content=document.querySelector("main")!;
        return root.scrollWidth<=root.clientWidth+1 && content.scrollWidth<=content.clientWidth+1;
      })).toBe(true);
      for(const button of await form.getByRole("combobox").all()){
        if(!await button.isVisible())continue;
        const rect=await button.boundingBox();expect(rect).not.toBeNull();
        expect(rect!.x).toBeGreaterThanOrEqual(0);expect(rect!.x+rect!.width).toBeLessThanOrEqual(width+1);
      }
      await page.screenshot({path:info.outputPath(screen+"-header-"+width+".png")});
    }
  } finally {
    if(prior)await page.setViewportSize(prior);
  }
}
