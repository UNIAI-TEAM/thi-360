import {
  createPrincipalGuard,
  PRINCIPAL_HEADER_NAME,
  type PrincipalGuard,
} from "@thi360/api-client";

const epochListeners = new Set<(epoch: number) => void>();
const innerGuard = createPrincipalGuard();

function notifyEpochListeners(): void {
  const nextEpoch = innerGuard.epoch();
  for (const listener of [...epochListeners]) {
    listener(nextEpoch);
  }
}

const adminPrincipalGuard: PrincipalGuard = {
  current: () => innerGuard.current(),
  epoch: () => innerGuard.epoch(),
  sessionEventId: () => innerGuard.sessionEventId(),
  bind(value: string, sessionEventId?: string) {
    innerGuard.bind(value, sessionEventId);
    notifyEpochListeners();
  },
  reset() {
    innerGuard.reset();
    notifyEpochListeners();
  },
  middleware: innerGuard.middleware,
  onMismatch: (listener) => innerGuard.onMismatch(listener),
};

export function getPrincipalGuard(): PrincipalGuard {
  return adminPrincipalGuard;
}

export function onAdminPrincipalEpochChange(listener: (epoch: number) => void): () => void {
  epochListeners.add(listener);
  return () => {
    epochListeners.delete(listener);
  };
}

export function readAdminPrincipalHeader(headers: Headers): string | null {
  const value = headers.get(PRINCIPAL_HEADER_NAME)?.trim();
  return value ? value : null;
}

export function bindPrincipalFromHeaders(
  headers: Headers,
  options?: { readonly force?: boolean; readonly sessionEventId?: string },
): string | null {
  const received = readAdminPrincipalHeader(headers);
  if (!received) return null;

  const current = adminPrincipalGuard.current();
  if (current === null || options?.force === true) {
    adminPrincipalGuard.bind(received, options?.sessionEventId);
    return received;
  }

  return received;
}
