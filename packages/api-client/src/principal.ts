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

type InFlightMeta = {
  readonly epoch: number;
  readonly unbound: boolean;
};

type StreamEpochToken = {
  epoch: number;
  adoptablePrincipal: string | null;
};

type AbortEntry = {
  readonly ref: WeakRef<() => void>;
  readonly token: StreamEpochToken;
};

export function createPrincipalGuard(): PrincipalGuard {
  let bound: string | null = null;
  let currentEpoch = 0;
  let lastFirstBindEpoch: number | null = null;
  let currentSessionEventId: string | null = null;
  const listeners = new Set<() => void>();
  const epochListeners = new Set<() => void>();
  const abortEntries = new Set<AbortEntry>();
  const abortRegistry = new FinalizationRegistry<AbortEntry>((entry) => {
    abortEntries.delete(entry);
  });
  const inFlightMeta = new WeakMap<object, InFlightMeta>();

  const emitMismatch = (): void => {
    for (const listener of [...listeners]) {
      listener();
    }
  };

  const emitEpochChange = (firstBindPrincipal: string | null): void => {
    const staleEntries: AbortEntry[] = [];
    const adoptedTokens = new Set<StreamEpochToken>();
    for (const entry of [...abortEntries]) {
      if (
        firstBindPrincipal !== null &&
        entry.token.adoptablePrincipal !== null &&
        entry.token.epoch === currentEpoch - 1 &&
        entry.token.adoptablePrincipal === firstBindPrincipal
      ) {
        adoptedTokens.add(entry.token);
        continue;
      }
      abortEntries.delete(entry);
      staleEntries.push(entry);
    }
    for (const token of adoptedTokens) {
      token.epoch = currentEpoch;
      token.adoptablePrincipal = null;
    }
    for (const listener of [...epochListeners]) {
      listener();
    }
    for (const entry of staleEntries) {
      abortRegistry.unregister(entry);
      entry.ref.deref()?.();
    }
  };

  const registerEpochAbort = (token: StreamEpochToken, abort: () => void): (() => void) => {
    if (token.epoch !== currentEpoch) {
      if (
        lastFirstBindEpoch === currentEpoch &&
        bound !== null &&
        token.adoptablePrincipal !== null &&
        token.epoch === currentEpoch - 1 &&
        token.adoptablePrincipal === bound
      ) {
        token.epoch = currentEpoch;
        token.adoptablePrincipal = null;
      } else {
        abort();
        return () => {};
      }
    }
    const entry: AbortEntry = { ref: new WeakRef(abort), token };
    abortEntries.add(entry);
    abortRegistry.register(abort, entry, entry);
    return () => {
      abortEntries.delete(entry);
      abortRegistry.unregister(entry);
    };
  };

  const guardResponse = (response: Response, token: StreamEpochToken): Response => {
    if (
      !response.body ||
      response.status < 200 ||
      response.status > 599 ||
      NULL_BODY_STATUSES.has(response.status)
    ) {
      return response;
    }
    const register = (abort: () => void) => registerEpochAbort(token, abort);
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
      inFlightMeta.set(options, { epoch: currentEpoch, unbound: bound === null });
    },
    onResponse({ options, response }) {
      const sent = inFlightMeta.get(options);
      const received = readPrincipalHeader(response.headers);
      let effectiveEpoch = sent?.epoch;
      let adoptablePrincipal: string | null = null;
      if (sent !== undefined) {
        if (sent.epoch !== currentEpoch) {
          const adoptedByFirstBind =
            sent.unbound &&
            lastFirstBindEpoch === currentEpoch &&
            sent.epoch === currentEpoch - 1 &&
            bound !== null &&
            received !== null &&
            received === bound;
          if (!adoptedByFirstBind) {
            void response.body?.cancel().catch(() => {});
            throw new PrincipalMismatchError("stale-epoch");
          }
          effectiveEpoch = currentEpoch;
        } else if (sent.unbound && bound === null && received !== null) {
          adoptablePrincipal = received;
        }
      }
      if (received !== null && bound !== null && received !== bound) {
        emitMismatch();
        void response.body?.cancel().catch(() => {});
        throw new PrincipalMismatchError("mismatch");
      }
      return effectiveEpoch === undefined
        ? response
        : guardResponse(response, { epoch: effectiveEpoch, adoptablePrincipal });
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
      const wasUnbound = bound === null;
      bound = trimmed;
      currentSessionEventId = resolvedEventId;
      currentEpoch += 1;
      lastFirstBindEpoch = wasUnbound ? currentEpoch : null;
      emitEpochChange(wasUnbound ? trimmed : null);
    },
    reset() {
      bound = null;
      currentSessionEventId = null;
      currentEpoch += 1;
      lastFirstBindEpoch = null;
      emitEpochChange(null);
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
