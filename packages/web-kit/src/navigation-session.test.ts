import { NextRequest } from "next/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { CTX_COOKIE_NAME, signCtxCookie } from "./ctx";
import { resolveNavigationSession, sessionUnavailableResponse } from "./navigation-session";
import { resetSessionRefreshRegistry } from "./session-refresh";

const API = "http://api.internal:8080";
const SECRET = "ctx-dev-only-change-me-32-bytes!!";
const USER_ID = "00000000-0000-4000-8000-000000000003";
const fetchMock = vi.fn<typeof fetch>();

async function refreshedResponse() {
  const ctx = await signCtxCookie(
    { userId: USER_ID, realm: "APP", access: "EXAM", version: 2, expiresAt: Math.floor(Date.now() / 1000) + 300 },
    SECRET,
  );
  const headers = new Headers();
  headers.append("set-cookie", "thi360_at=at2; Path=/; Max-Age=300; HttpOnly");
  headers.append("set-cookie", "thi360_rt=rt2; Path=/; Max-Age=28800; HttpOnly");
  headers.append("set-cookie", `${CTX_COOKIE_NAME}=${ctx}; Path=/; Max-Age=300; HttpOnly`);
  headers.append("set-cookie", "thi360_xsrf=x2; Path=/; Max-Age=28800");
  return new Response("{}", { status: 200, headers });
}

beforeEach(() => {
  resetSessionRefreshRegistry();
  vi.stubEnv("THI360_API_URL", API);
  vi.stubEnv("THI360_CTX_SECRET", SECRET);
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  fetchMock.mockReset();
});

describe("resolveNavigationSession", () => {
  it("returns claims without unavailable when thi360_ctx is valid", async () => {
    const valid = await signCtxCookie(
      { userId: USER_ID, realm: "APP", access: "EXAM", version: 1, expiresAt: Math.floor(Date.now() / 1000) + 300 },
      SECRET,
    );
    const session = await resolveNavigationSession(
      new NextRequest("http://localhost:3000/home", {
        headers: { cookie: `${CTX_COOKIE_NAME}=${valid}` },
      }),
    );

    expect(session.claims?.userId).toBe(USER_ID);
    expect(session.unavailable).toBe(false);
    expect(session.setCookies).toEqual([]);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("returns guest session (not unavailable) when thi360_rt is absent", async () => {
    const session = await resolveNavigationSession(new NextRequest("http://localhost:3000/home"));
    expect(session).toEqual({ claims: null, setCookies: [], cookieHeader: null, unavailable: false });
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it.each([
    ["503", () => fetchMock.mockResolvedValueOnce(new Response("{}", { status: 503 }))],
    ["network error", () => fetchMock.mockRejectedValueOnce(new Error("ECONNREFUSED"))],
    ["timeout", () => fetchMock.mockRejectedValueOnce(new DOMException("Timeout", "TimeoutError"))],
  ])("marks session unavailable without deletion cookies on transient refresh %s, then recovers", async (_label, setup) => {
    setup();
    fetchMock.mockResolvedValueOnce(await refreshedResponse());
    const req = () =>
      new NextRequest("http://localhost:3000/home", {
        headers: { cookie: "thi360_rt=rt-1; thi360_xsrf=x1" },
      });

    const first = await resolveNavigationSession(req());
    expect(first).toEqual({ claims: null, setCookies: [], cookieHeader: null, unavailable: true });

    const second = await resolveNavigationSession(req());
    expect(second.unavailable).toBe(false);
    expect(second.claims?.userId).toBe(USER_ID);
    expect(second.setCookies).toHaveLength(4);
  });

  it("returns rejected session with deletion cookies on real 401 refresh failure", async () => {
    const headers = new Headers();
    headers.append("set-cookie", "thi360_rt=; Path=/; Max-Age=0; HttpOnly");
    fetchMock.mockResolvedValueOnce(new Response("{}", { status: 401, headers }));

    const session = await resolveNavigationSession(
      new NextRequest("http://localhost:3000/home", {
        headers: { cookie: "thi360_rt=rt-1; thi360_xsrf=x1" },
      }),
    );

    expect(session).toEqual({
      claims: null,
      setCookies: ["thi360_rt=; Path=/; Max-Age=0; HttpOnly"],
      cookieHeader: null,
      unavailable: false,
    });
  });
});

describe("sessionUnavailableResponse", () => {
  it("returns static 503 page in vi by default and en for thi360_locale=en without set-cookie", async () => {
    const viRes = sessionUnavailableResponse(new NextRequest("http://localhost:3000/home"));
    expect(viRes.status).toBe(503);
    expect(viRes.headers.get("location")).toBeNull();
    expect(viRes.headers.getSetCookie()).toEqual([]);
    expect(viRes.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expect(viRes.headers.get("cache-control")).toBe("private, no-store");
    const viHtml = await viRes.text();
    expect(viHtml).toContain('lang="vi"');
    expect(viHtml).toContain("Hệ thống đang tạm gián đoạn");

    const enRes = sessionUnavailableResponse(
      new NextRequest("http://localhost:3000/home", {
        headers: { cookie: "thi360_locale=en" },
      }),
    );
    expect(enRes.status).toBe(503);
    const enHtml = await enRes.text();
    expect(enHtml).toContain('lang="en"');
    expect(enHtml).toContain("Service temporarily unavailable");
  });
});
