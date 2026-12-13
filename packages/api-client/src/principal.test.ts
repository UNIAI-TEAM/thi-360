import { describe, expect, it, vi } from "vitest";
import {
  PRINCIPAL_HEADER_NAME,
  PrincipalMismatchError,
  createApiClient,
  createPrincipalGuard,
} from "./index";

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

describe("PrincipalGuard", () => {
  it("passes matching principal and headerless responses through, rejects mismatched principal", async () => {
    const responses = [
      Response.json({ id: "u1" }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } }),
      Response.json({ mode: "light" }),
      Response.json({ id: "u2" }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-b" } }),
    ];
    const client = createApiClient("https://app.test", {
      fetch: async () => {
        const next = responses.shift();
        if (!next) throw new Error("Unexpected fetch");
        return next;
      },
    });
    const guard = createPrincipalGuard();
    const mismatch = vi.fn();
    const unsub = guard.onMismatch(mismatch);
    client.use(guard.middleware);

    guard.bind("p-a");
    expect(guard.current()).toBe("p-a");
    expect(guard.epoch()).toBe(1);

    const matched = await client.GET("/api/v1/me");
    expect(matched.response.status).toBe(200);
    expect(mismatch).not.toHaveBeenCalled();

    const publicReply = await client.GET("/api/v1/appearance");
    expect(publicReply.response.status).toBe(200);
    expect(mismatch).not.toHaveBeenCalled();

    await expect(client.GET("/api/v1/me")).rejects.toThrow(PrincipalMismatchError);
    expect(mismatch).toHaveBeenCalledTimes(1);

    unsub();
  });

  it("session epoch handles A -> B -> A, re-bind increment, same-session rechecks, and drops stale in-flight responses", async () => {
    const firstA = deferred<Response>();
    const queue: Array<Promise<Response>> = [
      firstA.promise,
      Promise.resolve(Response.json({ ok: 1 }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } })),
      Promise.resolve(Response.json({ ok: 2 }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } })),
      Promise.resolve(Response.json({ ok: 3 }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } })),
    ];
    const client = createApiClient("https://app.test", {
      fetch: async () => {
        const next = queue.shift();
        if (!next) throw new Error("Unexpected fetch");
        return next;
      },
    });
    const guard = createPrincipalGuard();
    const mismatch = vi.fn();
    guard.onMismatch(mismatch);
    client.use(guard.middleware);
    // Simulate a downstream middleware replacing the Request instance (like xsrfMiddleware).
    client.use({
      onRequest({ request }) {
        return new Request(request, { headers: new Headers(request.headers) });
      },
    });

    guard.bind("p-a");
    const epochA1 = guard.epoch();
    const inFlightFromA1 = client.GET("/api/v1/me");

    await client.GET("/api/v1/me");
    await client.GET("/api/v1/me");
    expect(guard.epoch()).toBe(epochA1);

    guard.bind("p-b");
    expect(guard.epoch()).toBe(epochA1 + 1);
    guard.bind("p-a");
    const epochA2 = guard.epoch();
    expect(epochA2).toBe(epochA1 + 2);

    guard.bind("p-a");
    const epochA3 = guard.epoch();
    expect(epochA3).toBe(epochA2 + 1);

    firstA.resolve(Response.json({ stale: true }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } }));
    await expect(inFlightFromA1).rejects.toMatchObject({
      name: "PrincipalMismatchError",
      reason: "stale-epoch",
    });
    expect(mismatch).not.toHaveBeenCalled();

    const fresh = await client.GET("/api/v1/me");
    expect(fresh.response.status).toBe(200);
    expect(guard.epoch()).toBe(epochA3);

    guard.reset();
    expect(guard.current()).toBeNull();
    expect(guard.epoch()).toBe(epochA3 + 1);
  });
});
