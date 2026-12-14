import type { ApiClient } from "./index";
import {
  type PrincipalGuard,
  PrincipalMismatchError,
  notifyPrincipalMismatch,
  onPrincipalEpochChange,
  readPrincipalHeader,
} from "./principal";

export type SseFrame = {
  event: string;
  key: string | null;
};

export type StreamOpen =
  | { kind: "open"; principal: string; frames: AsyncIterable<SseFrame>; close(): void }
  | { kind: "rejected"; status: number; code: string | null }
  | { kind: "mismatch" };

export interface OpenEventStreamOptions {
  signal?: AbortSignal;
  guard?: PrincipalGuard;
}

type StreamGetReply = {
  response: Response;
  data?: unknown;
  error?: unknown;
};

type StreamGetClient = {
  GET(
    url: string,
    init?: {
      parseAs?: "stream";
      cache?: RequestCache;
      headers?: Record<string, string>;
      signal?: AbortSignal;
    },
  ): Promise<StreamGetReply>;
};

function extractErrorCode(error: unknown): string | null {
  if (typeof error !== "object" || error === null || !("code" in error)) {
    return null;
  }
  return typeof error.code === "string" && error.code.length > 0 ? error.code : null;
}

function parseSseFrame(event: string, rawData: string): SseFrame | null {
  let parsed: unknown;
  try {
    parsed = JSON.parse(rawData);
  } catch {
    return null;
  }
  if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
    return null;
  }
  const record = parsed as Record<string, unknown>;
  if (!("key" in record) || record.key === undefined || record.key === null) {
    return { event, key: null };
  }
  if (typeof record.key === "string") {
    return { event, key: record.key };
  }
  return null;
}

function createSseLineParser() {
  let buffer = "";
  let pendingCr = false;
  let firstChunk = true;
  let eventName = "";
  let dataLines: string[] = [];

  function processLine(line: string): SseFrame | null {
    if (line === "") {
      if (dataLines.length === 0) {
        eventName = "";
        return null;
      }
      const rawData = dataLines.join("\n");
      const event = eventName || "message";
      eventName = "";
      dataLines = [];
      return parseSseFrame(event, rawData);
    }
    if (line.startsWith(":")) {
      return null;
    }
    const colon = line.indexOf(":");
    const field = colon === -1 ? line : line.slice(0, colon);
    let value = colon === -1 ? "" : line.slice(colon + 1);
    if (value.startsWith(" ")) {
      value = value.slice(1);
    }
    if (field === "event") {
      eventName = value;
    } else if (field === "data") {
      dataLines.push(value);
    }
    return null;
  }

  return function feed(text: string): SseFrame[] {
    if (!text) return [];
    let input = text;
    if (firstChunk) {
      firstChunk = false;
      if (input.startsWith("\uFEFF")) {
        input = input.slice(1);
      }
    }

    const frames: SseFrame[] = [];
    let start = 0;
    if (pendingCr) {
      pendingCr = false;
      if (input.startsWith("\n")) {
        start = 1;
      }
    }

    for (let i = start; i < input.length; i += 1) {
      const ch = input[i];
      if (ch === "\n" || ch === "\r") {
        const line = buffer + input.slice(start, i);
        buffer = "";
        const frame = processLine(line);
        if (frame) {
          frames.push(frame);
        }
        if (ch === "\r") {
          if (i + 1 < input.length) {
            if (input[i + 1] === "\n") {
              i += 1;
            }
          } else {
            pendingCr = true;
          }
        }
        start = i + 1;
      }
    }

    if (start < input.length) {
      buffer += input.slice(start);
    }
    return frames;
  };
}

export async function openEventStream(
  client: ApiClient,
  path: string,
  options: OpenEventStreamOptions = {},
): Promise<StreamOpen> {
  const { signal, guard } = options;
  const openEpoch = guard?.epoch() ?? null;
  const controller = new AbortController();

  let closeStream: ((reason?: unknown) => void) | null = null;
  const onExternalAbort = (): void => {
    if (closeStream) {
      closeStream(signal?.reason);
    } else {
      controller.abort(signal?.reason);
    }
  };
  let signalAttached = false;
  if (signal) {
    if (signal.aborted) {
      controller.abort(signal.reason);
    } else {
      signal.addEventListener("abort", onExternalAbort, { once: true });
      signalAttached = true;
    }
  }
  const detachSignal = (): void => {
    if (signal && signalAttached) {
      signal.removeEventListener("abort", onExternalAbort);
      signalAttached = false;
    }
  };

  let reply: StreamGetReply;
  try {
    reply = await (client as unknown as StreamGetClient).GET(path, {
      parseAs: "stream",
      cache: "no-store",
      headers: { Accept: "text/event-stream" },
      signal: controller.signal,
    });
  } catch (error) {
    detachSignal();
    if (error instanceof PrincipalMismatchError) {
      return { kind: "mismatch" };
    }
    throw error;
  }

  const { response, error } = reply;

  if (guard && guard.epoch() !== openEpoch) {
    void response.body?.cancel().catch(() => {});
    detachSignal();
    return { kind: "mismatch" };
  }

  const principal = readPrincipalHeader(response.headers);
  if (guard && principal !== null && guard.current() !== null && principal !== guard.current()) {
    notifyPrincipalMismatch(guard);
    void response.body?.cancel().catch(() => {});
    detachSignal();
    return { kind: "mismatch" };
  }

  if (!response.ok) {
    detachSignal();
    return { kind: "rejected", status: response.status, code: extractErrorCode(error) };
  }

  if (response.status !== 200 || !response.body) {
    void response.body?.cancel().catch(() => {});
    detachSignal();
    return { kind: "rejected", status: response.status, code: null };
  }

  if (principal === null) {
    void response.body.cancel().catch(() => {});
    detachSignal();
    if (guard && guard.current() !== null) {
      return { kind: "mismatch" };
    }
    return { kind: "rejected", status: response.status, code: null };
  }

  const body = response.body;
  let closed = false;
  let activeReader: ReadableStreamDefaultReader<Uint8Array> | null = null;
  let cancelPromise: Promise<void> | null = null;
  let unsubEpoch: (() => void) | null = null;

  const isStopped = (): boolean =>
    closed ||
    controller.signal.aborted ||
    Boolean(signal?.aborted) ||
    (guard !== undefined && guard.epoch() !== openEpoch);

  const detachEpoch = (): void => {
    if (unsubEpoch) {
      unsubEpoch();
      unsubEpoch = null;
    }
  };

  const close = (reason?: unknown): void => {
    if (closed) return;
    closed = true;
    detachSignal();
    detachEpoch();
    if (!controller.signal.aborted) {
      controller.abort(reason);
    }
    if (activeReader) {
      const reader = activeReader;
      activeReader = null;
      cancelPromise = reader
        .cancel()
        .catch(() => {})
        .finally(() => {
          try {
            reader.releaseLock();
          } catch {
            // already released
          }
        });
    } else if (!body.locked) {
      cancelPromise = body.cancel().catch(() => {});
    }
  };

  closeStream = close;
  if (guard) {
    unsubEpoch = onPrincipalEpochChange(guard, () => close());
  }
  if (isStopped()) {
    close(signal?.reason);
  }

  async function* readFrames(): AsyncGenerator<SseFrame> {
    if (isStopped()) {
      close(signal?.reason);
      return;
    }
    const decoder = new TextDecoder("utf-8");
    const feed = createSseLineParser();
    const reader = body.getReader();
    activeReader = reader;

    try {
      while (!isStopped()) {
        let chunk: ReadableStreamReadResult<Uint8Array>;
        try {
          chunk = await reader.read();
        } catch (readError) {
          if (isStopped() || readError instanceof PrincipalMismatchError) {
            break;
          }
          throw readError;
        }
        if (isStopped()) {
          break;
        }
        if (chunk.done) {
          const tail = decoder.decode();
          for (const frame of feed(tail)) {
            if (isStopped()) {
              return;
            }
            yield frame;
          }
          break;
        }
        const text = decoder.decode(chunk.value, { stream: true });
        for (const frame of feed(text)) {
          if (isStopped()) {
            return;
          }
          yield frame;
        }
      }
    } finally {
      if (activeReader === reader) {
        activeReader = null;
      }
      close();
      if (cancelPromise) {
        await cancelPromise;
      } else {
        try {
          await reader.cancel();
        } catch {
          // stream already closed
        }
      }
      try {
        reader.releaseLock();
      } catch {
        // already released
      }
    }
  }

  return {
    kind: "open",
    principal,
    frames: readFrames(),
    close: () => close(),
  };
}
