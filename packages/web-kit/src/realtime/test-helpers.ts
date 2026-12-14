import type {
  BroadcastChannelLike,
  VisibilitySource,
  WebLocksLike,
} from "./leader";
import type { SseFrame, StreamOpen } from "./types";

export class FakeBroadcastBus {
  private readonly channels = new Map<string, Set<FakeBroadcastChannel>>();

  createChannel = (name: string): BroadcastChannelLike => {
    const channel = new FakeBroadcastChannel(name, this);
    let set = this.channels.get(name);
    if (!set) {
      set = new Set();
      this.channels.set(name, set);
    }
    set.add(channel);
    return channel;
  };

  deliver(name: string, sender: FakeBroadcastChannel, message: unknown): void {
    const set = this.channels.get(name);
    if (!set) return;
    for (const target of Array.from(set)) {
      if (target !== sender) {
        target.dispatch(message);
      }
    }
  }

  remove(name: string, channel: FakeBroadcastChannel): void {
    this.channels.get(name)?.delete(channel);
  }
}

class FakeBroadcastChannel implements BroadcastChannelLike {
  private readonly listeners = new Set<(event: { data: unknown }) => void>();
  private closed = false;

  constructor(
    private readonly name: string,
    private readonly bus: FakeBroadcastBus,
  ) {}

  postMessage(message: unknown): void {
    if (this.closed) return;
    this.bus.deliver(this.name, this, structuredClone(message));
  }

  addEventListener(_type: "message", listener: (event: { data: unknown }) => void): void {
    this.listeners.add(listener);
  }

  removeEventListener(_type: "message", listener: (event: { data: unknown }) => void): void {
    this.listeners.delete(listener);
  }

  dispatch(data: unknown): void {
    if (this.closed) return;
    for (const listener of Array.from(this.listeners)) {
      listener({ data });
    }
  }

  close(): void {
    this.closed = true;
    this.listeners.clear();
    this.bus.remove(this.name, this);
  }
}

interface LockEntry {
  readonly callback: () => Promise<unknown>;
  readonly resolve: (value: unknown) => void;
  readonly reject: (reason?: unknown) => void;
  readonly signal?: AbortSignal;
  aborted: boolean;
}

export class FakeWebLocks implements WebLocksLike {
  private readonly holders = new Map<string, boolean>();
  private readonly queues = new Map<string, LockEntry[]>();

  isHeld(name: string): boolean {
    return this.holders.get(name) === true;
  }

  request<T>(
    name: string,
    options: { signal?: AbortSignal },
    callback: () => Promise<T>,
  ): Promise<T> {
    if (options.signal?.aborted) {
      return Promise.reject(new DOMException("Aborted", "AbortError"));
    }

    return new Promise<T>((resolve, reject) => {
      const entry: LockEntry = {
        callback,
        resolve: resolve as (v: unknown) => void,
        reject,
        signal: options.signal,
        aborted: false,
      };

      if (options.signal) {
        options.signal.addEventListener(
          "abort",
          () => {
            entry.aborted = true;
            const queue = this.queues.get(name);
            if (queue) {
              const idx = queue.indexOf(entry);
              if (idx >= 0) {
                queue.splice(idx, 1);
                reject(new DOMException("Aborted", "AbortError"));
              }
            }
          },
          { once: true },
        );
      }

      let queue = this.queues.get(name);
      if (!queue) {
        queue = [];
        this.queues.set(name, queue);
      }
      queue.push(entry);
      this.drain(name);
    });
  }

  private drain(name: string): void {
    if (this.holders.get(name)) return;
    const queue = this.queues.get(name);
    if (!queue) return;

    while (queue.length > 0) {
      const next = queue.shift()!;
      if (next.aborted) continue;
      this.holders.set(name, true);
      Promise.resolve()
        .then(() => next.callback())
        .then(
          (val) => {
            this.holders.set(name, false);
            next.resolve(val);
            this.drain(name);
          },
          (err) => {
            this.holders.set(name, false);
            next.reject(err);
            this.drain(name);
          },
        );
      return;
    }
  }
}

export class FakeVisibility implements VisibilitySource {
  private visible: boolean;
  private readonly listeners = new Set<(visible: boolean) => void>();

  constructor(initialVisible = true) {
    this.visible = initialVisible;
  }

  isVisible(): boolean {
    return this.visible;
  }

  setVisible(next: boolean): void {
    if (this.visible === next) return;
    this.visible = next;
    for (const listener of Array.from(this.listeners)) {
      listener(next);
    }
  }

  subscribe(listener: (visible: boolean) => void): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }
}

export interface FakeStreamController {
  readonly openResult: Extract<StreamOpen, { kind: "open" }>;
  push(frame: SseFrame): void;
  end(): void;
  fail(error: Error): void;
  readonly closed: boolean;
}

export function createFakeStream(principal: string, signal?: AbortSignal): FakeStreamController {
  const buffered: SseFrame[] = [];
  let waiting: ((res: IteratorResult<SseFrame>) => void) | null = null;
  let waitingReject: ((err: unknown) => void) | null = null;
  let ended = false;
  let failedError: Error | null = null;
  let closed = false;

  const finish = () => {
    ended = true;
    if (waiting) {
      const resolve = waiting;
      waiting = null;
      waitingReject = null;
      resolve({ value: undefined, done: true });
    }
  };

  signal?.addEventListener(
    "abort",
    () => {
      closed = true;
      finish();
    },
    { once: true },
  );

  const frames: AsyncIterable<SseFrame> = {
    [Symbol.asyncIterator]() {
      return {
        next(): Promise<IteratorResult<SseFrame>> {
          if (buffered.length > 0) {
            return Promise.resolve({ value: buffered.shift()!, done: false });
          }
          if (failedError) {
            const err = failedError;
            failedError = null;
            return Promise.reject(err);
          }
          if (ended) {
            return Promise.resolve({ value: undefined, done: true });
          }
          return new Promise<IteratorResult<SseFrame>>((resolve, reject) => {
            waiting = resolve;
            waitingReject = reject;
          });
        },
      };
    },
  };

  return {
    openResult: {
      kind: "open",
      principal,
      frames,
      close() {
        closed = true;
        finish();
      },
    },
    push(frame: SseFrame) {
      if (ended || failedError) return;
      if (waiting) {
        const resolve = waiting;
        waiting = null;
        waitingReject = null;
        resolve({ value: frame, done: false });
      } else {
        buffered.push(frame);
      }
    },
    end() {
      finish();
    },
    fail(error: Error) {
      if (ended) return;
      ended = true;
      if (waitingReject) {
        const reject = waitingReject;
        waiting = null;
        waitingReject = null;
        reject(error);
      } else {
        failedError = error;
      }
    },
    get closed() {
      return closed;
    },
  };
}

export async function flushMicrotasks(turns = 5): Promise<void> {
  for (let i = 0; i < turns; i += 1) {
    await Promise.resolve();
  }
}
