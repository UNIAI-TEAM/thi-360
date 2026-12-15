import { afterEach, describe, expect, it, vi } from "vitest";
import {
  XSRF_HEADER_NAME,
  createUnauthorizedRecovery,
  readCookieValue,
  xsrfMiddleware,
} from "./client";

describe("xsrfMiddleware", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("đọc giá trị cookie theo tên và gắn X-XSRF-TOKEN cho request ghi", async () => {
    expect(readCookieValue("a=1; thi360_xsrf=tok%2D1; b=2", "thi360_xsrf")).toBe("tok-1");
    expect(readCookieValue("a=1", "thi360_xsrf")).toBeNull();

    vi.stubGlobal("document", { cookie: "thi360_xsrf=xsrf-abc" });

    const getReq = new Request("http://localhost:3000/api/v1/me", { method: "GET" });
    const getResult = await xsrfMiddleware.onRequest?.({
      request: getReq,
      schemaPath: "/api/v1/me",
      params: {},
      options: {} as never,
      id: "1",
    });
    expect((getResult as Request).headers.get(XSRF_HEADER_NAME)).toBeNull();

    const postReq = new Request("http://localhost:3000/api/v1/auth/logout", { method: "POST" });
    const postResult = await xsrfMiddleware.onRequest?.({
      request: postReq,
      schemaPath: "/api/v1/auth/logout",
      params: {},
      options: {} as never,
      id: "2",
    });
    expect((postResult as Request).headers.get(XSRF_HEADER_NAME)).toBe("xsrf-abc");
  });
});

describe("createUnauthorizedRecovery", () => {
  function stubWindow(href = "http://localhost:3000/home") {
    const store = new Map<string, string>();
    vi.stubGlobal("window", {
      location: { href },
      sessionStorage: {
        getItem: (key: string) => store.get(key) ?? null,
        setItem: (key: string, value: string) => store.set(key, value),
        removeItem: (key: string) => store.delete(key),
      },
    });
  }

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  const getErrorStatus = (error: unknown): number | null => {
    if (typeof error === "object" && error !== null && "status" in error && typeof error.status === "number") {
      return error.status;
    }
    return null;
  };

  it("transient refresh keeps session and allows subsequent recovery", async () => {
    stubWindow("http://localhost:3000/home");
    const refreshSession = vi
      .fn<() => Promise<void>>()
      .mockRejectedValueOnce({ status: 503 })
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockResolvedValueOnce(undefined);
    const clearSessionBestEffort = vi.fn<() => Promise<void>>().mockResolvedValue(undefined);
    const onReload = vi.fn();
    const onRedirectLogin = vi.fn();

    const recovery = createUnauthorizedRecovery({
      refreshSession,
      clearSessionBestEffort,
      getErrorStatus,
      onReload,
      onRedirectLogin,
    });

    await recovery.handleUnauthorized();
    expect(clearSessionBestEffort).not.toHaveBeenCalled();
    expect(onRedirectLogin).not.toHaveBeenCalled();
    expect(onReload).not.toHaveBeenCalled();

    await recovery.handleUnauthorized();
    expect(clearSessionBestEffort).not.toHaveBeenCalled();
    expect(onRedirectLogin).not.toHaveBeenCalled();
    expect(onReload).not.toHaveBeenCalled();

    await recovery.handleUnauthorized();
    expect(refreshSession).toHaveBeenCalledTimes(3);
    expect(clearSessionBestEffort).not.toHaveBeenCalled();
    expect(onRedirectLogin).not.toHaveBeenCalled();
    expect(onReload).toHaveBeenCalledWith("http://localhost:3000/home");
  });

  it("real 401 refresh rejection redirects to login without clearing session", async () => {
    stubWindow("http://localhost:3000/home");
    const refreshSession = vi.fn<() => Promise<void>>().mockRejectedValueOnce({ status: 401 });
    const clearSessionBestEffort = vi.fn<() => Promise<void>>().mockResolvedValue(undefined);
    const onReload = vi.fn();
    const onRedirectLogin = vi.fn();

    const recovery = createUnauthorizedRecovery({
      refreshSession,
      clearSessionBestEffort,
      getErrorStatus,
      onReload,
      onRedirectLogin,
    });

    await recovery.handleUnauthorized();
    expect(clearSessionBestEffort).not.toHaveBeenCalled();
    expect(onReload).not.toHaveBeenCalled();
    expect(onRedirectLogin).toHaveBeenCalledWith("http://localhost:3000/home");
  });

  it("real 403 refresh rejection clears session and redirects to login", async () => {
    stubWindow("http://localhost:3000/home");
    const refreshSession = vi.fn<() => Promise<void>>().mockRejectedValueOnce({ status: 403 });
    const clearSessionBestEffort = vi.fn<() => Promise<void>>().mockResolvedValue(undefined);
    const onReload = vi.fn();
    const onRedirectLogin = vi.fn();

    const recovery = createUnauthorizedRecovery({
      refreshSession,
      clearSessionBestEffort,
      getErrorStatus,
      onReload,
      onRedirectLogin,
    });

    await recovery.handleUnauthorized();
    expect(clearSessionBestEffort).toHaveBeenCalledTimes(1);
    expect(onRedirectLogin).toHaveBeenCalledWith("http://localhost:3000/home");
  });
});
