import type { Middleware } from "openapi-fetch";

export const PRINCIPAL_HEADER_NAME = "Thi360-Principal";

export type PrincipalMismatchReason = "mismatch" | "stale-epoch";

export class PrincipalMismatchError extends Error {
  constructor(readonly reason: PrincipalMismatchReason = "mismatch") {
    super(reason === "stale-epoch" ? "Stale session epoch" : "Principal mismatch");
    this.name = "PrincipalMismatchError";
  }
}

export interface PrincipalGuard {
  current(): string | null;
  epoch(): number;
  bind(value: string): void;
  reset(): void;
  middleware: Middleware;
  onMismatch(listener: () => void): () => void;
}

const mismatchNotifiers = new WeakMap<PrincipalGuard, () => void>();
const epochSubscribers = new WeakMap<PrincipalGuard, (listener: () => void) => () => void>();
const NULL_BODY_STATUSES = new Set([101, 204, 205, 304]);

interface ResponseMetadata {
  readonly url: string;
  readonly redirected: boolean;
  readonly type: ResponseType;
}

export function readPrincipalHeader(headers: Headers): string | null {
  const value = headers.get(PRINCIPAL_HEADER_NAME)?.trim();
  return value ? value : null;
}

export function notifyPrincipalMismatch(guard: PrincipalGuard): void {
  mismatchNotifiers.get(guard)?.();
}

export function onPrincipalEpochChange(guard: PrincipalGuard, listener: () => void): () => void {
  return epochSubscribers.get(guard)?.(listener) ?? (() => {});
}

function createEpochGuardedStream(
  source: ReadableStream<Uint8Array>,
  isStale: () => boolean,
): ReadableStream<Uint8Array<ArrayBuffer>> {
  let reader: ReadableStreamDefaultReader<Uint8Array> | null = null;
  let pendingChunk: Uint8Array | null = null;
  let cancelled = false;
  let cancelPromise: Promise<void> | null = null;

  const releaseReader = (expected?: ReadableStreamDefaultReader<Uint8Array>): void => {
    const active = reader;
    if (!active || (expected !== undefined && active !== expected)) {
      return;
    }
    reader = null;
    try {
      active.releaseLock();
    } catch {
      // already released
    }
  };

  const releaseAndCancel = (reason?: unknown): Promise<void> => {
    if (cancelPromise) return cancelPromise;
    pendingChunk = null;
    cancelPromise = (async () => {
      const active = reader;
      if (active) {
        reader = null;
        try {
          await active.cancel(reason);
        } catch {
          // stream already closed or errored
        } finally {
          try {
            active.releaseLock();
          } catch {
            // already released
          }
        }
      } else if (!source.locked) {
        await source.cancel(reason).catch(() => {});
      }
    })();
    return cancelPromise;
  };

  const deliver = (controller: ReadableByteStreamController, chunk: Uint8Array): void => {
    const byob = controller.byobRequest;
    if (byob?.view) {
      const dst = new Uint8Array(byob.view.buffer, byob.view.byteOffset, byob.view.byteLength);
      const copied = Math.min(chunk.byteLength, dst.byteLength);
      dst.set(chunk.subarray(0, copied));
      pendingChunk = copied < chunk.byteLength ? chunk.subarray(copied) : null;
      byob.respond(copied);
      return;
    }
    // Copy into a standalone ArrayBuffer because byte-stream enqueue transfers the backing buffer.
    controller.enqueue(new Uint8Array(chunk));
  };

  return new ReadableStream({
    type: "bytes",
    async pull(controller) {
      if (cancelled) return;
      if (isStale()) {
        await releaseAndCancel();
        if (!cancelled) {
          controller.error(new PrincipalMismatchError("stale-epoch"));
        }
        return;
      }
      if (pendingChunk !== null) {
        const buffered = pendingChunk;
        pendingChunk = null;
        deliver(controller, buffered);
        return;
      }
      if (!reader) {
        reader = source.getReader();
      }
      const active = reader;
      for (;;) {
        let result: ReadableStreamReadResult<Uint8Array>;
        try {
          result = await active.read();
        } catch (error) {
          if (cancelled) return;
          releaseReader(active);
          if (isStale()) {
            controller.error(new PrincipalMismatchError("stale-epoch"));
            return;
          }
          controller.error(error);
          return;
        }
        if (cancelled) return;
        if (isStale()) {
          await releaseAndCancel();
          if (!cancelled) {
            controller.error(new PrincipalMismatchError("stale-epoch"));
          }
          return;
        }
        if (result.done) {
          releaseReader(active);
          controller.close();
          controller.byobRequest?.respond(0);
          return;
        }
        if (result.value.byteLength === 0) {
          continue;
        }
        deliver(controller, result.value);
        return;
      }
    },
    async cancel(reason) {
      cancelled = true;
      await releaseAndCancel(reason);
    },
  });
}

function buildBackingResponse(
  body: ReadableStream<Uint8Array<ArrayBuffer>> | null,
  source: Response,
): Response {
  if (source.status < 200 || source.status > 599) {
    return source;
  }
  return new Response(NULL_BODY_STATUSES.has(source.status) ? null : body, {
    status: source.status,
    statusText: source.statusText,
    headers: source.headers,
  });
}

// Single backing Response owns body/bodyUsed/lock/clone state; clone() re-guards both tee branches.
class EpochGuardedResponse extends Response {
  #current: Response;
  readonly #meta: ResponseMetadata;
  readonly #isStale: () => boolean;

  constructor(current: Response, meta: ResponseMetadata, isStale: () => boolean) {
    super(null);
    this.#current = current;
    this.#meta = meta;
    this.#isStale = isStale;
  }

  override get body() {
    return this.#current.body;
  }

  override get bodyUsed(): boolean {
    return this.#current.bodyUsed;
  }

  override get headers(): Headers {
    return this.#current.headers;
  }

  override get ok(): boolean {
    return this.#current.ok;
  }

  override get redirected(): boolean {
    return this.#meta.redirected;
  }

  override get status(): number {
    return this.#current.status;
  }

  override get statusText(): string {
    return this.#current.statusText;
  }

  override get type(): ResponseType {
    return this.#meta.type;
  }

  override get url(): string {
    return this.#meta.url;
  }

  override clone(): Response {
    const rawCopy = this.#current.clone();
    const nextSelfBody = this.#current.body
      ? createEpochGuardedStream(this.#current.body, this.#isStale)
      : null;
    this.#current = buildBackingResponse(nextSelfBody, this.#current);
    const copyBody = rawCopy.body ? createEpochGuardedStream(rawCopy.body, this.#isStale) : null;
    return new EpochGuardedResponse(
      buildBackingResponse(copyBody, rawCopy),
      this.#meta,
      this.#isStale,
    );
  }

  async #decode<T>(read: () => Promise<T>): Promise<T> {
    if (this.#isStale()) {
      if (!this.#current.bodyUsed && !this.#current.body?.locked) {
        void this.#current.body?.cancel().catch(() => {});
      }
      throw new PrincipalMismatchError("stale-epoch");
    }
    try {
      const value = await read();
      if (this.#isStale()) {
        throw new PrincipalMismatchError("stale-epoch");
      }
      return value;
    } catch (error) {
      if (this.#isStale() && !(error instanceof TypeError && this.#current.body?.locked)) {
        throw new PrincipalMismatchError("stale-epoch");
      }
      throw error;
    }
  }

  override arrayBuffer(): Promise<ArrayBuffer> {
    return this.#decode(() => this.#current.arrayBuffer());
  }

  override blob(): Promise<Blob> {
    return this.#decode(() => this.#current.blob());
  }

  override bytes(): Promise<Uint8Array<ArrayBuffer>> {
    return this.#decode(() => this.#current.bytes());
  }

  override formData(): Promise<FormData> {
    return this.#decode(() => this.#current.formData());
  }

  override json(): Promise<unknown> {
    return this.#decode(() => this.#current.json());
  }

  override text(): Promise<string> {
    return this.#decode(() => this.#current.text());
  }
}

export function createPrincipalGuard(): PrincipalGuard {
  let bound: string | null = null;
  let currentEpoch = 0;
  const listeners = new Set<() => void>();
  const epochListeners = new Set<() => void>();
  // Keyed on per-request options via WeakMap so throwing/short-circuiting middlewares cannot leak entries.
  const inFlightByOptions = new WeakMap<object, Map<string, number>>();
  const inFlightFallback = new Map<string, number>();

  const recordInFlight = (options: object | undefined, id: string, epoch: number): void => {
    if (options && typeof options === "object") {
      let bucket = inFlightByOptions.get(options);
      if (!bucket) {
        bucket = new Map<string, number>();
        inFlightByOptions.set(options, bucket);
      }
      bucket.set(id, epoch);
      return;
    }
    inFlightFallback.set(id, epoch);
  };

  const takeInFlight = (options: object | undefined, id: string): number | undefined => {
    if (options && typeof options === "object") {
      const bucket = inFlightByOptions.get(options);
      if (!bucket) return undefined;
      const epoch = bucket.get(id);
      bucket.delete(id);
      if (bucket.size === 0) {
        inFlightByOptions.delete(options);
      }
      return epoch;
    }
    const epoch = inFlightFallback.get(id);
    inFlightFallback.delete(id);
    return epoch;
  };

  const emitMismatch = (): void => {
    for (const listener of [...listeners]) {
      listener();
    }
  };

  const emitEpochChange = (): void => {
    for (const listener of [...epochListeners]) {
      listener();
    }
  };

  const guardResponse = (response: Response, sentEpoch: number): Response => {
    const isStale = () => sentEpoch !== currentEpoch;
    const rawBody = response.body;
    const guardedBody = rawBody ? createEpochGuardedStream(rawBody, isStale) : null;
    const backing = buildBackingResponse(guardedBody, response);
    const meta: ResponseMetadata = {
      url: response.url,
      redirected: response.redirected,
      type: response.type,
    };
    return new EpochGuardedResponse(backing, meta, isStale);
  };

  const middleware: Middleware = {
    onRequest({ id, options }) {
      recordInFlight(options, id, currentEpoch);
    },
    onError({ id, options }) {
      takeInFlight(options, id);
    },
    onResponse({ id, options, response }) {
      const sentEpoch = takeInFlight(options, id);

      if (sentEpoch !== undefined && sentEpoch !== currentEpoch) {
        void response.body?.cancel().catch(() => {});
        throw new PrincipalMismatchError("stale-epoch");
      }

      const received = readPrincipalHeader(response.headers);
      if (received !== null && bound !== null && received !== bound) {
        emitMismatch();
        void response.body?.cancel().catch(() => {});
        throw new PrincipalMismatchError("mismatch");
      }

      return sentEpoch === undefined ? response : guardResponse(response, sentEpoch);
    },
  };

  const guard: PrincipalGuard = {
    current() {
      return bound;
    },
    epoch() {
      return currentEpoch;
    },
    bind(value: string) {
      const trimmed = value.trim();
      if (!trimmed) {
        throw new TypeError("Principal value must be non-empty");
      }
      bound = trimmed;
      currentEpoch += 1;
      emitEpochChange();
    },
    reset() {
      bound = null;
      currentEpoch += 1;
      emitEpochChange();
    },
    middleware,
    onMismatch(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
  };

  mismatchNotifiers.set(guard, emitMismatch);
  epochSubscribers.set(guard, (listener) => {
    epochListeners.add(listener);
    return () => {
      epochListeners.delete(listener);
    };
  });
  return guard;
}
