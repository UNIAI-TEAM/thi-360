import type { Category } from "./submission";

const order = /^\/account\/orders\/[A-Za-z0-9_-]+$/;
const result = /^\/attempts\/[A-Za-z0-9-]+\/result$/;
export function returnPath(value: string | null) {
  if (!value || !value.startsWith("/") || /[\\\r\n]/.test(value)) return "/account/support";
  try {
    const parsed = new URL(value, "https://local.invalid");
    if (parsed.origin !== "https://local.invalid") return "/account/support";
    if (parsed.pathname === "/history" || parsed.pathname === "/account/support" ||
      order.test(parsed.pathname) || result.test(parsed.pathname)) return parsed.pathname + parsed.search + parsed.hash;
  } catch { /* An invalid return address goes to the request list. */ }
  return "/account/support";
}
export function composeLink(kind: Category, id: string, from: string) {
  return "/account/support/new?" + new URLSearchParams({ kind, source: id, from: returnPath(from) });
}
