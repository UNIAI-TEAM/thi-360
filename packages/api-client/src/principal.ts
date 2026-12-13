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

const BODY_READ_METHODS = new Set<PropertyKey>([
  "arrayBuffer",
  "blob",
  "bytes",
  "formData",
  "json",
  "text",
]);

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
): ReadableStream<Uint8Array> {
  let reader: ReadableStreamDefaultReader<Uint8Array> | null = null;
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

  return new ReadableStream<Uint8Array>(
    {
      async pull(controller) {
        if (cancelled) return;
        if (isStale()) {
          await releaseAndCancel();
          if (!cancelled) {
            controller.error(new PrincipalMismatchError("stale-epoch"));
          }
          return;
        }
        if (!reader) {
          reader = source.getReader();
        }
        const active = reader;
        let chunk: ReadableStreamReadResult<Uint8Array>;
        try {
          chunk = await active.read();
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
        if (chunk.done) {
          releaseReader(active);
          controller.close();
          return;
        }
        controller.enqueue(chunk.value);
      },
      async cancel(reason) {
        cancelled = true;
        await releaseAndCancel(reason);
      },
    },
    { highWaterMark: 0 },
  );
}

export function createPrincipalGuard(): PrincipalGuard {
  let bound: string | null = null;
  let currentEpoch = 0;
  const listeners = new Set<() => void>();
  const epochListeners = new Set<() => void>();
  const inFlightEpochs = new Map<string, number>();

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

  // Keep the request epoch checked through body decoding without buffering stream or file payloads.
  const guardResponse = (response: Response, sentEpoch: number): Response => {
    const isStale = () => sentEpoch !== currentEpoch;
    let guardedBody: ReadableStream<Uint8Array> | null | undefined;

    return new Proxy(response, {
      get(target, prop) {
        if (prop === "body") {
          if (guardedBody === undefined) {
            const rawBody = target.body;
            guardedBody = rawBody ? createEpochGuardedStream(rawBody, isStale) : null;
          }
          return guardedBody;
        }
        if (prop === "clone") {
          return () => guardResponse(target.clone(), sentEpoch);
        }
        if (BODY_READ_METHODS.has(prop)) {
          const method = Reflect.get(target, prop, target);
          if (typeof method === "function") {
            return async (...args: unknown[]) => {
              if (isStale()) {
                if (!target.bodyUsed) {
                  void target.body?.cancel().catch(() => {});
                }
                throw new PrincipalMismatchError("stale-epoch");
              }
              try {
                const value = await (method as (...a: unknown[]) => Promise<unknown>).apply(
                  target,
                  args,
                );
                if (isStale()) {
                  throw new PrincipalMismatchError("stale-epoch");
                }
                return value;
              } catch (error) {
                if (isStale()) {
                  throw new PrincipalMismatchError("stale-epoch");
                }
                throw error;
              }
            };
          }
        }
        const value = Reflect.get(target, prop, target);
        return typeof value === "function" ? value.bind(target) : value;
      },
    });
  };

  const middleware: Middleware = {
    onRequest({ id }) {
      inFlightEpochs.set(id, currentEpoch);
    },
    onError({ id }) {
      inFlightEpochs.delete(id);
    },
    onResponse({ id, response }) {
      const sentEpoch = inFlightEpochs.get(id);
      inFlightEpochs.delete(id);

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
