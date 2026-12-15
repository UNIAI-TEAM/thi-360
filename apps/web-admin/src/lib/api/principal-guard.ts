import {
  createPrincipalGuard,
  PrincipalMismatchError,
  readPrincipalHeader,
  type PrincipalGuard,
} from "@thi360/api-client";

const principalGuard: PrincipalGuard = createPrincipalGuard();
let activeGatedFetchCount = 0;

export function getPrincipalGuard(): PrincipalGuard {
  return principalGuard;
}

export function enterGatedFetch(): void {
  activeGatedFetchCount += 1;
}

export function leaveGatedFetch(): void {
  activeGatedFetchCount = Math.max(0, activeGatedFetchCount - 1);
}

export function isInsideGatedFetch(): boolean {
  return activeGatedFetchCount > 0;
}

export function isFirstBindStaleEpoch(
  error: unknown,
  startedUnbound: boolean,
  startEpoch: number,
  guard: PrincipalGuard = principalGuard,
): boolean {
  return (
    startedUnbound &&
    error instanceof PrincipalMismatchError &&
    error.reason === "stale-epoch" &&
    guard.current() !== null &&
    guard.epoch() === startEpoch + 1
  );
}

export function bindPrincipalFromHeaders(
  headers: Headers,
  options?: { readonly force?: boolean; readonly sessionEventId?: string },
): string | null {
  const received = readPrincipalHeader(headers);
  if (!received) return null;

  const current = principalGuard.current();
  if (current === null || options?.force === true) {
    principalGuard.bind(received, options?.sessionEventId);
    return received;
  }

  return received;
}
