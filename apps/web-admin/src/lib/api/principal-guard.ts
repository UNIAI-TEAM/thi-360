import {
  createPrincipalGuard,
  readPrincipalHeader,
  type PrincipalGuard,
} from "@thi360/api-client";

const principalGuard: PrincipalGuard = createPrincipalGuard();

export function getPrincipalGuard(): PrincipalGuard {
  return principalGuard;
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
