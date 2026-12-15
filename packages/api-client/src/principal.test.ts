import { describe, expect, it, vi } from "vitest";
import {
  PRINCIPAL_HEADER_NAME,
  PrincipalMismatchError,
  createApiClient,
  createPrincipalGuard,
  openEventStream,
} from "./index";
import { onPrincipalEpochChange } from "./principal";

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

  it("matches native Response semantics for clone, reader locks, bodyUsed, BYOB reads, and metadata", async () => {
    const principalHeaders = { [PRINCIPAL_HEADER_NAME]: "p-a" };

    async function fetchStreamResponse(guarded: boolean, raw: Response): Promise<Response> {
      const client = createApiClient("https://app.test", { fetch: async () => raw });
      if (guarded) {
        const guard = createPrincipalGuard();
        guard.bind("p-a");
        client.use(guard.middleware);
      }
      const { response } = await client.GET("/api/v1/me", { parseAs: "stream" });
      return response;
    }

    for (const guarded of [false, true]) {
      const r = await fetchStreamResponse(guarded, new Response("abc", { headers: principalHeaders }));
      const copy = r.clone();
      expect(await copy.text()).toBe("abc");
      expect(await new Response(r.body).text()).toBe("abc");
    }

    for (const guarded of [false, true]) {
      const s = await fetchStreamResponse(guarded, new Response("abc", { headers: principalHeaders }));
      const reader = s.body!.getReader();
      expect(s.body!.locked).toBe(true);
      expect(s.bodyUsed).toBe(false);
      await expect(s.text()).rejects.toThrow(TypeError);
      expect(() => s.clone()).toThrow(TypeError);
      expect(s.bodyUsed).toBe(false);

      reader.releaseLock();
      expect(s.body!.locked).toBe(false);
      const copy = s.clone();
      expect(await copy.text()).toBe("abc");
      expect(await s.text()).toBe("abc");
      expect(s.bodyUsed).toBe(true);
    }

    for (const guarded of [false, true]) {
      const t = await fetchStreamResponse(guarded, new Response("abc", { headers: principalHeaders }));
      const reader = t.body!.getReader();
      const readPromise = reader.read();
      expect(t.bodyUsed).toBe(true);
      expect((await readPromise).done).toBe(false);
      expect(t.bodyUsed).toBe(true);
      await reader.cancel();
      reader.releaseLock();
    }

    for (const guarded of [false, true]) {
      const raw = await fetch("data:application/octet-stream,abcdef");
      const client = createApiClient("https://app.test", { fetch: async () => raw });
      if (guarded) {
        const guard = createPrincipalGuard();
        guard.bind("p-a");
        client.use(guard.middleware);
      }
      const { data } = await client.GET("/api/v1/me", { parseAs: "stream" });
      const byobReader = data!.getReader({ mode: "byob" });
      const parts: string[] = [];
      const decoder = new TextDecoder();
      for (;;) {
        const result = await byobReader.read(new Uint8Array(2));
        if (result.done) break;
        expect(result.value.byteLength).toBeLessThanOrEqual(2);
        parts.push(decoder.decode(result.value));
      }
      byobReader.releaseLock();
      expect(parts.join("")).toBe("abcdef");
    }

    {
      const raw = new Response("ok", {
        status: 201,
        statusText: "Created",
        headers: { ...principalHeaders, "x-trace": "t-1" },
      });
      Object.defineProperty(raw, "redirected", { value: true });
      const wrapped = await fetchStreamResponse(true, raw);
      const copy = wrapped.clone();

      for (const candidate of [wrapped, copy]) {
        expect(candidate).toBeInstanceOf(Response);
        expect(candidate.status).toBe(201);
        expect(candidate.statusText).toBe("Created");
        expect(candidate.headers.get("x-trace")).toBe("t-1");
        expect(candidate.redirected).toBe(true);
      }
      expect(await wrapped.text()).toBe("ok");
      expect(await copy.text()).toBe("ok");
    }
  });

  it("enforces stale-epoch checks across all decode methods, both clone branches, lazy pulls, and error/lock cleanup", async () => {
    const encoder = new TextEncoder();
    const principalHeaders = {
      [PRINCIPAL_HEADER_NAME]: "p-a",
      "content-type": "application/x-www-form-urlencoded",
    };

    for (const method of ["json", "text", "blob", "arrayBuffer", "bytes", "formData"] as const) {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () => new Response(src, { headers: principalHeaders }),
      });
      client.use(guard.middleware);

      const { response } = await client.GET("/api/v1/me", { parseAs: "stream" });
      const pending = response[method]();
      await new Promise((resolve) => setTimeout(resolve, 0));
      guard.reset();
      ctl.enqueue(encoder.encode(method === "json" ? "{}" : "a=b"));
      ctl.close();

      await expect(pending).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
    }

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () => new Response(src, { headers: principalHeaders }),
      });
      client.use(guard.middleware);

      const { response } = await client.GET("/api/v1/me", { parseAs: "stream" });
      const copy = response.clone();
      const branch1 = response.text();
      const branch2 = copy.text();
      await new Promise((resolve) => setTimeout(resolve, 0));
      guard.bind("p-b");
      guard.bind("p-a");
      ctl.enqueue(encoder.encode("hello"));
      ctl.close();

      await expect(branch1).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      await expect(branch2).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      expect(src.locked).toBe(false);
    }

    for (const drainCopyFirst of [true, false]) {
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () => new Response("abc", { headers: principalHeaders }),
      });
      client.use(guard.middleware);

      const { response } = await client.GET("/api/v1/me", { parseAs: "stream" });
      const copy = response.clone();
      const first = drainCopyFirst ? copy : response;
      const second = drainCopyFirst ? response : copy;

      expect(await first.text()).toBe("abc");
      guard.reset();

      const secondReader = second.body!.getReader();
      await expect(secondReader.read()).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      secondReader.releaseLock();
    }

    {
      let pulls = 0;
      let cancelled = 0;
      const src = new ReadableStream<Uint8Array>(
        {
          pull(c) {
            pulls += 1;
            c.enqueue(encoder.encode("abc"));
          },
          cancel() {
            cancelled += 1;
          },
        },
        { highWaterMark: 0 },
      );
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () => new Response(src, { headers: principalHeaders }),
      });
      client.use(guard.middleware);

      const { response } = await client.GET("/api/v1/me", { parseAs: "stream" });
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(pulls).toBe(0);

      const reader = response.body!.getReader();
      await reader.read();
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(pulls).toBe(1);

      guard.reset();
      await expect(reader.read()).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      expect(src.locked).toBe(false);
      expect(cancelled).toBe(1);
      reader.releaseLock();
    }

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () => new Response(src, { headers: principalHeaders }),
      });
      client.use(guard.middleware);

      const { response } = await client.GET("/api/v1/me", { parseAs: "stream" });
      const reader = response.body!.getReader();
      const pending = reader.read();
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(src.locked).toBe(true);

      const transportError = new TypeError("transport");
      ctl.error(transportError);
      await expect(pending).rejects.toBe(transportError);
      expect(src.locked).toBe(false);
      reader.releaseLock();
    }
  });

  it("invalidates leftover BYOB bytes on Uint16Array/Uint32Array after A -> B -> A while delivering all 7 bytes in the same epoch", async () => {
    const principalHeaders = { [PRINCIPAL_HEADER_NAME]: "p-a" };

    for (const [View, firstBytes] of [
      [Uint16Array, 6],
      [Uint32Array, 4],
    ] as const) {
      const staleSrc = await fetch("data:application/octet-stream,abcdefg");
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () => new Response(staleSrc.body, { headers: principalHeaders }),
      });
      client.use(guard.middleware);

      const { data } = await client.GET("/api/v1/me", { parseAs: "stream" });
      const reader = data!.getReader({ mode: "byob" });
      const first = await reader.read(new View(8 / View.BYTES_PER_ELEMENT));
      expect(first.done).toBe(false);
      expect(first.value!.byteLength).toBe(firstBytes);

      guard.bind("p-b");
      guard.bind("p-a");

      await expect(reader.read(new Uint8Array(4))).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      await reader.cancel().catch(() => {});
      reader.releaseLock();

      const sameEpochSrc = await fetch("data:application/octet-stream,abcdefg");
      const sameGuard = createPrincipalGuard();
      sameGuard.bind("p-a");
      const sameClient = createApiClient("https://app.test", {
        fetch: async () => new Response(sameEpochSrc.body, { headers: principalHeaders }),
      });
      sameClient.use(sameGuard.middleware);

      const { data: sameStream } = await sameClient.GET("/api/v1/me", { parseAs: "stream" });
      const sameReader = sameStream!.getReader({ mode: "byob" });
      const collected: number[] = [];
      const initial = await sameReader.read(new View(8 / View.BYTES_PER_ELEMENT));
      expect(initial.done).toBe(false);
      expect(initial.value!.byteLength).toBe(firstBytes);
      collected.push(
        ...new Uint8Array(initial.value!.buffer, initial.value!.byteOffset, initial.value!.byteLength),
      );
      for (;;) {
        const next = await sameReader.read(new Uint8Array(4));
        if (next.done) break;
        collected.push(...next.value);
      }
      sameReader.releaseLock();
      expect(new TextDecoder().decode(new Uint8Array(collected))).toBe("abcdefg");
    }
  });

  it("rejects stale clone branch immediately before sibling cleanup across both orders and none/partial/drained sibling states", async () => {
    const principalHeaders = { [PRINCIPAL_HEADER_NAME]: "p-a" };

    for (const readCopy of [false, true]) {
      for (const mode of ["none", "partial", "drained"] as const) {
        const guard = createPrincipalGuard();
        guard.bind("p-a");
        const client = createApiClient("https://app.test", {
          fetch: async () => new Response("abcdef", { headers: principalHeaders }),
        });
        client.use(guard.middleware);

        const { response } = await client.GET("/api/v1/me", { parseAs: "stream" });
        const copy = response.clone();
        const target = readCopy ? copy : response;
        const sibling = readCopy ? response : copy;

        if (mode === "partial") {
          const siblingReader = sibling.body!.getReader();
          await siblingReader.read();
          siblingReader.releaseLock();
        } else if (mode === "drained") {
          expect(await sibling.text()).toBe("abcdef");
        }

        guard.reset();
        const reader = target.body!.getReader();
        let caught: unknown;
        let siblingCleaned = false;
        try {
          const readAttempt = reader.read().then(
            () => "delivered",
            (err: unknown) => {
              caught = err;
              return "errored";
            },
          );
          const race = await Promise.race([
            readAttempt,
            new Promise<string>((resolve) => setTimeout(() => resolve("pending"), 20)),
          ]);
          expect(race).toBe("errored");
          expect(siblingCleaned).toBe(false);
          expect(caught).toMatchObject({
            name: "PrincipalMismatchError",
            reason: "stale-epoch",
          });
        } finally {
          reader.releaseLock();
          if (mode !== "drained") {
            await sibling.body!.cancel().catch(() => {});
          }
          siblingCleaned = true;
        }
      }
    }
  });

  it("drops only the stale response when concurrent requests resolve out of order across epochs", async () => {
    const first = deferred<Response>();
    const second = deferred<Response>();
    const pendingResponses = [first.promise, second.promise];
    const guard = createPrincipalGuard();
    const mismatch = vi.fn();
    guard.onMismatch(mismatch);
    const client = createApiClient("https://app.test", {
      fetch: async () => {
        const next = pendingResponses.shift();
        if (!next) throw new Error("Unexpected fetch");
        return next;
      },
    });
    client.use(guard.middleware);

    guard.bind("p-a");
    const req1 = client.GET("/api/v1/me");

    guard.bind("p-b");
    const req2 = client.GET("/api/v1/me");

    second.resolve(
      Response.json({ id: "u-b" }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-b" } }),
    );
    const res2 = await req2;
    expect(res2.data).toEqual({ id: "u-b" });

    first.resolve(
      Response.json({ id: "u-a" }, { headers: { [PRINCIPAL_HEADER_NAME]: "p-a" } }),
    );
    await expect(req1).rejects.toMatchObject({
      name: "PrincipalMismatchError",
      reason: "stale-epoch",
    });
    expect(mismatch).not.toHaveBeenCalled();
  });

  it("issues unique sessionEventId on bind, preserves shared sessionEventId across guards, clears on reset, and rejects blank sessionEventId", () => {
    const guardA = createPrincipalGuard();
    const guardB = createPrincipalGuard();
    const observedFromListener: Array<string | null> = [];
    const unsub = onPrincipalEpochChange(guardA, () => {
      observedFromListener.push(guardA.sessionEventId());
    });

    expect(guardA.sessionEventId()).toBeNull();
    expect(guardB.sessionEventId()).toBeNull();

    guardA.bind("p-a");
    const firstId = guardA.sessionEventId();
    expect(typeof firstId).toBe("string");
    expect(firstId!.length).toBeGreaterThan(0);

    guardA.bind("p-a");
    const secondId = guardA.sessionEventId();
    expect(typeof secondId).toBe("string");
    expect(secondId!.length).toBeGreaterThan(0);
    expect(secondId).not.toBe(firstId);

    guardB.bind("p-other");
    guardB.bind("p-a");
    guardB.bind("p-a", secondId!);
    expect(guardA.epoch()).not.toBe(guardB.epoch());
    expect(guardA.sessionEventId()).toBe(secondId);
    expect(guardB.sessionEventId()).toBe(secondId);

    guardA.bind("p-a", "  evt-shared-1  ");
    expect(guardA.sessionEventId()).toBe("evt-shared-1");

    const epochBeforeInvalid = guardA.epoch();
    expect(() => guardA.bind("p-b", "   ")).toThrow(TypeError);
    expect(() => guardA.bind("p-b", "")).toThrow(TypeError);
    expect(guardA.current()).toBe("p-a");
    expect(guardA.epoch()).toBe(epochBeforeInvalid);
    expect(guardA.sessionEventId()).toBe("evt-shared-1");

    guardA.reset();
    expect(guardA.current()).toBeNull();
    expect(guardA.sessionEventId()).toBeNull();
    expect(observedFromListener).toEqual([firstId, secondId, "evt-shared-1", null]);

    unsub();
  });

  it("D-55: accepts unbound-sent response on matching first bind(A) whether headers arrive after or body is mid-read", async () => {
    const encoder = new TextEncoder();

    {
      const pendingRes = deferred<Response>();
      const guard = createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      const client = createApiClient("https://app.test", {
        fetch: async () => pendingRes.promise,
      });
      client.use(guard.middleware);

      const req = client.GET("/api/v1/me");
      await new Promise((resolve) => setTimeout(resolve, 0));

      guard.bind("p-a");
      expect(guard.epoch()).toBe(1);

      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const body = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      pendingRes.resolve(
        new Response(body, {
          status: 200,
          headers: {
            "content-type": "application/json",
            [PRINCIPAL_HEADER_NAME]: "p-a",
          },
        }),
      );
      await new Promise((resolve) => setTimeout(resolve, 0));
      ctl.enqueue(encoder.encode('{"id":"u-a-after-bind"}'));
      ctl.close();

      const result = await req;
      expect(result.response.status).toBe(200);
      expect(result.data).toEqual({ id: "u-a-after-bind" });
      expect(mismatch).not.toHaveBeenCalled();
    }

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const body = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      const response = new Response(body, {
        status: 200,
        headers: {
          "content-type": "application/json",
          [PRINCIPAL_HEADER_NAME]: "p-a",
        },
      });
      const guard = createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      const client = createApiClient("https://app.test", {
        fetch: async () => response,
      });
      client.use(guard.middleware);

      const req = client.GET("/api/v1/me");
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(response.bodyUsed).toBe(true);
      ctl.enqueue(encoder.encode('{"id":'));

      guard.bind("p-a");
      expect(guard.epoch()).toBe(1);

      ctl.enqueue(encoder.encode('"u-a-mid-body"}'));
      ctl.close();

      const result = await req;
      expect(result.response.status).toBe(200);
      expect(result.data).toEqual({ id: "u-a-mid-body" });
      expect(mismatch).not.toHaveBeenCalled();
    }
  });

  it("D-55: still rejects unbound-sent responses with mismatched or missing header (both before headers and mid-body)", async () => {
    const encoder = new TextEncoder();

    for (const headers of [
      { "content-type": "application/json", [PRINCIPAL_HEADER_NAME]: "p-b" },
      { "content-type": "application/json" },
    ]) {
      const pendingRes = deferred<Response>();
      const guard = createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      const client = createApiClient("https://app.test", {
        fetch: async () => pendingRes.promise,
      });
      client.use(guard.middleware);

      const req = client.GET("/api/v1/me");
      await new Promise((resolve) => setTimeout(resolve, 0));
      guard.bind("p-a");

      pendingRes.resolve(new Response(JSON.stringify({ id: "bad" }), { status: 200, headers }));
      await expect(req).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      expect(mismatch).not.toHaveBeenCalled();
    }

    for (const headers of [
      { "content-type": "application/json", [PRINCIPAL_HEADER_NAME]: "p-b" },
      { "content-type": "application/json" },
    ]) {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const body = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      const response = new Response(body, { status: 200, headers });
      const guard = createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      const client = createApiClient("https://app.test", {
        fetch: async () => response,
      });
      client.use(guard.middleware);

      const req = client.GET("/api/v1/me");
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(response.bodyUsed).toBe(true);

      guard.bind("p-a");
      ctl.enqueue(encoder.encode(JSON.stringify({ id: "bad-mid" })));
      ctl.close();

      await expect(req).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      expect(mismatch).not.toHaveBeenCalled();
    }
  });

  it("D-55: still rejects unbound-sent responses after bind(A)->bind(B) or bind(A)->reset()->bind(A)", async () => {
    for (const sequence of [
      (guard: ReturnType<typeof createPrincipalGuard>) => {
        guard.bind("p-a");
        guard.bind("p-b");
      },
      (guard: ReturnType<typeof createPrincipalGuard>) => {
        guard.bind("p-a");
        guard.reset();
        guard.bind("p-a");
      },
    ]) {
      const pendingRes = deferred<Response>();
      const guard = createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      const client = createApiClient("https://app.test", {
        fetch: async () => pendingRes.promise,
      });
      client.use(guard.middleware);

      const req = client.GET("/api/v1/me");
      await new Promise((resolve) => setTimeout(resolve, 0));
      sequence(guard);

      pendingRes.resolve(
        Response.json({ id: "stale" }, { headers: { [PRINCIPAL_HEADER_NAME]: guard.current()! } }),
      );
      await expect(req).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      expect(mismatch).not.toHaveBeenCalled();
    }
  });

  it("D-55: aborts an adopted first-bind response body on subsequent bind(B) or reset()", async () => {
    const encoder = new TextEncoder();
    const decoder = new TextDecoder();

    for (const nextAction of ["bind-b", "reset"] as const) {
      for (const mode of ["headers-after-bind", "mid-body-at-bind"] as const) {
        const pendingRes = deferred<Response>();
        let ctl!: ReadableStreamDefaultController<Uint8Array>;
        const body = new ReadableStream<Uint8Array>({
          start(c) {
            ctl = c;
          },
        });
        const response = new Response(body, {
          status: 200,
          headers: {
            "content-type": "text/plain",
            [PRINCIPAL_HEADER_NAME]: "p-a",
          },
        });
        const guard = createPrincipalGuard();
        const client = createApiClient("https://app.test", {
          fetch: async () => (mode === "headers-after-bind" ? pendingRes.promise : response),
        });
        client.use(guard.middleware);

        const req = client.GET("/api/v1/me", { parseAs: "stream" });
        await new Promise((resolve) => setTimeout(resolve, 0));

        let reader: ReadableStreamDefaultReader<Uint8Array>;
        if (mode === "headers-after-bind") {
          guard.bind("p-a");
          pendingRes.resolve(response);
          const opened = await req;
          reader = opened.response.body!.getReader();
        } else {
          const opened = await req;
          reader = opened.response.body!.getReader();
          ctl.enqueue(encoder.encode("part1:"));
          const firstChunk = await reader.read();
          expect(firstChunk.done).toBe(false);
          expect(decoder.decode(firstChunk.value)).toBe("part1:");
          guard.bind("p-a");
        }

        // Body is still readable after first bind(A)
        ctl.enqueue(encoder.encode("alive:"));
        const chunkAfterFirstBind = await reader.read();
        expect(chunkAfterFirstBind.done).toBe(false);
        expect(decoder.decode(chunkAfterFirstBind.value)).toBe("alive:");

        // Subsequent bind(B) or reset() must abort the adopted stream
        const nextRead = reader.read();
        if (nextAction === "bind-b") {
          guard.bind("p-b");
        } else {
          guard.reset();
        }

        ctl.enqueue(encoder.encode("too-late"));
        ctl.close();

        await expect(nextRead).rejects.toMatchObject({
          name: "PrincipalMismatchError",
          reason: "stale-epoch",
        });
      }
    }
  });

  it("D-55: accepts unbound-sent response after reset() when bind(A) matches header A", async () => {
    const encoder = new TextEncoder();

    for (const mode of ["headers-after-bind", "mid-body-at-bind"] as const) {
      const pendingRes = deferred<Response>();
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const body = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      const response = new Response(body, {
        status: 200,
        headers: {
          "content-type": "application/json",
          [PRINCIPAL_HEADER_NAME]: "p-a",
        },
      });
      const guard = createPrincipalGuard();
      guard.bind("p-old");
      guard.reset();
      expect(guard.current()).toBeNull();
      const epochAfterReset = guard.epoch();

      const client = createApiClient("https://app.test", {
        fetch: async () => (mode === "headers-after-bind" ? pendingRes.promise : response),
      });
      client.use(guard.middleware);

      const req = client.GET("/api/v1/me");
      await new Promise((resolve) => setTimeout(resolve, 0));

      if (mode === "headers-after-bind") {
        guard.bind("p-a");
        expect(guard.epoch()).toBe(epochAfterReset + 1);
        pendingRes.resolve(response);
        await new Promise((resolve) => setTimeout(resolve, 0));
      } else {
        expect(response.bodyUsed).toBe(true);
        ctl.enqueue(encoder.encode('{"id":'));
        guard.bind("p-a");
        expect(guard.epoch()).toBe(epochAfterReset + 1);
      }

      ctl.enqueue(encoder.encode(mode === "headers-after-bind" ? '{"id":"after-reset"}' : '"after-reset"}'));
      ctl.close();

      const result = await req;
      expect(result.response.status).toBe(200);
      expect(result.data).toEqual({ id: "after-reset" });
    }
  });
});
