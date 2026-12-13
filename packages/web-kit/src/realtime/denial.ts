export const SESSION_LOSS_FORBIDDEN_CODES = [
  "APP_STUDENT_ONLY",
  "ATTEMPT_ACCESS_FORBIDDEN",
  "ORIGIN_INVALID",
] as const;

const DEFAULT_DENY_STATUSES: readonly number[] = [403, 404];

export interface DenialSource {
  readonly gate: string;
  readonly endpoint: string;
  readonly resource: string;
}

export interface GateRef {
  readonly gate: string;
  readonly resource: string;
}

export interface DenialRecord {
  readonly status: number;
  readonly code: string | null;
  readonly seq: number;
}

export interface GatedFetchOptions {
  readonly denyStatuses?: readonly number[];
}

export interface DenialStoreOptions {
  readonly epoch?: () => number;
}

export interface DenialStore {
  begin(source: DenialSource): number;
  recordSuccess(source: DenialSource, generation: number): boolean;
  recordError(
    source: DenialSource,
    generation: number,
    error: unknown,
    options?: GatedFetchOptions,
  ): boolean;
  gatedFetch<T>(
    source: DenialSource,
    call: (generation: number) => Promise<T>,
    options?: GatedFetchOptions,
  ): Promise<T>;
  isDenied(source: DenialSource): boolean;
  isGateDenied(gate: GateRef): boolean;
  getDenial(source: DenialSource): DenialRecord | null;
  getGateDenial(gate: GateRef): DenialRecord | null;
  accepts(source: DenialSource, generation: number): boolean;
  syncEpoch(epoch: number): void;
  reset(): void;
  subscribe(listener: () => void): () => void;
  version(): number;
}

export function extractErrorInfo(error: unknown): { status: number | null; code: string | null } {
  if (typeof error !== "object" || error === null) {
    return { status: null, code: null };
  }
  const status = "status" in error && typeof error.status === "number" ? error.status : null;
  let code: string | null = null;
  if ("code" in error && typeof error.code === "string" && error.code.length > 0) {
    code = error.code;
  } else if (
    "detail" in error &&
    typeof error.detail === "object" &&
    error.detail !== null &&
    "code" in error.detail &&
    typeof error.detail.code === "string" &&
    error.detail.code.length > 0
  ) {
    code = error.detail.code;
  }
  return { status, code };
}

export function isSessionLoss(error: unknown): boolean {
  const { status, code } = extractErrorInfo(error);
  if (status === 401) return true;
  if (status === 403 && code !== null) {
    return (SESSION_LOSS_FORBIDDEN_CODES as readonly string[]).includes(code);
  }
  return false;
}

function gateKey(gate: GateRef): string {
  return JSON.stringify([gate.gate, gate.resource]);
}

function sourceKey(source: DenialSource): string {
  return JSON.stringify([source.gate, source.resource, source.endpoint]);
}

export function createDenialStore(options?: DenialStoreOptions): DenialStore {
  const readEpoch = options?.epoch;
  let lastEpoch: number | undefined = readEpoch ? readEpoch() : undefined;

  let seq = 0;
  let epochResetSeq = 0;
  let ver = 0;

  const gateDenials = new Map<string, DenialRecord>();
  const sourceDenials = new Map<string, DenialRecord>();
  const gateLastDenialSeq = new Map<string, number>();
  const sourceLastDenialSeq = new Map<string, number>();
  const sourceLatestSuccessGen = new Map<string, number>();
  const listeners = new Set<() => void>();

  function notify(): void {
    ver += 1;
    for (const listener of listeners) {
      listener();
    }
  }

  function clearAll(): void {
    epochResetSeq = ++seq;
    const hadState =
      gateDenials.size > 0 ||
      sourceDenials.size > 0 ||
      gateLastDenialSeq.size > 0 ||
      sourceLastDenialSeq.size > 0 ||
      sourceLatestSuccessGen.size > 0;
    gateDenials.clear();
    sourceDenials.clear();
    gateLastDenialSeq.clear();
    sourceLastDenialSeq.clear();
    sourceLatestSuccessGen.clear();
    if (hadState) {
      notify();
    }
  }

  function syncEpoch(epoch: number): void {
    if (lastEpoch !== undefined && epoch === lastEpoch) return;
    const hadEpoch = lastEpoch !== undefined;
    lastEpoch = epoch;
    if (hadEpoch) {
      clearAll();
    }
  }

  function checkEpoch(): void {
    if (readEpoch) {
      syncEpoch(readEpoch());
    }
  }

  function begin(): number {
    checkEpoch();
    return ++seq;
  }

  function recordSuccess(source: DenialSource, generation: number): boolean {
    checkEpoch();
    if (generation <= epochResetSeq) return false;

    const gKey = gateKey(source);
    const sKey = sourceKey(source);
    const requiredAfter = Math.max(
      gateLastDenialSeq.get(gKey) ?? 0,
      sourceLastDenialSeq.get(sKey) ?? 0,
    );
    if (generation <= requiredAfter) return false;

    const latestSuccess = sourceLatestSuccessGen.get(sKey) ?? 0;
    if (generation < latestSuccess) return false;
    sourceLatestSuccessGen.set(sKey, generation);

    const clearedGate = gateDenials.delete(gKey);
    const clearedSource = sourceDenials.delete(sKey);
    if (clearedGate || clearedSource) {
      notify();
    }
    return true;
  }

  function recordError(
    source: DenialSource,
    generation: number,
    error: unknown,
    fetchOptions?: GatedFetchOptions,
  ): boolean {
    checkEpoch();
    if (generation <= epochResetSeq) return false;

    const { status, code } = extractErrorInfo(error);
    const denyStatuses = fetchOptions?.denyStatuses ?? DEFAULT_DENY_STATUSES;
    if (status === null || !denyStatuses.includes(status)) {
      return false;
    }

    const denialSeq = ++seq;
    const record: DenialRecord = { status, code, seq: denialSeq };
    const gKey = gateKey(source);
    const sKey = sourceKey(source);

    gateDenials.set(gKey, record);
    sourceDenials.set(sKey, record);
    gateLastDenialSeq.set(gKey, denialSeq);
    sourceLastDenialSeq.set(sKey, denialSeq);
    notify();
    return true;
  }

  async function gatedFetch<T>(
    source: DenialSource,
    call: (generation: number) => Promise<T>,
    fetchOptions?: GatedFetchOptions,
  ): Promise<T> {
    const generation = begin();
    try {
      const result = await call(generation);
      recordSuccess(source, generation);
      return result;
    } catch (error) {
      recordError(source, generation, error, fetchOptions);
      throw error;
    }
  }

  function isGateDenied(gate: GateRef): boolean {
    checkEpoch();
    return gateDenials.has(gateKey(gate));
  }

  function isDenied(source: DenialSource): boolean {
    checkEpoch();
    return gateDenials.has(gateKey(source)) || sourceDenials.has(sourceKey(source));
  }

  function getGateDenial(gate: GateRef): DenialRecord | null {
    checkEpoch();
    return gateDenials.get(gateKey(gate)) ?? null;
  }

  function getDenial(source: DenialSource): DenialRecord | null {
    checkEpoch();
    return sourceDenials.get(sourceKey(source)) ?? gateDenials.get(gateKey(source)) ?? null;
  }

  function accepts(source: DenialSource, generation: number): boolean {
    checkEpoch();
    if (generation <= epochResetSeq) return false;
    const gKey = gateKey(source);
    const sKey = sourceKey(source);
    if (gateDenials.has(gKey) || sourceDenials.has(sKey)) return false;
    const requiredAfter = Math.max(
      gateLastDenialSeq.get(gKey) ?? 0,
      sourceLastDenialSeq.get(sKey) ?? 0,
    );
    if (generation <= requiredAfter) return false;
    const latestSuccess = sourceLatestSuccessGen.get(sKey) ?? 0;
    return generation >= latestSuccess;
  }

  function reset(): void {
    if (readEpoch) {
      lastEpoch = readEpoch();
    }
    clearAll();
  }

  function subscribe(listener: () => void): () => void {
    listeners.add(listener);
    return () => {
      listeners.delete(listener);
    };
  }

  return {
    begin,
    recordSuccess,
    recordError,
    gatedFetch,
    isDenied,
    isGateDenied,
    getDenial,
    getGateDenial,
    accepts,
    syncEpoch,
    reset,
    subscribe,
    version: () => ver,
  };
}

export function gatedFetch<T>(
  store: DenialStore,
  source: DenialSource,
  call: (generation: number) => Promise<T>,
  options?: GatedFetchOptions,
): Promise<T> {
  return store.gatedFetch(source, call, options);
}
