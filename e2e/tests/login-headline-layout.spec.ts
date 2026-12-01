import { expect, test } from "@playwright/test";

const webUrl = (process.env.THI360_WEB_URL ?? "http://localhost:3000").replace(/\/+$/, "");

const HEADLINES = {
  vi: "Luyện thi đánh giá năng lực, tuyển sinh và tốt nghiệp THPT",
  en: "Practice for aptitude, admission and high school graduation exams",
} as const;

for (const locale of ["vi", "en"] as const) {
  for (const theme of ["light", "dark"] as const) {
    for (const zoom of [100, 130, 200]) {
      test(`login headline fits at 360px, ${locale}, ${theme}, text ${zoom}%`, async ({ context, page }) => {
        await page.setViewportSize({ width: 360, height: 800 });
        await context.addCookies([
          { name: "thi360_locale", value: locale, url: webUrl },
          { name: "thi360_theme", value: theme, url: webUrl },
        ]);
        await page.goto(`${webUrl}/login`);
        const headline = page.getByRole("heading", { level: 2, name: HEADLINES[locale] });
        await expect(headline).toBeVisible();
        await page.addStyleTag({ content: `html { font-size: ${zoom}% !important }` });
        await page.evaluate(() => document.fonts.ready);

        const layout = await headline.evaluate((element) => {
          const range = document.createRange();
          range.selectNodeContents(element);
          const lines = [...range.getClientRects()];
          const clippedBy: string[] = [];
          for (let box = element.parentElement; box && box !== document.body; box = box.parentElement) {
            const style = getComputedStyle(box);
            if (style.overflowX === "visible" && style.overflowY === "visible") continue;
            const rect = box.getBoundingClientRect();
            const cut = lines.some(
              (line) =>
                line.left < rect.left - 1 ||
                line.right > rect.right + 1 ||
                line.top < rect.top - 1 ||
                line.bottom > rect.bottom + 1,
            );
            if (cut) clippedBy.push(box.tagName);
          }
          return {
            clippedBy,
            overflowX: Math.max(0, element.scrollWidth - element.clientWidth),
            pageOverflowX: Math.max(0, document.documentElement.scrollWidth - document.documentElement.clientWidth),
          };
        });
        expect(layout).toEqual({ clippedBy: [], overflowX: 0, pageOverflowX: 0 });
      });
    }
  }
}
