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

export function createPrincipalGuard(): PrincipalGuard {
  return {
    current: () => null,
    epoch: () => 0,
    bind: () => {},
    reset: () => {},
    middleware: {
      onResponse({ response }) {
        return response;
      },
    },
    onMismatch: () => () => {},
  };
}
