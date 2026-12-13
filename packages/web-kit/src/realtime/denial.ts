export const SESSION_LOSS_FORBIDDEN_CODES = [
  "APP_STUDENT_ONLY",
  "ATTEMPT_ACCESS_FORBIDDEN",
  "ORIGIN_INVALID",
] as const;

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

export function isSessionLoss(error: unknown): boolean {
  void error;
  return false;
}

export function createDenialStore(options?: DenialStoreOptions): DenialStore {
  void options;
  return {
    begin() {
      return 0;
    },
    recordSuccess() {
      return true;
    },
    recordError() {
      return false;
    },
    gatedFetch(_source, call) {
      return call(0);
    },
    isDenied() {
      return false;
    },
    isGateDenied() {
      return false;
    },
    getDenial() {
      return null;
    },
    getGateDenial() {
      return null;
    },
    accepts() {
      return true;
    },
    syncEpoch() {},
    reset() {},
    subscribe() {
      return () => {};
    },
    version() {
      return 0;
    },
  };
}
