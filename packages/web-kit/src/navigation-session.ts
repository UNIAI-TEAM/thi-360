import { type NextRequest, NextResponse } from "next/server";
import { readCookieValue } from "./client";
import { CTX_COOKIE_NAME, type CtxClaims, verifyCtxCookie } from "./ctx";
import { LOCALE_COOKIE_NAME, parseLocaleCookie, type AppLocale } from "./preferences";
import { resolveApiBase, resolveIncomingClientIp } from "./proxy";
import { REFRESH_TOKEN_COOKIE_NAME, refreshSessionOnServer } from "./session-refresh";

export interface NavigationSession {
  /** Thông tin điều hướng của phiên; `null` khi chưa đăng nhập hoặc không làm mới được. */
  claims: CtxClaims | null;
  /** `Set-Cookie` phải gửi kèm phản hồi (cookie mới, hoặc lệnh xóa khi backend từ chối phiên). */
  setCookies: string[];
  /** Header `Cookie` đã cập nhật cho phần xử lý phía sau; `null` khi không có gì đổi. */
  cookieHeader: string | null;
  /** `true` khi làm mới phiên gặp lỗi tạm thời (5xx, mạng, quá thời gian) nên không được coi là mất phiên. */
  unavailable: boolean;
}

/**
 * Đọc phiên cho middleware trang. Cookie `thi360_ctx` chỉ sống 5 phút; khi nó hết hạn mà còn
 * `thi360_rt` thì làm mới phiên ở phía máy chủ thay vì coi như chưa đăng nhập.
 */
export async function resolveNavigationSession(request: NextRequest): Promise<NavigationSession> {
  const current = await verifyCtxCookie(request.cookies.get(CTX_COOKIE_NAME)?.value);
  if (current) {
    return { claims: current, setCookies: [], cookieHeader: null, unavailable: false };
  }

  const cookieHeader = request.headers.get("cookie") ?? "";
  const apiBase = resolveApiBase();
  if (!apiBase || !readCookieValue(cookieHeader, REFRESH_TOKEN_COOKIE_NAME)) {
    return { claims: null, setCookies: [], cookieHeader: null, unavailable: false };
  }

  const result = await refreshSessionOnServer({
    apiBase,
    cookieHeader,
    locale: parseLocaleCookie(readCookieValue(cookieHeader, LOCALE_COOKIE_NAME)),
    clientIp: resolveIncomingClientIp(request),
  });
  if (result.kind === "transient") {
    return { claims: null, setCookies: [], cookieHeader: null, unavailable: true };
  }
  if (!result.ok) {
    return { claims: null, setCookies: result.setCookies, cookieHeader: null, unavailable: false };
  }

  const claims = await verifyCtxCookie(readCookieValue(result.cookieHeader, CTX_COOKIE_NAME));
  return { claims, setCookies: result.setCookies, cookieHeader: result.cookieHeader, unavailable: false };
}

export interface SessionUnavailableCopy {
  readonly title: string;
  readonly heading: string;
  readonly body: string;
}

export type SessionUnavailableCatalog = Readonly<Record<AppLocale, SessionUnavailableCopy>>;

function escapeHtml(text: string): string {
  return text
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

export function sessionUnavailableResponse(
  catalog: SessionUnavailableCatalog,
  request?: NextRequest,
): NextResponse {
  const cookieHeader = request?.headers.get("cookie") ?? "";
  const rawLocale =
    request?.cookies.get(LOCALE_COOKIE_NAME)?.value ?? readCookieValue(cookieHeader, LOCALE_COOKIE_NAME);
  const locale = parseLocaleCookie(rawLocale);
  const copy = catalog[locale];
  const html = `<!doctype html><html lang="${locale}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light dark"><title>${escapeHtml(copy.title)}</title></head><body><main><h1>${escapeHtml(copy.heading)}</h1><p>${escapeHtml(copy.body)}</p></main></body></html>`;
  return new NextResponse(html, {
    status: 503,
    headers: {
      "content-type": "text/html; charset=utf-8",
      "cache-control": "private, no-store",
    },
  });
}

/** Gắn `Set-Cookie` của lượt làm mới (nếu có) vào một phản hồi của middleware. */
export function withSessionCookies<T extends NextResponse>(response: T, session: NavigationSession): T {
  for (const cookie of session.setCookies) {
    response.headers.append("set-cookie", cookie);
  }
  return response;
}

/** Cho request đi tiếp; nếu phiên vừa được làm mới thì phần xử lý phía sau thấy cookie mới. */
export function continueWithSession(request: NextRequest, session: NavigationSession): NextResponse {
  if (session.cookieHeader === null) {
    return withSessionCookies(NextResponse.next(), session);
  }
  const headers = new Headers(request.headers);
  headers.set("cookie", session.cookieHeader);
  return withSessionCookies(NextResponse.next({ request: { headers } }), session);
}
