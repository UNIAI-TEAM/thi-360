import { expect, type Locator, type Page } from "@playwright/test";

/** Open the visible, permitted groups before testing their links. A folded group is not an ACL. */
export async function expandedAdminNavigation(page: Page): Promise<Locator> {
  const nav = page.getByRole("navigation", { name: "Menu chính" });
  await expect(nav.locator('a[href="/"]')).toBeVisible();
  const expand = nav.getByRole("button", { name: "Mở rộng thanh menu", exact: true });
  if (await expand.isVisible()) {
    await expand.press("Enter");
    await expect(nav.getByRole("button", { name: "Thu gọn thanh menu", exact: true })).toBeVisible();
  }
  await openNavigationGroups(nav);
  return nav;
}

/** Also works in the mobile drawer, where there is no desktop rail toggle. */
export async function openNavigationGroups(nav: Locator) {
  // Keyboard activation doesn't trigger a hover preview while opening the inline group.
  for (const button of await nav.locator("button[aria-controls][data-nav-row]").all()) {
    if ((await button.getAttribute("aria-expanded")) === "false") await button.press("Enter");
  }
}


/** Locate a destination in the open sidebar, without matching dashboard shortcuts or breadcrumbs. */
export async function clickAdminMenu(page: Page, label: string) {
  const menu = await expandedAdminNavigation(page);
  await menu.getByRole("link", { name: label, exact: true }).click();
}
