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

export function readPrincipalHeader(headers: Headers): string | null {
  const value = headers.get(PRINCIPAL_HEADER_NAME)?.trim();
  return value ? value : null;
}

export function notifyPrincipalMismatch(guard: PrincipalGuard): void {
  mismatchNotifiers.get(guard)?.();
}

export function createPrincipalGuard(): PrincipalGuard {
  let bound: string | null = null;
  let currentEpoch = 0;
  const listeners = new Set<() => void>();
  const inFlightEpochs = new Map<string, number>();

  const emitMismatch = (): void => {
    for (const listener of [...listeners]) {
      listener();
    }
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
      if (received === null) {
        return response;
      }

      if (bound !== null && received !== bound) {
        emitMismatch();
        void response.body?.cancel().catch(() => {});
        throw new PrincipalMismatchError("mismatch");
      }

      return response;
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
    },
    reset() {
      bound = null;
      currentEpoch += 1;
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
  return guard;
}
