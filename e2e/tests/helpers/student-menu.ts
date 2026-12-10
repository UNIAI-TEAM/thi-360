import { expect, type Page } from "@playwright/test";

/**
 * Nút tài khoản trên đầu trang học viên chỉ còn ảnh đại diện; tên người đang đăng nhập nằm ở đầu menu
 * (họ tên, chưa có thì tên đăng nhập). Mở menu, đối chiếu với /api/v1/me của đúng phiên rồi đóng lại.
 */
export async function expectStudentMenuFor(page: Page, username: string) {
  const me = await (await page.request.get(new URL("/api/v1/me", page.url()).toString())).json() as {
    username: string;
    fullName?: string | null;
  };
  expect(me.username).toBe(username);
  await page.getByRole("button", { name: "Menu tài khoản" }).click();
  await expect(page.getByRole("menu")).toContainText(me.fullName?.trim() || username);
  await page.keyboard.press("Escape");
  await expect(page.getByRole("menu")).toHaveCount(0);
}
