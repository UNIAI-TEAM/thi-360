import { describe, expect, it, vi } from "vitest";
import { createSyncGate } from "./sync-gate";
import { flushMicrotasks } from "./test-helpers";
import type { SyncReason } from "./types";

describe("createSyncGate", () => {
  it("coalesces multiple reasons before load starts into a single load", async () => {
    const batches: SyncReason[][] = [];
    const load = vi.fn(async () => {});
    const gate = createSyncGate(load, {
      onReasons: (reasons) => batches.push(reasons),
    });

    gate.request("signal");
    gate.request("resync");
    gate.request("signal");

    await flushMicrotasks();

    expect(load).toHaveBeenCalledTimes(1);
    expect(batches).toEqual([["signal", "resync"]]);
    gate.dispose();
  });

  it("reason during load triggers exactly one follow-up", async () => {
    const resolvers: Array<() => void> = [];
    const generations: number[] = [];
    const batches: SyncReason[][] = [];

    const gate = createSyncGate(
      (gen) => {
        generations.push(gen);
        return new Promise<void>((resolve) => {
          resolvers.push(resolve);
        });
      },
      {
        onReasons: (reasons) => batches.push(reasons),
      },
    );

    gate.request("signal");
    await flushMicrotasks();
    expect(generations).toEqual([1]);

    gate.request("signal");
    gate.request("ready");
    gate.request("resync");
    await flushMicrotasks();
    expect(generations).toEqual([1]);

    resolvers.shift()!();
    await flushMicrotasks();
    expect(generations).toEqual([1, 2]);
    expect(batches).toEqual([["signal"], ["signal", "ready", "resync"]]);

    resolvers.shift()!();
    await flushMicrotasks();
    expect(generations).toEqual([1, 2]);
    gate.dispose();
  });

  it("rejects stale generation responses arriving late", async () => {
    const applied: string[] = [];
    let releaseFirstResponse!: () => void;
    let firstDone = false;

    const gate = createSyncGate(async (gen) => {
      if (gen === 1) {
        const slow = new Promise<void>((resolve) => {
          releaseFirstResponse = resolve;
        }).then(() => {
          if (gate.isCurrent(gen)) {
            applied.push("gen-1");
          }
          firstDone = true;
        });
        void slow;
        return;
      }
      if (gate.isCurrent(gen)) {
        applied.push(`gen-${gen}`);
      }
    });

    gate.request("signal");
    await flushMicrotasks();
    expect(gate.generation()).toBe(1);

    gate.request("signal");
    await flushMicrotasks();
    expect(gate.generation()).toBe(2);

    releaseFirstResponse();
    await flushMicrotasks();

    expect(firstDone).toBe(true);
    expect(applied).toEqual(["gen-2"]);
    expect(gate.isCurrent(1)).toBe(false);
    expect(gate.isCurrent(2)).toBe(true);

    gate.dispose();
    expect(gate.isCurrent(2)).toBe(false);
  });

  it("records debt while tab is hidden and runs exactly once when visible again", async () => {
    const batches: SyncReason[][] = [];
    const load = vi.fn(async () => {});
    const gate = createSyncGate(load, {
      onReasons: (reasons) => batches.push(reasons),
    });

    gate.setVisible(false);
    gate.request("signal");
    gate.request("resync");
    gate.request("ready");
    await flushMicrotasks();
    expect(load).not.toHaveBeenCalled();

    gate.setVisible(true);
    await flushMicrotasks();
    expect(load).toHaveBeenCalledTimes(1);
    expect(batches).toEqual([["signal", "resync", "ready", "visible"]]);

    gate.setVisible(true);
    await flushMicrotasks();
    expect(load).toHaveBeenCalledTimes(1);
    gate.dispose();
  });

  it("stops immediately when screen stops watching and ignores future signals", async () => {
    let stopped = false;
    const load = vi.fn(async () => {});
    const gate = createSyncGate(load, { isStopped: () => stopped });

    stopped = true;
    gate.request("signal");
    gate.request("resync");
    gate.setVisible(false);
    gate.setVisible(true);
    await flushMicrotasks();
    expect(load).not.toHaveBeenCalled();

    const gate2 = createSyncGate(load);
    gate2.stop();
    gate2.request("signal");
    await flushMicrotasks();
    expect(load).not.toHaveBeenCalled();
    gate.dispose();
    gate2.dispose();
  });

  it("triggers exactly one GET when attaching to an already healthy channel after reading from cache", async () => {
    const load = vi.fn(async () => {});
    const gate = createSyncGate(load);

    gate.attachToHealthy(false);
    await flushMicrotasks();
    expect(load).not.toHaveBeenCalled();

    gate.attachToHealthy(true);
    gate.attachToHealthy(true);
    await flushMicrotasks();
    expect(load).toHaveBeenCalledTimes(1);
    gate.dispose();
  });

  it("swallows load error without unhandled rejection and still runs follow-up", async () => {
    let attempt = 0;
    let releaseFirst!: () => void;
    const gate = createSyncGate(async () => {
      attempt += 1;
      if (attempt === 1) {
        await new Promise<void>((resolve) => {
          releaseFirst = resolve;
        });
        throw new Error("boom");
      }
    });

    gate.request("signal");
    await flushMicrotasks();
    gate.request("signal");
    releaseFirst();
    await flushMicrotasks(10);

    expect(attempt).toBe(2);
    gate.dispose();
  });
});
