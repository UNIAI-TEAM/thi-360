import { getEventListeners } from "node:events";
import { describe, expect, it, vi } from "vitest";
import {
  PRINCIPAL_HEADER_NAME,
  type SseFrame,
  createApiClient,
  createPrincipalGuard,
  openEventStream,
} from "./index";

function streamFromChunks(chunks: ReadonlyArray<string | Uint8Array>): ReadableStream<Uint8Array> {
  const encoder = new TextEncoder();
  return new ReadableStream<Uint8Array>({
    start(controller) {
      for (const chunk of chunks) {
        controller.enqueue(typeof chunk === "string" ? encoder.encode(chunk) : chunk);
      }
      controller.close();
    },
  });
}

async function collect(frames: AsyncIterable<SseFrame>): Promise<SseFrame[]> {
  const out: SseFrame[] = [];
  for await (const frame of frames) {
    out.push(frame);
  }
  return out;
}

describe("openEventStream", () => {
  it("principal mismatch returns mismatch without distributing any frames", async () => {
    for (const attachMiddleware of [true, false]) {
      let bodyCancelled = false;
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          controller.enqueue(new TextEncoder().encode('event: ready\ndata: {}\n\n'));
        },
        cancel() {
          bodyCancelled = true;
        },
      });
      const client = createApiClient("https://app.test", {
        fetch: async () =>
          new Response(body, {
            status: 200,
            headers: {
              "content-type": "text/event-stream",
              [PRINCIPAL_HEADER_NAME]: "p-other",
            },
          }),
      });
      const guard = createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      if (attachMiddleware) {
        client.use(guard.middleware);
      }
      guard.bind("p-expected");

      const result = await openEventStream(client, "/api/v1/me/events", { guard });
      expect(result).toEqual({ kind: "mismatch" });
      expect(mismatch).toHaveBeenCalledTimes(1);
      expect(bodyCancelled).toBe(true);
    }
  });

  it("returns rejected with HTTP status and error code on 401/403/503 before first frame", async () => {
    const replies = [
      Response.json({ code: "ACCESS_EXPIRED", message: "Expired" }, { status: 401 }),
      Response.json({ code: "FORBIDDEN", message: "No permission" }, { status: 403 }),
      new Response("Service Unavailable", { status: 503 }),
    ];
    const client = createApiClient("https://app.test", {
      fetch: async () => {
        const next = replies.shift();
        if (!next) throw new Error("Unexpected fetch");
        return next;
      },
    });
    const guard = createPrincipalGuard();
    guard.bind("p-a");
    client.use(guard.middleware);

    expect(await openEventStream(client, "/api/v1/me/events", { guard })).toEqual({
      kind: "rejected",
      status: 401,
      code: "ACCESS_EXPIRED",
    });
    expect(await openEventStream(client, "/api/v1/admin/events", { guard })).toEqual({
      kind: "rejected",
      status: 403,
      code: "FORBIDDEN",
    });
    expect(await openEventStream(client, "/api/v1/me/events", { guard })).toEqual({
      kind: "rejected",
      status: 503,
      code: null,
    });
  });

  it("parses WHATWG SSE: CRLF, comments, mid-line chunks, split UTF-8 bytes, and skips invalid JSON frames", async () => {
    const encoder = new TextEncoder();
    const vietnameseKey = "phiếu-hỗ-trợ-01";
    const keyEventBytes = encoder.encode(`event: support.thread\ndata: {"key":"${vietnameseKey}"}\n\n`);
    // Split right in the middle of the multi-byte UTF-8 sequence for "ế" inside "phiếu".
    const splitPoint = encoder.encode('event: support.thread\ndata: {"key":"phi').length + 1;

    const chunks: Array<string | Uint8Array> = [
      "\uFEFF: keep-alive comment\r\n",
      "event: ready\r",
      "\ndata: {}\r\n\r\n",
      ": another comment\n",
      "event: attempt\ndata: not-json\n\n",
      "event: attempt\ndata: [1,2,3]\n\n",
      "event: attempt\ndata: {\"key\": 42}\n\n",
      "eve",
      "nt: learner.bell\nda",
      "ta: {}\n\n",
      keyEventBytes.slice(0, splitPoint),
      keyEventBytes.slice(splitPoint),
      "event: ping\r\ndata: {}\r\n\r\n",
    ];

    const client = createApiClient("https://app.test", {
      fetch: async (request) => {
        expect(request.headers.get("accept")).toBe("text/event-stream");
        return new Response(streamFromChunks(chunks), {
          status: 200,
          headers: {
            "content-type": "text/event-stream",
            [PRINCIPAL_HEADER_NAME]: "p-a",
          },
        });
      },
    });
    const guard = createPrincipalGuard();
    guard.bind("p-a");
    client.use(guard.middleware);

    const opened = await openEventStream(client, "/api/v1/me/events", { guard });
    expect(opened.kind).toBe("open");
    if (opened.kind !== "open") return;
    expect(opened.principal).toBe("p-a");

    const frames = await collect(opened.frames);
    expect(frames).toEqual([
      { event: "ready", key: null },
      { event: "learner.bell", key: null },
      { event: "support.thread", key: vietnameseKey },
      { event: "ping", key: null },
    ]);
  });

  it("aborts upstream and stops reading when close() is called or epoch changes", async () => {
    let upstreamSignal: AbortSignal | undefined;
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new TextEncoder().encode("event: ready\ndata: {}\n\n"));
      },
    });
    const client = createApiClient("https://app.test", {
      fetch: async (request) => {
        upstreamSignal = request.signal;
        return new Response(body, {
          status: 200,
          headers: {
            "content-type": "text/event-stream",
            [PRINCIPAL_HEADER_NAME]: "p-a",
          },
        });
      },
    });
    const guard = createPrincipalGuard();
    guard.bind("p-a");
    client.use(guard.middleware);

    const opened = await openEventStream(client, "/api/v1/me/events", { guard });
    expect(opened.kind).toBe("open");
    if (opened.kind !== "open") return;

    const iterator = opened.frames[Symbol.asyncIterator]();
    expect(await iterator.next()).toEqual({ done: false, value: { event: "ready", key: null } });

    opened.close();
    expect(upstreamSignal?.aborted).toBe(true);
    expect(await iterator.next()).toEqual({ done: true, value: undefined });
  });

  it("discards stream opened in a stale epoch without firing mismatch", async () => {
    let release!: (response: Response) => void;
    const client = createApiClient("https://app.test", {
      fetch: () =>
        new Promise<Response>((resolve) => {
          release = resolve;
        }),
    });
    const guard = createPrincipalGuard();
    const mismatch = vi.fn();
    guard.onMismatch(mismatch);
    guard.bind("p-a");

    const opening = openEventStream(client, "/api/v1/me/events", { guard });
    guard.bind("p-b");
    guard.bind("p-a");
    release(
      new Response(streamFromChunks(["event: ready\ndata: {}\n\n"]), {
        status: 200,
        headers: { [PRINCIPAL_HEADER_NAME]: "p-a" },
      }),
    );

    expect(await opening).toEqual({ kind: "mismatch" });
    expect(mismatch).not.toHaveBeenCalled();
  });

  it.each(["abort", "close", "epoch"] as const)(
    "stops emitting buffered same-chunk frames after first frame on %s",
    async (action) => {
      let upstreamSignal: AbortSignal | undefined;
      let bodyCancelled = false;
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          controller.enqueue(
            new TextEncoder().encode("event: ready\ndata: {}\n\nevent: ping\ndata: {}\n\n"),
          );
        },
        cancel() {
          bodyCancelled = true;
        },
      });
      const client = createApiClient("https://app.test", {
        fetch: async (request) => {
          upstreamSignal = request.signal;
          return new Response(body, {
            status: 200,
            headers: {
              "content-type": "text/event-stream",
              [PRINCIPAL_HEADER_NAME]: "p-a",
            },
          });
        },
      });
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      client.use(guard.middleware);

      const external = new AbortController();
      const removeListenerSpy = vi.spyOn(external.signal, "removeEventListener");
      const opened = await openEventStream(client, "/api/v1/me/events", {
        signal: external.signal,
        guard,
      });
      expect(opened.kind).toBe("open");
      if (opened.kind !== "open") return;

      const iterator = opened.frames[Symbol.asyncIterator]();
      expect(await iterator.next()).toEqual({ done: false, value: { event: "ready", key: null } });

      if (action === "abort") {
        external.abort();
      } else if (action === "close") {
        opened.close();
      } else {
        guard.bind("p-a");
      }

      expect(await iterator.next()).toEqual({ done: true, value: undefined });
      expect(upstreamSignal?.aborted).toBe(true);
      expect(bodyCancelled).toBe(true);
      expect(body.locked).toBe(false);
      expect(removeListenerSpy).toHaveBeenCalled();
      opened.close();
    },
  );

  it("aborts while awaiting next chunk, releasing reader and external signal listener", async () => {
    let upstreamSignal: AbortSignal | undefined;
    let bodyCancelled = false;
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new TextEncoder().encode("event: ready\ndata: {}\n\n"));
      },
      cancel() {
        bodyCancelled = true;
      },
    });
    const client = createApiClient("https://app.test", {
      fetch: async (request) => {
        upstreamSignal = request.signal;
        return new Response(body, {
          status: 200,
          headers: {
            "content-type": "text/event-stream",
            [PRINCIPAL_HEADER_NAME]: "p-a",
          },
        });
      },
    });
    const guard = createPrincipalGuard();
    guard.bind("p-a");
    client.use(guard.middleware);

    const external = new AbortController();
    const removeListenerSpy = vi.spyOn(external.signal, "removeEventListener");
    const opened = await openEventStream(client, "/api/v1/me/events", {
      signal: external.signal,
      guard,
    });
    expect(opened.kind).toBe("open");
    if (opened.kind !== "open") return;

    const iterator = opened.frames[Symbol.asyncIterator]();
    expect(await iterator.next()).toEqual({ done: false, value: { event: "ready", key: null } });

    const pendingNext = iterator.next();
    await new Promise((resolve) => setTimeout(resolve, 0));
    external.abort();

    expect(await pendingNext).toEqual({ done: true, value: undefined });
    expect(upstreamSignal?.aborted).toBe(true);
    expect(bodyCancelled).toBe(true);
    expect(body.locked).toBe(false);
    expect(removeListenerSpy).toHaveBeenCalled();
  });

  it("forwards external signal while awaiting response headers", async () => {
    let requestSignal: AbortSignal | undefined;
    const client = createApiClient("https://app.test", {
      fetch: (request) =>
        new Promise<Response>((_, reject) => {
          requestSignal = request.signal;
          request.signal.addEventListener(
            "abort",
            () => reject(new DOMException("Aborted", "AbortError")),
            { once: true },
          );
        }),
    });
    const guard = createPrincipalGuard();
    guard.bind("p-a");
    client.use(guard.middleware);

    const external = new AbortController();
    const opening = openEventStream(client, "/api/v1/me/events", {
      signal: external.signal,
      guard,
    });
    await new Promise((resolve) => setTimeout(resolve, 0));
    external.abort();

    await expect(opening).rejects.toMatchObject({ name: "AbortError" });
    expect(requestSignal?.aborted).toBe(true);
  });

  it("releases source stream lock and abort listeners on EOF, waiting read error, and mid-stream error without swallowing transport errors", async () => {
    const encoder = new TextEncoder();

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(controller) {
          ctl = controller;
        },
      });
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () =>
          new Response(src, {
            status: 200,
            headers: {
              "content-type": "text/event-stream",
              [PRINCIPAL_HEADER_NAME]: "p-a",
            },
          }),
      });
      client.use(guard.middleware);

      const external = new AbortController();
      const opened = await openEventStream(client, "/api/v1/me/events", {
        guard,
        signal: external.signal,
      });
      expect(opened.kind).toBe("open");
      if (opened.kind !== "open") return;

      const iterator = opened.frames[Symbol.asyncIterator]();
      const pending = iterator.next();
      await new Promise((resolve) => setTimeout(resolve, 0));
      ctl.close();

      expect(await pending).toEqual({ done: true, value: undefined });
      expect(src.locked).toBe(false);
      expect(getEventListeners(external.signal, "abort")).toHaveLength(0);
    }

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(controller) {
          ctl = controller;
        },
      });
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () =>
          new Response(src, {
            status: 200,
            headers: {
              "content-type": "text/event-stream",
              [PRINCIPAL_HEADER_NAME]: "p-a",
            },
          }),
      });
      client.use(guard.middleware);

      const external = new AbortController();
      const opened = await openEventStream(client, "/api/v1/me/events", {
        guard,
        signal: external.signal,
      });
      expect(opened.kind).toBe("open");
      if (opened.kind !== "open") return;

      const iterator = opened.frames[Symbol.asyncIterator]();
      const pending = iterator.next();
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(src.locked).toBe(true);

      const transportError = new TypeError("transport");
      ctl.error(transportError);

      await expect(pending).rejects.toBe(transportError);
      expect(src.locked).toBe(false);
      expect(getEventListeners(external.signal, "abort")).toHaveLength(0);
    }

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(controller) {
          ctl = controller;
          controller.enqueue(encoder.encode("event: ready\ndata: {}\n\n"));
        },
      });
      const guard = createPrincipalGuard();
      guard.bind("p-a");
      const client = createApiClient("https://app.test", {
        fetch: async () =>
          new Response(src, {
            status: 200,
            headers: {
              "content-type": "text/event-stream",
              [PRINCIPAL_HEADER_NAME]: "p-a",
            },
          }),
      });
      client.use(guard.middleware);

      const external = new AbortController();
      const opened = await openEventStream(client, "/api/v1/me/events", {
        guard,
        signal: external.signal,
      });
      expect(opened.kind).toBe("open");
      if (opened.kind !== "open") return;

      const iterator = opened.frames[Symbol.asyncIterator]();
      expect(await iterator.next()).toEqual({ done: false, value: { event: "ready", key: null } });

      const pendingSecond = iterator.next();
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(src.locked).toBe(true);

      const transportError = new TypeError("mid-stream-transport");
      ctl.error(transportError);

      await expect(pendingSecond).rejects.toBe(transportError);
      expect(src.locked).toBe(false);
      expect(getEventListeners(external.signal, "abort")).toHaveLength(0);
    }
  });
});
