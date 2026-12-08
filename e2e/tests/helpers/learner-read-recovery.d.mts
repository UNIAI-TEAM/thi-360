import type {Locator, Page} from "@playwright/test";

/** Presses Tab until `target` has focus; fails after `limit` presses (default 32). */
export function tabTo(page: Page, target: Locator, limit?: number): Promise<void>;
