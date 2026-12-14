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
  sessionEventId(): string | null;
  bind(value: string, sessionEventId?: string): void;
  reset(): void;
  middleware: Middleware;
  onMismatch(listener: () => void): () => void;
}

export interface StreamReaderOwner {
  getReader(): ReadableStreamDefaultReader<Uint8Array>;
  release(expected?: ReadableStreamDefaultReader<Uint8Array>): void;
  cancel(reason?: unknown): Promise<void>;
}

const mismatchNotifiers = new WeakMap<PrincipalGuard, () => void>();
const epochSubscribers = new WeakMap<PrincipalGuard, (listener: () => void) => () => void>();
const NULL_BODY_STATUSES = new Set([101, 204, 205, 304]);
let fallbackSessionEventSeq = 0;

function generateSessionEventId(): string {
  if (typeof globalThis.crypto?.randomUUID === "function") {
    return globalThis.crypto.randomUUID();
  }
  fallbackSessionEventSeq += 1;
  return `se-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}-${fallbackSessionEventSeq}`;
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

function safeReleaseLock(reader: ReadableStreamDefaultReader<Uint8Array>): void {
  try {
    reader.releaseLock();
  } catch {
    // lock already released
  }
}

export function createStreamReaderOwner(source: ReadableStream<Uint8Array>): StreamReaderOwner {
  let reader: ReadableStreamDefaultReader<Uint8Array> | null = null;
  let cancelPromise: Promise<void> | null = null;

  return {
    getReader() {
      if (!reader) {
        reader = source.getReader();
      }
      return reader;
    },
    release(expected) {
      const active = reader;
      if (!active || (expected !== undefined && active !== expected)) {
        return;
      }
      reader = null;
      safeReleaseLock(active);
    },
    cancel(reason) {
      if (cancelPromise) return cancelPromise;
      cancelPromise = (async () => {
        const active = reader;
        if (active) {
          reader = null;
          try {
            active.releaseLock();
          } catch {
            await active.cancel(reason).catch(() => {});
            safeReleaseLock(active);
            return;
          }
        }
        if (!source.locked) {
          await source.cancel(reason).catch(() => {});
        }
      })();
      return cancelPromise;
    },
  };
}

function createEpochStream(
  source: ReadableStream<Uint8Array>,
  registerAbort: (abort: () => void) => () => void,
): ReadableStream<Uint8Array<ArrayBuffer>> {
  const owner = createStreamReaderOwner(source);
  let controller!: ReadableByteStreamController;
  let done = false;
  let unregister: (() => void) | null = null;
  // Retained by pull/cancel via detach so the guard's WeakRef stays live while reachable.
  let heldAbort: (() => void) | null = null;

  const detach = (): void => {
    if (!heldAbort) return;
    heldAbort = null;
    unregister?.();
    unregister = null;
  };

  const abortEpoch = (): void => {
    if (done) return;
    done = true;
    detach();
    try {
      controller.error(new PrincipalMismatchError("stale-epoch"));
    } catch {
      // stream already closed or errored
    }
    // Defer source cancellation by one microtask so caller-side synchronous
    // emitters finish while the guarded stream is already errored.
    queueMicrotask(() => {
      void owner.cancel();
    });
  };

  return new ReadableStream({
    type: "bytes",
    start(ctl) {
      controller = ctl;
      heldAbort = abortEpoch;
      unregister = registerAbort(abortEpoch);
    },
    async pull(ctl) {
      if (done) return;
      const active = owner.getReader();
      for (;;) {
        let result: ReadableStreamReadResult<Uint8Array>;
        try {
          result = await active.read();
        } catch (error) {
          if (done) return;
          done = true;
          detach();
          owner.release(active);
          ctl.error(error);
          return;
        }
        if (done) return;
        if (result.done) {
          done = true;
          detach();
          owner.release(active);
          ctl.close();
          ctl.byobRequest?.respond(0);
          return;
        }
        if (result.value.byteLength === 0) continue;
        // Copy into a standalone ArrayBuffer because byte-stream enqueue transfers the buffer.
        ctl.enqueue(new Uint8Array(result.value));
        return;
      }
    },
    async cancel(reason) {
      if (!done) {
        done = true;
        detach();
      }
      await owner.cancel(reason);
    },
  });
}

// Preserves `redirected` (checked by api-client callers) and registers both tee
// branches on clone() so partial/drained siblings still error synchronously on epoch change.
class EpochGuardedResponse extends Response {
  #current: Response;
  readonly #redirected: boolean;
  readonly #wrap: (source: Response) => Response;

  constructor(current: Response, redirected: boolean, wrap: (source: Response) => Response) {
    super(null);
    this.#current = current;
    this.#redirected = redirected;
    this.#wrap = wrap;
  }

  override get body() { return this.#current.body; }
  override get bodyUsed() { return this.#current.bodyUsed; }
  override get headers() { return this.#current.headers; }
  override get ok() { return this.#current.ok; }
  override get redirected() { return this.#redirected; }
  override get status() { return this.#current.status; }
  override get statusText() { return this.#current.statusText; }

  override clone(): Response {
    const rawCopy = this.#current.clone();
    this.#current = this.#wrap(this.#current);
    return new EpochGuardedResponse(this.#wrap(rawCopy), this.#redirected, this.#wrap);
  }

  override arrayBuffer() { return this.#current.arrayBuffer(); }
  override blob() { return this.#current.blob(); }
  override bytes() { return this.#current.bytes(); }
  override formData() { return this.#current.formData(); }
  override json() { return this.#current.json(); }
  override text() { return this.#current.text(); }
}

export function createPrincipalGuard(): PrincipalGuard {
  let bound: string | null = null;
  let currentEpoch = 0;
  let currentSessionEventId: string | null = null;
  const listeners = new Set<() => void>();
  const epochListeners = new Set<() => void>();
  const abortRefs = new Set<WeakRef<() => void>>();
  const abortRegistry = new FinalizationRegistry<WeakRef<() => void>>((ref) => {
    abortRefs.delete(ref);
  });
  const inFlightEpochs = new WeakMap<object, number>();

  const emitMismatch = (): void => {
    for (const listener of [...listeners]) {
      listener();
    }
  };

  const emitEpochChange = (): void => {
    const staleAborts = [...abortRefs];
    abortRefs.clear();
    for (const listener of [...epochListeners]) {
      listener();
    }
    for (const ref of staleAborts) {
      abortRegistry.unregister(ref);
      ref.deref()?.();
    }
  };

  const registerEpochAbort = (sentEpoch: number, abort: () => void): (() => void) => {
    if (sentEpoch !== currentEpoch) {
      abort();
      return () => {};
    }
    const ref = new WeakRef(abort);
    abortRefs.add(ref);
    abortRegistry.register(abort, ref, ref);
    return () => {
      abortRefs.delete(ref);
      abortRegistry.unregister(ref);
    };
  };

  const guardResponse = (response: Response, sentEpoch: number): Response => {
    if (
      !response.body ||
      response.status < 200 ||
      response.status > 599 ||
      NULL_BODY_STATUSES.has(response.status)
    ) {
      return response;
    }
    const register = (abort: () => void) => registerEpochAbort(sentEpoch, abort);
    const wrap = (source: Response): Response =>
      new Response(source.body ? createEpochStream(source.body, register) : null, {
        status: source.status,
        statusText: source.statusText,
        headers: source.headers,
      });
    return new EpochGuardedResponse(wrap(response), response.redirected, wrap);
  };

  const middleware: Middleware = {
    onRequest({ options }) {
      inFlightEpochs.set(options, currentEpoch);
    },
    onResponse({ options, response }) {
      const sentEpoch = inFlightEpochs.get(options);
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
    current: () => bound,
    epoch: () => currentEpoch,
    sessionEventId: () => currentSessionEventId,
    bind(value: string, sessionEventId?: string) {
      const trimmed = value.trim();
      if (!trimmed) {
        throw new TypeError("Principal value must be non-empty");
      }
      let resolvedEventId: string;
      if (sessionEventId === undefined) {
        resolvedEventId = generateSessionEventId();
      } else {
        const trimmedEventId = sessionEventId.trim();
        if (!trimmedEventId) {
          throw new TypeError("Session event ID must be non-empty");
        }
        resolvedEventId = trimmedEventId;
      }
      bound = trimmed;
      currentSessionEventId = resolvedEventId;
      currentEpoch += 1;
      emitEpochChange();
    },
    reset() {
      bound = null;
      currentSessionEventId = null;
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
