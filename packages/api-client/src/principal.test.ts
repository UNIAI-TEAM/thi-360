import { describe, expect, it, vi } from "vitest";
import {
  PRINCIPAL_HEADER_NAME,
  PrincipalMismatchError,
  createApiClient,
  createPrincipalGuard,
  openEventStream,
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

  it("session epoch handles A -> B -> A, re-bind increment, same-session /me and refresh without reopening 403 stream, and drops stale in-flight responses", async () => {
    const firstA = deferred<Response>();
    const queue: Array<Promise<Response>> = [
      firstA.promise,
      Promise.resolve(
        Response.json(
          { code: "FORBIDDEN", message: "No stream permission" },
          { status: 403, headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } },
        ),
      ),
      Promise.resolve(Response.json({ ok: 1 }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } })),
      Promise.resolve(Response.json({ ok: 2 }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } })),
      Promise.resolve(
        Response.json(
          { accessTokenExpiresIn: 900 },
          { status: 200, headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } },
        ),
      ),
      Promise.resolve(
        new Response("event: ready\ndata: {}\n\n", {
          status: 200,
          headers: {
            "content-type": "text/event-stream",
            [PRINCIPAL_HEADER_NAME]: "p-a",
          },
        }),
      ),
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
    // Downstream middlewares like xsrfMiddleware replace the Request instance.
    client.use({
      onRequest({ request }) {
        return new Request(request, { headers: new Headers(request.headers) });
      },
    });

    guard.bind("p-a");
    const epochA1 = guard.epoch();
    const inFlightFromA1 = client.GET("/api/v1/me");

    const forbiddenStream = await openEventStream(client, "/api/v1/me/events", { guard });
    expect(forbiddenStream).toEqual({ kind: "rejected", status: 403, code: "FORBIDDEN" });
    const forbiddenEpoch = guard.epoch();
    expect(forbiddenEpoch).toBe(epochA1);

    await client.GET("/api/v1/me");
    await client.GET("/api/v1/me");
    expect(guard.epoch()).toBe(forbiddenEpoch);

    const refreshed = await client.POST("/api/v1/auth/refresh");
    expect(refreshed.response.status).toBe(200);
    expect(guard.epoch()).toBe(forbiddenEpoch);

    guard.bind("p-b");
    expect(guard.epoch()).toBe(epochA1 + 1);
    guard.bind("p-a");
    const epochA2 = guard.epoch();
    expect(epochA2).toBe(epochA1 + 2);

    guard.bind("p-a");
    const epochA3 = guard.epoch();
    expect(epochA3).toBe(epochA2 + 1);
    expect(epochA3).toBeGreaterThan(forbiddenEpoch);

    const reopened = await openEventStream(client, "/api/v1/me/events", { guard });
    expect(reopened.kind).toBe("open");
    if (reopened.kind === "open") {
      const iter = reopened.frames[Symbol.asyncIterator]();
      expect(await iter.next()).toEqual({ done: false, value: { event: "ready", key: null } });
      reopened.close();
    }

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

  it("drops 200 and 403 responses when epoch switches mid-body, while delivering same-epoch bodies", async () => {
    const encoder = new TextEncoder();

    for (const status of [200, 403] as const) {
      let streamController!: ReadableStreamDefaultController<Uint8Array>;
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          streamController = controller;
        },
      });
      const response = new Response(body, {
        status,
        headers: {
          "content-type": "application/json",
          [PRINCIPAL_HEADER_NAME]: "p-a",
        },
      });
      const guard = createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () => response,
      });
      client.use(guard.middleware);

      const pending = client.GET("/api/v1/me");
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(response.bodyUsed).toBe(true);

      guard.bind("p-b");
      guard.bind("p-a");

      streamController.enqueue(
        encoder.encode(JSON.stringify(status === 200 ? { id: "stale" } : { code: "OLD" })),
      );
      streamController.close();

      await expect(pending).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      expect(mismatch).not.toHaveBeenCalled();
    }

    for (const status of [200, 403] as const) {
      let streamController!: ReadableStreamDefaultController<Uint8Array>;
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          streamController = controller;
        },
      });
      const response = new Response(body, {
        status,
        headers: {
          "content-type": "application/json",
          [PRINCIPAL_HEADER_NAME]: "p-a",
        },
      });
      const guard = createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () => response,
      });
      client.use(guard.middleware);

      const pending = client.GET("/api/v1/me");
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(response.bodyUsed).toBe(true);

      streamController.enqueue(
        encoder.encode(JSON.stringify(status === 200 ? { id: "fresh" } : { code: "FORBIDDEN" })),
      );
      streamController.close();

      const result = await pending;
      if (status === 200) {
        expect(result.data).toEqual({ id: "fresh" });
      } else {
        expect(result.error).toEqual({ code: "FORBIDDEN" });
      }
      expect(mismatch).not.toHaveBeenCalled();
    }
  });
});
